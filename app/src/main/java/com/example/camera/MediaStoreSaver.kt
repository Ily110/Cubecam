package com.example.camera

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.content.res.ResourcesCompat
import com.example.R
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
 * Supports classic Hasselblad-inspired XPan matte bar framing with bottom-left
 * "XPAN-II CUBE CAM" and bottom-right date imprint.
 */
object MediaStoreSaver {

    private const val TAG = "MediaStoreSaver"
    private const val FOLDER = "CubeCam"
    private const val XPAN_LABEL = "XPAN-II CUBE CAM"
    private const val XPAN_ASPECT = 65f / 24f

    private fun timestamp(): String =
        SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

    private fun dateStamp(): String =
        SimpleDateFormat("yyyy.MM.dd", Locale.US).format(Date())

    fun saveJpegPhoto(
        context: Context,
        bitmap: Bitmap,
        rotationDegrees: Int = 0,
        isFrontCamera: Boolean = false,
        xpanFrameWithStamp: Boolean = false,
        includeStampText: Boolean = true
    ): SavedMedia? {
        val resolver = context.contentResolver
        val transformed = transformBitmap(bitmap, rotationDegrees, isFrontCamera)
        val finalBitmap = if (xpanFrameWithStamp) {
            renderXpanPhotoFrame(context, transformed, includeStampText)
        } else {
            transformed
        }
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

        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: run {
            if (finalBitmap !== transformed && finalBitmap !== bitmap) finalBitmap.recycle()
            if (transformed !== bitmap) transformed.recycle()
            return null
        }

        return try {
            resolver.openOutputStream(uri)?.use { out ->
                finalBitmap.compress(Bitmap.CompressFormat.JPEG, 94, out)
            } ?: return null

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }

            val thumb = createSquareThumb(finalBitmap, 128)
            SavedMedia(uri = uri, thumbnail = thumb, isVideo = false)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed saving JPEG", t)
            runCatching { resolver.delete(uri, null, null) }
            null
        } finally {
            if (finalBitmap !== transformed && finalBitmap !== bitmap) finalBitmap.recycle()
            if (transformed !== bitmap) transformed.recycle()
        }
    }

    /**
     * Renders the graded photo inside authentic XPan cinema matte bars:
     * - Landscape: 1920x1080 (or scaled equivalent) with top & bottom pure-black bars framing the
     *   exact 65:24 strip, stamped on the bottom bar with "XPAN-II CUBE CAM" (left) & date (right).
     * - Portrait: 1080x1920 frame with vertical pure-black side bars + crisp bottom footer bar
     *   holding "XPAN-II CUBE CAM" (bottom-left) & date (bottom-right).
     */
    private fun renderXpanPhotoFrame(
        context: Context,
        src: Bitmap,
        includeStampText: Boolean
    ): Bitmap {
        val isPortrait = src.height > src.width
        val outW: Int
        val outH: Int
        val dstRect: Rect
        val footerTop: Float
        val footerBottom: Float
        val leftMargin: Float
        val rightMargin: Float

        if (isPortrait) {
            outH = maxOf(src.height, 1280)
            outW = ((outH * 9f / 16f).toInt() / 2) * 2
            val footerH = (outH * 0.068f).toInt().coerceAtLeast(72)
            val usableH = (outH - footerH).coerceAtLeast(100)
            val activeW = (usableH / XPAN_ASPECT).toInt().coerceAtMost(outW)
            val sidePad = (outW - activeW) / 2
            dstRect = Rect(sidePad, 0, sidePad + activeW, usableH)
            footerTop = usableH.toFloat()
            footerBottom = outH.toFloat()
            leftMargin = maxOf(sidePad.toFloat(), outW * 0.048f)
            rightMargin = outW - maxOf(sidePad.toFloat(), outW * 0.048f)
        } else {
            outW = maxOf(src.width, 1280)
            outH = ((outW * 9f / 16f).toInt() / 2) * 2
            val activeH = (outW / XPAN_ASPECT).toInt().coerceAtMost(outH)
            val barH = (outH - activeH) / 2
            dstRect = Rect(0, barH, outW, barH + activeH)
            footerTop = (barH + activeH).toFloat()
            footerBottom = outH.toFloat()
            leftMargin = outW * 0.042f
            rightMargin = outW * 0.958f
        }

        val canvasBmp = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBmp)
        canvas.drawColor(Color.BLACK)

        // Draw photo centered/crop-fitted cleanly into dstRect
        val srcAspect = src.width.toFloat() / src.height.toFloat()
        val dstAspect = dstRect.width().toFloat() / dstRect.height().toFloat()
        val srcRect = if (srcAspect > dstAspect) {
            val cropW = (src.height * dstAspect).toInt().coerceAtMost(src.width)
            val left = (src.width - cropW) / 2
            Rect(left, 0, left + cropW, src.height)
        } else {
            val cropH = (src.width / dstAspect).toInt().coerceAtMost(src.height)
            val top = (src.height - cropH) / 2
            Rect(0, top, src.width, top + cropH)
        }
        canvas.drawBitmap(src, srcRect, dstRect, Paint(Paint.FILTER_BITMAP_FLAG))

        // Subtle razor-thin optical edge hairline separating photo from black film bars
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(60, 255, 255, 255)
            strokeWidth = maxOf(1f, minOf(outW, outH) / 720f)
        }
        if (isPortrait) {
            canvas.drawLine(dstRect.left.toFloat(), 0f, dstRect.left.toFloat(), footerTop, linePaint)
            canvas.drawLine(dstRect.right.toFloat(), 0f, dstRect.right.toFloat(), footerTop, linePaint)
            canvas.drawLine(dstRect.left.toFloat(), footerTop, dstRect.right.toFloat(), footerTop, linePaint)
        } else {
            canvas.drawLine(0f, dstRect.top.toFloat(), outW.toFloat(), dstRect.top.toFloat(), linePaint)
            canvas.drawLine(0f, footerTop, outW.toFloat(), footerTop, linePaint)
        }

        // Authentic rangefinder bottom-bar imprint: "XPAN-II CUBE CAM" (left) & Date (right)
        if (includeStampText) {
            val monoTypeface = runCatching {
                ResourcesCompat.getFont(context, R.font.jetbrains_mono)
            }.getOrNull() ?: Typeface.MONOSPACE

            val barHeight = (footerBottom - footerTop).coerceAtLeast(36f)
            val textSizePx = (barHeight * 0.24f).coerceIn(18f, 38f)
            val baseline = footerTop + barHeight * 0.5f + textSizePx * 0.34f

            val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = Typeface.create(monoTypeface, Typeface.NORMAL)
                color = Color.rgb(232, 223, 200) // warm Hasselblad film-back cream
                textSize = textSizePx
                letterSpacing = 0.14f
                textAlign = Paint.Align.LEFT
            }
            val datePaint = Paint(labelPaint).apply {
                color = Color.rgb(206, 197, 176)
                textAlign = Paint.Align.RIGHT
                letterSpacing = 0.10f
            }

            canvas.drawText(XPAN_LABEL, leftMargin, baseline, labelPaint)
            canvas.drawText(dateStamp(), rightMargin, baseline, datePaint)
        }

        return canvasBmp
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
