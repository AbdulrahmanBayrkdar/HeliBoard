// SPDX-License-Identifier: GPL-3.0-only
package helium314.keyboard.latin.tools

import android.Manifest
import android.content.ClipDescription
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import helium314.keyboard.latin.utils.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Watches MediaStore for newly captured screenshots and automatically imports them into
 * HeliBoard's internal Clipboard History so they can be pasted directly into any app with one tap.
 */
class ScreenshotClipboardObserver(
    private val context: Context,
    private val onScreenshotCaptured: (uri: Uri, timestampMs: Long, description: ClipDescription) -> Unit,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var scanJob: Job? = null
    private var registered = false

    private val observer = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            scheduleScan(delayMs = 350L)
        }
    }

    fun start() {
        if (registered) return
        runCatching {
            context.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                observer
            )
            registered = true
        }.onFailure {
            Log.w(TAG, "Failed to register screenshot ContentObserver", it)
        }
    }

    fun stop() {
        if (registered) {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
            registered = false
        }
        scanJob?.cancel()
        scope.cancel()
    }

    fun syncRecentScreenshotsNow() {
        scheduleScan(delayMs = 0L)
    }

    private fun scheduleScan(delayMs: Long) {
        if (!AiSettings.isAutoScreenshotClipboardEnabled(context)) return
        if (!hasMediaReadPermission(context)) return
        scanJob?.cancel()
        scanJob = scope.launch {
            if (delayMs > 0L) delay(delayMs)
            val needsRetry = scanLatestScreenshots()
            if (needsRetry) {
                // Android often writes screenshots with IS_PENDING=1 first, then flips to 0 ~400-700ms later
                delay(700L)
                scanLatestScreenshots()
            }
        }
    }

    private data class ScreenshotCandidate(
        val id: Long,
        val uri: Uri,
        val timestampMs: Long,
        val mimeType: String,
    )

    private suspend fun scanLatestScreenshots(): Boolean {
        val nowSec = System.currentTimeMillis() / 1000L
        val minDateAddedSec = nowSec - RECENT_WINDOW_SECONDS
        val lastImportedId = AiSettings.getLastImportedScreenshotId(context)

        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.MIME_TYPE)
            add(MediaStore.Images.Media.SIZE)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
                add(MediaStore.Images.Media.BUCKET_DISPLAY_NAME)
                add(MediaStore.Images.Media.IS_PENDING)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        val found = mutableListOf<ScreenshotCandidate>()
        var sawPending = false

        runCatching {
            val selection = "${MediaStore.Images.Media.DATE_ADDED} >= ?"
            val selectionArgs = arrayOf(minDateAddedSec.toString())
            val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val mimeCol = cursor.getColumnIndex(MediaStore.Images.Media.MIME_TYPE)
                val sizeCol = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                val relPathCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH) else -1
                val bucketCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    cursor.getColumnIndex(MediaStore.Images.Media.BUCKET_DISPLAY_NAME) else -1
                val pendingCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING) else -1
                @Suppress("DEPRECATION")
                val dataCol = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q)
                    cursor.getColumnIndex(MediaStore.Images.Media.DATA) else -1

                var checked = 0
                while (cursor.moveToNext() && checked < 6) {
                    checked++
                    if (idCol < 0) continue
                    val id = cursor.getLong(idCol)
                    if (id <= lastImportedId) break

                    val name = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                    val relPath = if (relPathCol >= 0) cursor.getString(relPathCol).orEmpty() else ""
                    val bucket = if (bucketCol >= 0) cursor.getString(bucketCol).orEmpty() else ""
                    val dataPath = if (dataCol >= 0) cursor.getString(dataCol).orEmpty() else ""

                    if (!isScreenshotMeta(name, relPath, bucket, dataPath)) continue

                    val isPending = pendingCol >= 0 && cursor.getInt(pendingCol) != 0
                    val sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    if (isPending || sizeBytes <= 0L) {
                        sawPending = true
                        continue
                    }

                    val mimeType = (if (mimeCol >= 0) cursor.getString(mimeCol) else null)
                        ?.takeIf { it.startsWith("image/") } ?: "image/png"
                    val dateAddedSec = if (dateCol >= 0) cursor.getLong(dateCol) else nowSec
                    val timestampMs = maxOf(dateAddedSec * 1000L, System.currentTimeMillis() - 1000L)
                    val contentUri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                    found.add(ScreenshotCandidate(id, contentUri, timestampMs, mimeType))
                }
            }
        }.onFailure {
            Log.w(TAG, "Error querying MediaStore for screenshots", it)
        }

        if (found.isNotEmpty()) {
            val newestId = found.maxOf { it.id }
            AiSettings.setLastImportedScreenshotId(context, newestId)
            // Insert oldest -> newest so the newest screenshot ends up at position 0
            val ordered = found.sortedBy { it.id }
            withContext(Dispatchers.Main) {
                for (item in ordered) {
                    val desc = ClipDescription("Screenshot", arrayOf(item.mimeType))
                    onScreenshotCaptured(item.uri, item.timestampMs, desc)
                }
            }
        }
        return sawPending
    }

    private fun isScreenshotMeta(name: String, relPath: String, bucket: String, dataPath: String): Boolean {
        val combined = "$name $relPath $bucket $dataPath".lowercase()
        return combined.contains("screenshot")
            || combined.contains("bildschirmfoto")
            || combined.contains("screen_shot")
            || combined.contains("screencap")
    }

    companion object {
        private const val TAG = "ScreenshotClipboard"
        private const val RECENT_WINDOW_SECONDS = 5 * 60L // 5 minutes

        fun requiredPermission(): String =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.READ_MEDIA_IMAGES
            } else {
                Manifest.permission.READ_EXTERNAL_STORAGE
            }

        fun hasMediaReadPermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return true
            return ContextCompat.checkSelfPermission(context, requiredPermission()) == PackageManager.PERMISSION_GRANTED
        }
    }
}
