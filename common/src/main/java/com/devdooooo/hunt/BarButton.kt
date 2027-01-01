package com.devdooooo.hunt

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** 플로팅 바 아이콘 종류 — 폰마다 모양이 다른 이모지 대신 직접 그림 */
enum class BarIcon { GRIP, PLAY, PAUSE, SETTINGS, TARGET, TRASH, EYE, AREA, CLOSE, CHEVRON_L, CHEVRON_R, CHEVRON_U, CHEVRON_D, REC, REC_STOP, STOP, KEYS, REPORT }

/** 아이콘 + 아래 짧은 이름표로 된 플로팅 바 버튼 */
class BarButton(ctx: Context, icon: BarIcon, label: String, tint: Int, small: Boolean = false) : LinearLayout(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    private val iconView = IconView(ctx, icon, tint)
    private val labelView = TextView(ctx).apply {
        text = label; textSize = if (small) 8f else 9f; setTextColor(0xCCFFFFFF.toInt()); gravity = Gravity.CENTER
        includeFontPadding = false
    }

    init {
        orientation = VERTICAL; gravity = Gravity.CENTER
        layoutParams = LayoutParams((46 * dp).toInt(), (52 * dp).toInt())
        addView(iconView, ((if (small) 18 else 24) * dp).toInt().let { LayoutParams(it, it) })
        addView(labelView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = ((if (small) 1 else 3) * dp).toInt() })
    }

    var tint: Int
        get() = iconView.tint
        set(v) { iconView.tint = v; iconView.invalidate() }

    fun set(icon: BarIcon, label: String) {
        iconView.icon = icon; iconView.invalidate(); labelView.text = label
        labelView.visibility = if (label.isEmpty()) GONE else VISIBLE
    }
}

private class IconView(ctx: Context, var icon: BarIcon, var tint: Int) : View(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.2f * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onDraw(c: Canvas) {
        stroke.color = tint; fill.color = tint; stroke.pathEffect = null
        val w = width.toFloat(); val h = height.toFloat()
        val cx = w / 2; val cy = h / 2; val r = minOf(w, h) / 2 - 2 * dp
        when (icon) {
            BarIcon.GRIP -> {   // 끌어서 이동: 점 6개
                for (i in 0..1) for (j in 0..2)
                    c.drawCircle(cx + (i - 0.5f) * 7 * dp, cy + (j - 1) * 6.5f * dp, 1.8f * dp, fill)
            }
            BarIcon.PLAY -> c.drawPath(Path().apply {   // 실행: 삼각형
                moveTo(cx - r * 0.55f, cy - r * 0.8f); lineTo(cx + r * 0.85f, cy); lineTo(cx - r * 0.55f, cy + r * 0.8f); close()
            }, fill)
            BarIcon.STOP -> {   // 종료: 네모
                val s = r * 0.62f
                c.drawRoundRect(RectF(cx - s, cy - s, cx + s, cy + s), 2.5f * dp, 2.5f * dp, fill)
            }
            BarIcon.PAUSE -> {   // 일시정지: 막대 두 개
                val bw = r * 0.38f; val bh = r * 0.8f
                c.drawRoundRect(RectF(cx - r * 0.55f, cy - bh, cx - r * 0.55f + bw, cy + bh), 2 * dp, 2 * dp, fill)
                c.drawRoundRect(RectF(cx + r * 0.55f - bw, cy - bh, cx + r * 0.55f, cy + bh), 2 * dp, 2 * dp, fill)
            }
            BarIcon.SETTINGS -> {   // 설정: 톱니바퀴
                val teeth = 8
                for (i in 0 until teeth) {
                    val a = Math.toRadians(i * 360.0 / teeth)
                    val x1 = cx + Math.cos(a).toFloat() * r * 0.62f; val y1 = cy + Math.sin(a).toFloat() * r * 0.62f
                    val x2 = cx + Math.cos(a).toFloat() * r * 0.95f; val y2 = cy + Math.sin(a).toFloat() * r * 0.95f
                    c.drawLine(x1, y1, x2, y2, stroke.apply { strokeWidth = 3.2f * dp })
                }
                stroke.strokeWidth = 2.2f * dp
                c.drawCircle(cx, cy, r * 0.62f, stroke)
                c.drawCircle(cx, cy, r * 0.22f, stroke)
            }
            BarIcon.TARGET -> {   // 위치 편집: 조준점
                c.drawCircle(cx, cy, r * 0.62f, stroke)
                c.drawLine(cx, cy - r, cx, cy - r * 0.32f, stroke); c.drawLine(cx, cy + r * 0.32f, cx, cy + r, stroke)
                c.drawLine(cx - r, cy, cx - r * 0.32f, cy, stroke); c.drawLine(cx + r * 0.32f, cy, cx + r, cy, stroke)
                c.drawCircle(cx, cy, 1.8f * dp, fill)
            }
            BarIcon.TRASH -> {   // 삭제: 휴지통
                c.drawLine(cx - r * 0.85f, cy - r * 0.55f, cx + r * 0.85f, cy - r * 0.55f, stroke)
                c.drawLine(cx - r * 0.28f, cy - r * 0.85f, cx + r * 0.28f, cy - r * 0.85f, stroke)
                c.drawPath(Path().apply {
                    moveTo(cx - r * 0.62f, cy - r * 0.55f); lineTo(cx - r * 0.5f, cy + r * 0.9f)
                    lineTo(cx + r * 0.5f, cy + r * 0.9f); lineTo(cx + r * 0.62f, cy - r * 0.55f)
                }, stroke)
                c.drawLine(cx - r * 0.18f, cy - r * 0.2f, cx - r * 0.18f, cy + r * 0.55f, stroke)
                c.drawLine(cx + r * 0.18f, cy - r * 0.2f, cx + r * 0.18f, cy + r * 0.55f, stroke)
            }
            BarIcon.EYE -> {   // 표시: 눈
                c.drawPath(Path().apply {
                    moveTo(cx - r, cy); quadTo(cx, cy - r * 1.15f, cx + r, cy); quadTo(cx, cy + r * 1.15f, cx - r, cy); close()
                }, stroke)
                c.drawCircle(cx, cy, r * 0.3f, fill)
            }
            BarIcon.AREA -> {   // 영역 설정: 점선 사각형 + 모서리
                stroke.pathEffect = DashPathEffect(floatArrayOf(3 * dp, 2.5f * dp), 0f)
                c.drawRect(cx - r * 0.85f, cy - r * 0.65f, cx + r * 0.85f, cy + r * 0.65f, stroke)
                stroke.pathEffect = null
                val s = 3.2f * dp
                for ((x, y) in listOf(cx - r * 0.85f to cy - r * 0.65f, cx + r * 0.85f to cy + r * 0.65f))
                    c.drawRect(x - s, y - s, x + s, y + s, fill)
            }
            BarIcon.REC -> {   // 녹화: 동그라미 안 점
                c.drawCircle(cx, cy, r * 0.85f, stroke)
                c.drawCircle(cx, cy, r * 0.45f, fill)
            }
            BarIcon.REC_STOP -> {   // 녹화 멈춤: 네모
                c.drawCircle(cx, cy, r * 0.85f, stroke)
                c.drawRoundRect(RectF(cx - r * 0.38f, cy - r * 0.38f, cx + r * 0.38f, cy + r * 0.38f), 2 * dp, 2 * dp, fill)
            }
            BarIcon.KEYS -> {   // 단축키 설정: 키보드
                c.drawRoundRect(RectF(cx - r, cy - r * 0.65f, cx + r, cy + r * 0.65f), 3 * dp, 3 * dp, stroke)
                for (i in -1..1) for (j in 0..1) c.drawCircle(cx + i * r * 0.5f, cy + (j - 0.75f) * r * 0.45f, 1.3f * dp, fill)
                c.drawLine(cx - r * 0.45f, cy + r * 0.35f, cx + r * 0.45f, cy + r * 0.35f, stroke)
            }
            BarIcon.REPORT -> {   // 리포트: 막대그래프
                val bw = r * 0.4f
                for ((i, t) in listOf(0.1f, 0.85f, 0.45f).withIndex()) {
                    val x = cx + (i - 1) * r * 0.66f
                    c.drawRoundRect(RectF(x - bw / 2, cy - r * t, x + bw / 2, cy + r * 0.62f), 1.5f * dp, 1.5f * dp, fill)
                }
                c.drawLine(cx - r * 0.95f, cy + r * 0.9f, cx + r * 0.95f, cy + r * 0.9f, stroke)
            }
            BarIcon.CLOSE -> {   // 종료: X
                val d = r * 0.7f
                c.drawLine(cx - d, cy - d, cx + d, cy + d, stroke); c.drawLine(cx + d, cy - d, cx - d, cy + d, stroke)
            }
            BarIcon.CHEVRON_L, BarIcon.CHEVRON_R -> {   // 접기 / 펼치기
                val s = if (icon == BarIcon.CHEVRON_L) 1 else -1
                c.drawPath(Path().apply {
                    moveTo(cx + s * r * 0.3f, cy - r * 0.65f); lineTo(cx - s * r * 0.35f, cy); lineTo(cx + s * r * 0.3f, cy + r * 0.65f)
                }, stroke)
            }
            BarIcon.CHEVRON_U, BarIcon.CHEVRON_D -> {   // 위로 펼치기 / 아래로 접기
                val s = if (icon == BarIcon.CHEVRON_U) 1 else -1
                c.drawPath(Path().apply {
                    moveTo(cx - r * 0.65f, cy + s * r * 0.3f); lineTo(cx, cy - s * r * 0.35f); lineTo(cx + r * 0.65f, cy + s * r * 0.3f)
                }, stroke)
            }
        }
    }
}
