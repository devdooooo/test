package com.devdooooo.hunt

import java.io.File
import org.junit.Test

class ErrorGuideTest {
    @Test fun specific() {
        fun task(s: String) = ErrorGuide.of(s).task
        check(task("체력 회복제 개수를 못 읽어 이번 구매 건너뜀") == "물품 채우기")
        check(task("사냥터 밖으로 나왔어요 (노멀존). 이용 시간 종료·사망 여부를 확인해 주세요") == "사냥")
        check(task("정지: 30초 동안 오류 → 종료 (사냥터 밖으로 나왔어요 (노멀존))") == "사냥")
        check(task("마지막 오류: 어스 못 봄") == "어스 받기")
        fun why(s: String) = ErrorGuide.of(s).reason
        check(why("입장 실패 → 바로 귀환 (포탈 (일그러짐)을 못 찾음, 연속 2번)") == "포탈 (일그러짐)을 못 찾음")
        check(why("경험치 복구 필요 · 정지 (사냥 중)") == "경험치 복구 필요")
        check(why("무기 수리 확인 실패 (1/3) · 손상도 5") == "무기 수리 확인 실패 (1/3)")
        check(why("날빠 판매 실패 · 대화창이 안 열림") == "대화창이 안 열림")
        check(why("📱 30분 안에 5번 다시 접속해서 멈췄어요.") == "30분 안에 5번 다시 접속해서 멈췄어요.")
        check(task("처음 보는 오류") == "모름")
        val g = ErrorGuide.of("F1 탭 F11에 순간이동이 없어요. '그레이터 힐' 칸이에요")
        check(g.reason == "F1 탭 F11에 그레이터 힐이 있어요" && g.fix == "순간이동 칸을 확인해 주세요")
        check(ErrorGuide.of("F2 탭 F9에 마법이 없어요").reason.endsWith("다른 아이콘이 있어요"))
        val card = errors((1L..4L).map { Failure(it, "구매 실패 $it") }, 2).single()
        check(card.today == 3 && card.note.contains("구매 실패 4"))
    }

    @Test fun guideTable() {
        val dir = System.getenv("REPORT_IO")?.let { File(it) } ?: return
        dir.resolve("guide.txt").printWriter().use { out ->
            out.println("출처 | 기록 | 하려던 일 | 이유 | 해결 방법")
            dir.resolve("fails.txt").forEachLine { line ->
                val raw = line.substringAfter(" ").trim()
                val source = line.substringBefore(" ")
                val msg = when (source) {
                    "HunterBase.kt:1384" -> "PC방 전용 콘텐츠"
                    "HunterBase.kt:1788", "HunterBase.kt:1824", "HunterBase.kt:1828" -> "사망"
                    "HunterBase.kt:2228" -> "지난번에 산 물건"
                    "HunterBase.kt:2307", "HunterBase.kt:2313" -> "샀는데 안 보여요"
                    "HunterBase.kt:2365" -> "칸이 비어 있어요"
                    "HunterBase.kt:2662" -> "3번 연속 못 샀어요"
                    "PurpleKeys.kt:251", "PurpleKeys.kt:256" -> "퍼플 버튼 편집 화면을 열지 못했어요"
                    "PurpleKeys.kt:293" -> "게임 옆 검은 곳이 좁아서 버튼을 다 놓을 수 없어요"
                    "RejoinCheck.kt:30" -> RejoinCheck.DIFFERENT
                    "RejoinCheck.kt:86" -> RejoinCheck.INCOMPLETE
                    "RejoinCheck.kt:113" -> RejoinCheck.NO_NAME
                    "RejoinCheck.kt:125" -> RejoinCheck.NOT_OPEN
                    "Hunter.kt:804" -> "F1 탭 F11에 순간이동이 없어요"
                    "Hunter.kt:116" -> "창고에서 꺼내지 못했어요"
                    "HunterBase.kt:40", "Hunter.kt:45", "Hunter.kt:433", "Hunter.kt:158",
                    "HunterBase.kt:1279", "HunterBase.kt:1300" -> {
                        out.println("$source | $raw | 전달받은 원인에 따라 분류 | 원문 참조 | 원문 참조")
                        return@forEachLine
                    }
                    "EventLog.kt:114", "Hunter.kt:1271" -> {
                        out.println("$source | $raw | 분석 제외 | 필터 또는 완료 | 해당 없음")
                        return@forEachLine
                    }
                    else -> raw.substringAfter('"', raw).substringBeforeLast('"')
                }
                val g = ErrorGuide.of(msg)
                out.println("${line.substringBefore(" ")} | $raw | ${g.task} | ${g.reason} | ${g.fix}")
            }
        }
    }
}
