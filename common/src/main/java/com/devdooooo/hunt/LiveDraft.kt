package com.devdooooo.hunt

/** 화면과 저장소 없이도 편집·저장을 시험할 수 있게 분리 */
class LiveDraft(
    private val kinds: List<LiveKind>,
    initial: List<Int>
) {
    init {
        require(kinds.size == initial.size)
    }

    private val original = IntArray(kinds.size) { kinds[it].clamp(initial[it]) }
    private val values = original.copyOf()

    val dirty: Boolean
        get() = values.indices.any { changed(it) }

    operator fun get(index: Int): Int = values[index]

    fun changed(index: Int): Boolean = values[index] != original[index]

    fun put(index: Int, value: Int) {
        values[index] = kinds[index].clamp(value)
    }

    fun step(index: Int, direction: Int, multiplier: Int = 1) {
        val kind = kinds[index] as? LiveKind.Num ?: return
        val next = values[index].toLong() +
            direction.coerceIn(-1, 1).toLong() *
            kind.step.toLong() * multiplier.coerceAtLeast(1).toLong()
        put(index, next.coerceIn(kind.min.toLong(), kind.max.toLong()).toInt())
    }

    fun visible(items: List<LiveItem>, index: Int): Boolean =
        items[index].visible(this)

    fun hint(items: List<LiveItem>, index: Int): String? =
        if (visible(items, index)) items[index].hint(this) else null

    fun cancel() {
        original.copyInto(values)
    }

    /**
     * 보이는 선택을 먼저 검사하고 모두 통과한 뒤에만 저장.
     * 숨은 선택은 허용되는 변경만 저장하고 차단된 값은 건너뜀.
     * 방식만 바꿔도 새로 선택된 사냥터는 검사함.
     */
    fun saveItems(
        items: List<LiveItem>,
        allowed: (Int, Int) -> Boolean,
        write: (Int, Int) -> Unit
    ): Int {
        require(items.size == values.size)
        val pending = mutableListOf<Int>()
        for (i in values.indices) {
            val item = items[i]
            val edited = changed(i)
            val shown = visible(items, i)
            val activated = shown && item.dependsOn?.let { changed(it) } == true
            if (!edited && !activated) continue
            if (item.kind is LiveKind.Pick && !allowed(i, values[i])) {
                if (shown) return -1
                continue
            }
            if (edited) pending.add(i)
        }
        return writeChanges(pending, write)
    }

    /** 허용되지 않는 항목이 있으면 아무것도 쓰지 않음 */
    fun save(
        allowed: (Int, Int) -> Boolean = { _, _ -> true },
        write: (Int, Int) -> Unit
    ): Int {
        val changed = values.indices.filter { changed(it) }
        if (changed.any { !allowed(it, values[it]) }) return -1
        return writeChanges(changed, write)
    }

    private fun writeChanges(
        indexes: List<Int>,
        write: (Int, Int) -> Unit
    ): Int {
        for (i in indexes) {
            write(i, values[i])
            original[i] = values[i]
        }
        return indexes.size
    }
}
