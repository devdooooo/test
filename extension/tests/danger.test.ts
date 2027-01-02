import { test } from "node:test";
import assert from "node:assert/strict";
import { DangerTele, HuntGuard } from "../src/core/danger.ts";
import type { Look } from "../src/core/eyes.ts";

function reading(sequence: number, hp: number | null): Look {
    return {
        at: sequence * 120,
        sequence,
        hp,
        mp: 80,
        zone: "COMBAT",
        zone_seen: true,
        town_combat: false,
        place: null,
        other_place: false,
        ats: true,
        ats_time: true,
        black: 0
    };
}

test("HP 기준은 120ms 이상 이어져야 발동한다", () => {
    const danger = new DangerTele(65, 0);

    assert.equal(danger.feed(0, 65, true), null);
    assert.equal(danger.feed(119, 64, true), null);
    assert.match(danger.feed(120, 63, true) ?? "", /HP/);
    assert.equal(danger.since, 0);
});

test("회복하거나 10% 더 떨어져야 다시 발동한다", () => {
    const danger = new DangerTele(65, 0);

    danger.feed(0, 65, true);
    assert.ok(danger.feed(120, 65, true));
    assert.equal(danger.feed(300, 60, true), null);
    assert.ok(danger.feed(500, 55, true));

    danger.feed(700, 76, true);
    assert.equal(danger.feed(900, 65, true), null);
    assert.ok(danger.feed(1020, 65, true));
});

test("최근 1초 최고 HP에서 급감하면 확인 후 순간이동한다", () => {
    const danger = new DangerTele(0, 10);

    danger.feed(0, 100, true);
    assert.equal(danger.feed(100, 90, true), null);
    assert.equal(danger.feed(200, 89, true), null);
    assert.match(danger.feed(220, 89, true) ?? "", /100% → 89%/);
    assert.equal(danger.since, 100);
});

test("1초 이전의 최고값은 급감 비교에서 뺀다", () => {
    const danger = new DangerTele(0, 10);

    danger.feed(0, 100, true);
    assert.equal(danger.feed(1001, 80, true), null);
    assert.equal(danger.feed(1200, 80, true), null);
});

test("판독 간격이 길 때는 5초까지만 감소를 이어 본다", () => {
    const danger = new DangerTele(65, 0);

    danger.feed(0, 90, true);
    assert.ok(danger.feed(700, 60, true));

    const reset = new DangerTele(65, 0);

    reset.feed(0, 90, true);
    assert.equal(reset.feed(5001, 60, true), null);
});

test("순간이동 금지 중에도 HP 표본은 유지한다", () => {
    const danger = new DangerTele(65, 0);

    danger.feed(0, 65, false);
    assert.equal(danger.feed(120, 65, false), null);
    assert.ok(danger.feed(240, 65, true));
});

test("귀환이 순간이동보다 먼저다", () => {
    const guard = new HuntGuard(35, 2, new DangerTele(65, 10));

    guard.check_hp(0, 100, true);
    assert.equal(guard.check_hp(50, 35, true), null);
    assert.equal(guard.check_hp(150, 30, true), null);

    const urgent = guard.check_hp(170, 30, true);

    assert.equal(urgent?.home, true);
    assert.equal(urgent?.since, 50);
});

test("같은 화면은 두 번 세지 않는다", () => {
    const guard = new HuntGuard(35, 2, new DangerTele(65, 10));

    assert.equal(guard.check(0, reading(1, 30), true), null);
    assert.equal(guard.check(500, reading(1, 30), true), null);
    assert.equal(guard.check(600, reading(2, 30), true)?.home, true);
});

test("HP 0과 null은 위험 입력을 만들지 않는다", () => {
    const guard = new HuntGuard(35, 2, new DangerTele(65, 10));

    guard.check_hp(0, 30, true);
    assert.equal(guard.check_hp(150, 0, true), null);
    assert.equal(guard.check_hp(300, null, true), null);
    assert.equal(guard.check_hp(450, 30, true), null);
});

test("HP 1~3%는 3회와 500ms를 확인한다", () => {
    const guard = new HuntGuard(35, 2, new DangerTele(65, 10));

    assert.equal(guard.check_hp(0, 2, true), null);
    assert.equal(guard.check_hp(200, 1, true), null);
    assert.equal(guard.check_hp(499, 3, true), null);
    assert.equal(guard.check_hp(500, 2, true)?.home, true);
});

test("위험 표본을 초기화하면 이전 판독을 이어 세지 않는다", () => {
    const guard = new HuntGuard(35, 2, new DangerTele(65, 10));

    guard.check_hp(0, 30, true);
    guard.reset_samples();
    assert.equal(guard.check_hp(300, 30, true), null);
});

function fired(hp = 60): DangerTele {
    const danger = new DangerTele(65, 0);

    danger.feed(0, hp, true);
    assert.ok(danger.feed(120, hp, true));
    return danger;
}

test("순간이동 뒤에도 HP가 이어서 줄면 1.5초 뒤 다시 이동한다", () => {
    const danger = fired();
    let again: number | null = null;

    for (let t = 200; t <= 2600 && again === null; t += 100) {
        const why = danger.feed(120 + t, 60 - Math.floor(t / 400), true);

        if (why !== null) {
            again = t;
            assert.match(why, /텔레포트 뒤에도/);
        }
    }

    assert.ok(again !== null && again >= 1500 && again <= 2500);
});

test("순간이동 뒤 HP가 그대로거나 조금 흔들리면 다시 이동하지 않는다", () => {
    const steady = fired();
    const shaking = fired();

    for (let n = 1; n <= 60; n++) {
        assert.equal(steady.feed(120 + n * 100, 60, true), null);
        assert.equal(shaking.feed(120 + n * 100, 60 - n % 3, true), null);
    }
});

test("이동하기 전에 맞은 값과 한 번 튄 값으로는 다시 이동하지 않는다", () => {
    const before = fired();

    for (let n = 1; n <= 40; n++) {
        assert.equal(before.feed(120 + n * 100, n < 5 ? 60 - n : 55, true), null);
    }

    const spike = fired();

    for (let n = 1; n <= 40; n++) {
        assert.equal(spike.feed(120 + n * 100, n === 20 ? 54 : 60, true), null);
    }
});

function soul_guard(delay: number | null = 1000) {
    const guard = new HuntGuard(35, 2, new DangerTele(65, 10));
    const logs: string[] = [];
    let at = 0;
    const feed = (t: number, hp: number) => guard.check_hp(at = t, hp, true);

    for (let t = 0; t <= 400; t += 100) assert.equal(feed(t, 81), null);
    guard.begin_soul(450, delay, (message) => logs.push(message));
    return { guard, logs, feed, now: () => at };
}

test("소울로 깎인 HP는 급감으로 보지 않는다", () => {
    const { feed, logs } = soul_guard();

    // 시험 7 기록: 소울 직후 81% → 71%
    for (let t = 500; t <= 3000; t += 100) assert.equal(feed(t, t < 1700 ? 78 : 69), null, String(t));
    assert.equal(logs.length <= 1, true);

    // 4초가 지나면 원래 기준으로 본다.
    for (let t = 4500; t <= 5000; t += 100) assert.equal(feed(t, 80), null);
    feed(5100, 69);
    feed(5200, 69);
    assert.match(feed(5300, 69)?.why ?? "", /^1초 안에/);
});

test("소울 뒤에도 20% 넘게 깎이거나 귀환 기준이면 바로 피한다", () => {
    const fast = soul_guard();
    for (let t = 500; t <= 1400; t += 100) assert.equal(fast.feed(t, 80), null);
    fast.feed(1500, 58);
    assert.match([1600, 1700].map((t) => fast.feed(t, 58)?.why ?? "").join(), /^,?1초 안에 HP 80% → 58%/);

    const home = soul_guard();
    home.feed(500, 30);
    assert.equal(home.feed(700, 30)?.home, true);
});

test("소울 뒤 힐로 회복할 때까지만 HP 기준을 10% 낮춘다", () => {
    const { guard, feed } = soul_guard();
    for (let t = 500; t <= 1200; t += 100) assert.equal(feed(t, 62), null, String(t));
    guard.soul_heal(1250);
    assert.equal(feed(1300, 62), null);
    // 안 나으면 2초 뒤 원래 기준으로 돌아간다.
    assert.match([2460, 2600, 2700].map((t) => feed(t, 62)?.why ?? "").join(), /기준 65%/);

    const none = soul_guard(null);
    none.feed(500, 62);
    assert.match([650, 800].map((t) => none.feed(t, 62)?.why ?? "").join(), /기준 65%/);
});
