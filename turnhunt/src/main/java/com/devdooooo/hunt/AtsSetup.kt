package com.devdooooo.hunt

import kotlinx.coroutines.delay

internal interface AtsPort {
    suspend fun read(): AtsReader.View
    suspend fun tap(x: Int, y: Int, twice: Boolean = false)
    suspend fun drag(x: Int, y: Int, to: Pair<Int, Int>)
    suspend fun number()
}

/** 하단 버프 18칸과 전투 16칸만 편집한다. 전체 초기화 버튼은 누르지 않는다. */
internal class AtsSetup(private val io: AtsPort, private val wait: suspend (Long) -> Unit = { delay(it) }) {
    private lateinit var view: AtsReader.View
    var buffSaved = false
        private set

    private suspend fun verify(label: String, test: AtsReader.View.() -> Boolean) {
        repeat(9) {
            wait(if (it == 0) 125 else 140)
            view = io.read()
            if (view.test()) return
        }
        error("$label 확인 실패")
    }

    private suspend fun clear(buff: Boolean) {
        val cells = if (buff) AtsReader.buffs else AtsReader.slots
        for (i in cells.indices.reversed()) {
            if (view.cells[i] == '-') continue
            val (x, y) = cells[i]
            io.tap(x, y, true)
            verify("기존 스킬 ${i+1}번 삭제") {
                (if (buff) this.buff() else combat()) && this.cells[i] == '-'
            }
        }
        check(view.cells.all { it == '-' }) { "남아 있는 스킬이 있어요" }
        if (!view.has("book")) {
            check(view.has("magic")) { "마법 아이콘을 찾지 못했어요" }
            io.tap(1225, 1051)
            verify("마법 창") { has("book") && if (buff) this.buff() else combat() }
        }
        io.tap(1065, 89)
    }

    suspend fun run() {
        view = io.read()
        if (!view.combat() && !view.buff() && !view.has("tab")) {
            if (!view.has("settings")) {
                check(view.has("action")) { "액션 아이콘을 찾지 못했어요" }
                io.tap(1399, 1051)
                verify("ATS 설정 아이콘") { has("settings") }
            }
            check(view.has("off")) { "ATS를 끄고 다시 시도하세요" }
            io.tap(1200, 355, true)
            verify("ATS 설정창") { has("tab") || combat() || buff() }
        }
        if (!view.buff()) {
            io.tap(54, 27)
            verify("버프 탭") { buff() }
        }
        clear(true)
        verify("쉴드·아머 위치") { buff() && has("book", "first", "shield", "armor") && cells == "-".repeat(18) }
        io.drag(1277, 74, AtsReader.buffs[0])
        verify("쉴드") { buff() && has("book", "armor") && cells == "S" + "-".repeat(17) }
        io.drag(1137, 424, AtsReader.buffs[1])
        verify("아머") { buff() && has("book") && cells == "SA" + "-".repeat(16) }
        io.tap(1065, 225)
        verify("헤이스트 위치") { buff() && has("book", "haste") && !has("first") }
        io.drag(1277, 354, AtsReader.buffs[2])
        verify("버프 3개") { buff() && cells == "SAH" + "-".repeat(15) }
        io.tap(418, 625)
        buffSaved = true
        verify("버프 저장 후 화면") { buff() }
        io.tap(160, 27)
        verify("전투 탭") { combat() }
        clear(false)
        verify("1단계 마법과 턴 언데드") {
            combat() && has("book", "first", "turn") && cells == "-".repeat(16)
        }
        for (i in 0..8) {
            // 턴 언데드 오른쪽 안쪽에서 출발해 왼쪽 라이트닝과 거리를 둔다.
            io.drag(1214, 353, AtsReader.slots[i])
            verify(if (i < 8) "순차 ${i+1}번" else "조건 첫 칸") {
                combat() && has("book", "first", "turn") && cells == "T".repeat(i+1) + "-".repeat(15-i)
            }
        }
        if (!view.has("time")) {
            io.tap(203, 315)
            verify("시간 메뉴") { combat() && has("menu") }
            io.tap(115, 449)
            verify("시간 조건") { combat() && has("time") && cells == "TTTTTTTTT-------" }
        }
        if (!view.has("one")) {
            io.tap(134, 348)
            wait(350)
            io.number()
        }
        verify("턴 8칸과 시간 1초") {
            combat() && has("time", "one") && !has("menu") && cells == "TTTTTTTTT-------"
        }
        io.tap(418, 625)
    }
}
