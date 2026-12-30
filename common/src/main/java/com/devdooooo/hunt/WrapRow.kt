package com.devdooooo.hunt

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup

/** 폭이 모자라면 다음 줄에 놓고 줄마다 세로 가운데를 맞춰요. */
class WrapRow @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : ViewGroup(context, attrs) {
    private val gap = (4 * resources.displayMetrics.density).toInt()
    private val lines = ArrayList<Line>()

    private class Line {
        val views = ArrayList<View>()
        var width = 0
        var height = 0
    }

    override fun generateDefaultLayoutParams() =
        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        lines.clear()
        val horizontal = paddingLeft + paddingRight
        val vertical = paddingTop + paddingBottom
        val limit = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            Int.MAX_VALUE
        } else {
            (MeasureSpec.getSize(widthMeasureSpec) - horizontal).coerceAtLeast(0)
        }
        var line = Line()
        var state = 0
        for (i in 0 until childCount) {
            val child = getChildAt(i)
            if (child.visibility == GONE) continue
            val lp = child.layoutParams
            val widthSpec = if (lp.width >= 0) {
                MeasureSpec.makeMeasureSpec(minOf(limit, lp.width), MeasureSpec.EXACTLY)
            } else {
                getChildMeasureSpec(widthMeasureSpec, horizontal, lp.width)
            }
            child.measure(widthSpec, getChildMeasureSpec(heightMeasureSpec, vertical, lp.height))
            state = combineMeasuredStates(state, child.measuredState)
            if (line.views.isNotEmpty() && line.width + gap + child.measuredWidth > limit) {
                lines.add(line)
                line = Line()
            }
            if (line.views.isNotEmpty()) line.width += gap
            line.views.add(child)
            line.width += child.measuredWidth
            line.height = maxOf(line.height, child.measuredHeight)
        }
        if (line.views.isNotEmpty()) lines.add(line)
        val width = (lines.maxOfOrNull { it.width } ?: 0) + horizontal
        val height = lines.sumOf { it.height } + gap * (lines.size - 1).coerceAtLeast(0) + vertical
        setMeasuredDimension(
            resolveSizeAndState(maxOf(width, suggestedMinimumWidth), widthMeasureSpec, state),
            resolveSizeAndState(maxOf(height, suggestedMinimumHeight), heightMeasureSpec,
                state shl MEASURED_HEIGHT_STATE_SHIFT)
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var y = paddingTop
        for (line in lines) {
            var x = paddingLeft
            for (child in line.views) {
                val top = y + (line.height - child.measuredHeight) / 2
                child.layout(x, top, x + child.measuredWidth, top + child.measuredHeight)
                x += child.measuredWidth + gap
            }
            y += line.height + gap
        }
    }
}
