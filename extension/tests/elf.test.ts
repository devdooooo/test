import { test } from "node:test";
import assert from "node:assert/strict";
import { ElfSkills, ArrowGuard } from "../src/core/elf.ts";
import { check_turn_settings, DEFAULT_TURN_SETTINGS } from "../src/core/turn_settings.ts";

const settings = { ...DEFAULT_TURN_SETTINGS, soul_on: true, soul: "F5", heal: "F8" };

test("MP 구간별 소울과 일반 힐 두 번, 익힐 한 번", () => {
    for (const [mp, sec] of [[50, 30], [60, 40], [80, 50]]) {
        for (const greater of [true, false]) {
            const s = { ...settings, greater };
            const skills = new ElfSkills(0);
            const t = sec * 1000;
            assert.equal(skills.next(s, t - 1, 90, mp), null);
            assert.equal(skills.next(s, t, 59, mp), null);
            assert.equal(skills.next(s, t, 90, mp), "soul");
            skills.sent(s, "soul", t);
            assert.equal(skills.next(s, t + 100, 90, mp), null);
            assert.equal(skills.next(s, t + 100, 44, mp), "heal");
            assert.equal(skills.next(s, t + 100, 30, mp), null);
            assert.equal(skills.next(s, t + 1000, 90, mp), "heal");
            skills.sent(s, "heal", t + 1000);
            assert.equal(skills.next(s, t + 1900, 80, mp), null);
            assert.equal(skills.next(s, t + 2000, 80, mp), greater ? null : "heal");
        }
    }
});

test("주기 힐과 키 누락 및 중복 검사", () => {
    const s = { ...settings, heal_on: true };
    assert.equal(new ElfSkills(0).next(s, 20000, 80, 80), "heal");
    assert.equal(check_turn_settings(s).error, null);
    assert.ok(check_turn_settings({ ...s, heal: "없음" }).error);
    assert.ok(check_turn_settings({ ...s, heal: "F5" }).error);
    assert.ok(check_turn_settings({ ...s, arrow_on: true, arrow: "F12" }).error);
});

test("화살 일시적 오독, 부족 연속 확인, 수량 미확인", () => {
    const guard = new ArrowGuard();
    for (const n of [0, 400, null, 301, 300]) assert.equal(guard.check(n, 300), null);
    assert.match(guard.check(299, 300)!, /299발/);
    for (const n of [null, "none"]) assert.equal(guard.check(n, 300), null);
    assert.match(guard.check(null, 300)!, /3회/);
});
