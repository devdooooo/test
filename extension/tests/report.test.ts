import test from "node:test";
import assert from "node:assert/strict";

import {
    REPORT_MAX,
    REPORT_STORAGE,
    add_report,
    exp_gain,
    exp_text,
    exp_vote,
    pct,
    read_report,
    report_duration,
    report_groups,
    report_log_line,
    report_summary,
    report_totals
} from "../src/core/report.ts";
import type { Turn } from "../src/core/report.ts";

function turn(end: number, gain: number = 1): Turn {
    return {
        end,
        turn_ms: 600_000,
        hunt_ms: 480_000,
        gain,
        from: { level: 45, pct: 10 },
        to: { level: 45, pct: 10 + gain }
    };
}

test("레벨업과 판독 오차를 폰 규칙으로 계산한다", () => {
    const gain = exp_gain(
        { level: 45, pct: 90.9555 },
        { level: 46, pct: 10.9555 }
    );

    assert.equal(pct(gain!), "+20.0000%");

    assert.equal(
        exp_gain({ level: 45, pct: 90 }, { level: 47, pct: 10 }),
        120
    );

    assert.equal(
        exp_gain({ level: 45, pct: 90 }, { level: 48, pct: 10 }),
        220
    );

    assert.equal(
        exp_gain({ level: 45, pct: 90 }, { level: 49, pct: 10 }),
        20
    );

    assert.equal(
        exp_gain({ level: 45, pct: 10 }, { level: 46, pct: 20 }),
        10
    );

    assert.equal(
        exp_gain({ level: null, pct: 90 }, { level: null, pct: 10 }),
        20
    );

    assert.equal(
        exp_gain({ level: 45, pct: 60 }, { level: 45, pct: 10 }),
        null
    );

    assert.equal(
        exp_gain({ level: 45, pct: 61 }, { level: 45, pct: 10 }),
        49
    );

    assert.equal(
        exp_gain({ level: 45, pct: 10 }, { level: 45, pct: 9 }),
        null
    );

    assert.equal(
        exp_gain({ level: 45, pct: 10 }, { level: 45, pct: 10 }),
        0
    );
});

test("경험치 비율과 레벨은 각각 두 번 이상 일치해야 한다", () => {
    assert.equal(exp_vote([]), null);
    assert.equal(exp_vote([{ level: 45, pct: 10 }]), null);

    assert.deepEqual(exp_vote([
        { level: 45, pct: 10 },
        { level: 46, pct: 10 },
        { level: 45, pct: 11 }
    ]), { level: null, pct: 10 });

    assert.deepEqual(exp_vote([
        { level: 45, pct: 10 },
        { level: 45, pct: 10 },
        { level: 46, pct: 10 }
    ]), { level: 45, pct: 10 });
});

test("경험치와 시간 표시가 폰과 같다", () => {
    assert.equal(exp_text({ level: 56, pct: 45.2323 }), "Lv.56 45.2323%");
    assert.equal(exp_text({ level: null, pct: 5 }), "5.0000%");
    assert.equal(pct(0), "+0.0000%");
    assert.equal(pct(-1.5), "-1.5000%");

    assert.equal(report_duration(999), "0초");
    assert.equal(report_duration(61_999), "1분 1초");
    assert.equal(report_duration(3_659_000), "1시간 0분");
    assert.equal(report_duration(3_660_000), "1시간 1분");

    assert.equal(
        report_log_line(
            { level: 45, pct: 90 },
            { level: 46, pct: 10 },
            20,
            "턴",
            120_000,
            95_000
        ),
        "리포트: 경험치 Lv.45 90.0000% → Lv.46 10.0000% (+20.0000%) 턴 120초 사냥 95초"
    );
});

test("시간당 경험치는 회복을 포함한 전체 시간으로 계산한다", () => {
    const total = report_totals([turn(100, 1), turn(200, 3)]);

    assert.equal(total.count, 2);
    assert.equal(total.gain, 4);
    assert.equal(total.average_gain, 2);
    assert.equal(total.per_hour, 12);
    assert.equal(total.hunt_per_hour, 15);

    const empty = report_totals([]);

    assert.equal(empty.per_hour, 0);
    assert.equal(empty.average_gain, 0);
    assert.equal(empty.hunt_per_hour, 0);
});

test("PC 현지 자정부터 오늘과 최근 7일을 나눈다", () => {
    const now = new Date(2026, 11, 27, 12).getTime();
    const midnight = new Date(2026, 11, 27).getTime();
    const week_start = new Date(2026, 11, 21).getTime();

    const groups = report_groups([
        turn(week_start - 1, 50),
        turn(week_start, 3),
        turn(midnight - 1, 2),
        turn(midnight, 1),
        turn(now, 4)
    ], now);

    assert.equal(groups.today.count, 2);
    assert.equal(groups.today.gain, 5);
    assert.equal(groups.week.count, 4);
    assert.equal(groups.week.gain, 10);
    assert.equal(groups.base_name, "오늘");
    assert.equal(groups.base.average_gain, 2.5);
    assert.equal(groups.days.length, 3);
    assert.equal(groups.days[0]?.start, midnight);
    assert.equal(groups.days[2]?.start, week_start);
});

test("오늘 기록이 없으면 7일 평균을 쓴다", () => {
    const now = new Date(2026, 11, 27, 12).getTime();
    const yesterday = new Date(2026, 11, 26, 12).getTime();
    const groups = report_groups([turn(yesterday, 3)], now);

    assert.equal(groups.base_name, "7일");
    assert.equal(groups.base.average_gain, 3);
    assert.equal(groups.today.count, 0);
});

test("기록 표시 문구와 줄바꿈이 맞는다", () => {
    const now = new Date(2026, 11, 27, 12).getTime();

    assert.equal(
        report_summary([], now),
        "아직 기록이 없어요.\nATS 사냥을 한 번 돌고 여관에 돌아오면 기록돼요.\n"
            + "(경험치는 화면 왼쪽 아래 % 숫자를 읽어요)"
    );

    const text = report_summary([turn(now)], now);

    assert.ok(text.includes("■ 지금  Lv.45 11.0000%"));
    assert.ok(text.includes("■ 1회당\n  평균 +1.0000%  (오늘 1회)"));
    assert.ok(text.includes("사냥 8분 0초 + 회복 2분 0초"));
    assert.ok(text.includes("■ 시간당 (회복 시간 포함)\n  오늘 +6.0000%"));
    assert.ok(text.includes("  (사냥 시간만 +7.5000%)"));
    assert.ok(text.includes("■ 일간 (오늘 12/27(일))"));
    assert.ok(text.includes("■ 주간 (최근 7일)"));
    assert.ok(text.includes("  합계 +1.0000% · 1회 · 10분 0초"));

    const old = report_summary([turn(1)], now);

    assert.equal(old.includes("NaN"), false);
    assert.equal(old.includes("Infinity"), false);
});

test("깨진 기록은 건너뛰고 폰 기록 이름도 읽는다", () => {
    assert.equal(REPORT_STORAGE, "turn_report");

    const rows = read_report([
        null,
        {},
        { ...turn(1), gain: NaN },
        { ...turn(2), turn_ms: -1 },
        { ...turn(3), end: "3" },
        { ...turn(4), from: { level: 50, pct: 101 } },
        {
            end: 5,
            turnMs: 120_000,
            huntMs: 90_000,
            gain: 20,
            lv0: 45,
            exp0: 90,
            lv1: 46,
            exp1: 10
        }
    ]);

    assert.equal(rows.length, 1);
    assert.deepEqual(rows[0]?.from, { level: 45, pct: 90 });
    assert.deepEqual(rows[0]?.to, { level: 46, pct: 10 });
    assert.equal(rows[0]?.turn_ms, 120_000);
    assert.deepEqual(read_report("잘못된 값"), []);
});

test("최신 5000줄만 남기고 원본을 바꾸지 않는다", () => {
    const rows = Array.from(
        { length: REPORT_MAX + 2 },
        (_, index) => turn(index + 1)
    ).reverse();

    const kept = read_report(rows);

    assert.equal(kept.length, 5000);
    assert.equal(kept[0]?.end, 3);
    assert.equal(kept[4999]?.end, 5002);
    assert.equal(rows[0]?.end, 5002);

    const added = add_report(kept, turn(5003));

    assert.equal(added.length, 5000);
    assert.equal(added[0]?.end, 4);
    assert.equal(added[4999]?.end, 5003);
    assert.equal(kept[0]?.end, 3);
});
