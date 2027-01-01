package com.photoalbumstudio

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.RectF
import android.media.ExifInterface
import android.net.Uri
import android.os.Build

/**
 * Safe offline image decoding.
 * - Downsamples to a target size so full-resolution photos never fill RAM.
 * - Applies the EXIF orientation, keeps proportions, never stretches.
 * - Caller owns the returned Bitmap and must recycle it when done.
 */
object ImageUtil {

    /** Decode [uri] so that its longest side is at most [maxSide] pixels. */
    fun decodeSampledBitmap(resolver: ContentResolver, uri: Uri, maxSide: Int): Bitmap? {
        if (maxSide <= 0) return null
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val longest = maxOf(bounds.outWidth, bounds.outHeight)
            if (longest <= 0) return null

            var sample = 1
            while (longest / (sample * 2) >= maxSide) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = resolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, opts)
            } ?: return null

            val matrix = orientationMatrix(resolver, uri)
            val scale = minOf(1f, maxSide.toFloat() / maxOf(decoded.width, decoded.height))
            matrix.postScale(scale, scale)
            if (matrix.isIdentity) return decoded

            val result = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
            if (result !== decoded) decoded.recycle()
            result
        } catch (_: Exception) {
            null
        } catch (_: OutOfMemoryError) {
            null
        }
    }

    /** Width / height of the photo as displayed (EXIF applied); 1 if unreadable. */
    fun aspect(resolver: ContentResolver, uri: Uri): Float = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
        if (o.outWidth <= 0 || o.outHeight <= 0) 1f else {
            val r = RectF(0f, 0f, o.outWidth.toFloat(), o.outHeight.toFloat())
            orientationMatrix(resolver, uri).mapRect(r)
            r.width() / r.height()
        }
    } catch (_: Exception) {
        1f
    }

    /** Matrix that turns the stored pixels upright (EXIF needs Android 7.0+ for streams). */
    private fun orientationMatrix(resolver: ContentResolver, uri: Uri): Matrix {
        val m = Matrix()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return m
        val orientation = try {
            resolver.openInputStream(uri)?.use {
                ExifInterface(it).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.setRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> m.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.setRotate(270f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> m.setRotate(270f)
        }
        return m
    }
}
