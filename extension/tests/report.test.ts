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
    hourly_text,
    read_report,
    read_undead,
    report_duration,
    report_groups,
    report_places,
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
        "아직 기록이 없어요.\n턴사냥을 한 번 돌고 여관에 돌아오면 기록돼요.\n"
            + "(경험치는 화면 왼쪽 아래 % 숫자를 읽어요)"
    );

    const text = report_summary([turn(now)], now);

    assert.ok(text.includes("■ 지금  Lv.45 11.0000%"));
    assert.ok(text.includes("■ 1회당\n  평균 +1.0000%  (오늘 1회)"));
    assert.ok(text.includes("사냥 8분 0초 + 회복 2분 0초"));
    assert.ok(text.includes("■ 시간당 (사냥 + 회복)\n  오늘 +6.0000%"));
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

test("최근 500판만 자세히 남기고 나머지는 하루 합계로 줄인다", () => {
    assert.equal(REPORT_MAX, 500);

    const now = new Date(2026, 11, 29, 23, 0).getTime();
    const day = 86_400_000;

    // 사흘 전부터 한 판씩, 오래된 날에 700판을 둔다.
    const rows = [
        ...Array.from({ length: 700 }, (_, i) => turn(now - 3 * day + i * 1000, 0.01)),
        ...Array.from({ length: 300 }, (_, i) => turn(now - day + i * 1000, 0.02))
    ].reverse();

    const before = report_totals([...rows].reverse());
    const kept = read_report(rows);
    const detail = kept.filter((row) => row.count === undefined);

    assert.equal(detail.length, 500);
    assert.equal(kept.length, 501);
    assert.equal(kept[0]?.count, 500);
    assert.equal(rows.length, 1000);

    const groups = report_groups(kept, now);
    assert.equal(groups.week.count, 1000);
    assert.ok(Math.abs(groups.week.gain - before.gain) < 1e-9);
    assert.equal(groups.week.turn_ms, before.turn_ms);
    assert.deepEqual(groups.days.map((d) => d.count), [300, 700]);

    // 저장했다 다시 읽고 더해도 하루에 한 줄만 남는다.
    let list = kept;

    for (let i = 0; i < 5; i++) {
        list = add_report(JSON.parse(JSON.stringify(list)) as Turn[], turn(now + i, 0.02));
    }

    assert.equal(list.length, 501);
    assert.equal(list[0]?.count, 505);
    assert.equal(report_totals(list).count, 1005);
});

test("턴 언데드 기록도 오래된 것은 하루 합계로 줄인다", () => {
    const base = new Date(2026, 11, 28, 12).getTime();
    const row = { tries: 4, hit: 2, miss: 1, up: 2, same: 1, cooldown: true };
    const rows = Array.from({ length: 600 }, (_, i) => ({ ...row, end: base + i }));
    const kept = read_undead(read_undead(rows));

    assert.equal(kept.length, 501);
    assert.equal(kept.reduce((sum, r) => sum + r.tries, 0), 2400);
    assert.equal(kept[0]?.hit, 200);
});

test("옛 판과 폰 기록, 하루 합계는 살리고 잘못된 사냥터만 버린다", () => {
    const rows = read_report([turn(1), { end: 2, turnMs: 20, huntMs: 10, gain: 1 },
        { ...turn(3), count: 7 },
        ...[null, 42, "", "   ", "가".repeat(41)].map(place => ({ ...turn(4), place }))]);
    assert.equal(rows.length, 8);
    assert.ok(rows.every(row => !("place" in row)));
    assert.equal(report_places(rows, "all")[0]?.count, 14);
});

test("두 사냥터를 번갈아 압축하고 다시 읽어도 시작과 끝 및 합계가 같다", () => {
    const now = new Date(2027, 0, 1, 12).getTime();
    const rows = Array.from({ length: 701 }, (_, i) => ({
        ...turn(now - 701 + i, i % 2 + 1), place: i % 2 ? "가" : "나",
        from: { level: 45, pct: i / 10 }, to: { level: 45, pct: (i + 1) / 10 }
    }));
    const kept = add_report(read_report(rows.slice(0, -1)), rows.at(-1)!);
    const saved = read_report(JSON.parse(JSON.stringify(kept)));
    assert.equal(saved.length, 502);
    const expected = report_totals(rows);
    const groups = report_groups(saved, now);
    assert.deepEqual(groups.today, expected);
    assert.deepEqual(groups.week, expected);
    assert.deepEqual(groups.days, [{ start: new Date(2027, 0, 1).getTime(), ...expected }]);
    assert.deepEqual(report_places(saved, "week", now), report_places(rows, "week", now));
});

test("자정과 6일 전을 포함하고 회복 포함 효율순으로 정렬하며 이름 없는 판은 마지막이다", () => {
    const now = new Date(2027, 0, 15).getTime();
    const week = new Date(2027, 0, 9).getTime();
    const rows = [turn(week - 1, 30), { ...turn(week, 2), place: "가" },
        { ...turn(now - 1, 3), turn_ms: 1800000, place: "나" },
        { ...turn(now), turn_ms: 0, place: "다" }, turn(now, 40)];
    const today = report_places(rows, "today", now);
    assert.deepEqual(today.map(row => row.place), ["다", null]);
    assert.equal(today[0]?.per_hour, 0);
    assert.deepEqual(report_places(rows, "week", now).map(row => row.place), ["가", "나", "다", null]);
    assert.equal(report_places(rows, "all", now).at(-1)?.count, 2);
});

test("턴성공률은 전체에서 쿨타임 방식을 골라 사냥터별로 집계한다", () => {
    const end = new Date(2027, 0, 1, 12).getTime();
    const row = { end, tries: 5, hit: 3, miss: 1, up: 3, same: 1 };
    const turns = [{ ...turn(end), place: "가" }];
    const rows = read_undead([
        { ...row, place: "가" },
        { ...row, place: " 나 ", cooldown: true },
        { ...row, place: "다", cooldown: true, hit: 0, miss: 0 },
        ...[undefined, 42, "  ", "라".repeat(41)].map(place => ({ ...row, cooldown: true, place }))
    ]);
    assert.equal(rows.length, 7);
    assert.deepEqual(report_places(turns, "today", end, rows).map(r =>
        [r.place, r.count, r.rate.percent, r.rate.tries]),
        [["가", 1, null, 0], ["나", 0, 75, 5], ["다", 0, null, 5]]);
    assert.equal(report_places([], "today", end, [rows[0]!])[0]?.rate.percent, 75);
    assert.deepEqual(report_places([], "today", end, [rows[0]!, { ...rows[1]!, end: end - 86400000 }]), []);
});

test("하루 합계로 줄여도 사냥터별 성공률과 전체 요약을 보존한다", () => {
    const now = new Date(2027, 0, 1, 12).getTime();
    const rows = Array.from({ length: 600 }, (_, i) => ({
        end: now - 599 + i, tries: 5, hit: i % 2 ? 3 : 0, miss: 1, up: 1, same: 1,
        cooldown: true, place: i % 2 ? "가" : "나"
    }));
    const saved = read_undead(rows);
    assert.equal(saved.length, 502);
    assert.deepEqual(report_places([], "week", now, saved), report_places([], "week", now, rows));
    assert.equal(report_summary([], now, saved), report_summary([], now, rows));
});

test("회복 시간 검증과 하루 합산, 옛 기록 혼합", () => {
    for (const rest_ms of [-1, 1.1, 600001, "1", null]) {
        assert.deepEqual(read_report([{ ...turn(1), rest_ms }]), read_report([turn(1)]));
    }
    const list = Array.from({ length: REPORT_MAX + 5 }, (_, i) =>
        ({ ...turn(i + 1), rest_ms: i }));
    const rows = read_report(list);
    assert.ok(rows.length < list.length);
    assert.deepEqual(report_totals(rows), report_totals(list));
    assert.equal(rows.reduce((n, t) => n + t.rest_ms!, 0), list.length * (list.length - 1) / 2);
    const mixed = read_report([list[0], turn(2), ...list.slice(2)]).filter(t => t.count);
    assert.equal(mixed.length, 2);
    assert.equal(mixed.find(t => t.rest_ms === undefined)?.count, 1);
    assert.equal(mixed.find(t => t.rest_ms !== undefined)?.rest_ms, 9);
});

test("시간당은 이동을 빼고 회복만 반영하며 옛 기록은 따로 계산한다", () => {
    const row = { ...turn(1), rest_ms: 20000 };
    const rate = report_totals([row]).per_hour;
    assert.equal(report_totals([{ ...row, turn_ms: 900000 }, turn(2, 5)]).per_hour, rate);
    assert.ok(report_totals([{ ...row, rest_ms: 40000 }]).per_hour < rate);
    assert.equal(hourly_text(report_totals([turn(1)])), "+6.0000% (이전 방식)");
});

test("모집단 기준 양쪽 이상치, 9판, 동일값", () => {
    const rows = Array.from({ length: 10 }, (_, i) => ({ ...turn(i + 1), rest_ms: 10000 }));
    assert.equal(report_totals(rows).hourly.corrected, 0);
    rows[0]!.rest_ms = 0;
    rows[1]!.rest_ms = 20000;
    assert.equal(report_totals(rows.slice(0, 9)).hourly.corrected, 0);
    const total = report_totals(rows);
    assert.equal(total.hourly.corrected, 2);
    assert.equal(total.hourly.rest, 100000);
    assert.equal(total.gain, 10);
});

test("기간 밖 표본과 사냥터별 중단 보정", () => {
    const now = Date.now();
    const cut = { ...turn(now), rest_ms: 1, rest_cut: true as const };
    assert.equal(hourly_text(report_totals([cut])), "—");
    const history = [{ ...turn(now - 864000000), rest_ms: 10000 }, cut,
        { ...cut, place: "가" }, { ...turn(now - 864000000), place: "가", rest_ms: 20000 }];
    for (const range of ["today", "week", "all"] as const) {
        const [a, b] = report_places(history, range, now);
        assert.equal(a!.hourly.rest / a!.hourly.count, 20000);
        assert.equal(b!.hourly.rest / b!.hourly.count, 10000);
    }
    assert.equal(report_groups(history, now).today.hourly.rest, 30000);
});

test("반복 압축과 재저장에도 중단 제외와 이전 방식 분리 유지", () => {
    const list: Turn[] = [turn(1), { ...turn(2, 5), place: "나", rest_ms: 1, rest_cut: true },
        { ...turn(3), rest_ms: 1, rest_cut: true }];
    let saved = list.slice();
    for (let i = 0; i < 530; i++) {
        const row = { ...turn(i + 4), rest_ms: 20000 };
        list.push(row);
        saved = add_report(saved, row);
        if (list.length > REPORT_MAX) {
            assert.deepEqual(report_totals(saved), report_totals(list));
            assert.deepEqual(read_report(JSON.parse(JSON.stringify(saved))), saved);
        }
    }
    assert.equal(saved.filter(t => t.count).length, 3);
});

test("압축 시 보정한 이상치와 소수 평균은 고정하고 상세 표본에서 뺀다", () => {
    const rows = Array.from({ length: 10 }, (_, i) =>
        ({ ...turn(i + 1), rest_ms: i === 0 ? 0 : i === 1 ? 10001 : 10000 }));
    const list = [...rows, ...Array.from({ length: 491 }, (_, i) => turn(i + 11))];
    const saved = read_report(list);
    assert.equal(saved[0]?.rest_ms, 0);
    assert.equal(saved[0]?.hourly?.rest, 90001 / 9);
    assert.deepEqual(report_totals(saved), report_totals(list));
    assert.deepEqual(read_report(saved), saved);
});

test("끊긴 판의 획득만 보존하고 판이 끝나면 중복 없이 교체", () => {
    const now = Date.now();
    const part = { end: now, place: "신전", turn_ms: 0, hunt_ms: 0, gain: 0,
        pickup_id: now, pickup_only: true as const, nalppa: 1, mamul: 2 };
    const list = add_report(add_report([], part), { ...part, nalppa: 4 });
    assert.equal(list.length, 1);
    const groups = report_groups(list, now);
    assert.equal(groups.today.count, 0);
    assert.equal(groups.today.nalppa, 4);
    assert.equal(groups.week.mamul, 2);
    assert.equal(groups.days[0]?.nalppa, 4);
    assert.equal(report_places(list, "today", now)[0]?.mamul, 2);
    assert.match(report_summary(list, now), /날빠 4 · 마물 2/);
    const done = add_report(list, { ...turn(now), pickup_id: now, nalppa: 4, mamul: 2 });
    assert.equal(done.length, 1);
    assert.equal(report_groups(done, now).today.count, 1);
    assert.equal(report_groups(done, now).week.nalppa, 4);
    assert.equal(report_groups(done, now).today.mamul, 2);
});

test("일별로 줄인 획득과 옛 판, 중단한 판의 사냥 횟수", () => {
    const now = new Date(2027, 0, 1, 12).getTime();
    const rows = Array.from({ length: REPORT_MAX + 12 }, (_, i) => ({
        ...turn(now + i), nalppa: 2, mamul: 1, ...(i < 2 ? { pickup_only: true as const } : {})
    }));
    const list = read_report([turn(now), ...rows]);
    const groups = report_groups(read_report(list), now + 1000);
    assert.equal(groups.today.nalppa, rows.length * 2);
    assert.equal(groups.days[0]?.mamul, rows.length);
    assert.equal(groups.week.count, rows.length - 1);
});
