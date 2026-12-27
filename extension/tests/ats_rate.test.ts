import test from "node:test";
import assert from "node:assert/strict";
import { AtsRate, field_light } from "../src/core/ats_rate.ts";
import { UndeadHunt } from "../src/core/undead_hunt.ts";
import type { Look } from "../src/core/eyes.ts";

function sample(pct: number, glow = 0) {
    return { exp: { level: 40, pct }, light: [glow, ...Array(31).fill(0)] };
}

test("ATS 단독 사냥에서 반복된 MP 감소 후 판정하며 입력은 보내지 않는다", async () => {
    let time = 0;
    let pct = 10;
    const forbidden = async (): Promise<never> => { throw new Error("입력 금지"); };
    const hunt = new UndeadHunt({
        now: () => time, enabled: () => false, due: () => false, gap: () => 1000,
        passive: async () => sample(pct), read: forbidden, prepare: forbidden, pause: forbidden,
        find: forbidden, press: forbidden, click: forbidden
    });
    for (const [mp, exp] of [[90, 10], [87, 10.01], [87, 10.01], [83, 10.01], [83, 10.01]] as const) {
        pct = exp;
        await hunt.observe_ats({ mp, hp: 90, ats: true, zone: "COMBAT" } as Look);
        time += 500;
    }
    assert.deepEqual(hunt.finish(time), { end: 2500, auto: 2, flashes: 0, tries: 2, hit: 1, miss: 1, up: 1, same: 1 });
    assert.equal(hunt.finish(time), null);
});

test("텔레포트, 단발 소모, 수치 오류와 판독 불가는 제외한다", () => {
    const r = new AtsRate();
    r.observe(0, 90, sample(10));
    r.interrupt(200);
    r.observe(500, 86, sample(10.01));
    r.observe(2000, 86, sample(10.01));
    r.observe(2500, 70, sample(10.02));
    r.observe(3000, 66, sample(10.03));
    r.observe(3500, 66, sample(10.03));
    r.observe(4000, 62, sample(20));
    r.observe(4500, 62, sample(20));
    r.observe(5000, 58, { exp: null, light: [] });
    assert.equal(r.combine(null, 5100), null);
});

test("타격광과 경험치가 충돌하면 실패로 세지 않는다", () => {
    const r = new AtsRate();
    r.observe(0, 90, sample(10));
    r.observe(500, 87, sample(10, 18));
    r.observe(1000, 87, sample(10));
    r.observe(1500, 84, sample(10.02, 16));
    r.observe(2000, 84, sample(10.02));
    r.observe(2500, 81, sample(10.02));
    r.observe(3000, 81, sample(10.02));
    assert.deepEqual(r.combine(null, 3000), { end: 3000, tries: 2, auto: 2, flashes: 1, hit: 1, miss: 1, up: 1, same: 1 });
});

test("타격광은 게임 내부만 읽는다", () => {
    const data = new Uint8Array(1440 * 1080 * 4);
    for (const y of [0, 100, 104, 960]) data.set([240, 220, 50, 255], (y * 1440 + 120) * 4);
    const grid = field_light({ width: 1440, height: 1080, channels: 4, data });
    assert.equal(grid.length, 32);
    assert.equal(grid.reduce((x, y) => x + y), 2);
});
