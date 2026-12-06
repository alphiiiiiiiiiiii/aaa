package com.example.musicvisualizer

import android.content.Context

/** Saves and loads the whole scene so everything is remembered between launches. */
object SettingsStore {
    private const val PREFS = "visualizer"
    private const val KEY = "scene_v1"

    fun load(context: Context): Scene = try {
        Scene.fromJson(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))
    } catch (e: Exception) {
        Scene()
    }

    fun save(context: Context, scene: Scene) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, scene.toJson()).apply()
    }
}
