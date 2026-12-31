import test from "node:test";
import assert from "node:assert/strict";
import {
    RAW_LINES, add_raw, raw_text, stop_line, summary_key, turn_line
} from "../src/core/round_log.ts";

test("원본 로그는 최근 50판만 남긴다", () => {
    let list: unknown = undefined;

    for (let turn = 1; turn <= 53; turn++) {
        list = add_raw(list, { at: turn, turn, lines: [`${turn}번째`] });
    }

    const rows = list as { turn: number }[];
    assert.equal(rows.length, 50);
    assert.equal(rows[0]?.turn, 4);
    assert.equal(rows[49]?.turn, 53);
    assert.match(raw_text(list), /^===== 4판 =====\n4번째/);

    const long = add_raw([], { at: 1, turn: 1, lines: Array(RAW_LINES + 5).fill("x") });
    assert.equal(long[0]?.lines.length, RAW_LINES);
});

test("요약 로그는 한 판에 JSON 한 줄이다", () => {
    const at = new Date(2026, 11, 29).getTime();
    const line = turn_line(at, "0.6.24", 3, {
        end: at, place: "신전", turn_ms: 600000, hunt_ms: 480000, gain: 0.12,
        from: { level: 45, pct: 10 }, to: { level: 45, pct: 10.12 }
    });

    assert.equal(line.includes("\n"), false);
    assert.equal(JSON.parse(line).place, "신전");
    assert.equal(JSON.parse(turn_line(at, "0.6.24", 4, null)).place, null);
    assert.equal(JSON.parse(line).gain, 0.12);
    assert.equal(JSON.parse(turn_line(at, "0.6.24", 4, null)).gain, null);
    assert.equal(summary_key(at), "round_log:2026-12");

    const stop = stop_line(at, "0.6.24", 4, "ATS가 자꾸 꺼져요\n확인", false);
    assert.equal(stop.includes("\n"), false);
    assert.equal(JSON.parse(stop).why, "ATS 문제");
    assert.equal(JSON.parse(stop_line(at, "0.6.24", 4, "완료", true)).kind, "done");
});
