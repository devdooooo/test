package com.devdooooo.hunt

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** 다 쓰면 바로 놓음. 조각(Mat(x, Rect))은 원본 버퍼를 같이 잡고 있어서, 조각까지 놓아야 화면 한 장(약 16MB)이 비워짐 */
internal inline fun <T> Mat.releasing(block: (Mat) -> T): T {
    try {
        return block(this)
    } finally {
        release()
    }
}

// 성공한 결과만 호출자에게 넘김
internal inline fun Mat.producing(block: (Mat) -> Unit): Mat {
    try {
        block(this)
        return this
    } catch (e: Throwable) {
        release()
        throw e
    }
}

// MatOfByte, MatOfPoint 등의 자료형을 유지함
internal inline fun <M : Mat, T> M.releasingTyped(block: (M) -> T): T {
    try {
        return block(this)
    } finally {
        release()
    }
}

internal inline fun <T> withChannels(src: Mat, block: (List<Mat>) -> T): T {
    val ch = ArrayList<Mat>()
    try {
        Core.split(src, ch)
        return block(ch)
    } finally {
        ch.forEach { it.release() }
    }
}

internal inline fun <T> withTempMats(block: (MatTemps) -> T): T {
    val temps = MatTemps()
    try {
        return block(temps)
    } finally {
        temps.close()
    }
}

internal class MatTemps {
    private val mats = ArrayList<Mat>()

    fun take(m: Mat = Mat()): Mat {
        mats.add(m)
        return m
    }

    fun drop(m: Mat) {
        val i = mats.indexOfFirst { it === m }
        if (i >= 0) mats.removeAt(i).release()
    }

    fun close() {
        for (i in mats.indices.reversed()) mats[i].release()
        mats.clear()
    }
}

internal inline fun <T> buildingMats(block: (MutableList<Mat>) -> T): T {
    val made = ArrayList<Mat>()
    try {
        return block(made)
    } catch (e: Throwable) {
        made.forEach { it.release() }
        throw e
    }
}

internal fun decodedMat(ctx: Context, path: String, code: Int): Mat {
    val bmp = ctx.assets.open(path).use { BitmapFactory.decodeStream(it) }
        ?: error("이미지 디코드 실패: $path")
    return try {
        Mat().releasing { rgba ->
            Utils.bitmapToMat(bmp, rgba)
            Mat().producing { Imgproc.cvtColor(rgba, it, code) }
        }
    } finally {
        bmp.recycle()
    }
}

internal fun scaledIcons(ctx: Context, path: String, scales: DoubleArray, made: MutableList<Mat>): Array<Mat> =
    decodedMat(ctx, path, Imgproc.COLOR_RGBA2RGB).releasing { rgb ->
        Array(scales.size) { k ->
            Mat().releasing { t ->
                Imgproc.resize(rgb, t, Size(rgb.cols() * scales[k], rgb.rows() * scales[k]), 0.0, 0.0, Imgproc.INTER_AREA)
                // 가장자리 15% = 배경은 잘라냄
                val m = (minOf(t.rows(), t.cols()) * 0.15).toInt()
                Mat(t, Rect(m, m, t.cols() - 2 * m, t.rows() - 2 * m)).releasing {
                    it.clone().also { result -> made.add(result) }
                }
            }
        }
    }

internal fun bitmapMat(part: Bitmap): Mat {
    return try {
        Mat().producing { Utils.bitmapToMat(part, it) }
    } finally {
        part.recycle()
    }
}

internal fun minChannels(part: Bitmap, w: Int, h: Int): Mat {
    val small = bitmapMat(part).releasing { rgba ->
        Mat().producing {
            Imgproc.resize(rgba, it, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        }
    }
    return small.releasing {
        withChannels(it) { ch ->
            Mat().producing { mn ->
                Core.min(ch[0], ch[1], mn)
                Core.min(mn, ch[2], mn)
            }
        }
    }
}
