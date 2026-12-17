import Foundation
import Observation
import StoreKit

/// One-time tips. A tip unlocks no feature; the only thank-you is the extra
/// app icons.
///
/// Tips are consumable, so any amount can be given as often as the reader
/// likes. Consumables leave no entitlement behind, so the unlock is kept on
/// the device. Finished consumables also stay in the purchase history
/// (`SKIncludeConsumableInAppPurchaseHistory`), which lets a new phone or a
/// reinstall find an earlier tip again. That history needs iOS 18, so tips
/// are offered from iOS 18 on only (`isAvailable`); on iOS 17 the app works
/// as before, without the Support page.
@MainActor
@Observable
final class SupporterStore {
    static let shared = SupporterStore()

    static let tipProductIDs = (1...6).map { "de.kjell.zencompanion.tip.\($0)" }

    enum LoadState: Equatable {
        case loading
        case ready
        case unavailable
    }

    enum Notice: Equatable {
        /// Ask to Buy: waiting for a family organizer to approve.
        case nothingToRestore
        case failed(String)
    }

    private(set) var tips: [Product] = []
    private(set) var loadState: LoadState = .loading
    private(set) var hasTipped: Bool {
        didSet {
            guard hasTipped != oldValue else { return }
            preferences.setBool(hasTipped, PreferenceKeys.supporterUnlocked, scope: .standard)
        }
    }
    private(set) var purchasingProductID: String?
    /// False when purchases are turned off on this device (Screen Time).
    private(set) var canMakePayments = true
    private(set) var isChangingIcon = false
    private(set) var isRestoring = false
    private(set) var currentIconName: String?
    var notice: Notice?
    /// An Ask to Buy tip waits for a parent's approval. Kept apart from
    /// `notice`, so a Restore or another tip does not hide it; it ends once a
    /// tip is recognized.
    private(set) var isAwaitingApproval = false

    #if DEBUG
    /// Lets a build run outside Xcode try the icons before the products exist
    /// in App Store Connect. Not compiled into TestFlight or App Store builds.
    var isDebugUnlocked = false
    #endif

    @ObservationIgnored private let iconSwitcher: AppIconSwitching
    @ObservationIgnored private let preferences: PreferencesStoring
    @ObservationIgnored private var transactionUpdates: Task<Void, Never>?

    init(
        iconSwitcher: AppIconSwitching = LiveAppIconSwitcher(),
        preferences: PreferencesStoring = AppServices.preferences
    ) {
        self.iconSwitcher = iconSwitcher
        self.preferences = preferences
        self.hasTipped = preferences.bool(PreferenceKeys.supporterUnlocked, scope: .standard)
        self.currentIconName = iconSwitcher.currentName
    }

    deinit { transactionUpdates?.cancel() }

    var isSupporter: Bool {
        #if DEBUG
        if isDebugUnlocked { return true }
        #endif
        return hasTipped
    }


    func isLocked(_ choice: AppIconChoice) -> Bool {
        !choice.isFree && !isSupporter
    }

    func isCurrent(_ choice: AppIconChoice) -> Bool {
        choice.alternateName == currentIconName
    }

    /// Runs once at launch, so an Ask to Buy approval that lands outside the
    /// purchase flow is still picked up. Reading the history never asks the
    /// reader to sign in.
    /// Tips are offered only where an earlier tip can always be restored.
    static var isAvailable: Bool {
        if #available(iOS 18.0, *) { return true }
        return false
    }

    func start() {
        guard Self.isAvailable, transactionUpdates == nil else { return }
        transactionUpdates = Task { [weak self] in
            for await result in Transaction.updates {
                await self?.handle(result)
            }
        }
        Task { await findEarlierTip() }
    }

    func loadProducts() async {
        canMakePayments = AppStore.canMakePayments
        loadState = .loading
        do {
            tips = try await Product.products(for: Self.tipProductIDs).sorted { $0.price < $1.price }
            loadState = tips.isEmpty ? .unavailable : .ready
        } catch {
            loadState = .unavailable
        }
    }

    func purchase(_ product: Product) async {
        guard purchasingProductID == nil else { return }
        purchasingProductID = product.id
        notice = nil
        defer { purchasingProductID = nil }

        do {
            switch try await product.purchase() {
            case .success(let result):
                await handle(result)
                guard case .verified = result else {
                    notice = .failed("This purchase could not be verified.")
                    return
                }
                AppServices.haptics.pinSucceeded()
            case .pending:
                isAwaitingApproval = true
            case .userCancelled:
                break
            @unknown default:
                break
            }
        } catch {
            notice = .failed(error.localizedDescription)
        }
    }

    /// Only ever from the Restore button: `AppStore.sync` can ask for the
    /// reader's Apple Account password.
    func restore() async {
        guard !isRestoring, !hasTipped else { return }
        isRestoring = true
        notice = nil
        defer { isRestoring = false }

        do {
            try await AppStore.sync()
            await findEarlierTip()
            if !hasTipped { notice = .nothingToRestore }
        } catch StoreKitError.userCancelled {
            // The reader backed out of the password prompt.
        } catch {
            notice = .failed(error.localizedDescription)
        }
    }

    /// Sets the app icon. Returns whether `choice` is the icon in use
    /// afterwards: false when it is still locked or iOS refused the change.
    @discardableResult
    func choose(_ choice: AppIconChoice) async -> Bool {
        guard !isLocked(choice) else { return false }
        guard !isCurrent(choice) else { return true }
        guard !isChangingIcon else { return false }
        isChangingIcon = true
        notice = nil
        defer { isChangingIcon = false }
        do {
            try await iconSwitcher.setIcon(named: choice.alternateName)
            currentIconName = iconSwitcher.currentName
            AppServices.haptics.selectionChanged()
            return true
        } catch {
            currentIconName = iconSwitcher.currentName
            notice = .failed(error.localizedDescription)
            return false
        }
    }

    #if DEBUG
    /// The debug preview's stand-in for a purchase.
    func debugTip() {
        isDebugUnlocked = true
        AppServices.haptics.pinSucceeded()
    }

    /// Debug builds only: back to the state before any tip, to see the
    /// locked icons again. The icon in use stays.
    func debugResetTip() {
        isDebugUnlocked = false
        hasTipped = false
        isAwaitingApproval = false
        notice = nil
    }
    #endif

    /// Tips only; any other product is left for its own code. A tip that
    /// fails verification unlocks nothing but is still finished, so StoreKit
    /// does not hand it back at every launch.
    ///
    /// A refund does not take the icons back: they are a thank-you, not a
    /// purchased feature, and the unlock is a one-way flag on the device.
    private func handle(_ result: VerificationResult<Transaction>) async {
        let transaction: Transaction
        switch result {
        case .verified(let verified):
            transaction = verified
            if Self.tipProductIDs.contains(transaction.productID), transaction.revocationDate == nil {
                // Also an Ask to Buy tip that was approved later.
                recognizeTip()
            }
        case .unverified(let unverified, _):
            transaction = unverified
        }
        guard Self.tipProductIDs.contains(transaction.productID) else { return }
        await transaction.finish()
    }

    /// A tip is in: the icons unlock, and what the page said about waiting
    /// for approval or finding no earlier tip no longer holds.
    private func recognizeTip() {
        hasTipped = true
        isAwaitingApproval = false
        if notice == .nothingToRestore { notice = nil }
    }

    private func findEarlierTip() async {
        guard !hasTipped else { return }
        for await result in Transaction.all {
            if case .verified(let transaction) = result,
               transaction.revocationDate == nil,
               Self.tipProductIDs.contains(transaction.productID) {
                recognizeTip()
                return
            }
        }
    }
}
