import assert from "node:assert/strict";
import test from "node:test";
import { pick_undead } from "../src/core/undead.ts";
import {
    MAX_X, MAX_Y, ME_X, ME_Y, MIN_X, MIN_Y, RANGE
} from "../src/core/undead_range.ts";
import { EXAMPLES } from "../src/ext/undead_range_view.ts";

test("턴 언데드 중심 좌표와 사정거리 경계", () => {
    assert.deepEqual([ME_X, ME_Y, RANGE], [720, 390, 540]);
    assert.deepEqual([MIN_X, MAX_X, MIN_Y, MAX_Y], [64, 1376, 80, 768]);
    for (const distance of [539, 540, 541]) {
        const spot = { x: ME_X + distance, y: ME_Y, score: 1 };
        assert.equal(pick_undead([spot], []), distance <= 540 ? spot : null);
    }
});

test("사정거리 그림의 안쪽 두 마리와 바깥 한 마리, 표적 순서", () => {
    const spots = EXAMPLES.map(p => ({ ...p, score: 1 }));
    for (const { x, y } of spots) {
        assert.ok(x >= MIN_X && x <= MAX_X && y >= MIN_Y && y <= MAX_Y);
    }
    assert.deepEqual(spots.map(p => !!pick_undead([p], [])), [true, true, false]);
    assert.equal(pick_undead([...spots].reverse(), []), spots[0]);
});
