import test from "node:test";
import assert from "node:assert/strict";
import {
    Supply, stock_need, stock_range, arrow_threshold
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
        arrows: 398,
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
                ranges[2] = { lo: s.arrows, hi: s.arrows };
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

                if (goods === "row_silver") {
                    if (!s.empty) s.arrows += want * 5;
                    return { result: s.uncertain ? "UNSURE" : "OK", actual: want, mode: 0 };
                }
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

test("구매 뒤에도 빈 칸이면 반복 구매하지 않는다", async () => {
    const { settings, s, supply } = fixture();

    settings.buy_scroll = false;
    settings.buy_tele = false;
    s.stock.home = { lo: 0, hi: 0 };
    s.empty = true;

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

test("화살 398발이면 한 판과 5% 여유를 고려하고 구매 뒤 재고를 확인한다", async () => {
    for (const mode of ["정상", "미확인", "재고 그대로"]) {
        const { settings, s, supply } = fixture();
        Object.assign(settings, { arrow: "F7", arrow_on: true, buy_arrow: true,
            buy_scroll: false, buy_home: false, buy_tele: false });
        assert.equal(arrow_threshold(settings), 2456);
        s.uncertain = mode === "미확인";
        s.empty = mode === "재고 그대로";
        if (mode === "정상") {
            await supply.run();
            assert.equal(s.arrows, 9998);
            assert.deepEqual(s.calls.map(c => c.want), [999, 921]);
            await supply.run();
            assert.equal(s.calls.length, 2);
        } else {
            await assert.rejects(supply.run(), /추가 구매/);
            assert.equal(s.calls.length, 1);
        }
    }
});
