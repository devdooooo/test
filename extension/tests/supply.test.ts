import { HuntRunner } from "../src/ext/hunt_runner.ts";
import { BLOCK, InputBlocked } from "../src/core/guard.ts";
import test from "node:test";
import assert from "node:assert/strict";
import {
    Supply, arrow_goal, arrow_threshold, stock_need, stock_range
} from "../src/core/supply.ts";
import type { SupplyIo } from "../src/core/supply.ts";
import type { Goods } from "../src/core/shop.ts";
import type { Look, SlotRange } from "../src/core/eyes.ts";
import { DEFAULT_TURN_SETTINGS } from "../src/core/turn_settings.ts";

function fixture() {
    const settings = {
        ...DEFAULT_TURN_SETTINGS,
        tele_magic: false,
        tele_tab: "F3" as const,
        home_tab: "F1" as const,
        scroll_tab: "F2" as const
    };

    const s = {
        time: 0,
        tab: 1 as 1 | 2 | 3,
        calls: [] as { goods: Goods; want: number }[],
        stock: {
            tele: { lo: 10, hi: 10 },
            home: { lo: 3, hi: 3 },
            scroll: { lo: 0, hi: 0 }
        } as Record<"tele" | "home" | "scroll", SlotRange>,
        uncertain: false,
        empty: false,
        partial: false
    };

    function read(): Look {
        return {
            at: s.time,
            sequence: s.time + 1,
            hp: 100,
            mp: 100,
            zone: "SAFE",
            zone_seen: true,
            town_combat: false,
            place: "INN",
            other_place: false,
            ats: false,
            ats_time: false,
            black: 0.5
        };
    }

    const io: SupplyIo = {
        settings: () => settings,
        read: async () => read(),
        pause: async (ms) => {
            s.time += ms;
            return read();
        },
        prepare: async (action) => {
            s.tab = Number(settings[`${action}_tab`].slice(1)) as 1 | 2 | 3;
        },
        slots: async () => {
            const ranges = Array<SlotRange | null>(8).fill(null);

            if (s.tab === 1) {
                ranges[7] = s.stock.home;
            } else if (s.tab === 2) {
                ranges[1] = s.stock.scroll;
            } else {
                ranges[6] = s.stock.tele;
            }

            return {
                tab: s.tab,
                slots: ranges.map((range) => range?.lo ?? null),
                ranges
            };
        },
        shop: {
            buy: async (goods, want) => {
                s.calls.push({ goods, want });

                const action = goods === "row_tp" ? "tele"
                    : goods === "shop_row" ? "scroll" : "home";

                if (!s.empty && !s.uncertain) {
                    const add = s.partial
                        ? Math.min(want, 20)
                        : want;

                    const count = s.stock[action].lo + add;
                    s.stock[action] = { lo: count, hi: count };
                }

                return {
                    result: s.uncertain ? "UNSURE" : "OK",
                    actual: want,
                    mode: 0
                };
            },
            refuge: async () => true
        },
        status: () => {},
        log: () => {}
    };

    return { settings, s, io, supply: new Supply(io) };
}

test("757을 57로 읽을 수 있으면 구매하지 않는다", () => {
    const settings = {
        ...DEFAULT_TURN_SETTINGS,
        scroll_min: 100,
        scroll_keep: 200
    };

    assert.equal(stock_need(settings, "scroll", {
        lo: 57,
        hi: 99999
    }), null);

    assert.equal(stock_need(settings, "scroll", null), null);
    assert.equal(stock_need(settings, "scroll", {
        lo: 57,
        hi: 57
    }), 143);
});

test("탭이 다르거나 범위가 없으면 구매용 재고를 확정하지 않는다", () => {
    assert.equal(stock_range({
        tab: 1,
        slots: [0, 0],
        ranges: [null, { lo: 0, hi: 0 }]
    }, DEFAULT_TURN_SETTINGS, "scroll"), null);

    assert.equal(stock_range({
        tab: 2,
        slots: [0, 0]
    }, DEFAULT_TURN_SETTINGS, "scroll"), null);
});

test("순간이동 주문서 0개와 1개는 목표까지 부족한 수량만 산다", async () => {
    for (const initial of [0, 1, "empty", "none", null] as const) {
        const { settings, s, io, supply } = fixture();
        settings.buy_home = settings.buy_scroll = false;
        s.stock.tele = { lo: initial === 1 || initial === "none" ? 1 : 0,
            hi: initial === 1 || initial === "none" ? 1 : 0 };
        const slots = io.slots;
        io.slots = async () => {
            const view = await slots();
            if (!s.calls.length) {
                view.slots[6] = initial;
                view.travel = Array(8).fill(null);
                if (initial === "none" || initial === null) view.travel[6] = "scroll";
                if (typeof initial !== "number") view.ranges![6] = null;
            }
            return view;
        };
        await supply.run();
        assert.deepEqual(s.calls, initial === null ? [] : [
            { goods: "row_tp", want: initial === 1 || initial === "none" ? 99 : 100 }
        ]);
    }
});

test("기능별 탭에서 순간이동, 귀환, 축순 순으로 구매한다", async () => {
    const { s, supply } = fixture();

    await supply.run();

    assert.deepEqual(s.calls, [
        { goods: "row_tp", want: 90 },
        { goods: "row_ret", want: 17 },
        { goods: "shop_row", want: 100 }
    ]);
});

test("PC방은 축순을 사지 않고 마법이면 순간이동도 사지 않는다", async () => {
    const { settings, s, supply } = fixture();

    settings.route = "PC";
    settings.tele_magic = true;
    settings.home_clan = true;

    await supply.run();

    assert.deepEqual(s.calls, [{ goods: "row_cret", want: 17 }]);
});

test("구매 결과를 모르면 다음 보급에도 중복 구매하지 않는다", async () => {
    const { settings, s, supply } = fixture();

    settings.buy_scroll = false;
    settings.buy_home = false;
    s.uncertain = true;

    await supply.run();
    await supply.run();

    assert.equal(s.calls.length, 1);
});

test("재고 증가가 확인된 뒤 부족한 개수만 한 번 더 산다", async () => {
    const { settings, s, supply } = fixture();

    settings.buy_scroll = false;
    settings.buy_home = false;
    s.partial = true;

    await supply.run();

    assert.deepEqual(s.calls, [
        { goods: "row_tp", want: 90 },
        { goods: "row_tp", want: 70 }
    ]);
});

test("결제했는데 개수가 그대로면 다음 턴에 다시 사지 않는다", async () => {
    const f = fixture();

    // 결제 성공으로 답하지만 개수는 늘지 않는다.
    f.s.empty = true;
    f.settings.buy_home = false;
    f.settings.buy_scroll = false;

    await f.supply.run();
    await f.supply.run();

    assert.equal(f.s.calls.length, 1);
});

test("사는 도중 목표를 올려도 처음 목표까지만 더 산다", async () => {
    const f = fixture();

    f.s.partial = true;
    f.settings.buy_home = false;
    f.settings.buy_scroll = false;
    f.settings.tele_keep = 100;

    const push = f.s.calls.push.bind(f.s.calls);

    f.s.calls.push = (...items) => {
        f.settings.tele_keep = 500;
        return push(...items);
    };

    await f.supply.run();

    assert.deepEqual(f.s.calls.map((item) => item.want), [90, 70]);
});

test("개수를 못 읽으면 커서를 한 번 치우고 다시 읽어 부족한 만큼만 산다", async () => {
    const { settings, s, io, supply } = fixture();
    const slots = io.slots;
    let hidden = true;
    let clears = 0;

    settings.buy_tele = settings.buy_scroll = false;
    settings.home_min = 5;
    settings.home_keep = 20;
    io.slots = async () => {
        const view = await slots();
        return hidden ? { ...view, slots: Array(8).fill(null), ranges: Array(8).fill(null) } : view;
    };
    io.clear = async () => {
        clears++;
        hidden = false;
    };

    await supply.run();

    assert.equal(clears, 1);
    assert.deepEqual(s.calls.map((call) => call.want), [17]);
});

test("커서를 치워도 개수를 못 읽으면 사지 않는다", async () => {
    const { settings, s, io, supply } = fixture();
    let clears = 0;

    settings.buy_tele = settings.buy_scroll = false;
    io.slots = async () => ({ tab: s.tab, slots: Array(8).fill(null), ranges: Array(8).fill(null) });
    io.clear = async () => {
        clears++;
    };

    await supply.run();

    assert.equal(clears, 1);
    assert.equal(s.calls.length, 0);
});

test("순간이동과 귀환이 0개인데 사도 늘지 않으면 한 번만 사고 알린 뒤 멈춘다", async () => {
    for (const action of ["tele", "home"] as const) {
        const { settings, s, supply } = fixture();

        settings.buy_tele = action === "tele";
        settings.buy_home = action === "home";
        settings.buy_scroll = false;
        s.stock[action] = { lo: 0, hi: 0 };
        s.empty = true;

        await assert.rejects(supply.run(), /샀는데 개수가 늘지 않아 마을에서 멈췄어요/);
        assert.equal(s.calls.length, 1);
    }
});

test("0개인데 결제하지 못하면 한 번 더 해 보고 멈춘다", async () => {
    const { settings, s, io, supply } = fixture();
    let tries = 0;

    settings.buy_tele = settings.buy_scroll = false;
    s.stock.home = { lo: 0, hi: 0 };
    io.shop.buy = async () => {
        tries++;
        return { result: "RETRY", actual: 0, mode: null };
    };

    await assert.rejects(supply.run(), /0개인데 사지 못해/);
    assert.equal(tries, 2);
});

function covered_fixture() {
    const f = fixture();
    const logs: string[] = [];
    f.settings.buy_tele = f.settings.buy_scroll = false;
    f.settings.buy_home = true;
    f.settings.home_min = 5;
    f.settings.home_keep = 50;
    f.io.log = message => logs.push(message);
    f.io.clear = async () => { throw new InputBlocked(BLOCK.covered); };
    return { ...f, logs };
}

test("수량 확인 자리가 가려지면 다시 읽지 않고 구매를 건너뛴다", async () => {
    const { io, supply, s, logs } = covered_fixture();
    let reads = 0;
    io.slots = async cell => {
        if (cell === undefined) reads++;
        return { tab: s.tab, slots: Array(8).fill(null) };
    };
    await supply.run();
    assert.equal(reads, 4);
    assert.ok(logs.includes("채팅창 자리를 다른 화면이 가려 커서를 치우지 못했어요 · 그대로 계속해요"));
    assert.match(logs.at(-1)!, /개수를 확실히 읽지 못해 구매를 건너뛰어요/);
    assert.equal(s.calls.length, 0);
});

test("커서를 못 치운 흐린 그림은 여섯 번 읽어도 다른 물건이나 빈 칸으로 보지 않는다", async () => {
    const { io, supply, s, logs } = covered_fixture();
    let reads = 0;
    io.slots = async cell => {
        if (s.tab === 1) reads++;
        return {
            tab: s.tab, slots: Array(8).fill("none"),
            icon: { cell, sequence: s.time, at: s.time, id: null, score: 0, ret: 0, tp: 0 }
        };
    };
    await supply.run();
    assert.equal(reads, 6);
    assert.ok(logs.some(line => line.includes("UNSURE")));
    assert.equal(s.calls.length, 0);
});

test("HuntRunner에서 결제 뒤 커서 이동이 가려지면 실패를 반환하고 추가 구매하지 않는다", async () => {
    const { io, supply, s, logs } = covered_fixture();
    s.partial = true;
    let attempts = 0;
    const runner = new HuntRunner({
        settings: io.settings(),
        clock: { now: () => s.time, wait: async ms => { s.time += ms; } },
        current: () => true,
        sent: () => 0,
        post: () => assert.fail(),
        press: async () => 0,
        focus: async () => true,
        click: async () => {
            attempts++;
            throw new InputBlocked(BLOCK.covered);
        },
        close_chat: async () => assert.fail(),
        report: message => logs.push(message),
        finish: () => assert.fail()
    });
    const cycle = runner["cycle"];
    cycle["_read"] = io.read;
    io.clear = cycle["supply"]["io"].clear!;
    const clear = supply["_clear_cursor"].bind(supply);
    const results: boolean[] = [];
    supply["_clear_cursor"] = async () => {
        const cleared = await clear();
        results.push(cleared);
        return cleared;
    };
    const slots = io.slots;
    io.slots = async cell => {
        const view = await slots();
        if (s.tab !== 1) return view;
        const visible = !s.calls.length || attempts > 0;
        return {
            ...view,
            slots: visible ? view.slots : Array(8).fill(null),
            ranges: visible ? view.ranges : undefined,
            icon: { cell, sequence: s.time, at: s.time, id: "RET", score: 1, ret: 1, tp: 0 }
        };
    };
    await supply.run();
    assert.deepEqual(results, [false]);
    assert.equal(attempts, 1);
    assert.equal(logs.filter(line => line.includes("채팅창 자리")).length, 1);
    assert.equal(s.calls.length, 1);
});

for (const icons of [false, true]) {
    test(`커서 치우기에서 다른 차단과 일반 오류는 전파한다 · 그림 ${icons}`, async () => {
        for (const error of [
            ...[BLOCK.focus, BLOCK.stream, BLOCK.other_device, BLOCK.stopped, BLOCK.cancelled]
                .map(reason => new InputBlocked(reason)),
            new Error(BLOCK.covered)
        ]) {
            const { io, supply, s } = covered_fixture();
            io.icons = icons;
            io.slots = async () => ({ tab: s.tab, slots: Array(8).fill(null) });
            io.clear = async () => { throw error; };
            await assert.rejects(supply.run(), caught => caught === error);
            assert.equal(s.calls.length, 0);
        }
    });

    test(`결제 뒤 가려지면 추가로 사지 않는다 · 그림 ${icons}`, async () => {
        const { io, supply, s, logs } = covered_fixture();
        const slots = io.slots;
        s.partial = true;
        let covered = false;
        io.clear = async () => {
            covered = true;
            throw new InputBlocked(BLOCK.covered);
        };
        io.slots = async cell => {
            const view = await slots();
            if (s.tab !== 1) return view;
            const visible = !s.calls.length || covered;
            return {
                ...view,
                slots: visible ? view.slots : Array(8).fill(null),
                ranges: visible ? view.ranges : undefined,
                icon: icons ? { cell, sequence: s.time, at: s.time,
                    id: "RET", score: 1, ret: 1, tp: 0 } : undefined
            };
        };
        await supply.run();
        assert.ok(logs.some(line => line.includes("채팅창 자리를")));
        assert.equal(s.calls.length, 1);
    });
}

function arrow_fixture(arrows: number, id: string | null = "ARROW") {
    const f = fixture();
    const s = { arrows, id, uncertain: false, lost: false, calls: [] as number[] };

    Object.assign(f.settings, {
        product: "ats", arrow_on: true, buy_arrow: true, arrow: "F7", arrow_tab: "F1",
        arrow_min: 300, arrow_keep: 10000, loop_on: true, loop_min: 20,
        buy_tele: false, buy_home: false, buy_scroll: false
    });

    let sequence = 0;
    const io: SupplyIo = {
        ...f.io,
        slots: async (cell) => {
            const view = await f.io.slots(cell);

            if (cell === 2 && view.tab === 1) {
                view.slots[2] = s.arrows || "empty";
                view.icon = {
                    id: s.arrows ? s.id : null, score: 1, tp: 0, ret: 0,
                    sequence: ++sequence, at: sequence, cell
                };
            }

            return view;
        },
        shop: {
            buy: async (goods, want) => {
                assert.equal(goods, "row_silver");
                s.calls.push(want);

                if (!s.lost) {
                    s.arrows += want * 5;
                }

                return { result: s.uncertain ? "UNSURE" : "OK", actual: want, mode: 0 };
            }
        } as SupplyIo["shop"]
    };

    return { s, settings: f.settings, supply: new Supply(io) };
}

test("은 화살을 5발 단위로 목표까지 나눠 사고 넉넉하면 사지 않는다", async () => {
    const f = arrow_fixture(398);
    await f.supply.run();
    assert.deepEqual(f.s.calls, [999, 921]);
    assert.equal(f.s.arrows, 9998);

    await f.supply.run();
    assert.equal(f.s.calls.length, 2);
    assert.equal(arrow_threshold(f.settings), 5001);
    assert.equal(arrow_threshold({ ...f.settings, arrow_less: 0, loop_on: true, loop_min: 20 }), 2456);

    // 자동 조합은 변신 속도로 계산한 만큼만 산다.
    const combo = { ...f.settings, combo_on: true, loop_on: true, loop_min: 20, combo_poly: 1 };
    assert.equal(arrow_goal(combo), 2350);
});

test("화살을 다 써서 칸이 비어도 구매한다", async () => {
    const f = arrow_fixture(0);
    await f.supply.run();
    assert.equal(f.s.arrows, 10000);
});

test("화살 그림이나 결제, 늘어난 개수가 불확실하면 사지 않거나 멈춘다", async () => {
    const other = arrow_fixture(398, "RET");
    await assert.rejects(other.supply.run(), /불확실/);
    assert.equal(other.s.calls.length, 0);

    const unsure = arrow_fixture(398);
    unsure.s.uncertain = true;
    await assert.rejects(unsure.supply.run(), /결제를 확인하지/);
    assert.equal(unsure.s.calls.length, 1);

    const lost = arrow_fixture(398);
    lost.s.lost = true;
    await assert.rejects(lost.supply.run(), /잔량이 맞지/);
    assert.equal(lost.s.calls.length, 1);
});

test("턴사냥에서는 화살 설정이 남아 있어도 사지 않는다", async () => {
    const f = arrow_fixture(398);
    Object.assign(f.settings, { product: "turn" });
    await f.supply.run();
    assert.equal(f.s.calls.length, 0);
});

function ats_supply(settings: object, stock: Record<string, number | "none">, icons: Record<string, string> = {}) {
    const s = {
        ...DEFAULT_TURN_SETTINGS, product: "ats" as const, talk: "F12",
        buy_tele: false, buy_home: false, buy_scroll: false, buy_arrow: false, buy_red: false, ...settings
    };
    const log: string[] = [];
    const bought: { goods: Goods; want: number }[] = [];
    const picks: { label: string; need: number }[][] = [];
    let action = "";
    let time = 0;
    const read = () => ({ at: time, sequence: ++time, hp: 100, mp: 100, zone: "SAFE", zone_seen: true,
        town_combat: false, place: "OREN", other_place: false, ats: false, ats_time: false, black: 0 }) as Look;
    const supply = new Supply({
        settings: () => s,
        read: async () => read(),
        pause: async () => read(),
        prepare: async (name) => { action = name; },
        slots: async () => {
            const index = Number((s as unknown as Record<string, string>)[action]!.slice(1)) - 5;
            const value = stock[action];
            return {
                tab: Number((s as unknown as Record<string, string>)[`${action}_tab`]!.slice(1)),
                slots: Array.from({ length: 8 }, (_, i) => i === index ? value === 0 ? "empty" : value : "none"),
                ranges: Array.from({ length: 8 }, (_, i) => i === index && typeof value === "number" ? { lo: value, hi: value } : null),
                ...(icons[action] ? { icon: { id: icons[action], score: 1, tp: 0, ret: 0, sequence: time, at: time,
                    cell: (Number((s as unknown as Record<string, string>)[`${action}_tab`]!.slice(1)) - 1) * 8 + index } } : {})
            } as never;
        },
        clear: async () => undefined,
        log: (message) => { log.push(message); },
        warn: (message) => { log.push(message); },
        memory: new Map() as never,
        shop: {
            refuge: async () => true,
            buy: async (goods: Goods, want: number) => {
                bought.push({ goods, want });
                return { result: "OK", actual: want, mode: null };
            }
        },
        ware: {
            take: async (list) => {
                picks.push(list.map(({ label, need }) => ({ label, need })));
                return { ok: true, unsure: false, items: list.map((pick) => {
                    const found = pick.label !== "엘븐 와퍼";
                    const name = Object.keys(stock).find((key) => (s as unknown as Record<string, string>)[key] === pick.key)!;
                    if (found) stock[name] = pick.need + pick.have;
                    return { pick, found, took: found ? pick.need : 0 };
                }) };
            }
        }
    } as SupplyIo);

    return { supply, log, bought, picks };
}

test("창고 물약과 축순은 모자란 것만 한 번에 꺼낸다", async () => {
    const { supply, picks, bought, log } = ats_supply({
        ware1_on: true, ware1: "F5", ware2_on: true, ware2: "F6", ware2_item: 1,
        scroll_ware: true, buy_scroll: true, scroll: "F7", scroll_tab: "F1", scroll_min: 3, scroll_keep: 10
    }, { ware1: 2, ware2: 1, scroll: 1 });
    await supply.run();
    assert.equal(picks.length, 1);
    assert.deepEqual(picks[0], [
        { label: "강화 초록 물약", need: 18 }, { label: "엘븐 와퍼", need: 19 }, { label: "축순", need: 9 }
    ]);
    assert.equal(bought.some((row) => row.goods === "shop_row"), false);
    assert.ok(log.some((row) => /엘븐 와퍼 꺼내기 실패/.test(row)));
});

test("창고 물약 칸에 다른 물건이 있으면 꺼내지 않는다", async () => {
    const { supply, picks } = ats_supply({ ware1_on: true, ware1: "F5" }, { ware1: 2 }, { ware1: "ARROW" });
    await supply.run();
    assert.equal(picks.length, 0);
});

test("숫돌은 손상도에서 가진 것을 뺀 만큼만 14개까지 산다", async () => {
    const few = ats_supply({ whet: "F8" }, { whet: 3 }, { whet: "WHET" });
    await few.supply.whet(5);
    assert.deepEqual(few.bought, [{ goods: "row_whet", want: 2 }]);

    const many = ats_supply({ whet: "F8" }, { whet: 0 });
    await many.supply.whet(40);
    assert.deepEqual(many.bought, [{ goods: "row_whet", want: 14 }]);

    const other = ats_supply({ whet: "F8" }, { whet: 3 }, { whet: "RET" });
    await other.supply.whet(5);
    assert.equal(other.bought.length, 0);
});
