package com.example.musicvisualizer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Copies images picked from the gallery into the app's own storage (as PNG, so transparency is kept)
 * and keeps decoded copies in memory for drawing.
 */
object ImageStore {
    private const val MAX_SIDE = 1536

    private val cache = ConcurrentHashMap<String, ImageBitmap>()
    private val loading = ConcurrentHashMap.newKeySet<String>()
    private val missing = ConcurrentHashMap.newKeySet<String>()
    private val executor = Executors.newSingleThreadExecutor()

    /** Increases whenever a background load finishes, so the UI can refresh thumbnails. */
    val version = mutableIntStateOf(0)

    /** Returns the image if it is ready; otherwise starts loading it and returns null for now. */
    fun get(path: String?): ImageBitmap? {
        if (path == null) return null
        cache[path]?.let { return it }
        if (missing.contains(path)) return null
        if (loading.add(path)) {
            executor.execute {
                try {
                    val bmp = BitmapFactory.decodeFile(path)
                    if (bmp != null) cache[path] = bmp.asImageBitmap() else missing.add(path)
                } catch (e: Throwable) {
                    missing.add(path)
                } finally {
                    loading.remove(path)
                    version.intValue = version.intValue + 1
                }
            }
        }
        return null
    }

    /** Decodes [uri], fixes rotation, shrinks it to a sensible size and saves it. Returns the file path. */
    fun import(context: Context, uri: Uri, slot: String): String? {
        val resolver = context.contentResolver

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        var bmp: Bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null

        val orientation = try {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (e: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
        }
        if (!matrix.isIdentity) {
            bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
        }

        val scale = MAX_SIDE.toFloat() / max(bmp.width, bmp.height)
        if (scale < 1f) {
            bmp = Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * scale).roundToInt().coerceAtLeast(1),
                (bmp.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        }

        return save(context, bmp, slot)
    }

    /** Saves [bmp] as a PNG in the app's image folder (transparency kept) and returns its path. */
    fun save(context: Context, bmp: Bitmap, slot: String): String {
        val dir = File(context.filesDir, "images").apply { mkdirs() }
        val file = File(dir, "${slot.replace(Regex("[^A-Za-z0-9]"), "_")}_${System.currentTimeMillis()}.png")
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        cache[file.absolutePath] = bmp.asImageBitmap()
        return file.absolutePath
    }

    /** Deletes saved image files that no object uses any more. */
    fun cleanup(context: Context, keep: Set<String>) {
        val dir = File(context.filesDir, "images")
        dir.listFiles()?.forEach { f ->
            if (f.absolutePath !in keep) {
                cache.remove(f.absolutePath)
                f.delete()
            }
        }
    }

    fun delete(path: String?) {
        if (path == null) return
        cache.remove(path)
        missing.remove(path)
        try { File(path).delete() } catch (e: Exception) { }
    }
}
