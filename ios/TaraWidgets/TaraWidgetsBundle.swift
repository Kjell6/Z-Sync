import SwiftUI
import WidgetKit

@main
struct TaraWidgetsBundle: WidgetBundle {
    var body: some Widget {
        SearchWidget()
        ActionsWidget()
        EssentialsWidget()
        SpaceWidget()
        AllSpacesWidget()
        LockScreenSearchWidget()
        if #available(iOS 18.0, *) {
            SearchControl()
        }
    }
}
