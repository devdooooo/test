package com.devdooooo.hunt

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * '처음 설정 (한 번만)' 안내 (Doo 12/23):
 * 1번 접근성에서 앱을 한 번 누름 → 2번 앱 정보에서 제한된 설정 허용 → 3번 1번으로 돌아가 켜기 → 4번 알림 권한.
 * 지금 할 단계만 크게 그림과 함께 보여 주고, 끝난 단계는 한 줄로 줄임.
 */
class SetupGuide(ctx: Context, private val onOpen: (Int) -> Unit) : LinearLayout(ctx) {
    companion object {
        /** 지금 할 단계 (0 = 모두 끝). saved = 접근성을 켜기 전까지 어디까지 눌렀는지 (1~3) */
        fun step(a11y: Boolean, noti: Boolean, saved: Int) = if (!a11y) saved.coerceIn(1, 3) else if (!noti) 4 else 0

        /** [n번] 버튼을 누른 뒤의 saved. 안드로이드 12 이하는 '제한된 설정'이 없어 2번을 건너뜀 */
        fun after(saved: Int, n: Int, sdk: Int) = when {
            n == 1 && saved <= 1 -> if (sdk >= 33) 2 else 3
            n == 2 -> 3
            else -> saved
        }
    }

    private class Step(val body: String, val button: String)

    private val steps = listOf(
        Step("설치된 앱 → ${App.title}을 반드시 한 번 눌러 주세요.\n\"제한된 설정\" 창이 나오면 정상이에요. [확인]을 누르고 돌아오세요.", "접근성 설정 열기"),
        Step("오른쪽 위 ⋮ → 제한된 설정 허용\n⋮ 안에 이 메뉴가 안 보이면 1번을 먼저 해 주세요.", "앱 정보 열기"),
        Step("설치된 앱 → ${App.title} → 스위치를 켜고 [허용]\n스위치가 안 켜지면 2번을 다시 해 주세요.", "접근성 설정 다시 열기"),
        Step("알림을 [허용]해 주세요. 사냥이 멈추면 알려 드려요.", "알림 권한 허용하기"),
    )
    private val dp = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    /** 지금 할 단계의 칸 (화면에 보이게 스크롤할 때 씀) */
    var current: View? = null; private set

    init { orientation = VERTICAL }

    fun show(a11y: Boolean, noti: Boolean, saved: Int) {
        removeAllViews(); current = null
        val now = step(a11y, noti, saved)
        if (now == 0) { done("처음 설정이 모두 끝났어요"); return }
        if (a11y) done("1~3번 접근성이 켜졌어요")
        for (n in (if (a11y) 4 else 1)..4) if (n < 4 || !noti) stepBox(n, n == now)
        if (noti) done("4번 알림이 허용돼 있어요")
    }

    private fun done(s: String) = addView(text("✓ $s", 15f, GREEN, true), lp(8))

    private fun stepBox(n: Int, on: Boolean) {
        val st = steps[n - 1]
        val box = LinearLayout(context).apply {
            orientation = VERTICAL; setPadding(px(14), px(12), px(14), px(14))
            background = shape(if (on) SOFT else Color.WHITE, 14).apply { setStroke(px(if (on) 2 else 1), if (on) GREEN else LINE) }
        }
        box.addView(text(if (on) "${n}번  ◀ 지금 할 차례예요" else "${n}번", if (on) 18f else 15f, if (on) GREEN else DARK, true))
        box.addView(text(st.body, if (on) 16f else 13.5f, if (on) DARK else GRAY, false).apply { setLineSpacing(0f, 1.25f) }, lp(4))
        if (on) box.addView(picture(n), lp(10))
        box.addView(text("${n}번 ${st.button}", if (on) 17f else 14.5f, if (on) Color.WHITE else GREEN, true).apply {
            gravity = Gravity.CENTER; setPadding(px(12), px(if (on) 15 else 11), px(12), px(if (on) 15 else 11))
            background = shape(if (on) GREEN else SOFT, 14)
            foreground = RippleDrawable(ColorStateList.valueOf(0x22000000), null, shape(Color.BLACK, 14))
            setOnClickListener { onOpen(n) }
        }, lp(10))
        addView(box, lp(10))
        if (on) current = box
    }

    // ---------- 누를 곳을 빨간 테두리로 표시한 그림 ----------
    private fun picture(n: Int): View {
        val pic = LinearLayout(context).apply {
            orientation = VERTICAL; background = shape(0xFFE9ECEA.toInt(), 12); setPadding(px(10), px(8), px(10), px(10))
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        pic.addView(text("예시 그림 · 빨간 칸을 누르세요", 12f, RED, true))
        when (n) {
            1 -> {
                pic.addView(text("설치된 앱", 13f, GRAY, true), lp(6))
                pic.addView(mark(appRow("사용 안 함", null)), lp(4))
            }
            2 -> {
                pic.addView(row().apply {
                    addView(text("애플리케이션 정보", 15f, DARK, true), LayoutParams(0, WRAP, 1f))
                    addView(mark(text("⋮", 20f, DARK, true).apply { gravity = Gravity.CENTER; setPadding(px(14), px(2), px(14), px(2)) }))
                }, lp(6))
                pic.addView(mark(text("제한된 설정 허용", 15f, DARK, true).apply { setPadding(px(16), px(10), px(16), px(10)) }),
                    LayoutParams(WRAP, WRAP).apply { topMargin = px(6); gravity = Gravity.END })
            }
            3 -> {
                val sw = LinearLayout(context).apply {
                    gravity = Gravity.END or Gravity.CENTER_VERTICAL; background = shape(GREEN, 12); setPadding(px(2), px(2), px(2), px(2))
                    addView(View(context).apply { background = shape(Color.WHITE, 10) }, LayoutParams(px(18), px(18)))
                }
                pic.addView(appRow("사용 중", LinearLayout(context).apply {
                    setPadding(px(6), px(6), px(6), px(6)); addView(sw, LayoutParams(px(42), px(22)))
                }.let { mark(it) }), lp(6))
                pic.addView(mark(text("허용", 15f, DARK, true).apply { setPadding(px(24), px(8), px(24), px(8)) }),
                    LayoutParams(WRAP, WRAP).apply { topMargin = px(6); gravity = Gravity.END })
            }
            else -> {
                pic.addView(text("${App.title}에서 알림을 보내도록 허용하시겠습니까?", 14f, DARK, false), lp(6))
                pic.addView(mark(text("허용", 15f, DARK, true).apply { gravity = Gravity.CENTER; setPadding(px(24), px(8), px(24), px(8)) }), lp(6))
            }
        }
        return pic
    }

    private fun row() = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }

    private fun appRow(state: String, end: View?) = row().apply {
        background = shape(Color.WHITE, 10); setPadding(px(10), px(8), px(10), px(8))
        addView(ImageView(context).apply { setImageResource(R.mipmap.ic_launcher) }, LayoutParams(px(30), px(30)).apply { rightMargin = px(10) })
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(text(App.title, 15f, DARK, true)); addView(text(state, 12f, GRAY, false))
        }, LayoutParams(0, WRAP, 1f))
        end?.let { addView(it) }
    }

    private fun <T : View> mark(v: T) = v.apply { background = shape(Color.WHITE, 10).apply { setStroke(px(3), RED) } }

    private fun shape(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = r * dp }
    private fun text(s: String, size: Float, c: Int, bold: Boolean) = TextView(context).apply {
        text = s; textSize = size; setTextColor(c); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
    private fun lp(top: Int) = LayoutParams(LayoutParams.MATCH_PARENT, WRAP).apply { topMargin = px(top) }
    private val WRAP get() = LayoutParams.WRAP_CONTENT
    private val GREEN get() = 0xFF1E8A4C.toInt()
    private val SOFT get() = 0xFFE4F3EA.toInt()
    private val DARK get() = 0xFF13261B.toInt()
    private val GRAY get() = 0xFF5F6F66.toInt()
    private val LINE get() = 0xFFD5DFD9.toInt()
    private val RED get() = 0xFFD93636.toInt()
}
