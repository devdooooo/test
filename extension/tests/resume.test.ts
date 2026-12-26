import test from "node:test";
import assert from "node:assert/strict";
import {
    ResumeLimit, resume_hp_goal, refill_enough, hunt_loop_due
} from "../src/core/hunt_loop.ts";
import { exp_gain, exp_vote } from "../src/core/report.ts";

test("10분 안에 두 번 재개한 뒤 세 번째 문제는 중지한다", () => {
    const limit = new ResumeLimit();
    let now = 1000;

    assert.equal(limit.full(now), false);
    limit.add(now);

    now += 120000;
    assert.equal(limit.full(now), false);
    limit.add(now);

    now += 120000;
    assert.equal(limit.full(now), true);

    // 귀환에 시간이 걸려도 문제 발생 시각으로 판단한다.
    const requested = now;
    now += 400000;

    assert.equal(limit.full(requested), true);
    assert.equal(limit.full(now), false);
});

test("재개 목표는 HP 80% 이상이고 최대 95%다", () => {
    assert.equal(resume_hp_goal(35), 80);
    assert.equal(resume_hp_goal(80), 90);
    assert.equal(resume_hp_goal(95), 95);

    assert.equal(refill_enough(75, 92, 80, 97), true);
    assert.equal(refill_enough(74, 92, 80, 97), false);
    assert.equal(refill_enough(75, 91, 80, 97), false);
});

test("사냥 시간은 사냥 시작부터 세고 끄면 귀환하지 않는다", () => {
    const start = 1000;

    assert.equal(hunt_loop_due(true, 1, start, 60999), false);
    assert.equal(hunt_loop_due(true, 1, start, 61000), true);
    assert.equal(hunt_loop_due(false, 1, start, 61000), false);
});

test("레벨은 같은 경험치에서 두 번 일치해야 확정한다", () => {
    assert.deepEqual(exp_vote([
        { level: 50, pct: 10 },
        { level: 49, pct: 10 }
    ]), { level: null, pct: 10 });

    assert.deepEqual(exp_vote([
        { level: 50, pct: 10 },
        { level: 49, pct: 10 },
        { level: 50, pct: 10 }
    ]), { level: 50, pct: 10 });

    assert.equal(exp_gain(
        { level: 49, pct: 99 },
        { level: 50, pct: 1 }
    ), 2);
});
