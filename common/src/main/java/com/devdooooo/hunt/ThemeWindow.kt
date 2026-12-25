package com.devdooooo.hunt

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.roundToInt

/** 두 앱의 설정 창 */
internal class ThemeWindow(
    private val activity: Activity,
    icon: Int,
    title: String,
    description: String = ""
) : Dialog(activity) {
    private val tone = App.theme
    private val density = activity.resources.displayMetrics.density
    private val dangerColor = 0xFFD93636.toInt()
    private val fill = ViewGroup.LayoutParams.MATCH_PARENT
    private val wrap = ViewGroup.LayoutParams.WRAP_CONTENT

    private fun px(value: Int) = (value * density).roundToInt()

    private fun shape(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius * density
    }

    private fun column() = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
    }

    private fun label(
        value: CharSequence,
        size: Float,
        color: Int,
        bold: Boolean = false
    ) = TextView(activity).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun View.tap(description: String, radius: Int = 14, action: () -> Unit) {
        contentDescription = description
        isFocusable = true
        foreground = RippleDrawable(
            ColorStateList.valueOf(0x22000000),
            null,
            shape(Color.BLACK, radius)
        )
        setOnClickListener { action() }
    }

    private val body = column().apply {
        setPadding(px(16), px(4), px(16), px(12))
    }

    private val scroll = ScrollView(activity).apply {
        isFillViewport = false
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        addView(body, android.widget.FrameLayout.LayoutParams(fill, wrap))
    }

    private val footer = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(16), px(8), px(16), px(16))
        visibility = View.GONE
    }

    private val header = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(tone.dark, tone.accent)
        ).apply { val r = 24 * density; cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
        setPadding(px(18), px(16), px(18), px(16))

        addView(ImageView(activity).apply {
            // 창이 하는 일을 나타내는 흰 아이콘 (앱 아이콘은 색 띠와 비슷해 묻힘, Doo 12/25)
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(Color.WHITE)
            background = shape(0x33FFFFFF, 12)
            setPadding(px(8), px(8), px(8), px(8))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(px(40), px(40)).apply {
            rightMargin = px(12)
        })

        val texts = column()
        texts.addView(label(title, 18f, Color.WHITE, true).apply {
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            contentDescription = title
        }, LinearLayout.LayoutParams(fill, wrap))

        if (description.isNotEmpty()) {
            texts.addView(label(description, 12.5f, 0xCCFFFFFF.toInt()).apply {
                setPadding(0, px(2), 0, 0)
            }, LinearLayout.LayoutParams(fill, wrap))
        }
        addView(texts, LinearLayout.LayoutParams(0, wrap, 1f))
    }

    // 머리와 버튼을 먼저 재고 남은 높이만 내용에 줌
    private val card = object : ViewGroup(activity) {
        init {
            background = shape(Color.WHITE, 24)
            clipToOutline = true
            addView(header, LayoutParams(fill, wrap))
            addView(scroll, LayoutParams(fill, wrap))
            addView(footer, LayoutParams(fill, wrap))
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val metrics = resources.displayMetrics
            val screenWidth = resources.configuration.screenWidthDp
                .takeIf { it > 0 }?.let { px(it) } ?: metrics.widthPixels
            val screenHeight = resources.configuration.screenHeightDp
                .takeIf { it > 0 }?.let { px(it) } ?: metrics.heightPixels

            val availableWidth = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                screenWidth
            } else {
                MeasureSpec.getSize(widthMeasureSpec)
            }
            val availableHeight = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                screenHeight
            } else {
                minOf(screenHeight, MeasureSpec.getSize(heightMeasureSpec))
            }

            val width = minOf(
                availableWidth,
                (screenWidth - px(32)).coerceAtLeast(1),
                px(440)
            )
            val limit = (availableHeight * 0.9f).toInt().coerceAtLeast(1)
            val exactWidth = MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY)
            val freeHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            val compact = limit < px(320)

            val headerPad = if (compact) px(8) else px(16)
            val footerPad = if (compact) px(8) else px(16)
            if (header.paddingTop != headerPad) {
                header.setPadding(px(18), headerPad, px(18), headerPad)
            }
            if (footer.paddingBottom != footerPad) {
                footer.setPadding(px(16), px(8), px(16), footerPad)
            }

            val footerHeight = if (footer.visibility == View.VISIBLE) {
                footer.measure(exactWidth, freeHeight)
                footer.measuredHeight
            } else 0

            header.measure(exactWidth, freeHeight)
            val headerHeight = header.measuredHeight
            val space = (limit - headerHeight - footerHeight).coerceAtLeast(0)
            scroll.measure(exactWidth, MeasureSpec.makeMeasureSpec(space, MeasureSpec.AT_MOST))
            setMeasuredDimension(width, headerHeight + scroll.measuredHeight + footerHeight)
        }

        override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
            val width = right - left
            val headEnd = header.measuredHeight
            val bodyEnd = headEnd + scroll.measuredHeight
            header.layout(0, 0, width, headEnd)
            scroll.layout(0, headEnd, width, bodyEnd)
            if (footer.visibility == View.VISIBLE) {
                footer.layout(0, bodyEnd, width, bodyEnd + footer.measuredHeight)
            }
        }
    }

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCancelable(true)
        setCanceledOnTouchOutside(true)
        setOwnerActivity(activity)
        setContentView(card, ViewGroup.LayoutParams(fill, wrap))
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            decorView.setPadding(0, 0, 0, 0)
            setGravity(Gravity.CENTER)
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setDimAmount(0.46f)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    override fun show() {
        if (activity.isFinishing || activity.isDestroyed) return
        val metrics = activity.resources.displayMetrics
        val screenWidth = activity.resources.configuration.screenWidthDp
            .takeIf { it > 0 }?.let { px(it) } ?: metrics.widthPixels
        val width = minOf((screenWidth - px(32)).coerceAtLeast(1), px(440))
        window?.setLayout(width, wrap)
        super.show()
    }

    private fun add(view: View, gap: Int = 10) {
        body.addView(view, LinearLayout.LayoutParams(fill, wrap).apply {
            topMargin = px(gap)
        })
    }

    fun text(value: String, soft: Boolean = false): TextView {
        val view = label(value, 14f, if (soft) tone.dark else tone.sub).apply {
            setLineSpacing(0f, 1.18f)
            if (soft) {
                background = shape(tone.soft, 12)
                setPadding(px(12), px(12), px(12), px(12))
            }
        }
        add(view)
        return view
    }

    fun name(value: String) {
        add(label(value, 18f, tone.text, true).apply {
            gravity = Gravity.CENTER
            setPadding(0, px(6), 0, px(2))
        })
    }

    private fun makeButton(
        value: String,
        primary: Boolean,
        danger: Boolean,
        action: () -> Unit
    ) = label(
        value,
        14.5f,
        if (primary) Color.WHITE else if (danger) dangerColor else tone.accent,
        true
    ).apply {
        gravity = Gravity.CENTER
        minHeight = px(48)
        setPadding(px(8), px(12), px(8), px(12))
        background = shape(
            when {
                primary && danger -> dangerColor
                primary -> tone.accent
                danger -> Color.WHITE
                else -> tone.soft
            },
            14
        )
        tap(value, action = action)
    }

    /** 아래 고정 버튼. 입력 검사는 성공할 때 직접 닫음 */
    fun buttons(
        left: String? = null,
        right: String? = null,
        danger: Boolean = false,
        dismissOnClick: Boolean = true,
        action: () -> Unit = {}
    ) {
        footer.removeAllViews()
        footer.visibility = View.VISIBLE

        if (left != null) {
            footer.addView(makeButton(left, false, false) {
                cancel()
            }, LinearLayout.LayoutParams(0, fill, 1f))
        }
        if (right != null) {
            footer.addView(makeButton(right, true, danger) {
                if (dismissOnClick) dismiss()
                action()
            }, LinearLayout.LayoutParams(0, fill, 1f).apply {
                if (left != null) leftMargin = px(10)
            })
        }
    }

    fun action(value: String, primary: Boolean = false, danger: Boolean = false, run: () -> Unit) {
        add(makeButton(value, primary, danger) {
            dismiss()
            run()
        })
    }

    /** 세 칸씩 배치하고 긴 이름은 줄을 바꿔 표시 */
    fun keyGrid(values: List<String>, selected: String, choose: (Int) -> Unit) {
        values.indices.chunked(3).forEach { indices ->
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                weightSum = 3f
                isBaselineAligned = false
            }
            indices.forEachIndexed { column, index ->
                val value = values[index]
                val button = makeButton(value, value == selected, false) {
                    choose(index)
                    dismiss()
                }.apply {
                    isSelected = value == selected
                    setPadding(px(4), px(10), px(4), px(10))
                }
                row.addView(button, LinearLayout.LayoutParams(0, wrap, 1f).apply {
                    if (column > 0) leftMargin = px(6)
                })
            }
            add(row, 6)
        }
    }

    /** 여러 줄을 허용하는 목록 항목 */
    fun option(value: String, action: () -> Unit) {
        add(makeButton(value, false, false) {
            action()
            dismiss()
        }.apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(px(14), px(12), px(14), px(12))
            setLineSpacing(0f, 1.12f)
        }, 8)
    }

    fun actions(left: String, right: String, first: () -> Unit, second: () -> Unit) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(makeButton(left, false, false) {
                dismiss()
                first()
            }, LinearLayout.LayoutParams(0, fill, 1f))
            addView(makeButton(right, false, true) {
                dismiss()
                second()
            }, LinearLayout.LayoutParams(0, fill, 1f).apply {
                leftMargin = px(8)
            })
        }
        add(row)
    }

    fun choice(
        badge: String,
        title: String,
        detail: String,
        sharing: Boolean = false,
        empty: Boolean = false,
        arrow: Boolean = false,
        description: String = title,
        action: () -> Unit
    ) {
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(72)
            setPadding(px(12), px(12), px(10), px(12))
            background = shape(Color.WHITE, 16).apply {
                if (empty) setStroke(px(1), tone.track, px(6).toFloat(), px(4).toFloat())
                else setStroke(px(1), tone.line)
            }
            tap(description, 16) {
                dismiss()
                action()
            }
        }

        val badgeSize = maxOf(
            px(34),
            (activity.resources.displayMetrics.scaledDensity * 20f).roundToInt() + px(8)
        )
        row.addView(label(
            badge,
            if (empty) 20f else 15f,
            if (empty) tone.accent else Color.WHITE,
            true
        ).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(if (empty) tone.soft else tone.accent)
            }
        }, LinearLayout.LayoutParams(badgeSize, badgeSize).apply {
            rightMargin = px(10)
        })

        val texts = column()
        texts.addView(label(title, 15.5f, tone.text, true))
        texts.addView(label(detail, 12.5f, tone.sub).apply {
            setPadding(0, px(3), 0, 0)
            setLineSpacing(0f, 1.12f)
        })
        row.addView(texts, LinearLayout.LayoutParams(0, wrap, 1f))

        if (sharing) {
            row.addView(label("공유 중", 11.5f, tone.accent, true).apply {
                gravity = Gravity.CENTER
                background = shape(tone.soft, 20)
                setPadding(px(8), px(5), px(8), px(5))
            }, LinearLayout.LayoutParams(wrap, wrap).apply {
                leftMargin = px(6)
            })
        }
        if (arrow) {
            row.addView(label("›", 24f, tone.sub).apply {
                gravity = Gravity.CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(wrap, wrap).apply {
                leftMargin = px(6)
            })
        }
        add(row, 10)
    }

    fun codeBox(code: String) {
        add(label(code, 28f, tone.dark, true).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
            maxLines = 1
            minHeight = px(72)
            background = shape(tone.soft, 16)
            setPadding(px(12), px(14), px(12), px(14))
            setAutoSizeTextTypeUniformWithConfiguration(
                8, 28, 1, TypedValue.COMPLEX_UNIT_SP
            )
            contentDescription = "공유 코드 $code"
        })
    }

    fun divider(gap: Boolean = false) {
        body.addView(View(activity).apply {
            setBackgroundColor(tone.line)
        }, LinearLayout.LayoutParams(fill, px(1)).apply {
            topMargin = px(if (gap) 12 else 4)
            bottomMargin = px(if (gap) 0 else 4)
        })
    }

    fun change(item: Profile.Change) {
        val values = SpannableStringBuilder()
        values.append(item.from)
        values.append(" → ")
        val start = values.length
        values.append(item.to)
        values.setSpan(
            ForegroundColorSpan(tone.accent),
            start, values.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        values.setSpan(
            StyleSpan(Typeface.BOLD),
            start, values.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )

        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = px(44)
            setPadding(px(2), px(6), px(2), px(6))
            addView(label(item.label, 14f, tone.text),
                LinearLayout.LayoutParams(0, wrap, 1f))
            addView(label(values, 14f, tone.sub).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(0, wrap, 1.15f).apply {
                leftMargin = px(8)
            })
        }
        add(row, 0)
    }

    fun input(hintText: String, code: Boolean, multiline: Boolean = false): EditText {
        fun field(active: Boolean) = shape(tone.field, 12).apply {
            if (active) setStroke(px(2), tone.accent)
            else setStroke(px(1), tone.line)
        }

        val view = EditText(activity).apply {
            hint = hintText
            contentDescription = hintText
            if (multiline) {
                setSingleLine(false)
                minLines = 3
            } else {
                setSingleLine()
            }
            textSize = if (code) 22f else 15f
            setTextColor(tone.text)
            setHintTextColor(tone.sub)
            if (android.os.Build.VERSION.SDK_INT >= 29) textCursorDrawable = shape(tone.accent, 1).apply { setSize(px(2), 0) }
            if (!multiline) minHeight = px(52)
            gravity = when {
                code -> Gravity.CENTER
                multiline -> Gravity.START or Gravity.TOP
                else -> Gravity.START or Gravity.CENTER_VERTICAL
            }
            background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), field(true))
                addState(intArrayOf(android.R.attr.state_focused), field(true))
                addState(intArrayOf(), field(false))
            }
            setPadding(px(14), px(12), px(14), px(12))
        }
        add(view, 14)
        return view
    }

    fun errorText(): TextView {
        val view = label("", 12.5f, dangerColor).apply {
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(px(4), 0, px(4), 0)
        }
        add(view, 6)
        return view
    }

    fun keyboard(input: EditText) {
        window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        )
        input.requestFocus()
        input.post {
            if (isShowing && input.isAttachedToWindow) {
                val keyboard = activity.getSystemService(Activity.INPUT_METHOD_SERVICE) as InputMethodManager
                keyboard.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }
}
