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

    fun step(index: Int, direction: Int) {
        val kind = kinds[index] as? LiveKind.Num ?: return
        val next = values[index].toLong() +
            direction.coerceIn(-1, 1).toLong() * kind.step
        put(index, next.coerceIn(kind.min.toLong(), kind.max.toLong()).toInt())
    }

    fun cancel() {
        original.copyInto(values)
    }

    /** 허용되지 않는 항목이 있으면 아무것도 쓰지 않음 */
    fun save(
        allowed: (Int, Int) -> Boolean = { _, _ -> true },
        write: (Int, Int) -> Unit
    ): Int {
        val changed = values.indices.filter { changed(it) }
        if (changed.any { !allowed(it, values[it]) }) return -1

        for (i in changed) {
            write(i, values[i])
            original[i] = values[i]
        }
        return changed.size
    }
}
