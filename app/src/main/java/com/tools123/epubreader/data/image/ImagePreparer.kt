package com.tools123.epubreader.data.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.util.Base64
import com.tools123.epubreader.R
import com.tools123.epubreader.core.LocalizedException
import com.tools123.epubreader.core.text
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

data class PreparedImage(
    val base64: String,
    val mime: String,
    val width: Int,
    val height: Int,
)

internal fun scaledSize(width: Int, height: Int, maxDimension: Int): Pair<Int, Int> {
    require(maxDimension > 0) { "maxDimension must be greater than 0" }
    val longest = maxOf(width, height)
    if (longest <= maxDimension) return width.coerceAtLeast(1) to height.coerceAtLeast(1)
    val ratio = maxDimension.toDouble() / longest
    return (width * ratio + 0.5).toInt().coerceAtLeast(1) to
        (height * ratio + 0.5).toInt().coerceAtLeast(1)
}

object ImagePreparer {

    fun prepare(bytes: ByteArray, maxDimension: Int = 960, quality: Int = 60): PreparedImage {
        require(maxDimension > 0) { "maxDimension must be greater than 0" }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        val (targetWidth, targetHeight) = scaledSize(
            bounds.outWidth.coerceAtLeast(1),
            bounds.outHeight.coerceAtLeast(1),
            maxDimension,
        )

        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, targetWidth, targetHeight)
        }
        var current = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            ?: throw LocalizedException(text(R.string.error_image_decode))

        if (current.hasAlpha()) {
            val opaque = flattenAlpha(current)
            current.recycle()
            current = opaque
        }

        if (current.width != targetWidth || current.height != targetHeight) {
            val scaled = Bitmap.createScaledBitmap(current, targetWidth, targetHeight, true)
            if (scaled !== current) current.recycle()
            current = scaled
        }

        val oriented = applyOrientation(current, readOrientation(bytes))
        if (oriented !== current) current.recycle()

        val width = oriented.width
        val height = oriented.height
        val output = ByteArrayOutputStream()
        oriented.compress(Bitmap.CompressFormat.JPEG, quality, output)
        oriented.recycle()

        return PreparedImage(
            base64 = Base64.encodeToString(output.toByteArray(), Base64.NO_WRAP),
            mime = "image/jpeg",
            width = width,
            height = height,
        )
    }

    private fun sampleSizeFor(
        width: Int,
        height: Int,
        targetWidth: Int,
        targetHeight: Int,
    ): Int {
        if (width <= 0 || height <= 0) return 1
        var sample = 1
        while (width / (sample * 2) >= targetWidth && height / (sample * 2) >= targetHeight) {
            sample *= 2
        }
        return sample
    }

    private fun flattenAlpha(bitmap: Bitmap): Bitmap {
        val opaque = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        Canvas(opaque).apply {
            drawColor(Color.WHITE)
            drawBitmap(bitmap, 0f, 0f, null)
        }
        return opaque
    }

    private fun readOrientation(bytes: ByteArray): Int = try {
        ByteArrayInputStream(bytes).use { stream ->
            ExifInterface(stream).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        }
    } catch (e: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    } catch (e: RuntimeException) {
        ExifInterface.ORIENTATION_NORMAL
    }

    internal fun applyOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}
