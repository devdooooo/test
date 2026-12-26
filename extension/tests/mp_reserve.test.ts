import assert from "node:assert/strict";
import test from "node:test";

import type { Look } from "../src/core/eyes.ts";
import { MEDI_MP, MpReserve, can_medi, mp_count } from "../src/core/mp_reserve.ts";

function look(current: number | null, maximum = 381, bar?: number): Look {
    return {
        at: 1,
        sequence: 1,
        hp: 100,
        mp: bar ?? (current === null ? null : Math.floor(current * 100 / maximum)),
        mp_count: current === null ? null : { current, maximum },
        zone: "COMBAT",
        zone_seen: true,
        town_combat: false,
        place: null,
        other_place: false,
        ats: true,
        ats_time: true,
        black: 0
    };
}

// 첫 실제 기록: 381이 48초에 다 떨어지고, 마지막에는 1.6초마다 19쯤 줄었다.
test("실제 기록만큼 빨리 줄어도 여관에 메디테이션 MP가 남는다", () => {
    for (const cost of [13, 19, 24]) {
        for (let shift = 0; shift < 1600; shift += 100) {
            const reserve = new MpReserve(5, true);
            const mp = (at: number) =>
                Math.max(0, 381 - cost * Math.floor((at + shift) / 1600));

            let at = 0;
            let low = 0;

            while (low < 3 && at < 120_000) {
                at += low > 0 ? 120 : 500;
                low = reserve.low(look(mp(at)), at) ? low + 1 : 0;
            }

            // 열쇠를 누르고 여관에 도착할 때까지 1.5초
            assert.ok(mp(at + 1500) >= MEDI_MP, `${cost} ${shift} ${mp(at + 1500)}`);
            assert.ok(mp(at) <= 381 * 0.19, "너무 일찍 귀환");
        }
    }
});

test("숫자를 못 읽으면 막대 10%에서 귀환한다", () => {
    const reserve = new MpReserve(5, true);

    assert.equal(reserve.low(look(null, 381, 11), 0), false);
    assert.equal(reserve.low(look(null, 381, 10), 500), true);
});

test("메디테이션을 안 쓰면 설정한 기준만 본다", () => {
    const reserve = new MpReserve(5, false);

    assert.equal(reserve.low(look(24), 0), false);
    assert.equal(reserve.low(look(19, 381, 5), 500), true);
});

test("더 높은 귀환 기준은 그대로 지킨다", () => {
    assert.equal(new MpReserve(30, true).low(look(110), 0), true);
});

test("숫자 하나를 크게 잘못 읽어도 너무 일찍 귀환하지 않는다", () => {
    const reserve = new MpReserve(5, true);

    reserve.low(look(381), 0);
    assert.equal(reserve.low(look(100), 500), false);
});

test("막대와 안 맞는 숫자는 믿지 않는다", () => {
    assert.equal(mp_count(look(6, 381, 80)), null);
    assert.equal(mp_count(look(6, 381, 0))?.current, 6);
});

test("메디테이션은 MP 9부터 쓴다", () => {
    assert.equal(can_medi(look(6)), false);
    assert.equal(can_medi(look(8)), false);
    assert.equal(can_medi(look(9)), true);
    assert.equal(can_medi(look(null, 381, 0)), false);
    assert.equal(can_medi(look(null, 381, 7)), true);
});
