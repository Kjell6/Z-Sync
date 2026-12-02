package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.DrawerMotion
import de.kjell.zencompanion.ui.screens.PageBottomFadeHeight
import de.kjell.zencompanion.ui.theme.ZenLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The widths a wide window is held to, as numbers without a view: the chrome
 * stays a bar in the middle instead of running from edge to edge, and the
 * spaces drawer stops at the same cap.
 *
 * iOS asserts the same three things (`ChromeMetricsTests`), so a change here is
 * a change on both platforms.
 */
class WideLayoutTests {
    /**
     * The widest portrait phone (about 440dp on a Max-class phone). A cap at or
     * below this would narrow the bar on a phone held upright, which never
     * looked any other way.
     */
    private val widestPortraitPhone = 440f

    /** The narrowest window the app runs in sideways, so the cap still leaves air. */
    private val narrowestLandscapeWindow = 620f

    private val eps = 0.01f

    @Test
    fun theCapLetsPhonesKeepTheirOwnWidth() {
        assertTrue(
            "a cap at or below ${widestPortraitPhone}dp would change a portrait phone",
            ZenLayout.MaxContentWidth.value > widestPortraitPhone,
        )
    }

    @Test
    fun theCapLeavesAirOnTheNarrowestLandscapeWindow() {
        assertTrue(
            "a cap at ${ZenLayout.MaxContentWidth.value}dp would touch the edge sideways",
            ZenLayout.MaxContentWidth.value < narrowestLandscapeWindow,
        )
    }

    @Test
    fun theCapIsTheValueIosUses() {
        // `MiniBrowserChromeMetrics.maxWidth`, and `SpacesLayout.maxWidth` on top of it.
        assertEquals(560f, ZenLayout.MaxContentWidth.value, 0f)
    }

    @Test
    fun theDrawerStopsAtItsCapSideways() {
        // A 750dp-wide window: 88% would be 660, but the drawer keeps the
        // chrome's column, so the browser strip stays on screen.
        assertEquals(
            ZenLayout.MaxContentWidth.value,
            DrawerMotion.travel(widthPx = 750f, maxTravelPx = ZenLayout.MaxContentWidth.value),
            eps,
        )
        assertEquals(
            ZenLayout.MaxContentWidth.value,
            DrawerMotion.MaxTravel.value,
            0f,
        )
    }

    @Test
    fun aPhoneUprightStillTakesMostOfTheWidth() {
        // 390dp: 88% is under the cap, so nothing about the drawer changes there.
        assertEquals(343.2f, DrawerMotion.travel(widthPx = 390f, maxTravelPx = 560f), eps)
    }

    @Test
    fun thePageFadeIsNinetyTwoHigh() {
        // iOS `PageBottomFade.height`.
        assertEquals(92f, PageBottomFadeHeight.value, 0f)
    }
}
