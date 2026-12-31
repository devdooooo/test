import assert from "node:assert/strict";
import test from "node:test";
import { UndeadHunt } from "../src/core/undead_hunt.ts";
import type { Look } from "../src/core/eyes.ts";

const inner = [[720,315], [780,358], [828,390], [780,422], [720,465], [660,422], [612,390], [660,358]];
const outer_a = [[720,282], [828,336], [936,390], [828,444], [720,498], [612,444], [504,390], [612,336]];
const outer_b = [[774,309], [882,363], [882,417], [774,471], [666,471], [558,417], [558,363], [666,309]];

function fixture() {
    const r = { hp: 100, mp: 95, ats: true, town_combat: false, zone: "COMBAT", place: null } as Look;
    const state = {
        time: 0, gap: 500, ring: 1, due: false, enabled: true, press: true,
        cooldown: false as boolean | null, after: () => {}, keys: 0, clicks: [] as number[][]
    };
    const hunt = new UndeadHunt({
        now: () => state.time,
        gap: () => state.gap,
        range: () => state.ring,
        enabled: () => state.enabled,
        due: () => state.due,
        read: async () => r,
        useCooldown: true,
        passive: async () => ({ cooldown: state.cooldown, exp: null, light: [] }),
        prepare: async () => {},
        press: async () => {
            if (state.press) state.keys++;
            return state.press;
        },
        pause: async ms => {
            assert.equal(ms, 100);
            state.time += ms;
            state.after();
            return r;
        },
        click: async p => { state.clicks.push([p.x, p.y]); }
    });
    return { hunt, r, state };
}

test("1범위 반복, 변경 즉시 2범위 두 바퀴, 새 사냥과 빈 자리 통계", async () => {
    const { hunt, state } = fixture();
    for (let i = 0; i < 43; i++) {
        if (i === 10) {
            state.ring = 2;
            state.gap = 300;
        }
        state.time += hunt.delay();
        assert.ok(await hunt.step());
        if (i === 10) assert.equal(state.time, 4900);
    }
    assert.deepEqual(state.clicks, [...inner, ...inner.slice(0, 2), ...inner, ...outer_a, ...inner, ...outer_b, inner[0]]);
    assert.equal(hunt.finish(state.time), null);
    hunt.reset();
    assert.ok(await hunt.step());
    assert.deepEqual(state.clicks.at(-1), inner[0]);
});

test("대기 중 키와 클릭 금지, 판독 불명은 진행, 키 실패는 자리 유지", async () => {
    const { hunt, state, r } = fixture();
    state.cooldown = true;
    assert.equal(await hunt.step(), false);
    assert.equal(state.keys, 0);
    state.cooldown = null;
    await hunt.observe_ats(r);
    state.press = false;
    assert.equal(await hunt.step(), false);
    assert.deepEqual(state.clicks, []);
    state.press = true;
    assert.ok(await hunt.step());
    assert.deepEqual(state.clicks, [inner[0]]);
});

test("키 뒤 조건이 깨지면 클릭하지 않고 다음 키에서 같은 자리를 누른다", async () => {
    for (const patch of [{ hp: 2 }, { hp: null }, { mp: null }, { ats: false },
        { town_combat: true }, { zone: "SAFE" }, { place: "INN" }, { due: true }, { enabled: false }]) {
        const { hunt, state, r } = fixture();
        state.after = () => Object.assign("due" in patch || "enabled" in patch ? state : r, patch);
        const original = { ...r };
        assert.equal(await hunt.step(), false);
        assert.equal(state.keys, 1);
        assert.deepEqual(state.clicks, []);
        Object.assign(r, original);
        Object.assign(state, { after: () => {}, enabled: true, due: false, time: 500 });
        assert.ok(await hunt.step());
        assert.deepEqual(state.clicks, [inner[0]]);
    }
});
