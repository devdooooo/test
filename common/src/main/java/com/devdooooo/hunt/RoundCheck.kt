package com.devdooooo.hunt

enum class Func(val label: String, val brief: String = label) {
    ENTER("입장"),
    BUY("구매"),
    SOUL("소울"),
    TELE("텔레포트", "텔포"),
    HOME("귀환")
}

enum class Mark(val label: String, val symbol: String) {
    OK("됨", "✓"),
    FAIL("안 됨", "✗"),
    UNSURE("확인 못 함", "?"),
    NONE("할 일 없음", "-")
}

class RoundCheck {
    data class Item(
        val mark: Mark = Mark.NONE,
        val ok: Int = 0,
        val fail: Int = 0,
        val unsure: Int = 0,
        val disabled: Boolean = false,
        val details: List<String> = emptyList()
    ) {
        val label: String
            get() = if (disabled && mark == Mark.NONE) "안 씀" else mark.label

        fun line(): String = buildString {
            append(label)
            when (mark) {
                Mark.OK -> append(" $ok")
                Mark.FAIL -> {
                    append(" $fail")
                    if (ok > 0) append(" · 됨 $ok")
                }
                Mark.UNSURE, Mark.NONE -> Unit
            }
            if (unsure > 0 && mark != Mark.UNSURE) {
                append(" · 확인 못 함 $unsure")
            }
        }
    }

    data class Round(
        val turn: Int,
        val items: Map<Func, Item>
    ) {
        fun table(): String = Func.values().joinToString("\n") { func ->
            "${func.label}  ${items.getValue(func).line()}"
        }

        fun short(): String = Func.values().joinToString(" ") { func ->
            "${func.brief}${items.getValue(func).mark.symbol}"
        }
    }

    private val items = mutableMapOf<Func, Item>()

    val hasMarks: Boolean
        get() = items.values.any { it.mark != Mark.NONE }

    fun note(func: Func, ok: Boolean?, detail: String = "") {
        val old = items[func] ?: Item()
        val success = old.ok + if (ok == true) 1 else 0
        val failed = old.fail + if (ok == false) 1 else 0
        val unknown = old.unsure + if (ok == null) 1 else 0
        val mark = when {
            failed > 0 -> Mark.FAIL
            success > 0 -> Mark.OK
            else -> Mark.UNSURE
        }
        items[func] = Item(
            mark = mark,
            ok = success,
            fail = failed,
            unsure = unknown,
            details = if (detail.isBlank()) old.details else old.details + detail
        )
    }

    fun off(func: Func) {
        val old = items[func] ?: Item()
        if (old.mark == Mark.NONE) items[func] = old.copy(disabled = true)
    }

    fun result(turn: Int): Round = Round(
        turn,
        Func.values().associateWith { func ->
            val item = items[func] ?: Item()
            item.copy(details = item.details.toList())
        }
    )

    fun table(): String = result(0).table()

    fun short(): String = result(0).short()

    fun reset() {
        items.clear()
    }
}
