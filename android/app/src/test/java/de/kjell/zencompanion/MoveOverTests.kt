package de.kjell.zencompanion

import de.kjell.zencompanion.util.moveOver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MoveOverTests {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun replacesAFileThatIsAlreadyThere() {
        val target = folder.newFile("list.json").apply { writeText("old") }
        val temp = folder.newFile("list.json.tmp").apply { writeText("new") }

        assertTrue(temp.moveOver(target))

        assertEquals("new", target.readText())
        assertFalse(temp.exists())
    }

    @Test
    fun movesOntoAFreeName() {
        val target = folder.root.resolve("list.json")
        val temp = folder.newFile("list.json.tmp").apply { writeText("new") }

        assertTrue(temp.moveOver(target))

        assertEquals("new", target.readText())
    }

    @Test
    fun reportsAMissingSource() {
        val target = folder.root.resolve("list.json")

        assertFalse(folder.root.resolve("missing.tmp").moveOver(target))
        assertFalse(target.exists())
    }
}
