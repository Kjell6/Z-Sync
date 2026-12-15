package de.kjell.zencompanion.widget

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * What the home-screen widgets show, written by the app and read by the
 * widgets (iOS `WidgetData`). Icons and space backdrops are PNG files in
 * [iconsDirectory]; the widgets never load anything themselves.
 */
data class WidgetData(
    val essentials: List<Essential>,
    val signedIn: Boolean,
    /** The account's spaces, in Zen's order. Empty signed out. */
    val spaces: List<Space>,
) {
    data class Essential(
        val id: String,
        val url: String,
        val title: String,
        val iconFile: String?,
        /** One of Zen's line icons, drawn in black: the widget tints it to its ink. */
        val tintsIcon: Boolean,
        val letter: String,
    )

    data class Space(
        val id: String,
        val name: String,
        val iconFile: String?,
        val tintsIcon: Boolean,
        /** The space's gradient at its strength, laid over the space ground. */
        val backdropFile: String?,
        /** Dark, light, or null to follow the system (a space without colours). */
        val isDark: Boolean?,
    )

    fun toJson(): String = JSONObject().apply {
        put("signedIn", signedIn)
        put("essentials", JSONArray().apply {
            essentials.forEach { e ->
                put(JSONObject().apply {
                    put("id", e.id)
                    put("url", e.url)
                    put("title", e.title)
                    e.iconFile?.let { put("iconFile", it) }
                    put("tintsIcon", e.tintsIcon)
                    put("letter", e.letter)
                })
            }
        })
        put("spaces", JSONArray().apply {
            spaces.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    s.iconFile?.let { put("iconFile", it) }
                    put("tintsIcon", s.tintsIcon)
                    s.backdropFile?.let { put("backdropFile", it) }
                    s.isDark?.let { put("isDark", it) }
                })
            }
        })
    }.toString()

    companion object {
        val EMPTY = WidgetData(essentials = emptyList(), signedIn = false, spaces = emptyList())

        fun fromJson(raw: String): WidgetData {
            val obj = JSONObject(raw)
            val essentials = obj.optJSONArray("essentials").objects().map { e ->
                Essential(
                    id = e.getString("id"),
                    url = e.getString("url"),
                    title = e.optString("title"),
                    iconFile = e.optStringOrNull("iconFile"),
                    tintsIcon = e.optBoolean("tintsIcon"),
                    letter = e.optString("letter", "?"),
                )
            }
            val spaces = obj.optJSONArray("spaces").objects().map { s ->
                Space(
                    id = s.getString("id"),
                    name = s.optString("name"),
                    iconFile = s.optStringOrNull("iconFile"),
                    tintsIcon = s.optBoolean("tintsIcon"),
                    backdropFile = s.optStringOrNull("backdropFile"),
                    isDark = if (s.has("isDark")) s.getBoolean("isDark") else null,
                )
            }
            return WidgetData(essentials, obj.optBoolean("signedIn"), spaces)
        }

        fun directory(context: Context): File = File(context.filesDir, "widgets")

        fun iconsDirectory(context: Context): File = File(directory(context), "icons")

        private fun file(context: Context) = File(directory(context), "widget-data.json")

        fun load(context: Context): WidgetData =
            runCatching { fromJson(file(context).readText()) }.getOrDefault(EMPTY)

        fun save(context: Context, data: WidgetData) {
            val target = file(context)
            target.parentFile?.mkdirs()
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(data.toJson())
            if (!temp.renameTo(target)) throw IOException("Could not replace ${target.name}")
        }

        private fun JSONArray?.objects(): List<JSONObject> =
            if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        private fun JSONObject.optStringOrNull(name: String): String? =
            if (has(name) && !isNull(name)) optString(name).takeIf { it.isNotEmpty() } else null
    }
}
