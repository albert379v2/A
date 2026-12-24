package com.example.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.util.Locale

/**
 * Manages the physical isolated storage folders inside filesDir/profiles/tab_N.
 * Each tab gets its own directory on internal storage for profile metadata and
 * persisted thumbnail snapshots, paired with GeckoView's contextId partition.
 * Also handles deep disk cleanup of GeckoView origin-attributed storage and
 * disk caches so deleted profiles leave zero residue on disk.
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
        runCatching {
            // Decodificar a tamaño de tarjeta de cuadrícula (~360px de
            // ancho), no a resolución completa: la miniatura guardada
            // puede ser 540px y en RAM cada Bitmap completo cuesta MBs.
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(thumbFile.absolutePath, bounds)
            var sampleSize = 1
            while (bounds.outWidth / (sampleSize * 2) >= 360) {
                sampleSize *= 2
            }
            val options = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
            }
            BitmapFactory.decodeFile(thumbFile.absolutePath, options)
        }.getOrNull()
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

    /**
     * Matches GeckoView's StorageController.createSafeSessionContextId encoding
     * ("gvctx" + hex of UTF-8 bytes) so disk folders under filesDir/mozilla/storage
     * can be accurately matched and deleted.
     */
    fun toGeckoSafeContextId(contextId: String): String {
        if (contextId.isEmpty()) return "gvctxempty"
        val hex = BigInteger(1, contextId.toByteArray(Charsets.UTF_8))
            .toString(16)
            .lowercase(Locale.ROOT)
        return "gvctx$hex"
    }

    /**
     * Purges any origin-attributed storage folders in filesDir/mozilla for the deleted
     * or orphaned contextId(s), and clears disk cache files when requested.
     * Returns the approximate number of bytes reclaimed on disk.
     */
    suspend fun purgeContextDiskArtifacts(
        targetContextId: String?,
        activeContextIds: Set<String>,
        wipeCaches: Boolean
    ): Long = withContext(Dispatchers.IO) {
        val mozillaDir = File(context.filesDir, "mozilla")
        val cacheDir = context.cacheDir
        val beforeBytes = computeDirectoryBytes(mozillaDir) + computeDirectoryBytes(cacheDir)

        val validTokens = HashSet<String>().apply {
            activeContextIds.forEach { id ->
                add(id)
                add(toGeckoSafeContextId(id))
            }
        }
        val targetTokens = HashSet<String>().apply {
            if (!targetContextId.isNullOrBlank()) {
                add(targetContextId)
                add(toGeckoSafeContextId(targetContextId))
            }
        }

        if (mozillaDir.exists()) {
            // Scan Mozilla profile subdirectories (e.g. xxxxxxxx.default)
            mozillaDir.listFiles()?.forEach { geckoProfile ->
                if (!geckoProfile.isDirectory) return@forEach

                // 1. Delete per-origin storage folders (IndexedDB, LocalStorage, Cache API, etc.)
                val storageDir = File(geckoProfile, "storage")
                if (storageDir.exists()) {
                    listOf("default", "permanent", "temporary").forEach { bucket ->
                        val bucketDir = File(storageDir, bucket)
                        bucketDir.listFiles()?.forEach { originDir ->
                            val marker = "geckoViewSessionContextId="
                            val idx = originDir.name.indexOf(marker)
                            if (idx >= 0) {
                                val after = originDir.name.substring(idx + marker.length)
                                val token = after.substringBefore('&')
                                val shouldDelete = (token in targetTokens) || (token !in validTokens)
                                if (shouldDelete) {
                                    originDir.deleteRecursively()
                                }
                            } else if (activeContextIds.isEmpty() && wipeCaches) {
                                // Only wipe unattributed origin folders when zero tabs/profiles remain
                                if (originDir.name.startsWith("http")) {
                                    originDir.deleteRecursively()
                                }
                            }
                        }
                    }
                }

                // 2. Delete doomed/stale cache folders inside Mozilla profile
                if (wipeCaches) {
                    val doomed = File(geckoProfile, "cache2/doomed")
                    if (doomed.exists()) doomed.deleteRecursively()
                    val startupCache = File(geckoProfile, "startupCache")
                    if (startupCache.exists()) startupCache.deleteRecursively()
                    if (activeContextIds.isEmpty()) {
                        val entries = File(geckoProfile, "cache2/entries")
                        if (entries.exists()) entries.deleteRecursively()
                    }
                }
            }
        }

        // 3. Clean Android cacheDir (Gecko cache2/doomed, thumbnails, shader caches, etc.)
        if (wipeCaches && cacheDir.exists()) {
            if (activeContextIds.isEmpty()) {
                cacheDir.listFiles()?.forEach { child ->
                    child.deleteRecursively()
                }
            } else {
                purgeVolatileCacheFiles(cacheDir)
            }
        }

        val afterBytes = computeDirectoryBytes(mozillaDir) + computeDirectoryBytes(cacheDir)
        (beforeBytes - afterBytes).coerceAtLeast(0L)
    }

    private fun purgeVolatileCacheFiles(dir: File) {
        dir.listFiles()?.forEach { child ->
            val name = child.name
            if (name == "doomed" || name == "thumbnails" || name == "OfflineCache" || name == "tmp") {
                child.deleteRecursively()
            } else if (child.isDirectory) {
                purgeVolatileCacheFiles(child)
            }
        }
    }

    private fun computeDirectoryBytes(root: File): Long {
        if (!root.exists()) return 0L
        if (root.isFile) return root.length()
        var total = 0L
        root.walkTopDown().forEach { f ->
            if (f.isFile) total += f.length()
        }
        return total
    }
}
