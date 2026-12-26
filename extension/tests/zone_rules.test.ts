import { test } from "node:test";
import assert from "node:assert/strict";
import {
    NormalStay, StrayNormal, TownFight, TeleGate
} from "../src/core/zone_rules.ts";
import type { Look } from "../src/core/eyes.ts";

function reading(at: number, changes: Partial<Look> = {}): Look {
    return {
        at,
        sequence: at,
        hp: 100,
        mp: 100,
        zone: "NORMAL",
        zone_seen: true,
        town_combat: false,
        place: null,
        other_place: false,
        ats: false,
        ats_time: false,
        black: 0,
        ...changes
    };
}

test("실제로 읽은 노멀존 3초", () => {
    const stay = new NormalStay();

    assert.equal(stay.feed(reading(0), 0), false);
    assert.equal(stay.feed(reading(2999), 2999), false);
    assert.equal(stay.feed(reading(3000), 3000), true);

    stay.reset();

    assert.equal(stay.feed(reading(4000, { zone_seen: false }), 4000), false);
    assert.equal(stay.feed(reading(7000), 7000), false);
});

test("ATS 남은시간이 보이면 노멀존 시간을 초기화한다", () => {
    const stay = new NormalStay();

    stay.feed(reading(0), 0);

    assert.equal(stay.feed(reading(3000, { ats: true, ats_time: true }), 3000), false);
    assert.equal(stay.feed(reading(3100), 3100), false);
});

test("설벽 밖 판정은 이름 확인 후 서로 다른 세 화면과 600ms가 필요하다", () => {
    const stray = new StrayNormal();

    const other = (at: number): Look => reading(at, { other_place: true });

    assert.equal(stray.feed(other(0), 0), false);
    stray.feed(reading(100, { zone: "SAFE", place: "INN" }), 100);

    assert.equal(stray.feed(other(200), 200), false);
    assert.equal(stray.feed(other(200), 600), false);
    assert.equal(stray.feed(other(500), 500), false);
    assert.equal(stray.feed(other(800), 800), true);

    stray.start();

    assert.equal(stray.feed(other(1000), 1000), false);
});

test("30분이 지난 이름 판독은 쓰지 않는다", () => {
    const stray = new StrayNormal();

    stray.feed(reading(0, { zone: "SAFE", place: "INN" }), 0);

    for (const at of [1_800_001, 1_800_301, 1_800_601]) {
        assert.equal(stray.feed(reading(at, { other_place: true }), at), false);
    }
});

test("마을 안 전투존은 1초 뒤 확인한다", () => {
    const town = new TownFight();
    const r = reading(0, { zone: "SAFE", town_combat: true });

    assert.equal(town.feed(r, 0), false);
    assert.equal(town.feed(r, 999), false);
    assert.equal(town.feed(r, 1000), true);
    assert.equal(town.feed(reading(1100, { zone: "SAFE" }), 1100), false);
});

test("안전존과 귀환 직후 순간이동을 막는다", () => {
    const gate = new TeleGate();
    const field = reading(0, { zone: "COMBAT" });
    const safe = reading(0, { zone: "SAFE" });
    const unknown = reading(0, { zone: "UNKNOWN" });

    assert.equal(gate.allow(safe, 0), false);
    assert.equal(gate.allow(null, 0), false);
    assert.equal(gate.allow(field, 0), true);

    gate.home(100);

    assert.equal(gate.allow(field, 3099), false);
    assert.equal(gate.allow(field, 3100), true);
    assert.equal(gate.allow(unknown, 3100), false);
    assert.equal(gate.allow(unknown, 10_100), true);
    assert.equal(gate.allow(safe, 20_000), false);
    assert.equal(gate.allow(reading(0, { town_combat: true }), 20_000), false);
    assert.equal(gate.allow(reading(0, { place: "INN" }), 20_000), false);
});
