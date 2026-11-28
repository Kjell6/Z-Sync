package de.kjell.zencompanion

import de.kjell.zencompanion.ui.screens.DrawerMotion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The drawer's motion math, without a view: [DrawerMotion] mirrors the iOS
 * `SpacesDrawer` numbers, so these cover travel, progress, release and the
 * spring's starting speed.
 */
class DrawerMotionTests {
    private val eps = 0.0001f
    /** 1080 * 0.88 = 950.4, under the 1540 cap. */
    private val phoneTravel = 950.4f

    // MARK: - travel

    @Test
    fun travelTakesTheWidthShare() {
        // 1080px wide screen, cap 1540px.
        assertEquals(950.4f, DrawerMotion.travel(1080f, 1540f), 0.01f)
    }

    @Test
    fun travelIsCappedOnAWideScreen() {
        // 2000px wide would be 1760px at 0.88, but the cap is 1540px.
        assertEquals(1540f, DrawerMotion.travel(2000f, 1540f), eps)
    }

    @Test
    fun travelOfAZeroWidthScreenIsZero() {
        assertEquals(0f, DrawerMotion.travel(0f, 1540f), 0f)
    }

    @Test
    fun fullScreenTravelIsTheWholeWidth() {
        // 1080px wide: the card leaves the screen instead of keeping a strip.
        assertEquals(1080f, DrawerMotion.travel(1080f, 1540f, fullScreen = true), eps)
    }

    @Test
    fun fullScreenTravelIgnoresTheCapOnAWideScreen() {
        // 2000px wide, cap 1540px: the card still leaves the whole screen.
        assertEquals(2000f, DrawerMotion.travel(2000f, 1540f, fullScreen = true), eps)
    }

    @Test
    fun offScreenKeepsTodaysTravel() {
        assertEquals(950.4f, DrawerMotion.travel(1080f, 1540f, fullScreen = false), 0.01f)
        assertEquals(1540f, DrawerMotion.travel(2000f, 1540f, fullScreen = false), eps)
    }

    // MARK: - progress

    @Test
    fun progressClosedFollowsTheFinger() {
        assertEquals(0f, DrawerMotion.progress(restingOpen = false, translationPx = 0f, travelPx = phoneTravel), eps)
        assertEquals(0.5f, DrawerMotion.progress(restingOpen = false, translationPx = 475.2f, travelPx = phoneTravel), eps)
        assertEquals(1f, DrawerMotion.progress(restingOpen = false, translationPx = phoneTravel, travelPx = phoneTravel), eps)
    }

    @Test
    fun progressClosedClampsOvershoot() {
        // Pulled further open than the travel, or back past the start.
        assertEquals(1f, DrawerMotion.progress(restingOpen = false, translationPx = 2000f, travelPx = phoneTravel), eps)
        assertEquals(0f, DrawerMotion.progress(restingOpen = false, translationPx = -200f, travelPx = phoneTravel), eps)
    }

    @Test
    fun progressOpenFollowsTheFingerBack() {
        assertEquals(1f, DrawerMotion.progress(restingOpen = true, translationPx = 0f, travelPx = phoneTravel), eps)
        assertEquals(0.5f, DrawerMotion.progress(restingOpen = true, translationPx = -475.2f, travelPx = phoneTravel), eps)
        assertEquals(0f, DrawerMotion.progress(restingOpen = true, translationPx = -phoneTravel, travelPx = phoneTravel), eps)
    }

    @Test
    fun progressOpenClampsOvershoot() {
        assertEquals(1f, DrawerMotion.progress(restingOpen = true, translationPx = 500f, travelPx = phoneTravel), eps)
        assertEquals(0f, DrawerMotion.progress(restingOpen = true, translationPx = -2000f, travelPx = phoneTravel), eps)
    }

    @Test
    fun progressWithNoTravelStaysAtRest() {
        assertEquals(0f, DrawerMotion.progress(restingOpen = false, translationPx = 300f, travelPx = 0f), 0f)
        assertEquals(1f, DrawerMotion.progress(restingOpen = true, translationPx = -300f, travelPx = 0f), 0f)
    }

    // MARK: - settlesOpen

    @Test
    fun closedSettlesOpenJustAboveTheCommitFraction() {
        assertFalse(DrawerMotion.settlesOpen(false, 0.34f, 0f, 1000f))
        assertFalse(DrawerMotion.settlesOpen(false, 0.35f, 0f, 1000f))
        assertTrue(DrawerMotion.settlesOpen(false, 0.36f, 0f, 1000f))
    }

    @Test
    fun openSettlesOpenJustAboveTheMirroredFraction() {
        // From open, the drawer closes once it is 0.35 of the way back,
        // i.e. below 1 - CommitFraction = 0.65.
        assertFalse(DrawerMotion.settlesOpen(true, 0.64f, 0f, 1000f))
        assertTrue(DrawerMotion.settlesOpen(true, 0.66f, 0f, 1000f))
    }

    @Test
    fun openSettlesClosedAtTheCommitFraction() {
        // 0.35 from open is well past the closing threshold.
        assertFalse(DrawerMotion.settlesOpen(true, 0.35f, 0f, 1000f))
    }

    @Test
    fun flickTowardOpenOverridesPosition() {
        // A fast flick open wins even when barely moved.
        assertTrue(DrawerMotion.settlesOpen(false, 0.05f, 1000f, 1000f))
        // Also from open, where it was already resting open.
        assertTrue(DrawerMotion.settlesOpen(true, 0.05f, 1000f, 1000f))
    }

    @Test
    fun flickTowardClosedOverridesPosition() {
        // A fast flick back wins even when nearly open.
        assertFalse(DrawerMotion.settlesOpen(false, 0.95f, -1000f, 1000f))
        assertFalse(DrawerMotion.settlesOpen(true, 0.95f, -1000f, 1000f))
    }

    @Test
    fun slowReleaseUsesPositionNotSpeed() {
        // Below the flick threshold, the position decides.
        assertTrue(DrawerMotion.settlesOpen(false, 0.9f, 999f, 1000f))
        assertFalse(DrawerMotion.settlesOpen(false, 0.1f, -999f, 1000f))
    }

    // MARK: - startVelocity

    @Test
    fun startVelocityTowardOpenCarriesTheFingerSpeed() {
        // 500px/s over a 1000px travel is half a travel per second.
        assertEquals(0.5f, DrawerMotion.startVelocity(500f, 1000f, towardOpen = true), eps)
    }

    @Test
    fun startVelocityTowardClosedCarriesTheFingerSpeed() {
        assertEquals(-0.5f, DrawerMotion.startVelocity(-500f, 1000f, towardOpen = false), eps)
    }

    @Test
    fun startVelocityInTheWrongDirectionIsZero() {
        assertEquals(0f, DrawerMotion.startVelocity(-500f, 1000f, towardOpen = true), eps)
        assertEquals(0f, DrawerMotion.startVelocity(500f, 1000f, towardOpen = false), eps)
    }

    @Test
    fun startVelocityIsClampedToEightTravelsPerSecond() {
        // 20000 / 1000 = 20 travels/s, capped so the card does not jolt.
        assertEquals(8f, DrawerMotion.startVelocity(20000f, 1000f, towardOpen = true), eps)
        assertEquals(-8f, DrawerMotion.startVelocity(-20000f, 1000f, towardOpen = false), eps)
    }

    @Test
    fun startVelocityWithNoTravelIsZero() {
        assertEquals(0f, DrawerMotion.startVelocity(500f, 0f, towardOpen = true), 0f)
        assertEquals(0f, DrawerMotion.startVelocity(-500f, 0f, towardOpen = false), 0f)
    }

    // MARK: - close edge zone

    @Test
    fun closeEdgeZoneIsThirtyDp() {
        assertEquals(30f, DrawerMotion.CloseEdgeZone.value, eps)
    }

    @Test
    fun dragsInTheStripOrTheEdgeZoneClose() {
        // 150px strip of browser, 90px of spaces beside it (30dp at 3x).
        assertTrue(DrawerMotion.startsCloseDrag(startXPx = 0f, stripPx = 150f, edgePx = 90f))
        assertTrue(DrawerMotion.startsCloseDrag(startXPx = 150f, stripPx = 150f, edgePx = 90f))
        assertTrue(DrawerMotion.startsCloseDrag(startXPx = 240f, stripPx = 150f, edgePx = 90f))
        // One pixel further in is the pager's.
        assertFalse(DrawerMotion.startsCloseDrag(startXPx = 241f, stripPx = 150f, edgePx = 90f))
    }

    // MARK: - overscroll past the last space

    @Test
    fun overscrollThresholdIsSixtyDp() {
        assertEquals(60f, DrawerMotion.OverscrollClose.value, eps)
    }

    @Test
    fun overscrollClosesOncePastTheDistance() {
        // 180px is 60dp at 3x.
        assertFalse(DrawerMotion.closesFromOverscroll(179f, 180f, closingVelocityPx = 0f, flickVelocityPx = 1200f))
        assertTrue(DrawerMotion.closesFromOverscroll(180f, 180f, closingVelocityPx = 0f, flickVelocityPx = 1200f))
        // Far past the end also closes.
        assertTrue(DrawerMotion.closesFromOverscroll(400f, 180f, closingVelocityPx = 0f, flickVelocityPx = 1200f))
    }

    @Test
    fun aFlickPastTheEndClosesEvenWhenShort() {
        assertTrue(DrawerMotion.closesFromOverscroll(10f, 180f, closingVelocityPx = 1200f, flickVelocityPx = 1200f))
        assertFalse(DrawerMotion.closesFromOverscroll(10f, 180f, closingVelocityPx = 1199f, flickVelocityPx = 1200f))
        // A flick back toward the spaces never closes.
        assertFalse(DrawerMotion.closesFromOverscroll(10f, 180f, closingVelocityPx = -2000f, flickVelocityPx = 1200f))
    }
}
