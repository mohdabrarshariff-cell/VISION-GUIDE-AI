package com.example.visionguideai

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import androidx.camera.core.ImageProxy
import kotlin.math.max

class Gray(val w: Int, val h: Int, val px: IntArray) {
    fun mean(): Float {
        var sum = 0L
        for (v in px) sum += v
        return sum.toFloat() / px.size
    }
}

object FrameUtils {
    /** Camera frame -> upright bitmap (what the user would see), scaled so its longest side is maxSide. */
    fun uprightBitmap(proxy: ImageProxy, maxSide: Int): Bitmap {
        val src = proxy.toBitmap()
        val matrix = Matrix()
        matrix.postRotate(proxy.imageInfo.rotationDegrees.toFloat())
        val longest = max(src.width, src.height).toFloat()
        val scale = if (longest > maxSide) maxSide / longest else 1f
        matrix.postScale(scale, scale)
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    fun gray(bitmap: Bitmap, targetW: Int): Gray {
        val th = max(8, bitmap.height * targetW / bitmap.width)
        val small = Bitmap.createScaledBitmap(bitmap, targetW, th, true)
        val pixels = IntArray(targetW * th)
        small.getPixels(pixels, 0, targetW, 0, 0, targetW, th)
        for (i in pixels.indices) {
            val p = pixels[i]
            pixels[i] = (Color.red(p) * 299 + Color.green(p) * 587 + Color.blue(p) * 114) / 1000
        }
        return Gray(targetW, th, pixels)
    }
}
