import test from "node:test";
import assert from "node:assert/strict";

import {
    SPELL_MP_MS,
    TeleSupply
} from "../src/core/tele_supply.ts";

test("두 화면에서 숫자가 없는 것으로 확인하면 마법이다", () => {
    const supply = new TeleSupply();

    assert.equal(supply.kind, "unknown");
    assert.equal(supply.confirm("none"), "spell");
    assert.equal(supply.spell, true);

    supply.cast(1000);

    assert.equal(supply.after_cast("none"), false);
    assert.equal(supply.after_cast("none"), false);
    assert.equal(supply.depleted, false);
});

test("못 읽음과 빈 칸은 마법으로 바꾸지 않는다", () => {
    for (const value of [null, "empty"] as const) {
        const supply = new TeleSupply();

        supply.confirm(value);

        assert.equal(supply.kind, "unknown");
        assert.equal(supply.spell, false);
    }
});

test("한 번이라도 숫자를 본 칸은 마법으로 바꾸지 않는다", () => {
    const supply = new TeleSupply();

    supply.observe_number(14);

    assert.equal(supply.confirm("none"), "scroll");
    assert.equal(supply.spell, false);

    supply.reset_turn();

    assert.equal(supply.confirm("none"), "scroll");
    assert.equal(supply.spell, false);
});

test("마법으로 봤던 칸에 숫자가 나타나면 주문서로 기억한다", () => {
    const supply = new TeleSupply();

    supply.confirm("none");
    supply.observe_number(2);

    assert.equal(supply.kind, "scroll");

    supply.reset_turn();

    assert.equal(supply.confirm("none"), "scroll");
});

test("주문서의 0과 빈 칸은 두 번 이어져야 소진이다", () => {
    for (const first of [0, "empty"] as const) {
        for (const second of [0, "empty"] as const) {
            const supply = new TeleSupply();

            supply.confirm(2);
            supply.cast(1000);

            assert.equal(supply.after_cast(first), false);
            assert.equal(supply.after_cast(second), true);
            assert.equal(supply.depleted, true);
        }
    }
});

test("못 읽음이 끼면 소진 연속 횟수를 다시 센다", () => {
    const supply = new TeleSupply();

    supply.confirm(1);
    supply.cast(1000);

    assert.equal(supply.after_cast("none"), false);
    assert.equal(supply.after_cast(null), false);
    assert.equal(supply.after_cast("none"), false);
    assert.equal(supply.after_cast("empty"), false);
    assert.equal(supply.after_cast(0), true);
});

test("마법 직후 1.5초 안의 MP 감소는 싸움으로 보지 않는다", () => {
    const supply = new TeleSupply();

    supply.confirm("none");
    supply.cast(1000);

    assert.equal(supply.combat_drop(100, 90, 1000), false);
    assert.equal(supply.combat_drop(90, 85, 1500), false);
    assert.equal(supply.combat_drop(85, 80, 1000 + SPELL_MP_MS), false);
    assert.equal(supply.combat_drop(80, 75, 1001 + SPELL_MP_MS), true);
});

test("주문서 순간이동 뒤 MP 감소는 기존처럼 싸움으로 본다", () => {
    const supply = new TeleSupply();

    supply.confirm(14);
    supply.cast(1000);

    assert.equal(supply.combat_drop(100, 95, 1100), true);
    assert.equal(supply.combat_drop(95, 90, 1500), true);
    assert.equal(supply.combat_drop(90, 90, 1600), false);
    assert.equal(supply.combat_drop(null, 85, 1700), false);
});

test("다음 턴에서는 이전 마법 사용 시각을 이어 쓰지 않는다", () => {
    const supply = new TeleSupply();

    supply.confirm("none");
    supply.cast(1000);
    supply.reset_turn();

    assert.equal(supply.spell, true);
    assert.equal(supply.combat_drop(90, 80, 1200), true);
});
