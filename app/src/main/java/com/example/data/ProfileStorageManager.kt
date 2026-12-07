package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * Manages the physical isolated storage folders inside filesDir/profiles/tab_N.
 * Each tab gets its own directory on internal storage for profile metadata and
 * persisted thumbnail snapshots, paired with GeckoView's contextId partition.
 */
class ProfileStorageManager(private val context: Context) {

    val profilesRootDir: File
        get() = File(context.filesDir, "profiles").apply {
            if (!exists()) mkdirs()
        }

    fun getProfileDirectory(profileDirName: String): File {
        return File(profilesRootDir, profileDirName)
    }

    fun ensureProfileDirectory(profileDirName: String, contextId: String): File {
        val dir = getProfileDirectory(profileDirName)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val marker = File(dir, ".container_identity")
        if (!marker.exists()) {
            marker.writeText("contextId=$contextId\ncreatedAt=${System.currentTimeMillis()}\n")
        }
        val noMedia = File(dir, ".nomedia")
        if (!noMedia.exists()) {
            noMedia.createNewFile()
        }
        return dir
    }

    fun getRelativeProfilePath(profileDirName: String): String =
        "profiles/$profileDirName"

    suspend fun saveThumbnail(profileDirName: String, bitmap: Bitmap): Bitmap =
        withContext(Dispatchers.IO) {
            val dir = getProfileDirectory(profileDirName)
            if (!dir.exists()) dir.mkdirs()

            // Downscale thumbnail slightly to keep memory lean across 10 live tabs
            val maxWidth = 540
            val scaled = if (bitmap.width > maxWidth) {
                val ratio = maxWidth.toFloat() / bitmap.width.toFloat()
                val targetHeight = (bitmap.height * ratio).toInt().coerceAtLeast(1)
                Bitmap.createScaledBitmap(bitmap, maxWidth, targetHeight, true)
            } else {
                bitmap
            }

            val thumbFile = File(dir, "thumbnail.webp")
            FileOutputStream(thumbFile).use { out ->
                @Suppress("DEPRECATION")
                scaled.compress(Bitmap.CompressFormat.WEBP, 82, out)
            }
            scaled
        }

    suspend fun loadThumbnail(profileDirName: String): Bitmap? = withContext(Dispatchers.IO) {
        val thumbFile = File(getProfileDirectory(profileDirName), "thumbnail.webp")
        if (!thumbFile.exists()) return@withContext null
        runCatching { BitmapFactory.decodeFile(thumbFile.absolutePath) }.getOrNull()
    }

    suspend fun deleteProfileDirectory(profileDirName: String): Boolean =
        withContext(Dispatchers.IO) {
            val dir = getProfileDirectory(profileDirName)
            if (dir.exists()) dir.deleteRecursively() else true
        }

    suspend fun clearProfileTransientData(profileDirName: String, contextId: String) =
        withContext(Dispatchers.IO) {
            val dir = getProfileDirectory(profileDirName)
            if (dir.exists()) {
                dir.listFiles()?.forEach { child ->
                    if (child.name != ".container_identity" && child.name != ".nomedia") {
                        child.deleteRecursively()
                    }
                }
            } else {
                ensureProfileDirectory(profileDirName, contextId)
            }
        }
}
