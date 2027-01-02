import { readFileSync } from "node:fs";
import { SlotIdentity } from "../src/core/slot_identity.ts";
import { pgm } from "../src/core/pixels.ts";
import { TurnSlots } from "../src/core/turn_slots.ts";
import test from "node:test";
import assert from "node:assert/strict";
import { judge, valid_icon, target } from "../src/core/slot_check.ts";
import type { Sample } from "../src/core/slot_check.ts";
import { Supply } from "../src/core/supply.ts";
import type { StockAction, SupplyIo } from "../src/core/supply.ts";
import { DEFAULT_TURN_SETTINGS } from "../src/core/turn_settings.ts";
import type { Eyes, Look, SlotView } from "../src/core/eyes.ts";
import type { SlotValue } from "../src/core/slots.ts";
import { stop_why } from "../src/core/stop_why.ts";
import type { Bought, Goods } from "../src/core/shop.ts";

const WANT = { tele: "TP", home: "RET", scroll: "TELE" } as const;

interface Cell { id: string | null; value: SlotValue }

function sample(at: number, id: string | null, value: SlotValue, more: Partial<Sample> = {}): Sample {
    return { id, value, at, sequence: at + 1, score: 0.9, tp: 0.1, ret: 0.1, cell: 7, cleared: false, ...more };
}

function fixture() {
    const settings = {
        ...DEFAULT_TURN_SETTINGS, tele_magic: false,
        tele: "F11" as const, home: "F12" as const, scroll: "F6" as const,
        talk: "F8" as const, route: "TALK" as const,
        tele_tab: "F3" as "F1" | "F2" | "F3", home_tab: "F1" as const, scroll_tab: "F2" as const,
        buy_tele: true, buy_home: true, buy_scroll: true,
        tele_min: 5, tele_keep: 20, home_min: 5, home_keep: 20, scroll_min: 5, scroll_keep: 20
    };
    const cells: Record<StockAction, Cell> = {
        tele: { id: "TP", value: 10 }, home: { id: "RET", value: 10 }, scroll: { id: "TELE", value: 10 }
    };
    const memory = new Map<StockAction, string>();
    const s = {
        time: 0, tab: 1 as 1 | 2 | 3, cells, memory, refuge: 0,
        calls: [] as Goods[], warnings: [] as string[], logs: [] as string[],
        result: "OK" as Bought,
        bought: (action: StockAction, want: number) => {
            const now = cells[action].value;
            cells[action] = { id: WANT[action], value: (typeof now === "number" ? now : now === "none" ? 1 : 0) + want };
        }
    };
    const look = () => ({ at: s.time, sequence: s.time + 1, zone: "SAFE" }) as Look;
    const io: SupplyIo = {
        icons: true,
        warn: (m) => { s.warnings.push(m); },
        memory: {
            get: async (a) => memory.get(a) ?? null,
            set: async (a, v) => { if (v === null) memory.delete(a); else memory.set(a, v); }
        },
        settings: () => settings,
        prepare: async (a) => { s.tab = Number(settings[`${a}_tab`].slice(1)) as 1 | 2 | 3; },
        read: async () => look(),
        pause: async (ms) => { s.time += ms; return look(); },
        slots: async (cell) => {
            const view: SlotView = { tab: s.tab, slots: Array(8).fill("empty"), ranges: Array(8).fill({ lo: 0, hi: 0 }) };
            for (const a of ["tele", "home", "scroll"] as const) {
                const t = target(settings, a);
                if (Math.floor(t.cell / 8) + 1 !== s.tab) continue;
                const { id, value } = cells[a];
                const n = value === "empty" ? 0 : value;
                view.slots[t.cell % 8] = value;
                view.ranges![t.cell % 8] = typeof n === "number" ? { lo: n, hi: n } : null;
                if (cell === t.cell) view.icon = sample(s.time, id, value, { cell }) as never;
            }
            if (view.icon) {
                const { id, score, tp, ret, sequence, at, cell: c } = view.icon;
                view.icon = { id, score, tp, ret, sequence, at, cell: c };
            }
            return view;
        },
        status: () => {},
        log: (m) => { s.logs.push(m); },
        clear: async () => {},
        shop: {
            buy: async (goods, want) => {
                s.calls.push(goods);
                const action = goods === "row_tp" ? "tele" : goods === "shop_row" ? "scroll" : "home";
                if (s.result !== "RETRY") s.bought(action, want);
                return { result: s.result, actual: want, mode: 0 };
            },
            refuge: async () => { s.refuge++; return true; }
        }
    };
    const turn_slots = () => new TurnSlots({
        ...io, settings, check() {},
        key: async tab => { s.tab = Number(tab.slice(1)) as 1 | 2 | 3; },
        clock: { now: () => s.time, wait: async ms => { s.time += ms; } },
        eyes: {
            slots: async (_ms?: number, _spell?: number, cell?: number) => {
                const view = await io.slots(cell);
                // 점검 대상 외에는 마법과 열쇠 등 수량 없는 칸으로 채운다.
                for (let i = 0; i < 8; i++) {
                    if (![1, 6, 7].includes(i)) view.slots[i] = "none";
                }
                return view;
            }
        } as Eyes
    });
    return { settings, s, io, turn_slots, supply: () => new Supply(io) };
}

const only = (f: ReturnType<typeof fixture>, action: StockAction) => {
    for (const a of ["tele", "home", "scroll"] as const) f.settings[`buy_${a}`] = a === action;
};

test("판정: 맞음, 빈 칸, 다른 물건, 애매함", () => {
    assert.equal(judge([sample(0, null, null), sample(500, "RET", 3)], "RET", true).kind, "OK");
    assert.equal(judge([sample(0, null, "empty"), sample(500, null, "empty")], "RET", true).kind, "UNSURE");
    assert.equal(judge([sample(0, null, "empty"), sample(1000, null, "empty")], "RET", true).kind, "EMPTY");
    assert.equal(judge([sample(0, "TALK", "none")], "RET", true).kind, "UNSURE");
    assert.equal(judge([sample(0, "TALK", "none"), sample(0, "TALK", "none")], "RET", true).kind, "UNSURE");
    assert.equal(judge([sample(0, "TALK", "none"), sample(500, "TALK", "none")], "RET", true).kind, "WRONG");
    // 재사용 대기로 어두워진 마법은 모양이 남아 빈 칸이 아니다.
    assert.equal(judge([sample(0, "MEDI", "empty"), sample(1000, "MEDI", "empty")], "RET", true).kind, "WRONG");
    const odd = [0, 500, 1000].map((at) => sample(at, null, "none", { cleared: true }));
    assert.equal(judge(odd, "RET", true).kind, "WRONG");
    assert.equal(judge(odd.map((v) => ({ ...v, cleared: false })), "RET", true).kind, "UNSURE");
    assert.equal(judge(odd.map((v) => ({ ...v, ret: 0.7 })), "RET", true).kind, "UNSURE");
});

test("순간이동 칸의 마법은 정상이고 축순은 자동 구매가 꺼졌을 때만 정상이다", () => {
    const two = (id: string) => [sample(0, id, 5), sample(500, id, 5)];
    assert.equal(judge(two("TELEPORT"), "TP", true).kind, "OK");
    assert.equal(judge(two("TELE"), "TP", false).kind, "OK");
    assert.equal(judge(two("TELE"), "TP", true).kind, "WRONG");
});

test("그림 응답은 칸과 탭이 맞을 때만 받는다", () => {
    const icon = { id: "RET", score: 0.9, tp: 0.7, ret: 0.9, sequence: 1, at: 1, cell: 7 };
    assert.equal(valid_icon(icon, 1), true);
    assert.equal(valid_icon(icon, 2), false);
    assert.equal(valid_icon({ ...icon, id: "이상함" }, 1), false);
    assert.equal(valid_icon({ ...icon, extra: 1 }, 1), false);
    assert.equal(valid_icon(null, 1), false);
});

test("빈 칸은 멈추지 않고 사서 채우고 계속한다", async () => {
    for (const action of ["tele", "home", "scroll"] as const) {
        const f = fixture();
        f.s.cells[action] = { id: null, value: "empty" };
        await f.supply().run();
        assert.equal(f.s.calls.length, 1, action);
        assert.equal(f.s.cells[action].value, 20);
        assert.deepEqual(f.s.warnings, []);
        assert.equal(f.s.memory.size, 0);
    }
});

test("다른 물건이면 모든 물건을 사기 전에 멈춘다", async () => {
    const f = fixture();
    f.s.cells.tele = { id: null, value: "empty" };
    f.s.cells.scroll = { id: "TALK", value: "none" };
    await assert.rejects(f.supply().run(), (e: Error) => {
        assert.match(e.message, /F2 탭 F6 칸에 축순이 없어요\. '말하는 두루마리' 칸이에요/);
        assert.equal(stop_why(e.message).title, "단축키 설정 문제");
        return true;
    });
    assert.deepEqual(f.s.calls, []);
});

test("애매하면 사지 않고 한 번만 알리고, 빈 칸이 되면 다시 산다", async () => {
    const f = fixture();
    f.s.cells.home = { id: null, value: 2 };
    const supply = f.supply();
    await supply.run();
    await supply.run();
    assert.deepEqual(f.s.calls, []);
    assert.equal(f.s.warnings.length, 1);
    f.s.cells.home = { id: null, value: "empty" };
    await supply.run();
    assert.deepEqual(f.s.calls, ["row_ret"]);
});

test("산 물건이 늦게 나타나도 기다린다", async () => {
    const f = fixture();
    only(f, "home");
    f.s.cells.home = { id: null, value: "empty" };
    const slots = f.io.slots;
    let bought = Infinity;
    f.s.bought = () => { bought = f.s.time; };
    f.io.slots = async (cell) => {
        if (f.s.time > bought + 3000) f.s.cells.home = { id: "RET", value: 20 };
        return slots(cell);
    };
    await f.supply().run();
    assert.deepEqual(f.s.calls, ["row_ret"]);
});

test("산 뒤 빈 칸이면 멈추고, 다시 시작해도 사지 않는다", async () => {
    const f = fixture();
    only(f, "tele");
    f.s.cells.tele = { id: null, value: "empty" };
    f.s.bought = () => {};
    await assert.rejects(f.supply().run(), /순간이동 주문서를 샀는데 F3 탭 F11 칸에 안 보여요/);
    assert.equal(f.s.memory.size, 1);

    await assert.rejects(f.supply().run(), /지난번에 산 순간이동 주문서가 F3 탭 F11 칸에 아직 없어요/);
    assert.equal(f.s.calls.length, 1);

    // 칸을 채우면 기억을 지우고 계속한다.
    f.s.cells.tele = { id: "TP", value: 20 };
    await f.supply().run();
    assert.equal(f.s.memory.size, 0);
    assert.equal(f.s.calls.length, 1);
});

test("다시 시작할 때 칸을 바꾸거나 혈맹 귀환으로 바꾸면 산다", async () => {
    const f = fixture();
    only(f, "home");
    f.s.cells.home = { id: null, value: "empty" };
    f.s.memory.set("home", target(f.settings, "home").key);
    f.settings.home_clan = !f.settings.home_clan;
    await f.supply().run();
    assert.equal(f.s.calls.length, 1);

    const g = fixture();
    only(g, "tele");
    g.s.cells.tele = { id: null, value: "empty" };
    g.s.memory.set("tele", target(g.settings, "tele").key);
    g.settings.tele_tab = "F1";
    await g.supply().run();
    assert.equal(g.s.calls.length, 1);
});

test("저장값이 이상하면 없는 것으로 본다", async () => {
    const f = fixture();
    only(f, "tele");
    f.s.cells.tele = { id: null, value: "empty" };
    f.s.memory.set("tele", "이상한 값");
    await f.supply().run();
    assert.equal(f.s.calls.length, 1);
    assert.equal(f.s.memory.size, 0);
});

test("자동 구매를 끈 빈 칸은 기억이 있어도 멈추지 않는다", async () => {
    const f = fixture();
    f.settings.buy_home = false;
    f.s.cells.home = { id: null, value: "empty" };
    f.s.memory.set("home", target(f.settings, "home").key);
    await f.supply().run();
    assert.deepEqual(f.s.calls, []);
});

test("결제 결과를 모르면 멈추지만 다음 구매를 막지 않는다", async () => {
    const f = fixture();
    only(f, "tele");
    f.s.cells.tele = { id: null, value: "empty" };
    f.s.result = "UNSURE";
    f.s.bought = () => {};
    await assert.rejects(f.supply().run(), /사려고 했는데/);
    assert.equal(f.s.memory.size, 0);
});

test("산 뒤 다른 물건이면 멈추고, 축순은 여관으로 간 뒤 멈춘다", async () => {
    const f = fixture();
    only(f, "scroll");
    f.s.cells.scroll = { id: "TELE", value: 2 };
    f.s.bought = () => { f.s.cells.scroll = { id: "TALK", value: "none" }; };
    await assert.rejects(f.supply().run(), /축순을 샀는데 F2 탭 F6 칸에 안 보여요\. '말하는 두루마리' 칸/);
    assert.equal(f.s.refuge, 1);
    assert.equal(f.s.memory.size, 0);
});

test("개수는 늘었는데 그림만 흐리면 계속한다", async () => {
    const f = fixture();
    only(f, "home");
    f.s.cells.home = { id: "RET", value: 2 };
    f.s.bought = (a, want) => { f.s.cells[a] = { id: null, value: 2 + want }; };
    await f.supply().run();
    assert.equal(f.s.calls.length, 1);
    assert.ok(f.s.logs.some((m) => m.includes("그림이 흐려요")));
});

test("PC방에서는 축순을, 마법이면 순간이동을 확인하지 않는다", async () => {
    const f = fixture();
    f.settings.tele_magic = true;
    (f.settings as { route: string }).route = "PC";
    f.s.cells.tele = f.s.cells.scroll = { id: "TALK", value: "none" };
    await f.supply().run();
    assert.deepEqual(f.s.calls, []);
});

for (const a of ["tele", "home", "scroll"] as const) {
    test(a + " 한 장이면 19개만 산다", async () => {
        const f = fixture();
        only(f, a);
        f.s.cells[a].value = "none";
        f.s.bought = (action, want) => {
            assert.equal(want, 19);
            f.s.cells[action].value = 20;
        };
        await f.supply().run();
        assert.equal(f.s.calls.length, 1);
    });
}

for (const a of ["tele", "home", "scroll"] as const) {
    for (const mode of ["숫자", "범위", "한 장", "빈 칸", "다른 물건", "불확실", "영"] as const) {
        test(a + " " + mode + " 출발과 현장 점검 및 구매", async () => {
            const f = fixture();
            only(f, a);
            const value = mode === "숫자" || mode === "다른 물건" ? 10 : mode === "한 장" ? "none"
                : mode === "빈 칸" ? "empty" : mode === "영" ? 0 : null;
            f.s.cells[a] = { value, id: mode === "다른 물건" ? "TALK"
                : mode === "불확실" || mode === "빈 칸" ? null : WANT[a] };
            const t = target(f.settings, a);
            const read = f.io.slots;
            f.io.slots = async cell => {
                const v = await read(cell);
                if (cell === t.cell && mode === "범위") v.ranges![cell % 8] = { lo: 86, hi: 99999 };
                return v;
            };
            const slots = f.turn_slots();
            await f.io.prepare(a);
            for (const departure of [true, false]) {
                const check = departure ? slots.departure() : a === "scroll" ? slots.scroll() : slots.field_start();
                // 현장에서는 귀환 칸을 못 읽었거나 그림이 달라도 사냥을 막지 않는다.
                const field_home = !departure && a === "home" && ["다른 물건", "불확실"].includes(mode);
                if (field_home || ["숫자", "범위", "한 장"].includes(mode)) await check;
                else await assert.rejects(check);
            }
            if (mode === "다른 물건") await assert.rejects(f.supply().run());
            else {
                await f.supply().run();
                assert.equal(f.s.calls.length, ["한 장", "빈 칸", "영"].includes(mode) ? 1 : 0);
            }
        });
    }
}

test("순간이동 자동 구매를 끄면 그 칸의 축순도 쓴다", async () => {
    for (const buy of [false, true]) for (const value of [10, "none", 0] as const) {
        const f = fixture();
        only(f, "tele");
        f.settings.buy_tele = buy;
        f.s.cells.tele = { id: "TELE", value };
        await f.io.prepare("tele");
        const check = f.turn_slots().departure();
        if (buy || value === 0) await assert.rejects(check);
        else await check;
    }
});

test("실제 주문서 그림의 한두 픽셀 이동", () => {
    const glow = readFileSync("static/reader/slot_glow.pgm");
    const reader = new SlotIdentity(readFileSync("static/reader/slot_icons.ppm"), glow);
    const g = pgm(glow);
    for (const blessed of [false, true]) for (const dx of [-2, -1, 1, 2]) {
        const icon = reader.read((x, y, w, h) => Uint32Array.from({ length: w*h }, (_, i) => {
            const u = x + i%w - 1139 - dx;
            const v = y + Math.floor(i/w) - 876 + dx;
            if (blessed && u >= 0 && u < 70 && v >= 0 && v < 44 && g.v[3080+v*70+u]! > 128) return 0x919191;
            return u >= 0 && u < 70 && v >= 0 && v < 44 ? g.v[v*70+u]! * 0x010101 : 0;
        }), 0);
        assert.equal(icon.id, blessed ? "TELE" : "TP", JSON.stringify(icon));
    }
});

test("어두워진 마법 그림은 빈 칸 판독보다 우선하되 실제 빈 칸과 0은 거절", async () => {
    for (const value of ["empty", "none", 0] as const) {
        const f = fixture();
        await f.io.prepare("tele");
        f.s.cells.tele = { id: "TELEPORT", value };
        const slots = f.turn_slots();
        if (value === 0) await assert.rejects(slots.field_start());
        else {
            await slots.field_start();
            assert.equal(slots["supply"].spell, true);
        }
        f.s.cells.tele = { id: null, value: "empty" };
        await assert.rejects(slots.field_start());
    }
});

test("순간이동 마법은 구매와 출발 때 수량 미확인으로 안내하지 않는다", async () => {
    const f = fixture();
    only(f, "tele");
    f.s.cells.tele = { id: "TELEPORT", value: "none" };
    const supply = f.supply();
    await supply.run();
    await supply.run();
    assert.ok(!f.s.logs.some(line => line.includes("개수를 확실히")));
    assert.equal(f.s.calls.length, 0);
    assert.ok(f.s.logs.some(line => line.includes("마법이라 개수가 없어요")));
    f.s.logs.length = 0;
    await f.turn_slots().field_start();
    assert.ok(f.s.logs.some(line => line.includes("마법이라 개수가 없어요")));
    assert.ok(!f.s.logs.some(line => line.includes("순간이동 주문서") && line.includes("수량 미확인")));
});
