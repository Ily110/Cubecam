package com.example.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SavedMedia(
    val uri: Uri,
    val thumbnail: Bitmap? = null,
    val isVideo: Boolean = false
)

/**
 * Zero-permission MediaStore saver for Pictures/CubeCam/ (JPEG) and Movies/CubeCam/ (MP4).
 */
object MediaStoreSaver {

    private const val TAG = "MediaStoreSaver"
    private const val FOLDER = "CubeCam"

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    fun saveJpegPhoto(
        context: Context,
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        isFrontCamera: Boolean = false
    ): SavedMedia? {
        val resolver = context.contentResolver
        val finalBitmap = transformBitmap(bitmap, rotationDegrees, isFrontCamera)
        val fileName = "CUBECAM_${timestamp()}.jpg"

        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/$FOLDER")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                    FOLDER
                ).apply { mkdirs() }
                put(MediaStore.Images.Media.DATA, File(dir, fileName).absolutePath)
            }
        }

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
            } ?: return null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }

            // Tiny square thumbnail for circular gallery button
            val thumb = createSquareThumb(finalBitmap, 128)
            if (finalBitmap !== bitmap) finalBitmap.recycle()
            SavedMedia(uri = uri, thumbnail = thumb, isVideo = false)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed saving JPEG", t)
            runCatching { resolver.delete(uri, null, null) }
            if (finalBitmap !== bitmap) finalBitmap.recycle()
            null
        }
    }

    fun createPendingVideoUri(context: Context): Uri? {
        val resolver = context.contentResolver
        val fileName = "CUBECAM_${timestamp()}.mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/$FOLDER")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            } else {
                val dir = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                    FOLDER
                ).apply { mkdirs() }
                put(MediaStore.Video.Media.DATA, File(dir, fileName).absolutePath)
            }
        }
        return runCatching {
            resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
        }.getOrNull()
    }

    fun finalizeVideoUri(context: Context, uri: Uri, durationMs: Long, succeeded: Boolean) {
        val resolver = context.contentResolver
        if (!succeeded || durationMs < 200L) {
            runCatching { resolver.delete(uri, null, null) }
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.IS_PENDING, 0)
                put(MediaStore.Video.Media.DURATION, durationMs)
            }
            runCatching { resolver.update(uri, values, null, null) }
        }
    }

    private fun transformBitmap(src: Bitmap, rotationDegrees: Int, mirror: Boolean): Bitmap {
        val normRot = ((rotationDegrees % 360) + 360) % 360
        if (normRot == 0 && !mirror) return src
        val matrix = Matrix().apply {
            if (mirror) postScale(-1f, 1f, src.width / 2f, src.height / 2f)
            if (normRot != 0) postRotate(normRot.toFloat())
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun createSquareThumb(src: Bitmap, sizePx: Int): Bitmap {
        val side = minOf(src.width, src.height)
        val x = (src.width - side) / 2
        val y = (src.height - side) / 2
        val cropped = Bitmap.createBitmap(src, x, y, side, side)
        val scaled = Bitmap.createScaledBitmap(cropped, sizePx, sizePx, true)
        if (cropped !== src && cropped !== scaled) cropped.recycle()
        return scaled
    }
}
