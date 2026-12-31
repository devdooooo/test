import test from "node:test";
import assert from "node:assert/strict";
import { stop_notice, stop_why } from "../src/core/stop_why.ts";

test("멈춘 글마다 원인을 알려 준다", () => {
    const cases: [string, string][] = [
        ["경험치가 줄었어요 (Lv.45 50% → Lv.45 45%)", "경험치 손실"],
        ["경험치 복구가 필요해요. 아덴 성당에서 복구한 뒤 다시 시작해 주세요", "경험치 손실"],
        ["경험치 복구 표시를 확인할 수 없어 출발을 멈췄어요. 화면을 확인해 주세요", "경험치 확인 실패"],
        ["이번 실행에서 3번 죽어서 멈췄어요. 사냥터와 설정을 확인해 주세요", "캐릭터 사망"],
        ["다른 기기에서 퍼플온을 열어 멈췄습니다.", "다른 기기 접속"],
        ["입장에 3번 실패해 5분 쉬고 다시 했는데 또 3번 실패해서 멈췄어요", "사냥터 입장 실패"],
        ["ATS가 켜지지 않아요. 귀환하고 멈췄어요", "ATS 문제"],
        ["귀환 칸이 비어 있어요. 단축키 설정을 확인해 주세요", "단축키 설정 문제"],
        ["MP가 10분 안에 다 차지 않았어요", "회복 실패"],
        ["게임 탭이 닫혀 멈췄습니다.", "게임 화면 닫힘"],
        ["화면이 3초 이상 끊겨 멈췄습니다.", "게임 화면 문제"],
        ["마을에 도착한 것을 확인하지 못했어요", "마을 확인 실패"],
        ["축순 이동이 안 돼요. 기억 목록을 확인해 주세요", "이동 실패"]
    ];

    for (const [message, title] of cases) {
        assert.equal(stop_why(message).title, title, message);
    }
});

test("뒤에 붙은 실제 원인을 먼저 보고, 모르는 글도 안내한다", () => {
    assert.equal(
        stop_why("10분 안에 2번 재개했는데 또 문제가 생겨 마을에서 멈췄어요.\n마지막 문제: ATS가 자꾸 꺼져요").title,
        "ATS 문제"
    );
    assert.equal(stop_why("???").title, "예상하지 못한 문제");
    assert.match(stop_notice("ATS가 자꾸 꺼져요"), /^ATS가 자꾸 꺼져요\n할 일: /);
});

test("두루마리로 옮긴 결과를 붙여도 귀환 원인과 할 일 유지", () => {
    const cause = "HP 위험. 귀환을 확인하지 못했어요";
    assert.deepEqual(stop_why(cause + "\n그 뒤 말하는 두루마리로 오렌에 옮기고 멈췄어요"), stop_why(cause));
});

test("연결 해제와 다른 탭 아이콘은 직접 정지", () => {
    for (const reason of ["[연결 해제]를 눌러", "게임이 아닌 탭에서 확장 아이콘을 눌러",
        "다른 게임 탭에서 확장 아이콘을 눌러"]) {
        assert.equal(stop_why(reason + " 사냥을 멈췄어요.").title, "직접 정지");
    }
});
