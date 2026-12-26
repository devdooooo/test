import test from "node:test";
import assert from "node:assert/strict";
import { halt_beeps } from "../src/core/halt_sound.ts";
import type { SoundHalt } from "../src/core/halt_sound.ts";

const emergency: SoundHalt = {
    kind: "emergency",
    at: 10000
};

const automatic: SoundHalt = {
    kind: "auto",
    at: 12000
};

test("창을 처음 열었을 때 이미 있던 정지는 울리지 않는다", () => {
    assert.equal(halt_beeps(undefined, emergency, true), 0);
    assert.equal(halt_beeps(undefined, automatic, true), 0);
    assert.equal(halt_beeps(undefined, null, true), 0);
});

test("처음 상태를 받은 뒤 새 긴급 정지는 한 번 울린다", () => {
    assert.equal(halt_beeps(null, emergency, true), 1);
    assert.equal(halt_beeps(9000, emergency, true), 1);
});

test("새 자동 정지는 세 번 울린다", () => {
    assert.equal(halt_beeps(null, automatic, true), 3);
    assert.equal(halt_beeps(emergency.at, automatic, true), 3);
});

test("같은 정지 상태를 반복해서 받아도 다시 울리지 않는다", () => {
    for (let i = 0; i < 20; i++) {
        assert.equal(halt_beeps(emergency.at, emergency, true), 0);
        assert.equal(halt_beeps(automatic.at, automatic, true), 0);
    }
});

test("뒤늦게 도착한 이전 정지는 울리지 않는다", () => {
    assert.equal(halt_beeps(automatic.at, emergency, true), 0);
});

test("소리를 끄면 긴급 정지와 자동 정지 모두 울리지 않는다", () => {
    assert.equal(halt_beeps(null, emergency, false), 0);
    assert.equal(halt_beeps(emergency.at, automatic, false), 0);
});

test("정지 기록이 사라지거나 같은 기록을 다시 받아도 조용하다", () => {
    assert.equal(halt_beeps(emergency.at, null, true), 0);
    assert.equal(halt_beeps(emergency.at, emergency, true), 0);
    assert.equal(halt_beeps(emergency.at, automatic, true), 3);
});

test("같은 종류라도 새 시각의 정지는 다시 울린다", () => {
    assert.equal(halt_beeps(emergency.at, {
        ...emergency,
        at: emergency.at + 1
    }, true), 1);

    assert.equal(halt_beeps(automatic.at, {
        ...automatic,
        at: automatic.at + 1
    }, true), 3);
});

test("잘못된 정지 시각에는 울리지 않는다", () => {
    for (const at of [0, -1, NaN, Infinity, 100.5]) {
        assert.equal(halt_beeps(null, {
            kind: "auto",
            at
        }, true), 0);
    }
});
