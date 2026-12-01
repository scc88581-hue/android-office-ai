package dev.imgedig.cv

import android.graphics.Bitmap

internal object ImgEngine {
    init { System.loadLibrary("imgedig") }

    external fun nativeQuad(src: Bitmap): FloatArray
    external fun nativeAdjust(src: Bitmap, quad: FloatArray): FloatArray
    external fun nativeWarp(src: Bitmap, quad: FloatArray): Bitmap
}
