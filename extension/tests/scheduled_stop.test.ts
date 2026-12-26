import test from "node:test";
import assert from "node:assert/strict";
import { schedule_change, schedule_label } from "../src/core/scheduled_stop.ts";
import { DEFAULT_TURN_SETTINGS, check_turn_settings } from "../src/core/turn_settings.ts";
import { apply_profile } from "../src/core/profile.ts";

test("예약은 재시작과 이전 프로필 복원 때 유지하고 시간 변경 때만 갱신한다", () => {
    const original = { ...DEFAULT_TURN_SETTINGS };
    const first = { ...original, stop_on: true };
    schedule_change(original, first, 100);
    assert.equal(first.stop_at, 3600100);
    const saved = check_turn_settings(JSON.parse(JSON.stringify(first))).settings;
    schedule_change(first, saved, 300);
    assert.equal(saved.stop_at, first.stop_at);
    const previous = JSON.parse(JSON.stringify(original));
    for (const key of ["stop_on", "stop_min", "stop_at"]) delete previous[key];
    assert.equal(apply_profile(saved, previous).stop_at, first.stop_at);
    const edited = { ...saved, stop_min: 20 };
    schedule_change(saved, edited, 500);
    assert.equal(edited.stop_at, 1200500);
    assert.match(schedule_label(edited), /PC 시각/);
    assert.ok(check_turn_settings({ ...edited, stop_min: 15 }).error);
    const off = { ...edited, stop_on: false };
    schedule_change(edited, off, 1000);
    assert.equal(off.stop_at, 0);
});
