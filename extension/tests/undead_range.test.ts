import assert from "node:assert/strict";
import test from "node:test";
import { pick_undead } from "../src/core/undead.ts";
import {
    MAX_X, MAX_Y, ME_X, ME_Y, MIN_X, MIN_Y, range_px
} from "../src/core/undead_range.ts";
import { EXAMPLES } from "../src/ext/undead_range_view.ts";

import { DEFAULT_TURN_SETTINGS, check_turn_settings } from "../src/core/turn_settings.ts";
import { from_shared, to_buttons, to_shared } from "../src/core/profile_share.ts";
import { check_live_patch } from "../src/ext/live_patch.ts";

test("옛 설정과 잘못된 사정거리는 3배, 공유 코드에서는 기존 값 유지", () => {
    const now = { ...DEFAULT_TURN_SETTINGS, undead_range: 2 };
    assert.equal(DEFAULT_TURN_SETTINGS.undead_range, 3);
    const old = { ...DEFAULT_TURN_SETTINGS, undead_gap_ms: 1250 };
    delete old.undead_range;
    for (const value of [undefined, 0, 4, 5, 1.5, "3"]) {
        const checked = check_turn_settings(value === undefined ? old : { ...old, undead_range: value });
        assert.equal(checked.error, null);
        assert.equal(checked.settings.undead_range, 3);
        assert.equal(checked.settings.undead_gap_ms, 1250);
        const result = from_shared(now, {}, value === undefined ? {} : { pc_undead_range: value });
        assert.equal(result.settings.undead_range, 2);
        assert.deepEqual(result.skipped, value === undefined ? [] : ["턴 언데드 사정거리"]);
    }
});

test("사냥 중 변경과 PC 버튼 공유 왕복", () => {
    for (const undead_range of [1, 2, 3]) {
        const now = { ...DEFAULT_TURN_SETTINGS };
        const { settings, error } = check_live_patch(now, { undead_range }, true);
        assert.equal(error, null);
        assert.equal(settings.undead_range, undead_range);
        const shared = to_shared(settings);
        assert.equal("pc_undead_range" in shared, false);
        assert.equal(to_buttons(settings).pc_undead_range, undead_range);
        assert.equal(from_shared(now, shared, to_buttons(settings)).settings.undead_range, undead_range);
    }
});

test("턴 언데드 중심 좌표와 사정거리 경계", () => {
    assert.deepEqual([ME_X, ME_Y], [720, 390]);
    assert.deepEqual([MIN_X, MAX_X, MIN_Y, MAX_Y], [64, 1376, 80, 768]);
    for (const n of [1, 2, 3]) {
        const radius = n * 108;
        assert.equal(range_px(n), radius);
        for (const distance of [radius - 1, radius, radius + 1]) {
            const spot = { x: ME_X + distance, y: ME_Y, score: 1 };
            assert.equal(pick_undead([spot], [], n), distance <= radius ? spot : null);
        }
    }
});

test("사정거리 그림의 배수별 포함 여부, 표적 순서", () => {
    const spots = EXAMPLES.map(p => ({ ...p, score: 1 }));
    for (const { x, y } of spots) {
        assert.ok(x >= MIN_X && x <= MAX_X && y >= MIN_Y && y <= MAX_Y);
    }
    assert.ok(Math.abs(spots[0].x - ME_X) >= 50 || Math.abs(spots[0].y - ME_Y) >= 70);
    for (const n of [1, 2, 3]) {
        assert.deepEqual(spots.map(p => !!pick_undead([p], [], n)), [true, n === 3, false]);
        assert.equal(pick_undead([...spots].reverse(), [], n), spots[0]);
    }
});
