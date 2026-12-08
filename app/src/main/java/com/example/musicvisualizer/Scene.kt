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
    /** The group this object belongs to, or 0 for none. Members of a group are always next to each other. */
    val groupId: Int = 0,
)

/** A named group of objects that are hidden, moved, duplicated and deleted together. */
data class SceneGroup(
    val id: Int,
    val name: String,
    val visible: Boolean = true,
)

/** Everything on screen. Objects are drawn in list order: the first is at the back. */
data class Scene(
    val objects: List<SceneObject> = listOf(SceneObject(1, "Star 1", true, Settings(Mode.STAR))),
    val selectedId: Int = 1,
    val nextId: Int = 2,
    val background: Settings = Settings(),
    val panelOpacity: Float = 0.85f,
    val groups: List<SceneGroup> = emptyList(),
    /** The selected group (its actions show instead of the object's), or 0 when an object is selected. */
    val selectedGroupId: Int = 0,
) {
    val selected: SceneObject? get() = objects.firstOrNull { it.id == selectedId }
    val selectedGroup: SceneGroup? get() = groups.firstOrNull { it.id == selectedGroupId }

    fun group(id: Int): SceneGroup? = if (id == 0) null else groups.firstOrNull { it.id == id }

    fun members(groupId: Int): List<SceneObject> = objects.filter { it.groupId == groupId }

    /** True when the object and its group (if any) are both shown. */
    fun isShown(ob: SceneObject): Boolean = ob.visible && (group(ob.groupId)?.visible ?: true)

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
            j.put("group", ob.groupId)
            arr.put(j)
        }
        o.put("objects", arr)
        val gs = JSONArray()
        groups.forEach { g ->
            val j = JSONObject()
            j.put("id", g.id)
            j.put("name", g.name)
            j.put("visible", g.visible)
            gs.put(j)
        }
        o.put("groups", gs)
        o.put("selectedGroup", selectedGroupId)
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
                        Settings.fromJsonObject(s),
                        ob.optInt("group", 0)
                    )
                )
            }
            val groups = ArrayList<SceneGroup>()
            o.optJSONArray("groups")?.let { gs ->
                for (i in 0 until gs.length()) {
                    val g = gs.optJSONObject(i) ?: continue
                    groups.add(SceneGroup(g.optInt("id"), g.optString("name", "Group"), g.optBoolean("visible", true)))
                }
            }
            // Drop groups without members and memberships of unknown groups.
            val ids = groups.map { it.id }.toSet()
            val cleaned = list.map { if (it.groupId != 0 && it.groupId !in ids) it.copy(groupId = 0) else it }
            val usedGroups = groups.filter { g -> cleaned.any { it.groupId == g.id } }
            val sel = o.optInt("selected", 0)
            val selGroup = o.optInt("selectedGroup", 0).let { id -> if (usedGroups.any { it.id == id }) id else 0 }
            val maxId = maxOf(cleaned.maxOfOrNull { it.id } ?: 0, usedGroups.maxOfOrNull { it.id } ?: 0)
            return Scene(
                objects = cleaned,
                selectedId = if (cleaned.any { it.id == sel }) sel else (cleaned.firstOrNull()?.id ?: 0),
                nextId = max(o.optInt("nextId", 1), maxId + 1),
                background = Settings.fromJsonObject(o.optJSONObject("background") ?: JSONObject()),
                panelOpacity = o.optDouble("panelOpacity", 0.85).toFloat().coerceIn(0.3f, 1f),
                groups = usedGroups,
                selectedGroupId = selGroup,
            )
        }
    }
}
