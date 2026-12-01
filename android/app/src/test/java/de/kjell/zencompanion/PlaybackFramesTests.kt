package de.kjell.zencompanion

import de.kjell.zencompanion.ui.browser.PlaybackFrames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tracker behind the browser's background service: every frame answers for
 * itself, a page with an embedded player keeps playing when its own document is
 * quiet, and a page that goes away takes its sound with it.
 */
class PlaybackFramesTests {

    private val top = "top"
    private val child = "child"

    @Test
    fun aQuietTopDocumentDoesNotSilenceItsFrame() {
        val frames = PlaybackFrames<String>()
        frames.update(top, "frame-a", playing = true, video = false)
        frames.update(top, "frame-b", playing = true, video = false)
        assertTrue(frames.anyPlaying())

        frames.update(top, "frame-a", playing = false, video = false)
        assertTrue(frames.anyPlaying())
        assertEquals(listOf(top), frames.playingOwners())

        frames.update(top, "frame-b", playing = false, video = false)
        assertFalse(frames.anyPlaying())
        assertTrue(frames.playingOwners().isEmpty())
    }

    @Test
    fun aReleasedWebViewTakesItsFramesWithIt() {
        val frames = PlaybackFrames<String>()
        frames.update(top, "frame-a", playing = true, video = true)
        frames.update(child, "frame-b", playing = true, video = false)
        assertTrue(frames.anyPlaying())

        frames.remove(top)
        assertTrue(frames.anyPlaying())
        assertEquals(child, frames.latestPlayingOwner())
        assertFalse(frames.ownerPlays(top))
        assertFalse(frames.ownerPlaysVideo(top))

        frames.remove(child)
        assertFalse(frames.anyPlaying())
        assertNull(frames.latestPlayingOwner())
    }

    @Test
    fun onlyAPlayingVideoCountsAsVideo() {
        val frames = PlaybackFrames<String>()
        frames.update(top, "frame-a", playing = true, video = false)
        assertFalse(frames.anyVideoPlaying())
        assertFalse(frames.ownerPlaysVideo(top))

        frames.update(top, "frame-a", playing = true, video = true)
        assertTrue(frames.ownerPlaysVideo(top))
        assertTrue(frames.anyVideoPlaying())

        frames.update(top, "frame-a", playing = false, video = false)
        assertFalse(frames.anyVideoPlaying())
    }

    @Test
    fun theNewestPageOwnsThePauseAndHandsItBackWhenItStops() {
        val frames = PlaybackFrames<String>()
        frames.update(top, "frame-a", playing = true, video = false)
        assertEquals(top, frames.latestPlayingOwner())

        frames.update(child, "frame-b", playing = true, video = true)
        assertEquals(child, frames.latestPlayingOwner())

        // The newer page stops: the one still playing takes the Pause back.
        frames.update(child, "frame-b", playing = false, video = false)
        assertEquals(top, frames.latestPlayingOwner())
        assertFalse(frames.anyVideoPlaying())

        frames.clear()
        assertFalse(frames.anyPlaying())
        assertNull(frames.latestPlayingOwner())
    }

    @Test
    fun aRepeatedAnswerDoesNotStealTheLead() {
        val frames = PlaybackFrames<String>()
        frames.update(top, "frame-a", playing = true, video = false)
        frames.update(child, "frame-b", playing = true, video = false)
        assertEquals(child, frames.latestPlayingOwner())

        // The older page's slow check reports the same state again.
        frames.update(top, "frame-a", playing = true, video = false)
        assertEquals(child, frames.latestPlayingOwner())
    }
}
