package com.photoalbumstudio

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface

/**
 * Safe offline image decoding.
 * - Sizes the bitmap to a target (inSampleSize) so full-resolution photos never fill RAM.
 * - Applies EXIF orientation; images keep proportions, are never stretched.
 * - Caller owns the returned Bitmap and must recycle it when done.
 */
object ImageUtil {

    fun decodeSampledBitmap(
        resolver: ContentResolver,
        uri: Uri,
        reqWidth: Int,
        reqHeight: Int
    ): Bitmap? {
        if (reqWidth <= 0 || reqHeight <= 0) return null
        var fd: ParcelFileDescriptor? = null
        return try {
            fd = resolver.openFileDescriptor(uri, "r") ?: return null
            val stream = ParcelFileDescriptor.AutoCloseInputStream(fd)
            val result = decodeStream(resolver, uri, stream, reqWidth, reqHeight)
            result
        } catch (e: Exception) {
            null
        } finally {
            try { fd?.close() } catch (_: Exception) {}
        }
    }

    private fun decodeStream(
        resolver: ContentResolver,
        uri: Uri,
        stream: java.io.InputStream,
        reqWidth: Int,
        reqHeight: Int
    ): Bitmap? {
        // Bounds pass.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(stream, null, bounds)
        val outW = bounds.outWidth
        val outH = bounds.outHeight
        if (outW <= 0 || outH <= 0) return null

        val orientation = getOrientation(resolver, uri)
        val swap = orientation == 6 || orientation == 8
        val displayW = if (swap) outH else outW
        val displayH = if (swap) outW else outH

        val inSample = computeInSampleSize(displayW, displayH, reqWidth, reqHeight)

        // Reopen stream for the real decode (bounds pass consumed it).
        val fd2 = resolver.openFileDescriptor(uri, "r") ?: return null
        val stream2 = ParcelFileDescriptor.AutoCloseInputStream(fd2)
        var bmp: Bitmap? = null
        try {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = inSample
                inPreferredConfig = Bitmap.Config.RGB_565
                inPurgeable = true
                inInputShareable = true
            }
            bmp = BitmapFactory.decodeStream(stream2, null, opts)
        } finally {
            try { stream2.close() } catch (_: Exception) {}
            try { fd2.close() } catch (_: Exception) {}
        }
        if (bmp == null) return null

        val rotated = applyOrientation(bmp, orientation)
        if (rotated != bmp) bmp.recycle()

        return fitToBounds(rotated, reqWidth, reqHeight)
    }

    private fun computeInSampleSize(w: Int, h: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (h > reqH || w > reqW) {
            var halfH = h / 2
            var halfW = w / 2
            while (halfH / inSampleSize >= reqH && halfW / inSampleSize >= reqW) {
                inSampleSize *= 2
            }
        }
        return inSampleSize.coerceAtLeast(1)
    }

    private fun getOrientation(resolver: ContentResolver, uri: Uri): Int {
        var fd: ParcelFileDescriptor? = null
        return try {
            fd = resolver.openFileDescriptor(uri, "r") ?: return ExifInterface.ORIENTATION_NORMAL
            ExifInterface(fd!!.fileDescriptor)
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        } finally {
            try { fd?.close() } catch (_: Exception) {}
        }
    }

    private fun applyOrientation(bmp: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.setRotate(90f); matrix.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.setRotate(270f); matrix.postScale(-1f, 1f) }
            else -> return bmp
        }
        return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, matrix, true)
    }

    private fun fitToBounds(bmp: Bitmap, maxW: Int, maxH: Int): Bitmap {
        if (bmp.width <= maxW && bmp.height <= maxH) return bmp
        val ratio = Math.min(maxW.toFloat() / bmp.width, maxH.toFloat() / bmp.height)
        val newW = (bmp.width * ratio).toInt().coerceAtLeast(1)
        val newH = (bmp.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bmp, newW, newH, false)
    }

    fun Context.decodeSampledBitmap(uri: Uri, reqWidth: Int, reqHeight: Int): Bitmap? =
        ImageUtil.decodeSampledBitmap(contentResolver, uri, reqWidth, reqHeight)
}
