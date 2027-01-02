import assert from "node:assert/strict";
import { test } from "node:test";

import type { Eyes, Look, SlotView } from "../src/core/eyes.ts";
import { TurnSlots } from "../src/core/turn_slots.ts";
import { product_defaults } from "../src/core/turn_settings.ts";

/** 순간이동은 F1 탭 F11, 화살은 F2 탭에 둔 캐릭터 */
function rig() {
    let time = 0;
    let sequence = 1;
    let tab: 1 | 2 | 3 = 1;
    const keys: string[] = [];
    const held: (() => void)[] = [];
    const s = { hold: false, unread: false, field: false, late: false, clears: 0 };
    const look = () => ({ at: time, zone: s.field ? "COMBAT" : undefined, sequence: ++sequence } as Look);
    const view = (): SlotView => ({
        tab: s.unread ? null : tab, slots: Array(8).fill(50) as number[]
    });
    const slots = new TurnSlots({
        settings: { ...product_defaults("ats"), arrow: "F6", arrow_tab: "F2" },
        clock: { now: () => time, wait: async (ms) => { time += ms; } },
        eyes: {
            slots: async () => {
                if (s.late) {
                    s.late = false;
                    time += 3000;
                    return null;
                }
                const seen = view();
                if (s.hold) {
                    s.hold = false;
                    await new Promise<void>((done) => held.push(done));
                }
                return seen;
            }
        } as unknown as Eyes,
        read: async () => look(),
        pause: async (ms) => { time += ms; return look(); },
        key: async (name) => { keys.push(name); tab = Number(name.slice(1)) as 1 | 2 | 3; },
        clear: async () => { s.clears++; s.unread = false; return true; },
        check() {},
        log() {}
    });
    return { slots, keys, held, s, look, tick: (ms: number) => { time += ms; } };
}

test("F2로 바꾼 뒤 늦게 온 F1 판독으로 순간이동 탭이 열려 있다고 보지 않는다", async () => {
    for (const unread of [false, true]) {
        const r = rig();

        await r.slots.prepare("tele", true);
        r.slots.after_tele(1, 0);
        r.tick(200);
        // 순간이동 뒤 개수를 보던 판독이 늦어진다.
        r.s.hold = true;
        r.slots.observe(r.look());
        r.s.unread = unread;
        await r.slots.prepare("arrow", true);
        r.held.forEach((done) => done());
        await new Promise((done) => setTimeout(done, 5));
        r.keys.length = 0;
        await r.slots.prepare("tele", true);
        assert.deepEqual(r.keys, ["F1"], String(unread));
    }
});

test("사냥터에서 탭이 안 보이면 커서를 한 번 치우고 같은 탭을 확인한다", async () => {
    const r = rig();
    r.s.field = r.s.unread = true;
    await r.slots.prepare("arrow");
    assert.equal(r.s.clears, 1);
    assert.deepEqual(r.keys, ["F2"]);
});

test("사냥터에서 탭 판독이 늦으면 커서를 치우지 않고 다시 확인한다", async () => {
    const r = rig();
    r.s.field = r.s.late = true;
    await r.slots.prepare("arrow");
    assert.equal(r.s.clears, 0);
    assert.deepEqual(r.keys, ["F2"]);
});

test("밖에서 탭을 누르면 아는 탭을 지운다", async () => {
    const r = rig();

    await r.slots.prepare("tele", true);
    r.keys.length = 0;
    await r.slots.prepare("tele", true);
    assert.deepEqual(r.keys, []);
    r.slots.forget();
    await r.slots.prepare("tele", true);
    assert.deepEqual(r.keys, ["F1"]);
});

test("화살 수량도 250ms 뒤에 온 같은 요청의 답을 쓴다", async () => {
    const r = rig();
    await r.slots.prepare("arrow", true);
    r.s.hold = true;
    const answer = r.slots.arrow_count();
    r.tick(700);
    assert.equal(r.held.length, 1);
    r.held[0]!();
    assert.equal(await answer, 50);
    assert.deepEqual(r.keys, ["F2"]);
});
