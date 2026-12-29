import test from "node:test";
import assert from "node:assert/strict";

import {
    BIUS_MAX,
    BiusFailures,
    PC_PLACES,
    PORTAL_PLACES,
    ResumeLimit,
    buy_count,
    buy_need,
    hunt_loop_due,
    place_blocked,
    qty_accepted,
    qty_order,
    qty_target,
    qty_tenfold,
    refill_enough,
    resume_hp_goal
} from "../src/core/hunt_loop.ts";
import { exp_below, exp_lost } from "../src/core/report.ts";

test("시간 귀환은 사냥 시작부터 설정한 시간이 지나면 한다", () => {
    assert.equal(hunt_loop_due(false, 1, 1000, 61000), false);
    assert.equal(hunt_loop_due(true, 0, 1000, 61000), false);
    assert.equal(hunt_loop_due(true, 601, 1000, 61000), false);
    assert.equal(hunt_loop_due(true, 1, 0, 61000), false);
    assert.equal(hunt_loop_due(true, 1, 1000, 999), false);
    assert.equal(hunt_loop_due(true, 1, 1000, 60999), false);
    assert.equal(hunt_loop_due(true, 1, 1000, 61000), true);
    assert.equal(hunt_loop_due(true, 600, 1, 36_000_001), true);
});

test("문제 재개는 10분 안에 두 번까지 허용한다", () => {
    const limit = new ResumeLimit();

    assert.equal(limit.full(0), false);

    limit.add(1000);
    assert.equal(limit.full(2000), false);

    limit.add(2000);
    assert.equal(limit.full(600999), true);
    assert.equal(limit.full(601000), false);

    limit.add(601000);
    assert.equal(limit.full(601001), true);
    assert.equal(limit.full(602000), false);

    limit.clear();
    assert.equal(limit.full(602001), false);
});

test("재개 HP 목표는 80 이상 95 이하로 잡는다", () => {
    assert.equal(resume_hp_goal(0), 80);
    assert.equal(resume_hp_goal(35), 80);
    assert.equal(resume_hp_goal(75), 85);
    assert.equal(resume_hp_goal(95), 95);

    assert.equal(refill_enough(75, 92, 80, 97), true);
    assert.equal(refill_enough(74, 92, 80, 97), false);
    assert.equal(refill_enough(75, 91, 80, 97), false);
});

test("일그러짐 일반 땅만 50레벨부터 막는다", () => {
    assert.equal(place_blocked(0, 0), false);
    assert.equal(place_blocked(0, 49), false);
    assert.equal(place_blocked(0, 50), true);
    assert.equal(place_blocked(1, 50), false);
    assert.equal(place_blocked(4, 100), false);

    assert.equal(PORTAL_PLACES.length, 5);
    assert.equal(PC_PLACES.length, 5);
    assert.equal(PC_PLACES[2].floor, 1);
    assert.equal(PC_PLACES[3].floor, 2);
});

test("구매 기준 미만일 때만 유지 수량까지 채운다", () => {
    assert.equal(buy_need(0, 1, 100), 100);
    assert.equal(buy_need(1, 1, 100), 0);
    assert.equal(buy_need(19, 20, 100), 81);
    assert.equal(buy_need(20, 20, 100), 0);
    assert.equal(buy_need(21, 20, 100), 0);
    assert.equal(buy_need(0, 0, 100), 0);
    assert.equal(buy_need(10, 20, 5), 0);
    assert.equal(buy_need(null, 20, 100), null);
    assert.equal(buy_need(null, 20, 100, false), 0);
    assert.equal(buy_need(0, 20, 100, true, true), 0);
    assert.equal(buy_need(0, 20, 1500, true, false, BIUS_MAX), 999);
});

test("판독 범위가 구매 기준에 걸치면 구매를 보류한다", () => {
    assert.equal(
        buy_need({ lo: 18, hi: 20, known: true }, 20, 100),
        null
    );

    assert.equal(
        buy_need({ lo: 17, hi: 19, known: true }, 20, 100),
        81
    );

    assert.equal(
        buy_need({ lo: 20, hi: 22, known: true }, 20, 100),
        0
    );

    assert.equal(
        buy_need({ lo: 0, hi: 0, known: false }, 20, 100),
        null
    );
});

test("폰 buyCount는 기준 이하이고 최대 9999개다", () => {
    assert.equal(buy_count(20, 20, 100), 80);
    assert.equal(buy_count(21, 20, 100), 0);
    assert.equal(buy_count(0, 20, 20000), 9999);
    assert.equal(buy_count(30, 40, 20), 0);

    assert.equal(
        buy_count({ lo: 20, hi: 21, known: true }, 20, 100),
        null
    );
});

test("수량 방식 2는 끝에 붙는 0을 고려한다", () => {
    assert.equal(qty_target(0, 1), null);
    assert.equal(qty_target(10, -1), null);
    assert.equal(qty_target(10, 5), null);
    assert.equal(qty_target(10, 1, 0), null);

    assert.equal(qty_target(7, 2), 10);
    assert.equal(qty_target(7, 2, 999, true), null);
    assert.equal(qty_target(23, 2), 30);
    assert.equal(qty_target(23, 2, 999, true), 20);
    assert.equal(qty_target(30, 2), 30);
    assert.equal(qty_target(999, 2), 990);
    assert.equal(qty_target(1000, 1), 999);
    assert.equal(qty_target(7, 2, 9), null);
});

test("원래 칸의 0이 붙은 경우에만 열 배 판정을 한다", () => {
    assert.equal(qty_tenfold(1, 12, 120), true);
    assert.equal(qty_tenfold(0, 12, 120), false);
    assert.equal(qty_tenfold(1, 12, 12), false);
    assert.equal(qty_tenfold(1, 12, null), false);
    assert.equal(qty_tenfold(1, 0, 0), false);
});

test("수량 입력 순서에서 중복과 이미 실패한 방식을 뺀다", () => {
    assert.deepEqual(qty_order(1, 23), [1, 0, 3, 4]);
    assert.deepEqual(qty_order(1, 20), [1, 2, 0, 3, 4]);
    assert.deepEqual(qty_order(2, 23), [2, 1, 0, 3, 4]);
    assert.deepEqual(qty_order(3, 23, 999, false, true), [2, 3, 1, 0, 4]);

    assert.deepEqual(
        qty_order(1, 20, 999, false, false, new Set([1, 3])),
        [2, 0, 4]
    );

    assert.deepEqual(qty_order(2, 7, 999, true), [1, 0, 3, 4]);
    assert.deepEqual(qty_order(9, 23), [1, 0, 3, 4]);
    assert.deepEqual(qty_order(1, 0), []);
});

test("비우스 실패는 물건별로 세고 성공한 물건만 초기화한다", () => {
    const failures = new BiusFailures();

    assert.equal(failures.failed("축순"), null);
    assert.equal(failures.failed("귀환 주문서"), null);
    assert.equal(failures.failed("축순"), null);

    assert.equal(
        failures.failed("축순"),
        "축순을 3번 연속 못 샀어요. 직접 사 두고 다시 시작해 주세요"
    );

    failures.success("축순");

    assert.equal(failures.failed("축순"), null);
    assert.equal(failures.failed("귀환 주문서"), null);

    assert.equal(
        failures.failed("귀환 주문서"),
        "귀환 주문서를 3번 연속 못 샀어요. 직접 사 두고 다시 시작해 주세요"
    );
});

test("개인 상점은 같은 개수로 두 번 줄었을 때만 있는 만큼 산다", () => {
    assert.equal(qty_accepted(100, 100, null, false), true);
    assert.equal(qty_accepted(100, 50, null, true), false);
    assert.equal(qty_accepted(100, 50, 50, true), true);
    assert.equal(qty_accepted(81, 80, 80, false), false);
    assert.equal(qty_accepted(100, 999, 999, true), false);
    assert.equal(qty_accepted(100, 0, 0, true), false);
    assert.equal(qty_accepted(100, 10, 50, true), false);
    assert.equal(qty_accepted(100, null, null, true), false);
});

test("경험치 감소는 레벨업과 판독 실수를 빼고 확인한다", () => {
    const at = (level: number | null, pct: number) => ({ level, pct });
    assert.equal(exp_below(at(45, 50), at(45, 45)), true);
    assert.equal(exp_below(at(45, 2), at(44, 97)), true);
    assert.equal(exp_below(at(45, 90), at(46, 10)), false);
    assert.equal(exp_below(at(null, 90), at(null, 10)), false);
    assert.equal(exp_below(at(39, 50), at(13, 45)), false);
    assert.equal(exp_lost(null, at(45, 50), at(45, 45), false), false);
    assert.equal(exp_lost(at(45, 49), at(45, 50), at(45, 45), false), true);
    assert.equal(exp_lost(null, at(45, 50), at(45, 45), true), true);
});
