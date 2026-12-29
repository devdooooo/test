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
