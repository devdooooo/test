package com.devdooooo.hunt

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** '처음 설정' 카드의 권한 상태 (Doo 12/24): 카드를 접어도 늘 보이고, 줄을 누르면 그 설정 화면이 열림 */
class PermissionList(ctx: Context) : LinearLayout(ctx) {
    enum class State(val text: String) { ON("✓ 켜짐"), OFF("✗ 꺼짐"), OPTIONAL_OFF("꺼짐"), UNKNOWN("직접 확인") }

    /** [note] = 이름 아래 작은 설명 */
    class Item(val name: String, val note: String, val state: State, val open: () -> Unit)

    companion object {
        /** 꺼져 있을 때: 꼭 필요하면 빨강, 선택이면 회색 */
        fun state(on: Boolean, need: Boolean) = if (on) State.ON else if (need) State.OFF else State.OPTIONAL_OFF
    }

    private val dp = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    init { orientation = VERTICAL; setPadding(0, 0, 0, px(6)) }

    fun show(items: List<Item>) {
        removeAllViews()
        items.forEachIndexed { i, it ->
            if (i > 0) addView(View(context).apply { setBackgroundColor(App.theme.line) }, LayoutParams(LayoutParams.MATCH_PARENT, px(1)))
            addView(row(it))
        }
    }

    private fun row(it: Item) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(48); setPadding(0, px(6), 0, px(6))
        contentDescription = "${it.name}, ${it.state.text}"
        setOnClickListener { _ -> it.open() }
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            addView(text(it.name, 15f, App.theme.text, true))
            addView(text(it.note, 12.5f, App.theme.sub, false))
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        val c = when (it.state) { State.ON -> App.theme.accent; State.OFF -> 0xFFD93636.toInt(); else -> App.theme.sub }
        addView(text("${it.state.text}  ›", 15f, c, true).apply { maxLines = 1; setPadding(px(10), 0, 0, 0) })
    }

    private fun text(s: String, size: Float, c: Int, bold: Boolean) = TextView(context).apply {
        text = s; textSize = size; setTextColor(c); if (bold) typeface = Typeface.DEFAULT_BOLD
    }
}
