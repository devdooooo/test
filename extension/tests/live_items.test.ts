import test from "node:test";
import assert from "node:assert/strict";
import { live_buy_hint } from "../src/core/live_items.ts";

test("구매 기준이 0이면 구매하지 않는다고 알려 준다", () => {
    assert.equal(
        live_buy_hint(0, 100),
        "구매 기준이 0이면 구매하지 않아요."
    );
});

test("유지 수량이 구매 기준보다 작으면 필요한 수량을 알려 준다", () => {
    assert.equal(live_buy_hint(20, 19), "20개 이상 채우도록 정해 주세요.");
    assert.equal(live_buy_hint(20, 20), null);
    assert.equal(live_buy_hint(20, 100), null);
});

test("최소 수량과 구매 기준 중 큰 값을 따른다", () => {
    assert.equal(live_buy_hint(0, 4, 5), "5개 이상 채우도록 정해 주세요.");
    assert.equal(live_buy_hint(1, 5, 5), null);
    assert.equal(live_buy_hint(10, 5, 3), "10개 이상 채우도록 정해 주세요.");
    assert.equal(live_buy_hint(10, 10, 3), null);
});
