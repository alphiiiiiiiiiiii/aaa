package com.example.musicvisualizer.editor

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File

/** Project files, templates and imported media/fonts, all inside the app's private storage. */
object ProjectStore {
    private fun dir(c: Context, name: String) = File(c.filesDir, name).also { it.mkdirs() }
    fun projectsDir(c: Context) = dir(c, "projects")
    fun templatesDir(c: Context) = dir(c, "templates")

    fun list(c: Context): List<File> = projectsDir(c).listFiles { f -> f.extension == "json" }?.sortedByDescending { it.lastModified() } ?: emptyList()
    fun listTemplates(c: Context): List<File> = templatesDir(c).listFiles { f -> f.extension == "json" }?.sortedBy { it.name } ?: emptyList()

    fun fileFor(c: Context, p: Project) = File(projectsDir(c), safe(p.name) + ".json")
    private fun safe(s: String) = s.replace(Regex("[^A-Za-z0-9가-힣 _-]"), "_").ifBlank { "Untitled" }

    fun save(c: Context, p: Project) { fileFor(c, p).writeText(p.toJson().toString()) }
    fun load(f: File): Project? = try { Project.fromJson(JSONObject(f.readText())) } catch (_: Throwable) { null }
    fun saveTemplate(c: Context, p: Project, name: String) { File(templatesDir(c), safe(name) + ".json").writeText(p.toJson().put("name", name).toString()) }

    fun uniqueName(c: Context, base: String): String {
        var n = base; var i = 2
        while (File(projectsDir(c), safe(n) + ".json").exists()) n = "$base ${i++}"
        return n
    }

    /** Copies a picked file (image, video, font, PNG) into app storage and returns its path. */
    fun importFile(c: Context, uri: Uri, folder: String, ext: String): String? {
        return try {
            val f = File(dir(c, folder), "${System.currentTimeMillis()}_${(Math.random() * 1e6).toInt()}.$ext")
            c.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: return null
            f.absolutePath
        } catch (_: Throwable) { null }
    }

    /** Imported pictures, videos and frames (Project panel > Media). */
    fun media(c: Context): List<File> = dir(c, "media").listFiles()?.sortedByDescending { it.lastModified() } ?: emptyList()

    fun fonts(c: Context): List<File> = dir(c, "fonts").listFiles()?.sortedBy { it.name } ?: emptyList()
}
