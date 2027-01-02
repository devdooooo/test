package com.devdooooo.hunt

import kotlin.math.exp
import kotlin.math.sqrt

/** 흐린 퀵슬롯 숫자 모델. [bin] = slotnet.bin (little-endian float32, W1 40×280 · b1 40 · W2 11×40 · b2 11). */
class SlotNet(bin: ByteArray) {
    private val p = java.nio.ByteBuffer.wrap(bin).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also { b.get(it) } }
    init { require(p.size == NH * NI + NH + 11 * NH + 11) }

    /** 0..9 = 숫자, 10 = 숫자 아님. [x] = SlotFont 의 칸 x (PAD 포함) */
    private fun prob(g: PixelFont.Gray, x: Int, out: FloatArray) {
        val z = FloatArray(NI); var m = 0f
        for (j in 0 until PH) for (i in 0 until PW) { val X = x - 2 + i; val Y = 5 + j
            val t = if (X < 0 || X >= g.w || Y >= g.h) 0f else g.v[Y * g.w + X]; z[j * PW + i] = t; m += t }
        m /= NI; var q = 0f
        for (i in z.indices) { z[i] -= m; q += z[i] * z[i] }
        q = sqrt(q / NI) + 4f
        val h = FloatArray(NH) { k -> var t = p[B1 + k]; for (i in 0 until NI) t += p[k * NI + i] * z[i] / q; maxOf(0f, t) }
        val o = FloatArray(11) { c -> var t = p[B2 + c]; for (k in 0 until NH) t += p[W2 + c * NH + k] * h[k]; t }
        val mx = o.max(); var s = 0f
        for (c in o.indices) { o[c] = exp(o[c] - mx); s += o[c] }
        for (c in o.indices) out[c] += o[c] / s / 3f
    }

    /** 칸마다 0~9 · '*'(숫자인데 모름) · '?'(숫자인지 모름) · ' ' */
    fun cell(g: PixelFont.Gray, x: Int): Char {
        val a = FloatArray(11); for (dx in -1..1) prob(g, x + dx, a)
        val b = (0..9).maxBy { a[it] }
        return when { a[b] >= SURE -> '0' + b; a[10] >= 0.5f -> ' '; a[10] <= 0.1f -> '*'; else -> '?' }
    }

    internal fun blank(g: PixelFont.Gray, x: Int): Boolean {
        val probabilities = FloatArray(11)
        for (dx in -1..1) prob(g, x + dx, probabilities)
        return probabilities[10] >= 0.98f
    }

    companion object {
        const val SURE = 0.9f
        private const val PW = 14; private const val PH = 20; private const val NI = PW * PH; private const val NH = 40
        private const val B1 = NH * NI; private const val W2 = B1 + NH; private const val B2 = W2 + 11 * NH
    }
}
