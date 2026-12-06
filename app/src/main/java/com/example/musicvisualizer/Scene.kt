package com.example.musicvisualizer

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max

/** One thing on screen (a Star/Sun or a Bars group) with its own independent settings. */
data class SceneObject(
    val id: Int,
    val name: String,
    val visible: Boolean,
    val settings: Settings,
)

/** Everything on screen. Objects are drawn in list order: the first is at the back. */
data class Scene(
    val objects: List<SceneObject> = listOf(SceneObject(1, "Star 1", true, Settings(Mode.STAR))),
    val selectedId: Int = 1,
    val nextId: Int = 2,
    val background: Settings = Settings(),
    val panelOpacity: Float = 0.85f,
) {
    val selected: SceneObject? get() = objects.firstOrNull { it.id == selectedId }

    fun imagePaths(): Set<String> =
        (objects.flatMap { it.settings.images.values } + background.images.values).toSet()

    fun toJson(): String {
        val o = JSONObject()
        o.put("selected", selectedId)
        o.put("nextId", nextId)
        o.put("panelOpacity", panelOpacity.toDouble())
        o.put("background", background.toJsonObject())
        val arr = JSONArray()
        objects.forEach { ob ->
            val j = JSONObject()
            j.put("id", ob.id)
            j.put("name", ob.name)
            j.put("visible", ob.visible)
            j.put("settings", ob.settings.toJsonObject())
            arr.put(j)
        }
        o.put("objects", arr)
        return o.toString()
    }

    companion object {
        fun fromJson(text: String?): Scene {
            if (text.isNullOrEmpty()) return Scene()
            val o = JSONObject(text)
            val arr = o.optJSONArray("objects") ?: return Scene()
            val list = ArrayList<SceneObject>()
            for (i in 0 until arr.length()) {
                val ob = arr.optJSONObject(i) ?: continue
                val s = ob.optJSONObject("settings") ?: continue
                list.add(
                    SceneObject(
                        ob.optInt("id"),
                        ob.optString("name", "Object"),
                        ob.optBoolean("visible", true),
                        Settings.fromJsonObject(s)
                    )
                )
            }
            val sel = o.optInt("selected", 0)
            return Scene(
                objects = list,
                selectedId = if (list.any { it.id == sel }) sel else (list.firstOrNull()?.id ?: 0),
                nextId = max(o.optInt("nextId", 1), (list.maxOfOrNull { it.id } ?: 0) + 1),
                background = Settings.fromJsonObject(o.optJSONObject("background") ?: JSONObject()),
                panelOpacity = o.optDouble("panelOpacity", 0.85).toFloat().coerceIn(0.3f, 1f),
            )
        }
    }
}
