package com.devdooooo.hunt

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class Failure(val at: Long, val raw: String)

internal fun stamp(at: Long) = SimpleDateFormat("MM/dd HH:mm:ss", Locale.KOREA).format(Date(at))

internal data class ErrorCard(val key: String, val rows: List<Failure>, val today: Int, val guide: ErrorGuide) {
    val last get() = rows.first()
    val note get() = "${guide.task} | ${guide.reason}\n${stamp(last.at)} · ${rows.size}회\n${last.raw.lineSequence().first()}"
}

internal fun errors(rows: List<Failure>, today: Long) = rows.sortedByDescending { it.at }
    .groupBy { it.raw.replace(Regex("[0-9]+"), "#") }
    .map { (key, list) -> ErrorCard(key, list, list.count { it.at >= today }, ErrorGuide.of(list.first().raw)) }

internal data class ErrorGuide(val task: String, val reason: String, val fix: String) {
    companion object {
        private val slot = Regex("""(F\d+ 탭 F\d+)에 (.+?)[이가] 없어요""")
        private val icon = Regex("'([^']+)' 칸이에요")
        private val key = Regex("퍼플 (?:버튼을 못 찾았어요: |버튼이 안 보여요: |')([^'.\\n]+)")
        private val rules = listOf(
            Regex("사냥터 밖") to ErrorGuide("사냥", "사냥터 밖으로 나왔어요", "남은 이용 시간과 캐릭터 위치를 확인해 주세요"),
            Regex("샀는데|구매를 눌렀는데|지난번에 산|산 뒤에도") to ErrorGuide("구매 확인", "산 물건이 정한 칸에 없어요", "칸에 물건을 올리거나 [키설정]을 확인해 주세요"),
            Regex("칸이 비어") to ErrorGuide("시작 전 칸 확인", "칸이 비어 있어요", "물건을 그 칸에 올려 주세요"),
            Regex("맞는지 확인|빈 칸") to ErrorGuide("시작 전 칸 확인", "단축키 칸을 확인하지 못했어요", "[키설정]과 게임의 칸을 확인해 주세요"),
            Regex("개수를 못 읽어|화살 숫자를 계속") to ErrorGuide("물품 채우기", "칸의 숫자를 읽지 못했어요", "칸이 가려지지 않았는지 확인해 주세요"),
            Regex("연속 못 샀어요|구매 실패|구매에 실패|은 화살.*(덜 됨|입력이 안 맞음)|추가 구매|구매 안 함") to ErrorGuide("물품 구매", "구매를 끝내지 못했어요", "아데나와 가방 무게를 확인해 주세요"),
            Regex("날빠 판매") to ErrorGuide("날빠 판매", "", "상점 NPC 위치를 확인해 주세요"),
            Regex("어스 못 봄") to ErrorGuide("어스 받기", "어스를 받은 것을 확인하지 못했어요", "어스 요정이 마법을 거는지 확인해 주세요"),
            Regex("어스 건너뜀") to ErrorGuide("어스 받기", "켄트로 이동하지 못했어요", "말하는 두루마리 즐겨찾기를 확인해 주세요"),
            Regex("HP를 계속 읽지|HP 바 위치") to ErrorGuide("HP 확인", "HP 바가 보이지 않았어요", "채팅창이나 다른 창이 HP 바를 가리는지 확인해 주세요"),
            Regex("게임 화면이 아니|게임 화면을 못 읽|화면을 읽지|화면이 .*멈춰|퍼플 게임 화면을 찾지") to ErrorGuide("화면 확인", "게임 화면이 끊겼어요", "퍼플 연결과 재접속 창을 확인해 주세요"),
            Regex("PC방 전용|PC방 혜택") to ErrorGuide("사냥터 입장", "PC방 혜택이 없어요", "일반 사냥터를 골라 주세요"),
            Regex("레벨.*입장 불가|레벨이라") to ErrorGuide("사냥터 입장", "레벨이 맞지 않아요", "다른 사냥터를 골라 주세요"),
            Regex("입장.*실패|포탈|PC방 오라클|층을 고르는|필드' 사냥") to ErrorGuide("사냥터 입장", "", "사냥터 설정과 포탈 앞을 확인해 주세요"),
            Regex("출발 전 회복 건너뜀") to ErrorGuide("출발 전 회복", "세이프티존을 확인하지 못했어요", "캐릭터가 마을 안에 있는지 확인해 주세요"),
            Regex("출발 전 회복|만피|회복되지|출발하지 않고") to ErrorGuide("출발 전 회복", "", "힐 키와 MP를 확인해 주세요"),
            Regex("화면 (녹화|공유)") to ErrorGuide("화면 공유", "화면을 받지 못했어요", "시작을 눌러 화면 공유를 다시 허용해 주세요"),
            Regex("경험치 (복구|손실)|경험치가 줄") to ErrorGuide("경험치 확인", "", "아덴 성당에서 복구할 수 있는지 확인해 주세요"),
            Regex("리스타트 창|Restart") to ErrorGuide("리스타트", "", "게임 화면과 리스타트 창을 확인해 주세요"),
            Regex("죽어서|사망|죽었") to ErrorGuide("사냥", "", "사냥터와 회복 설정을 확인해 주세요"),
            Regex("다시 접속|퍼플온|목록 전체|목록을 넘기지|캐릭터(가 여러|인지|로 접속|를 찾지)|적어 둔 이름") to ErrorGuide("재접속", "", "퍼플 연결과 캐릭터 선택 화면을 확인해 주세요"),
            Regex("HP 위험|마을에 도착한") to ErrorGuide("귀환", "", "캐릭터 위치와 귀환 설정을 확인해 주세요"),
            Regex("디버프") to ErrorGuide("귀환 후 대기", "", "남은 디버프 시간을 확인해 주세요"),
            Regex("창고|꺼낸 뒤|꺼냈는데|다른 물건이 있어요") to ErrorGuide("창고 이용", "", "창고 위치와 보관 수량을 확인해 주세요"),
            Regex("축순.*(기억 목록|이동이 안)") to ErrorGuide("축순 이동", "", "축순 칸과 기억 목록 첫 줄을 확인해 주세요"),
            Regex("말하는 두루마리|여관 이동|마을로 이동하지") to ErrorGuide("마을 이동", "", "말하는 두루마리 버튼과 즐겨찾기를 확인해 주세요"),
            Regex("무기|숫돌|인벤토리") to ErrorGuide("무기 수리", "", "숫돌 칸과 인벤토리를 확인해 주세요"),
            Regex("ATS 직후") to ErrorGuide("텔레포트", "", "순간이동 주문서와 키 설정을 확인해 주세요"),
            Regex("ATS가") to ErrorGuide("ATS 사냥", "", "ATS 버튼과 남은 시간을 확인해 주세요"),
            Regex("자동 조합") to ErrorGuide("자동 조합", "", "퍼플 버튼과 조합 키를 확인해 주세요"),
            Regex("새해 버프") to ErrorGuide("새해 버프 받기", "", "버프를 받았는지 확인해 주세요"),
            Regex("물품이 모자|비우스") to ErrorGuide("물품 채우기", "", "물품 수량과 상점 위치를 확인해 주세요"),
            Regex("퍼플 메뉴|퍼플 버튼|버튼이 옮겨|버튼은 옮|버튼을 (옮|다|찾)|겹친 버튼|게임 옆 검은") to ErrorGuide("퍼플 버튼 배치", "", "퍼플 버튼 편집 화면을 확인해 주세요"),
            Regex("🔑") to ErrorGuide("이용 확인", "", "앱의 이용 상태를 확인해 주세요"),
        )

        private val cause = Regex("^입장[^(]*실패[^(]* \\((.+?)(?:, 연속 \\d+번)?\\)$")
        private val outcome = Regex("^(정지|사냥은 계속|마을|손상도)|해 주세요$")

        /** 기록에 적힌 이유만 뽑음: 앞의 그림글자, 뒤의 할 일과 결과는 뺌 */
        private fun reasonOf(msg: String): String {
            val line = msg.lineSequence().first().replace("O.K.", "OK").trim()
            val text = cause.find(line)?.groupValues?.get(1)
                ?: line.split(" · ").let { p -> p.drop(1).firstOrNull { !outcome.containsMatchIn(it) } ?: p[0] }
            return text.substringBefore(". ").trim().dropWhile { !it.isLetterOrDigit() && it !in "'(" }.trim()
        }

        fun of(msg: String): ErrorGuide {
            var s = msg.substringAfterLast("마지막 오류:").substringAfterLast("마지막 문제:").trim().removePrefix("정지: ")
            if (s.startsWith("30초 동안 오류") && '(' in s && s.endsWith(')')) {
                s = s.substringAfter('(').dropLast(1)
            }
            slot.find(s)?.let {
                val (where, want) = it.destructured
                val other = icon.find(s)?.groupValues?.get(1) ?: "다른 아이콘"
                val mark = if (stockObject(other) == "을") "이" else "가"
                return ErrorGuide("시작 전 칸 확인", "${where}에 $other$mark 있어요", "$want 칸을 확인해 주세요")
            }
            key.find(s)?.let {
                return ErrorGuide("버튼 누르기", "퍼플의 ${it.groupValues[1]} 버튼이 보이지 않아요", "퍼플 버튼 배치를 확인해 주세요")
            }
            val guide = rules.firstOrNull { it.first.containsMatchIn(s) }?.second
                ?: return ErrorGuide("모름", "원인을 아직 몰라요", "문제 신고로 보내 주세요")
            return if (guide.reason.isEmpty()) guide.copy(reason = reasonOf(s)) else guide
        }
    }
}
