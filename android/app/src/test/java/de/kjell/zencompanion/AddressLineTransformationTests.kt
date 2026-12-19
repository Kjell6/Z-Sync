package de.kjell.zencompanion

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.text.TextRange
import de.kjell.zencompanion.ui.screens.AddressLineTransformation
import de.kjell.zencompanion.ui.screens.RecentFieldText
import de.kjell.zencompanion.ui.screens.withoutWrapPoints
import de.kjell.zencompanion.ui.screens.wrapGluePositions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The address wraps onto more lines, but stays one line of text. */
class AddressLineTransformationTests {
    private fun paste(text: String): TextFieldState {
        val state = TextFieldState("")
        state.edit {
            replace(0, length, text)
            selection = TextRange(length)
            with(AddressLineTransformation) { transformInput() }
        }
        return state
    }

    @Test
    fun pastedLineBreaksBecomeSpaces() {
        val state = paste("https://example.com/\nnext\r\nline\r")
        assertEquals("https://example.com/ next  line ", state.text.toString())
        assertEquals(TextRange(state.text.length), state.selection)
    }

    @Test
    fun textWithoutBreaksIsLeftAlone() {
        val state = paste("a long search that wraps onto a second line")
        assertEquals("a long search that wraps onto a second line", state.text.toString())
    }

    @Test
    fun copiedTextLosesTheWrapPoints() {
        assertEquals("https://example.com/a", withoutWrapPoints("h\u2060ttps://\u2060example.com/a"))
    }

    @Test
    fun glueGoesBetweenWholeCharactersOnly() {
        // "a😀b c": the emoji is two UTF-16 units, the space ends the run.
        assertEquals(listOf(1, 3), wrapGluePositions("a\uD83D\uDE00b c"))
        assertEquals(listOf(1, 2), wrapGluePositions("a/b"))
    }

    @Test
    fun aCutCopyIsStillTheFieldsOwn() {
        val recent = RecentFieldText()
        recent.update("abc")
        recent.update("")
        // Cut took all of "abc" out before the clipboard heard of it.
        assertTrue(recent.holds("abc", now = ""))
        assertFalse(recent.holds("xyz", now = ""))
        assertFalse(recent.holds("", now = ""))
    }
}
