package com.devdooooo.clan

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView

private fun color(t: Tag) = when (t) { Tag.NAME -> 0xFF9C2F3C.toInt(); Tag.MONTH -> 0xFF1F6FB2.toInt(); Tag.ADENA -> 0xFF1E8A4C.toInt(); Tag.COUNT -> 0xFF8A5A00.toInt() }

/** 이름표 자리에 보기 값을 색으로 넣은 문장 (예: 홍길동님 12월 …) */
fun example(text: String): CharSequence = SpannableStringBuilder().apply {
    for ((s, tag) in Tag.split(text)) {
        val at = length; append(tag?.sample ?: s)
        if (tag != null) setSpan(ForegroundColorSpan(color(tag)), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

/** 글 안의 색깔 이름표. 저장되는 글자([이름])는 화면에 보이지 않음 */
private class Chip(val tag: Tag, private val dp: Float) : ReplacementSpan() {
    override fun getSize(p: Paint, t: CharSequence?, s: Int, e: Int, fm: Paint.FontMetricsInt?): Int { if (fm != null) p.getFontMetricsInt(fm); return (p.measureText(tag.label) + 18 * dp).toInt() }
    override fun draw(c: Canvas, t: CharSequence?, s: Int, e: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        val q = Paint(p).apply { isAntiAlias = true; isUnderlineText = false }
        q.color = color(tag)
        c.drawRoundRect(RectF(x + 2 * dp, y + q.ascent(), x + p.measureText(tag.label) + 16 * dp, y + q.descent()), 8 * dp, 8 * dp, q)
        q.color = Color.WHITE; c.drawText(tag.label, x + 9 * dp, y.toFloat(), q)
    }
}

/** 이름표가 통째로 들어가고 통째로 지워지는 입력칸 */
@Suppress("ViewConstructor", "AppCompatCustomView")
class ChipEdit(ctx: Context, private val onChange: () -> Unit) : EditText(ctx) {
    private val dp = ctx.resources.displayMetrics.density
    private var fixing = false

    init {
        textSize = 17f; setLineSpacing(4 * dp, 1f); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        filters = arrayOf(InputFilter.LengthFilter(Alert.MAX))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable) {
                if (fixing) return
                fixing = true
                // 한 글자라도 지워진 이름표는 남은 글자까지 지움
                for (c in e.getSpans(0, e.length, Chip::class.java)) {
                    val a = e.getSpanStart(c); val b = e.getSpanEnd(c)
                    if (a < 0 || e.substring(a, b) != c.tag.token) { e.removeSpan(c); if (a in 0 until b) e.delete(a, b) }
                }
                fixing = false
                onChange()
            }
        })
    }

    /** 커서가 이름표 안으로 들어가지 않게 */
    override fun onSelectionChanged(a: Int, b: Int) {
        super.onSelectionChanged(a, b)
        val e = text ?: return
        fun out(p: Int) = e.getSpans(p, p, Chip::class.java).firstOrNull { e.getSpanStart(it) < p && p < e.getSpanEnd(it) }?.let { e.getSpanEnd(it) } ?: p
        if (out(a) != a || out(b) != b) setSelection(out(a), out(b))
    }

    fun put(s: String) { fixing = true; setText(chips(s)); fixing = false; setSelection(length()); onChange() }
    /** 커서 자리에 이름표 넣기. 100자를 넘으면 넣지 않음 */
    fun insert(t: Tag) {
        val a = minOf(selectionStart, selectionEnd).coerceAtLeast(0); val b = maxOf(selectionStart, selectionEnd).coerceAtLeast(a)
        if (length() - (b - a) + t.token.length > Alert.MAX) return
        text.replace(a, b, chips(t.token)); setSelection((a + t.token.length).coerceAtMost(length()))
    }
    private fun chips(s: String) = SpannableStringBuilder().apply {
        for ((part, tag) in Tag.split(s)) { val at = length; append(part); if (tag != null) setSpan(Chip(tag, dp), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    }
}

/** 문구 고치기 창: 위에 실제로 나갈 말, 아래에 예문 고르기와 직접 쓰기 */
class WordEditor(private val act: Activity) {
    private val dp = act.resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    private fun shape(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = r * dp }
    private fun label(s: CharSequence, size: Float, c: Int) = TextView(act).apply { text = s; textSize = size; setTextColor(c) }
    private fun lp(top: Int) = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = px(top) }

    /** save(null) = 기본으로 */
    fun show(w: Word, now: String, own: Boolean, save: (String?) -> Unit): AlertDialog {
        var picked = now
        val bubble = label("", 17f, App.TEXT).apply { setPadding(px(14), px(10), px(14), px(10)); background = shape(App.SOFT, 14); minLines = 2; gravity = Gravity.CENTER_VERTICAL }
        fun preview() { if (picked.isBlank()) { bubble.text = w.empty; bubble.setTextColor(App.SUB) } else { bubble.text = example(picked); bubble.setTextColor(App.TEXT) } }

        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val radios = ArrayList<RadioButton>()
        val own1 = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val edit = ChipEdit(act) {}
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable) { if (own1.visibility == View.VISIBLE) { picked = edit.text.toString(); preview() } }
        })
        fun pick(r: RadioButton, s: String?) {
            radios.forEach { it.isChecked = it === r }
            if (s == null) { own1.visibility = View.VISIBLE; edit.put(picked) } else { own1.visibility = View.GONE; picked = s }
            preview()
        }
        fun radio(t: CharSequence, s: String?) = RadioButton(act).apply {
            text = t; textSize = 16f; setTextColor(App.TEXT); buttonTintList = ColorStateList.valueOf(App.ACCENT); minHeight = px(50); setPadding(px(6), px(6), 0, px(6))
            setOnClickListener { pick(this, s) }
            radios += this; list.addView(this, lp(0))
        }
        for (s in w.samples) radio(if (s.isEmpty()) w.empty else example(s), s)
        val mine = radio("직접 쓰기", null)

        own1.addView(edit, lp(0))
        if (w.tags.isNotEmpty()) {
            own1.addView(label("누르면 글 안에 들어가요", 13f, App.SUB), lp(4))
            own1.addView(LinearLayout(act).apply {
                w.tags.forEachIndexed { i, t ->
                    addView(label("+ ${t.label}", 15f, Color.WHITE).apply {
                        typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setPadding(px(4), px(11), px(4), px(11)); background = shape(color(t), 10)
                        setOnClickListener { edit.insert(t) }
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = px(6) })
                }
            }, lp(6))
        }
        list.addView(own1)
        val at = w.samples.indexOf(now)
        pick(if (at >= 0) radios[at] else mine, if (at >= 0) now else null)

        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL; setPadding(px(22), px(8), px(22), 0)
            addView(label("이렇게 나가요", 13f, App.SUB)); addView(bubble, lp(4))
            addView(ScrollView(act).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = px(8) })
        }
        return AlertDialog.Builder(act).setTitle(w.label).setView(box)
            .setPositiveButton("저장") { _, _ -> save(picked.trim()) }.setNegativeButton("취소", null)
            .apply { if (own) setNeutralButton("기본으로") { _, _ -> save(null) } }.show()
    }
}
