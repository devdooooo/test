import test from "node:test";
import assert from "node:assert/strict";
import {
    Shop, bius_row, entered_qty, sell_next_y
} from "../src/core/shop.ts";
import type { ShopIo } from "../src/core/shop.ts";
import type { Hit, ImageName, Look } from "../src/core/eyes.ts";
import type { Point } from "../src/core/ports.ts";
import { KEYS, TYPE_KEYS, require_key } from "../src/core/keys.ts";

function hit(left: number, top: number, score = 1): Hit {
    return {
        left,
        top,
        score,
        x: left + 50,
        y: top + 13,
        width: 100,
        height: 26,
        yellow: false
    };
}

function fixture() {
    const s = {
        time: 0,
        silver: false,
        /** 누르면 물약 줄 그림을 못 찾는다 */
        red: false,
        stage: "dialog",
        keys: [] as string[],
        clicks: [] as Point[],
        bought: 0,
        quantity: "",
        wrong: false,
        tenfold: false,
        unsure: false,
        /** 안 눌린 것으로 칠 구매 클릭 수 */
        missed: 0,
        buy_clicks: 0,
        no_total: false,
        stop: false,
        stop_after_digit: false,
        sold: 0,
        marked: 0
    };

    function read(): Look {
        if (s.stop) {
            throw new Error("긴급 정지");
        }

        return {
            at: s.time,
            sequence: s.time + 1,
            hp: 100,
            mp: 100,
            zone: "SAFE",
            zone_seen: true,
            town_combat: false,
            place: "OREN",
            other_place: false,
            ats: false,
            ats_time: false,
            black: 0
        };
    }

    function qty(): number {
        if (!s.quantity) {
            return 0;
        }

        if (s.wrong) {
            return 7;
        }

        return Number(s.quantity) * (s.tenfold ? 10 : 1);
    }

    async function find(name: ImageName): Promise<Hit[]> {
        if (s.silver && s.stage === "dialog") {
            if (name === "arrow_title") {
                return [hit(20, 60)];
            }

            if (name === "arrow_buy_btn") {
                return [hit(30, 200)];
            }
        }

        if (s.silver && s.stage === "list" && name === "row_silver") {
            return [hit(100, 130)];
        }

        if (s.stage === "dialog") {
            if (name === "bius_title") {
                return [hit(20, 60)];
            }

            if (name === "bius_buy") {
                return [hit(30, 200)];
            }

            if (name === "sell_btn") {
                return [hit(30, 260)];
            }
        }

        if (s.stage === "list") {
            if (name === "arrow_buy_ok") {
                return [hit(200, 620)];
            }

            if (s.red && name === "row_red") {
                return s.clicks.some((p) => p.x === 60) ? [] : [hit(28, 130)];
            }

            if (name === "row_ret") {
                return [
                    hit(140, 210, 0.91),
                    hit(84, 300, 0.87),
                    hit(84, 130, 0.887)
                ];
            }
        }

        if (s.stage === "sell") {
            if (name === "sell_ok") {
                return [hit(200, 620)];
            }

            if (name === "sell_row") {
                return [hit(97, 300), hit(500, 400)];
            }

            if (name === "sell_row2") {
                return [hit(97, 400)];
            }
        }

        return [];
    }

    const io: ShopIo = {
        now: () => s.time,
        read: async () => read(),
        pause: async (ms) => {
            while (ms > 0) {
                const step = Math.min(50, ms);
                s.time += step;
                ms -= step;
                read();
            }

            return read();
        },
        eyes: {
            find,
            unit_price: async () => 10,
            shop_qty: async () =>
                s.stage === "sell" ? s.marked : qty(),
            buy_total: async () => s.no_total ? null
                : s.stage === "sell" ? s.marked * 100 : qty() * 10,
            shop_list: async () => new Uint8Array(100)
        },
        key: async (name) => {
            read();
            s.keys.push(name);

            if (name === "Escape") {
                s.stage = "closed";
                s.quantity = "";
            } else if (name === "Backspace") {
                s.quantity = s.quantity.slice(0, -1);
            } else if (/^\d$/.test(name)) {
                s.quantity += name;

                if (s.stop_after_digit) {
                    s.stop = true;
                }
            }
        },
        click: async (p) => {
            read();
            s.clicks.push(p);

            if (s.stage === "closed" && p.x === 900) {
                s.stage = "dialog";
            } else if (s.stage === "dialog" && p.y === 213) {
                s.stage = "list";
                s.quantity = "";
            } else if (s.stage === "dialog" && p.y === 273) {
                s.stage = "sell";
            } else if (s.stage === "list" && p.y === 633) {
                s.buy_clicks++;

                if (s.missed > 0) {
                    s.missed--;
                    return;
                }

                s.bought++;

                if (s.unsure) {
                    // 결제돼서 합계는 지워졌는데 창만 남은 경우
                    s.quantity = "";
                } else {
                    s.stage = "closed";
                }
            } else if (s.stage === "sell" && p.x === 384) {
                s.marked++;
            } else if (s.stage === "sell" && p.y === 633) {
                s.sold++;
                s.stage = "closed";
            }
        },
        talk: async () => false,
        status: () => {},
        log: () => {},
        talk_wait: () => 3000,
        bius_point: () => ({ x: 900, y: 300 })
    };

    return { s, io, shop: new Shop(io) };
}

test("귀환 줄은 이름 자리와 점수를 함께 확인한다", () => {
    const row = bius_row("row_ret", [
        hit(140, 210, 0.91),
        hit(84, 300, 0.87),
        hit(84, 130, 0.887),
        hit(84, 550, 0.99)
    ]);

    assert.equal(row?.top, 130);
});

test("합계와 개수 칸이 다르면 확정하지 않는다", () => {
    assert.equal(entered_qty(1000, 10, 100), 100);
    assert.equal(entered_qty(1000, 10, 10), null);
    assert.equal(entered_qty(1001, 10, 100), null);
    assert.equal(entered_qty(null, 10, 100), 100);

    // 합계가 목표와 같으면 칸을 잘못 읽어도 산다. 칸이 0이면 다른 줄이다.
    assert.equal(entered_qty(9440, 10, 94, 944), 944);
    assert.equal(entered_qty(9440, 10, 0, 944), null);
    assert.equal(entered_qty(9430, 10, 94, 944), null);
});

test("틀린 개수로는 구매하지 않고 Enter도 보내지 않는다", async () => {
    const { s, shop } = fixture();
    s.wrong = true;

    const result = await shop.buy("row_ret", 100);

    assert.equal(result.result, "RETRY");
    assert.equal(s.bought, 0);
    assert.equal(s.keys.includes("Enter"), false);
    assert.ok(s.keys.includes("Escape"));
});

test("물약 줄은 누른 뒤 그림이 안 보여도 합계로 확인하고 산다", async () => {
    const { s, shop } = fixture();
    s.red = true;
    const result = await shop.buy("row_red", 100);
    assert.equal(result.result, "OK");
    assert.equal(result.actual, 100);

    // 합계를 못 읽거나 개수가 다르면 사지 않는다.
    for (const key of ["no_total", "wrong"] as const) {
        const bad = fixture();
        bad.s.red = true;
        bad.s[key] = true;
        assert.equal((await bad.shop.buy("row_red", 100, 1)).result, "RETRY");
        assert.equal(bad.s.bought, 0);
        assert.ok(bad.shop.trouble);
    }
});

test("10배로 입력되면 창을 닫고 끝 0을 빼서 다시 넣는다", async () => {
    const { s, shop } = fixture();
    s.tenfold = true;

    const result = await shop.buy("row_ret", 100);

    assert.equal(result.result, "OK");
    assert.equal(result.mode, 2);
    assert.equal(s.bought, 1);
    assert.equal(s.keys.includes("Enter"), false);
    assert.ok(s.keys.includes("Escape"));
});

test("Buy 뒤 결과를 모르면 같은 물건을 다시 사지 않는다", async () => {
    const { s, shop } = fixture();
    s.unsure = true;

    assert.equal((await shop.buy("row_ret", 100)).result, "UNSURE");
    assert.equal((await shop.buy("row_ret", 100)).result, "UNSURE");
    assert.equal(s.bought, 1);
});

test("구매가 안 눌려 창이 그대로면 한 번 더 누른다", async () => {
    for (const no_total of [false, true]) {
        const { s, shop } = fixture();
        s.missed = 1;
        s.no_total = no_total;

        assert.equal((await shop.buy("row_ret", 100)).result, "OK");
        assert.equal(s.buy_clicks, 2);
        assert.equal(s.bought, 1);
    }
});

test("두 번 눌러도 창이 그대로면 더 누르지 않고 결과 모름으로 끝낸다", async () => {
    const { s, shop } = fixture();
    s.missed = 9;

    assert.equal((await shop.buy("row_ret", 100)).result, "UNSURE");
    assert.equal(s.buy_clicks, 2);
    assert.equal(s.bought, 0);
});

test("개수 입력 도중 긴급 정지하면 다음 숫자와 구매를 보내지 않는다", async () => {
    const { s, shop } = fixture();
    s.stop_after_digit = true;

    await assert.rejects(shop.buy("row_ret", 100), /긴급 정지/);

    assert.equal(s.bought, 0);
    assert.equal(s.keys.filter((key) => /^\d$/.test(key)).length, 1);
    assert.equal(s.keys.includes("Enter"), false);
});

test("판매 대상이 아닌 줄과 설정에서 끈 마물은 누르지 않는다", async () => {
    const { s, shop } = fixture();

    assert.equal(await shop.sell(false), true);
    assert.equal(s.marked, 1);
    assert.equal(s.sold, 1);

    assert.equal(s.clicks.some((p) => p.x === 787), false);
    assert.equal(s.clicks.some((p) => p.x === 384 && p.y === 450), false);
});

test("판매 합계가 0이면 Sell을 누르지 않는다", async () => {
    const { s, io, shop } = fixture();

    io.eyes.buy_total = async () => 0;

    assert.equal(await shop.sell(true), false);
    assert.equal(s.sold, 0);
});

test("판매 목록은 위쪽 대상과 새로 누른 줄이 없으면 그만 본다", () => {
    assert.equal(sell_next_y(554, 0, 300, true, 0), null);
    assert.equal(sell_next_y(554, 0, 300, true, 1), 514);
    assert.equal(sell_next_y(514, 1, 100, false, 0), 454);
    assert.equal(sell_next_y(454, 2, 100, false, 0), null);
});

test("상점 입력 키는 직접 입력 목록에서 제외한다", () => {
    for (const key of TYPE_KEYS) {
        assert.equal(KEYS.some((item) => item.name === key.name), false);
        assert.equal(require_key(key.name), key);
    }

    assert.equal(require_key("HangulMode").windowsVirtualKeyCode, 21);
    assert.equal(require_key("0").code, "Digit0");
    assert.throws(() => require_key("Enter"));
});

test("판매 창의 합계를 못 읽어도 누른 줄이 있으면 판매한다", async () => {
    const { s, shop } = fixture();
    s.no_total = true;

    assert.equal(await shop.sell(false), true);
    assert.equal(s.marked, 1);
    assert.equal(s.sold, 1);
});

for (const mode of ["성공", "합계 불명", "응답 불명"]) {
    test("고기 구매 " + mode, async () => {
        const { s, io, shop } = fixture();
        io.eyes.meat = async () => ({
            sequence: s.time, pct: 99, row: { x: 362, y: 95 },
            bag: false, items: [], label: false, count: 0, scroll: null
        });
        io.eyes.unit_price = async () => 1;
        io.eyes.buy_total = async () => mode === "합계 불명" ? null : Number(s.quantity);
        if (mode === "응답 불명") s.missed = 1;
        const result = await shop.buy("meat", 19);
        assert.equal(result.result, mode === "성공" ? "OK" : mode === "합계 불명" ? "RETRY" : "UNSURE");
        if (mode === "응답 불명") await shop.buy("meat", 19);
        if (mode === "성공") assert.equal(result.actual, 19);
        assert.equal(s.buy_clicks, mode === "합계 불명" ? 0 : 1);
    });
}

test("은 화살은 상점 창과 줄, 수량이 모두 확인돼야 구매한다", async () => {
    for (const mode of ["정상", "다른 상점", "수량 오류"]) {
        const { s, shop } = fixture();
        s.silver = mode !== "다른 상점";
        s.wrong = mode === "수량 오류";
        const result = await shop.buy("row_silver", 99);
        assert.equal(s.bought, mode === "정상" ? 1 : 0);
        assert.equal(result.result, mode === "정상" ? "OK" : "RETRY");
    }
});
