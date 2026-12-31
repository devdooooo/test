import assert from "node:assert/strict";
import test from "node:test";
import { DEFAULT_TURN_SETTINGS, check_turn_settings } from "../src/core/turn_settings.ts";
import { from_shared, to_shared } from "../src/core/profile_share.ts";
import { check_live_patch } from "../src/ext/live_patch.ts";

test("옛 사정거리와 간격은 무시하고 단축키와 사용 여부는 유지한다", () => {
    const { settings } = check_turn_settings({
        undead_on: true, undead: "F5", undead_range: 3, undead_gap_ms: 1000
    });
    assert.equal(settings.undead_ring, 1);
    assert.equal(settings.undead_spin_ms, 500);
    assert.equal(settings.undead_on, true);
    assert.equal(settings.undead, "F5");
});

test("사냥 중 변경과 공유 왕복, 빠지거나 잘못된 값은 현재 값 유지", () => {
    const now = { ...DEFAULT_TURN_SETTINGS };
    const { settings, error } = check_live_patch(now, { undead_ring: 2, undead_spin_ms: 300 }, true);
    assert.equal(error, null);
    const shared = to_shared(settings);
    assert.equal(shared.undeadRing, 2);
    assert.equal(shared.undeadSpinMs, 300);
    assert.ok(!("undeadRange" in shared || "tuGapMs" in shared));
    for (const result of [from_shared(now, shared), from_shared(settings, {}),
        from_shared(settings, { undeadRange: 1, tuGapMs: 800 }),
        from_shared(settings, { undeadRing: 3, undeadSpinMs: 299 })]) {
        assert.equal(result.settings.undead_ring, 2);
        assert.equal(result.settings.undead_spin_ms, 300);
    }
});
