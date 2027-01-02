// 폰 ComboRulesTest.kt의 시험을 그대로 옮겼다. 두 앱의 자동 조합이 같은 판단을 하는지 본다.
import { test } from "node:test";
import assert from "node:assert/strict";
import {
    ComboRun, DRAIN, KEEP, RECOVER, combo_arrows, soul_min_hp, soul_pct, triple_sec
} from "../src/core/combo.ts";
import type { ComboAct, ComboCfg, ComboStats, ComboTip } from "../src/core/combo.ts";

const stats: ComboStats = {
    max_hp: 576, max_mp: 296, soul_hp: 50, soul_mp: 15, heal_mp: 4, gheal_mp: 11, triple_mp: 15
};
const Tip = {
    Off: { kind: "off" } as ComboTip,
    Keep: { kind: "keep" } as ComboTip,
    Sec: (sec: number): ComboTip => ({ kind: "sec", sec }),
    Skip: (why: string): ComboTip => ({ kind: "skip", why })
};

function cfg(goal = KEEP, big = false, sec = 67, triple = true): ComboCfg {
    return { gheal: big, triple, goal, stats, triple_sec: sec, soul_min_hp: 76, stuck_hp: 50, hunt_ms: 1_200_000 };
}

function run(c = cfg(), mp = 90, last = 0): ComboRun {
    return new ComboRun(c, 0, c.hunt_ms, mp, last);
}

function press(r: ComboRun, t: number, hp: number, mp: number, expected: ComboAct): void {
    const actual = r.next(t, hp, mp);
    assert.equal(actual, expected, `${t}ms · HP ${hp} MP ${mp}`);
    if (actual !== "NONE") r.did(actual, t);
}

function soul(r: ComboRun, t = 100, hp = 100, mp = 80): void {
    press(r, t - 1, hp, mp, "NONE");
    press(r, t, hp, mp, "SOUL");
}

test("arrowCounts", () => {
    for (const [rate, normal, triple] of [
        [1537, 2345, 2385], [1644, 2475, 2510], [1779, 2635, 2675], [1841, 2710, 2750]
    ] as const) {
        assert.ok(combo_arrows(rate, 1200, 0, 300) === normal);
        assert.ok(combo_arrows(rate, 1200, 67, 300) === triple);
    }
    assert.ok(combo_arrows(1000, 100, 0, 400) === 700);
    assert.ok(combo_arrows(1000, 100, 50, 400) === 710);
});

test("tripleSettings", () => {
    assert.ok(triple_sec(DRAIN, stats, 100, 1200) === 67);
    assert.ok(triple_sec(DRAIN, stats, 100, 1200, 15) === 71);
    assert.ok(triple_sec(DRAIN, stats, 5, 1200) === null);
    assert.ok(triple_sec(DRAIN, stats, 10, 1200) === null);
    assert.ok(triple_sec(DRAIN, stats, 100, 1200, 300) === null);
    assert.ok(triple_sec(DRAIN, stats, 100, 2160) === null);
    assert.ok(triple_sec(DRAIN, stats, 100, 2159) === 120);
    assert.ok(triple_sec(KEEP, stats, 100, 1200) === null);
    assert.ok(triple_sec(RECOVER, stats, 100, 1200) === null);
});

test("safeHp", () => {
    assert.ok(soul_pct(stats) === 9);
    assert.ok(soul_min_hp(stats, 60, 65, 35) === 76);
    assert.ok(soul_min_hp(stats, 60, 0, 35) === 60);
    assert.ok(soul_min_hp(stats, 0, 0, 35) === 49);
    assert.ok(soul_min_hp(stats, 60, 89, 35) === 100);
    assert.ok(soul_min_hp(stats, 60, 90, 35) === 101);
    assert.ok(soul_min_hp(stats, 60, 0, 95) === 101);
    assert.ok(soul_pct({ ...stats, max_hp: 500 }) === 10);
});

test("goalBoundaries", () => {
    // 목표선만 보려고 트리플 초는 비워요 (남는 MP 규칙은 drainSetEndMpBoundary에서 봐요);
    const d = run(cfg(DRAIN, false, 0), 100);
    press(d, 0, 100, 95, "NONE");
    press(d, 0, 100, 95, "NONE");
    press(d, 1, 100, 94, "NONE");
    press(d, 2, 100, 94, "SOUL");

    const k = run();
    press(k, 0, 100, 87, "NONE");
    press(k, 1, 100, 88, "NONE");
    press(k, 2, 100, 87, "NONE");
    press(k, 3, 100, 87, "SOUL");

    const low = run(cfg(), 30);
    soul(low, 100, 100, 47);
    const high = run(cfg(), 100);
    soul(high, 100, 100, 87);
});

test("changingGap", () => {
    const r = run(cfg(), 90, 1000);
    press(r, 15_999, 100, 87, "NONE");
    press(r, 16_000, 100, 82, "SOUL");

    const slow = run(cfg(), 90, 1000);
    press(slow, 20_998, 100, 87, "NONE");
    press(slow, 20_999, 100, 87, "NONE");
    press(slow, 21_000, 100, 87, "SOUL");

    const fresh = run(cfg(), 90, 1000);
    press(fresh, 30_999, 85, 90, "NONE");
    press(fresh, 31_000, 85, 90, "HEAL");
    assert.ok(!fresh.set_heal);
    press(fresh, 50_999, 79, 90, "NONE");
    press(fresh, 51_000, 79, 90, "HEAL");
});

test("capAndHealCost", () => {
    const full = run();
    press(full, 0, 100, 95, "NONE");
    press(full, 1, 100, 95, "NONE");
    press(full, 2, 85, 95, "NONE");
    press(full, 3, 85, 95, "HEAL");

    const big = run(cfg(KEEP, true));
    soul(big, 100, 85, 88);
    const small = run();
    press(small, 0, 85, 88, "NONE");
    press(small, 1, 85, 88, "HEAL");

    const rec = run(cfg(RECOVER), 50);
    press(rec, 960_000, 100, 98, "NONE");
    press(rec, 960_001, 100, 98, "NONE");
    press(rec, 960_002, 100, 97, "NONE");
    press(rec, 960_003, 100, 97, "SOUL");
});

test("setShotsAndTiming", () => {
    for (const big of [false, true]) {
        const r = run(cfg(KEEP, big));
        soul(r);
        assert.ok(r.waiting && r.souls === 1);
        press(r, 799, 91, 85, "NONE");
        assert.ok(r.sets === 0);
        press(r, 800, 91, 85, "NONE");
        assert.ok(r.sets === 1);
        press(r, 1099, 91, 85, "NONE");
        assert.ok(r.soul_delay_ms === 1000);
        press(r, 1100, 91, 85, "HEAL");
        assert.ok(r.set_heal);
        assert.ok(r.waiting === !big);
        if (!big) {
            press(r, 2099, 97, 83, "NONE");
            press(r, 2100, 97, 83, "HEAL");
        }
        assert.ok(!r.waiting && r.lone_heals === 0);
        assert.ok(r.last_heal_at === (big ? 1100 : 2100));
        const next = r.last_heal_at + 15_000;
        press(r, next - 1, 100, 80, "NONE");
        press(r, next, 100, 80, "SOUL");
    }
});

test("urgentAndUnknown", () => {
    const r = run();
    soul(r, 100, 76);
    press(r, 200, 62, 85, "HEAL");
    assert.ok(r.unknown === 1 && r.sets === 0);
    press(r, 1199, 60, 83, "NONE");
    press(r, 1200, 60, 83, "HEAL");
    assert.ok(r.unknown === 1);

    const other = run();
    soul(other);
    press(other, 800, 70, 81, "NONE");
    assert.ok(other.unknown === 1 && other.sets === 0);
    press(other, 1100, 70, 81, "HEAL");
    assert.ok(other.unknown === 1);
});

test("expiresAndWaitsForMp", () => {
    const r = run();
    soul(r);
    press(r, 1100, 91, 1, "NONE");
    press(r, 5099, 91, 1, "NONE");
    assert.ok(r.waiting);
    press(r, 5100, 91, 85, "NONE");
    assert.ok(!r.waiting && r.last_heal_at === 0);

    const delayed = run(cfg(KEEP, true));
    soul(delayed);
    press(delayed, 1100, 91, 3, "NONE");
    press(delayed, 2000, 91, 4, "HEAL");
    assert.ok(!delayed.waiting);
});

test("teleport", () => {
    for (const hp of [89, 90, 100]) {
        const r = run();
        soul(r);
        r.teleported();
        press(r, 1100, hp, 85, hp >= 90 ? "NONE" : "HEAL");
        assert.ok(r.waiting === (hp < 90));
    }
    const lone = run();
    press(lone, 0, 60, 80, "NONE");
    press(lone, 1, 60, 80, "HEAL");
    lone.teleported();
    press(lone, 1001, 90, 80, "NONE");
    assert.ok(!lone.waiting);
});

test("twoLoneHeals", () => {
    const r = run();
    press(r, 0, 60, 80, "NONE");
    press(r, 1, 60, 80, "HEAL");
    assert.ok(r.waiting);
    press(r, 1000, 65, 78, "NONE");
    press(r, 1001, 65, 78, "HEAL");
    assert.ok(!r.waiting && r.lone_heals === 2);
    press(r, 2001, 65, 76, "NONE");
    press(r, 16_000, 65, 76, "NONE");
    press(r, 16_001, 65, 76, "HEAL");
    press(r, 17_001, 76, 75, "NONE");
    assert.ok(!r.waiting && r.lone_heals === 3);

    const poor = run();
    press(poor, 0, 50, 1, "NONE");
    press(poor, 1, 50, 1, "NONE");
    press(poor, 2, 50, 2, "NONE");
    press(poor, 3, 50, 2, "HEAL");
    press(poor, 1003, 50, 0, "NONE");
    assert.ok(poor.lone_heals === 1);

    const danger = run();
    press(danger, 0, 3, 100, "NONE");
    press(danger, 1, 3, 100, "NONE");
    press(danger, 2, 4, 100, "NONE");
    press(danger, 3, 4, 100, "HEAL");
});

test("soulRest", () => {
    const r = run(cfg(KEEP, true));
    for (const t of [100, 17_100, 34_100]) {
        soul(r, t);
        press(r, t + 700, 100, 80, "NONE");
        press(r, t + 1000, 100, 80, "HEAL");
    }
    assert.ok(r.souls === 3 && r.sets === 0 && r.unknown === 0);
    assert.ok(r.note() === "소울을 3번 눌러도 HP·MP가 그대로예요. 1분 쉬고 다시 해요 (키 확인)");
    assert.ok(r.note() === null);
    press(r, 55_099, 79, 80, "NONE");
    press(r, 55_100, 79, 80, "HEAL");
    press(r, 94_798, 100, 80, "NONE");
    press(r, 94_799, 100, 80, "NONE");
    press(r, 94_800, 100, 80, "NONE");
    press(r, 94_801, 100, 80, "SOUL");
});

test("stuckAndReset", () => {
    const r = run();
    r.next(0, 50, 1);
    r.next(9999, 50, 1);
    assert.ok(!r.stuck);
    r.next(10_000, 50, 1);
    assert.ok(r.stuck);
    r.next(10_001, 51, 1);
    assert.ok(!r.stuck);
    r.next(11_000, 40, 1);
    r.next(20_000, 40, 2);
    assert.ok(!r.stuck);
    r.next(21_000, 40, 0);
    r.next(30_999, 40, 0);
    assert.ok(!r.stuck);
    r.next(31_000, 40, 0);
    assert.ok(r.stuck);
    r.next(31_001, 76, 0);
    assert.ok(!r.stuck);
});

test("earlyEmpty", () => {
    for (const sec of [0, 67]) {
        const r = run(cfg(DRAIN, false, sec), 100);
        r.next(0, 40, 1);
        r.next(29_999, 40, 1);
        assert.ok(r.note() === null);
        r.next(30_000, 40, 1);
        const note = r.note()!;
        assert.ok(note.includes("MP가 일찍 떨어졌어요"));
        assert.ok(note.includes("84초") === (sec > 0));
        r.next(31_000, 40, 10);
        r.next(32_000, 40, 0);
        r.next(62_000, 40, 0);
        assert.ok(r.note() === null);
    }
    const late = run(cfg(DRAIN));
    late.next(930_000, 40, 0);
    late.next(960_000, 40, 0);
    assert.ok(late.note() === null);
    const keep = run();
    keep.next(0, 40, 0);
    keep.next(30_000, 40, 0);
    assert.ok(keep.note() === null);
});

test("summary", () => {
    const k = run();
    press(k, 0, 100, 90, "NONE");
    press(k, 1, 95, 88, "NONE");
    assert.ok(k.summary() === "유지형 · 소울 + 힐 2번 · MP 90→88% · HP 100→95% · 세트 0번 · 힐만 0번");
    assert.ok(run(cfg(KEEP, true)).summary().includes("익힐 1번"));
});

test("tipBasicBranches", () => {
    for (const goal of [KEEP, RECOVER]) {
        assert.deepEqual(run(cfg(goal)).tip(0), Tip.Off);
        assert.deepEqual(run(cfg(goal, false, 67, false)).tip(0), Tip.Skip("트리플 없음"));
    }
    assert.equal(run(cfg(DRAIN)).tip(599_999).kind, "skip");
    assert.equal(run(cfg(DRAIN, false, 0)).tip(600_000).kind, "skip");

    function finish(start: number, end: number, sec = 67): ComboTip {
        const r = run(cfg(DRAIN, false, sec), start);
        r.next(600_000, 100, end);
        return r.tip(600_000);
    }
    assert.deepEqual(finish(5, 0), Tip.Off);
    assert.deepEqual(finish(90, 90), Tip.Skip("소모를 못 잼"));
    assert.deepEqual(finish(90, 95), Tip.Skip("소모를 못 잼"));
    assert.deepEqual(finish(100, 10), Tip.Keep);
    assert.deepEqual(finish(100, 5), Tip.Keep);
    assert.deepEqual(finish(100, 20), Tip.Sec(56));
    assert.deepEqual(finish(100, 80), Tip.Sec(51));
    assert.deepEqual(finish(100, 11, 1), Tip.Keep);
});

test("tipTimeBranches", () => {
    function timed(mp: number, from: number, to: number): ComboTip {
        const r = run(cfg(DRAIN), 100);
        r.next(0, 100, 80);
        r.next(from, 100, mp);
        r.next(to, 100, 20);
        return r.tip(600_000);
    }
    assert.equal(timed(1, 100_000, 160_000).kind, "skip");
    assert.deepEqual(timed(1, 100_000, 159_999), Tip.Sec(56));
    assert.equal(timed(95, 0, 180_000).kind, "skip");
    assert.deepEqual(timed(95, 0, 179_999), Tip.Sec(56));
    assert.deepEqual(timed(100, 0, 120_000), Tip.Sec(56));

    const r = run(cfg(DRAIN), 100);
    r.next(540_000, 100, 0);
    assert.equal(r.tip(600_000).kind, "skip");
    assert.deepEqual(r.tip(600_000), r.tip(600_000));
});

function measured(count: number, errors = 0, sec = 67): ComboRun {
    const r = run(cfg(DRAIN, false, sec), 100);
    for (let i = 0; i < count; i++) {
        const t = 100 + i * 20_000;
        soul(r, t, 100, 20);
        press(r, t + 1000, i < errors ? 75 : 91, 25, "HEAL");
        press(r, t + 2000, 97, 23, "HEAL");
    }
    return r;
}

test("tipSetBranches", () => {
    const bad = measured(10, 1);
    bad.next(600_000, 100, 20);
    assert.equal(bad.unknown === 1 && bad.tip(600_000).kind, "skip");

    const good = measured(11, 1);
    good.next(600_000, 100, 20);
    assert.equal(good.tip(600_000).kind, "sec");

    const ten = measured(10);
    ten.next(600_000, 100, 10);
    assert.deepEqual(ten.tip(600_000), Tip.Keep);

    const eleven = measured(11);
    eleven.next(600_000, 100, 10);
    assert.deepEqual(eleven.tip(600_000), Tip.Sec(82));

    const upper = measured(20);
    upper.next(600_000, 100, 10);
    assert.deepEqual(upper.tip(600_000), Tip.Sec(83));

    const off = measured(20, 0, 120);
    off.next(600_000, 100, 10);
    assert.deepEqual(off.tip(600_000), Tip.Off);
});

test("tipActualCosts", () => {
    const r = run(cfg(DRAIN), 100);
    soul(r, 100, 100, 80);
    press(r, 1100, 91, 85, "HEAL");
    r.teleported();
    press(r, 2100, 95, 83, "NONE");
    press(r, 20_000, 60, 80, "NONE");
    press(r, 20_001, 60, 80, "HEAL");
    press(r, 21_001, 90, 78, "NONE");
    r.next(600_000, 100, 20);
    assert.ok(r.lone_heals === 1 && r.sets === 1);
    assert.deepEqual(r.tip(600_000), Tip.Sec(59));
});

test("switchingKeepsHealAndActionTimesSeparate", () => {
    const c = { ...cfg(KEEP, false, 67, false), soul_min_hp: 60 }
    const r = new ComboRun(c, 30_000, 1_200_000, 90, 10_000, 29_000);
    assert.ok(r.last_heal_at === 10_000);
    assert.ok(r.last_action_at === 29_000);
    assert.ok(r.next(30_000, 50, 90) === "NONE");
    assert.ok(r.next(43_999, 50, 90) === "NONE");
    assert.ok(r.next(44_000, 50, 90) === "HEAL");
});

function simulate(goal: number, big: boolean, damage: number): number {
    const start = goal === RECOVER ? 50 : goal === KEEP ? 90 : 100;
    const c = cfg(goal, big, 67, goal === DRAIN);
    const r = run(c, start);
    let hp = stats.max_hp;
    let mp = stats.max_mp * start / 100;
    let next = 0;
    let reached = false;
    for (let t = 0; t <= c.hunt_ms; t += 250) {
        if (t > 0) hp = Math.max(0, hp - damage / 4);
        if (c.triple && t >= next) {
            if (mp >= stats.triple_mp) mp -= stats.triple_mp;
            next += c.triple_sec * 1000;
        }
        const hp_pct = Math.trunc(hp * 100 / stats.max_hp);
        const mp_pct = Math.trunc(mp * 100 / stats.max_mp);
        if (mp_pct >= 95) reached = true;
        const act = r.next(t, hp_pct, mp_pct);
        if (act === "SOUL") {
            assert.ok(hp_pct >= c.soul_min_hp);
            hp -= stats.soul_hp;
            mp = Math.min(stats.max_mp, mp + stats.soul_mp);
        } else if (act === "HEAL") {
            const cost = big ? stats.gheal_mp : stats.heal_mp;
            assert.ok(mp >= cost);
            mp -= cost;
            hp = Math.min(stats.max_hp, hp + (big ? 62 : 37));
        }
        if (act !== "NONE") r.did(act, t);
        assert.ok(hp > 0 && mp >= 0);
    }
    if (goal === RECOVER) assert.ok(reached, r.summary());
    return Math.trunc(mp * 100 / stats.max_mp);
}

test("소진형은 귀환할 때 MP가 남지 않을 세트만 쓴다", () => {
    const c: ComboCfg = { ...cfg(DRAIN), stats: { ...stats, max_mp: 100 }, soul_min_hp: 60, hunt_ms: 120_000 };
    function action(mp: number, hp = 100, big = false): ComboAct {
        const r = new ComboRun({ ...c, gheal: big }, 0, c.hunt_ms, 100);
        assert.equal(r.next(0, hp, mp), "NONE");
        return r.next(250, hp, mp);
    }
    assert.equal(action(18), "SOUL");
    assert.equal(action(19), "NONE");
    assert.equal(action(19, 79), "HEAL");
    assert.equal(action(21, 100, true), "SOUL");
    assert.equal(action(22, 100, true), "NONE");
    const r = new ComboRun(c, 0, c.hunt_ms, 100);
    assert.deepEqual([[67_000, 4], [67_250, 4], [67_500, 3], [67_750, 3]]
        .map(([t, mp]) => r.next(t!, 100, mp!)), ["NONE", "NONE", "NONE", "SOUL"]);
});

test("맞지 않으면 소진형은 세트를 쓰지 않는다", () => {
    const c = cfg(DRAIN);
    const r = new ComboRun(c, 0, c.hunt_ms, 100);
    for (let t = 0; t <= c.hunt_ms; t += 250) {
        const shots = Math.trunc(t / 67_000) + 1;
        assert.equal(r.next(t, 100, Math.trunc((296 - shots * 15) * 100 / 296)), "NONE");
    }
    assert.equal(r.last_mp, 8);
});

test("20분을 돌려도 목표대로 끝난다", () => {
    for (const damage of [0, 0.5]) for (const big of [false, true]) {
        const keep = simulate(KEEP, big, damage);
        assert.ok(keep >= 85 && keep <= 95, `유지형 ${keep}`);
        const drain = simulate(DRAIN, big, damage);
        assert.ok(drain >= 0 && drain <= 10, `소진형 ${drain}`);
        simulate(RECOVER, big, damage);
    }
});
