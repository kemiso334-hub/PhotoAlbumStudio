package com.photoalbumstudio

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.ParcelFileDescriptor

/**
 * Safe offline image decoding.
 * - Sizes the bitmap to a target (inSampleSize) so full-resolution photos never fill RAM.
 * - Images keep proportions; never stretched.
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

        val inSample = computeInSampleSize(outW, outH, reqWidth, reqHeight)

        // Reopen stream for the real decode (bounds pass consumed it).
        val fd2 = resolver.openFileDescriptor(uri, "r") ?: return null
        val stream2 = ParcelFileDescriptor.AutoCloseInputStream(fd2)
        var bmp: Bitmap? = null
        try {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = inSample
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            bmp = BitmapFactory.decodeStream(stream2, null, opts)
        } finally {
            try { stream2.close() } catch (_: Exception) {}
            try { fd2.close() } catch (_: Exception) {}
        }
        if (bmp == null) return null

        return fitToBounds(bmp, reqWidth, reqHeight)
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
