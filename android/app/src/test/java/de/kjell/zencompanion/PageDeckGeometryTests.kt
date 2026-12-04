package de.kjell.zencompanion

import androidx.compose.ui.geometry.Size
import de.kjell.zencompanion.ui.screens.PageDeckGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Where the tab switcher puts its cards, without a view: [PageDeckGeometry] is
 * a plain calculation, so the landscape and short-window cases can be checked
 * here instead of on a phone.
 *
 * The numbers are the geometry's own: 44dp is kept clear above the focused
 * card for its name, 100dp below it for the overview's buttons, and the card is
 * the page at 0.6875 of its size.
 */
class PageDeckGeometryTests {
    /** Kept clear above a card: `PageDeckGeometry.HeaderReserveDp`. */
    private val headerReserve = 44f

    /** Kept clear below a card, where the overview's dock sits. */
    private val dockReserve = 100f

    /** The focused card is the page at this scale. */
    private val focusScale = 0.6875f

    /** The strip the chrome's rows take at the page's foot, in pixels at 2.75x. */
    private val bottomBand = 118f * 2.75f

    /** The status bar's strip above the page, in pixels at 2.75x. */
    private val topBand = 24f * 2.75f

    @Test
    fun aLandscapePhoneFitsTheCardBetweenItsNameAndTheDock() {
        // 844 x 390dp held sideways, less the status bar.
        val deck = PageDeckGeometry(Size(844f * 2.75f, 366f * 2.75f), 3, bottomBand, topBand, 2.75f)
        val card = deck.frame(index = 1f, focus = 1f)

        assertTrue("the card runs over its name: top ${card.top}", card.top >= headerReserve * 2.75f)
        assertTrue(
            "the card runs under the dock: bottom ${card.bottom}",
            card.bottom <= (366f - dockReserve) * 2.75f,
        )
    }

    @Test
    fun aVeryShortWindowShrinksOrMovesTheCardInsteadOfCuttingIt() {
        // 844 x 300dp: shorter than any phone in landscape is likely to be.
        val deck = PageDeckGeometry(Size(844f * 2.75f, 300f * 2.75f), 2, bottomBand, topBand, 2.75f)
        val card = deck.frame(index = 0f, focus = 0f)

        assertTrue("the card runs over its name: top ${card.top}", card.top >= headerReserve * 2.75f)
        assertTrue(
            "the card runs under the dock: bottom ${card.bottom}",
            card.bottom <= (300f - dockReserve) * 2.75f,
        )
        assertTrue("the card keeps a usable size", card.width > 200f * 2.75f)
    }

    @Test
    fun aPortraitPhoneKeepsTheCardItHas() {
        // 390 x 844dp: nothing about the landscape fit may reach a phone upright.
        val width = 390f * 3f
        val deck = PageDeckGeometry(Size(width, 844f * 3f), 1, bottomBand, 34f * 3f, 3f)

        assertEquals(width * focusScale, deck.cardSize.width, 0.5f)
        // The last card moves to the middle of the screen.
        val card = deck.frame(index = 0f, focus = 0f)
        assertEquals(width / 2f, card.center.x, 0.5f)
    }

    @Test
    fun theCardsLineUpWithThePageAtFullWidth() {
        // The page is the screen's width; a card that is exactly the page at
        // focusScale keeps the page landing on it when the bar is pulled up.
        val width = 390f * 3f
        val deck = PageDeckGeometry(Size(width, 844f * 3f), 1, bottomBand, 0f, 3f)
        val card = deck.frame(index = 0f, focus = 0f)

        assertEquals(width * focusScale, card.width, 0.5f)
        assertEquals(focusScale, card.width / width, 0.0001f)
    }

    @Test
    fun aSlowLiftOfThreeCentimetresDropsBackAsOnThePhone() {
        // 402 x 874pt, the iPhone the deck is drawn for, at 2.75x. A lift of
        // 3 cm is about 300 px here; iOS asks for 22 % of a card that runs to
        // the screen's foot, and drops back under it. The deck's own card stops
        // above the bar and would have asked for less.
        val density = 2.75f
        val deck = PageDeckGeometry(
            Size(402f * density, 874f * density),
            3,
            118f * density,
            24f * density,
            density,
        )

        assertEquals((874f - 24f) * density * focusScale * 0.22f, deck.throwDistance, 0.5f)
        assertTrue("a 3 cm slow lift must drop back", deck.throwDistance > 300f)
        // Still far short of a whole card: only a real lift sends it away.
        assertTrue(deck.throwDistance < deck.cardSize.height)
    }
}
