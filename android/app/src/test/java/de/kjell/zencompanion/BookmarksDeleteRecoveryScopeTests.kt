package de.kjell.zencompanion

import de.kjell.zencompanion.sync.BookmarkPostResult
import de.kjell.zencompanion.sync.BookmarkWritePlan
import de.kjell.zencompanion.sync.ZenBookmarksWriter
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Delete recovery repairs only folders the first POST carried: an unrelated
 * folder that also lists the deleted id is never rewritten (SPEC §7.6 rule 7).
 */
class BookmarksDeleteRecoveryScopeTests {
    private val meta = """{"storageVersion":5,"engines":{"bookmarks":{"version":2}}}"""

    private fun folder(id: String, parent: String, vararg children: String) =
        JSONObject().put("id", id).put("type", "folder").put("parentid", parent)
            .put("title", id).put("children", JSONArray(children.toList()))

    @Test
    fun recoveryRewritesOnlyTheFailedParentFromThePost() {
        val collection = listOf(
            folder("places", "places", "menu", "toolbar"),
            folder("menu", "places", "b1"),
            folder("toolbar", "places", "b1"),
            JSONObject().put("id", "b1").put("deleted", true),
        )
        val previous = BookmarkPostResult(
            success = setOf("b1"),
            failed = mapOf("menu" to "missing"),
            requested = setOf("b1", "menu"),
        )
        val plan = ZenBookmarksWriter.planDelete(collection, meta, "b1", previous = previous)
        assertTrue(plan is BookmarkWritePlan.Post)
        val ids = (plan as BookmarkWritePlan.Post).records.map { it.getString("id") }
        assertEquals(listOf("menu"), ids)
    }
}
