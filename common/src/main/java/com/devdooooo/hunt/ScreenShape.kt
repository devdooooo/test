package com.devdooooo.hunt

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import kotlin.math.max
import kotlin.math.min

/** 로그에 남기는 화면 모양: 가로·세로 모드, 크기, 접는 폰인지, 펼쳤는지 */
object ScreenShape {
    /** 접는 폰을 펼치면 정사각형에 가까움. 일반 폰은 2:1 안팎, 태블릿은 1.33~1.6 */
    internal fun describe(w: Int, h: Int, foldable: Boolean): String {
        val ratio = max(w, h) / min(w, h).coerceAtLeast(1).toFloat()
        val fold = if (!foldable) "" else if (ratio < 1.5f) " · 접는 폰(펼침)" else " · 접는 폰(접힘)"
        return "${if (w > h) "가로 모드" else "세로 모드"} ${w}x$h (비율 ${"%.2f".format(java.util.Locale.US, ratio)})$fold"
    }

    private fun foldable(ctx: Context) = Build.VERSION.SDK_INT >= 30 &&
        ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_HINGE_ANGLE)

    fun text(ctx: Context): String = runCatching {
        Util.screenSize(ctx).let { describe(it.x, it.y, foldable(ctx)) }
    }.getOrDefault("확인 못 함")

    @Volatile private var last = ""

    /** [why] = 언제 본 것인지. [onlyChange] 이면 모양이 바뀌었을 때만 적음 */
    fun log(ctx: Context, why: String, onlyChange: Boolean = false) {
        val now = text(ctx)
        if (onlyChange && now == last) return
        last = now
        DLog.i("📐 화면($why) $now")
    }
}
