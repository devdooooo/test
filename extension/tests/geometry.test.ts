import test from "node:test";
import assert from "node:assert/strict";
import {
    contain_rect,
    FOCUS_POINT,
    fully_visible,
    GAME_SOURCE,
    game_in_frame,
    QUICK_SLOT,
    quick_slot_in_frame,
    ratio_to_css,
    source_region,
    valid_ratio
} from "../src/core/geometry.ts";

function near(actual: number, expected: number, tolerance = 0.001): void {
    assert.ok(
        Math.abs(actual - expected) <= tolerance,
        `${actual}와 ${expected}의 차이가 너무 큽니다.`
    );
}

test("사이드바가 있는 게임 사각형", () => {
    const video = {
        x: 400.8,
        y: 111.7,
        width: 1136.79,
        height: 852.59
    };

    const game = contain_rect(video, GAME_SOURCE);

    near(game.x, 400.8016667);
    near(game.y, 111.7);
    near(game.width, 1136.7866667);
    near(game.height, 852.59);

    assert.equal(
        fully_visible(game, { width: 1538, height: 1056 }),
        true
    );

    const point = ratio_to_css(game, FOCUS_POINT);

    near(point.x, game.x + game.width * 0.655);
    near(point.y, game.y + game.height * 0.931);
});

test("1538×1056 전체 화면의 좌우 여백을 제외한다", () => {
    const viewport = { width: 1538, height: 1056 };
    const game = contain_rect({ x: 0, y: 0, ...viewport }, GAME_SOURCE);

    near(game.x, 65);
    near(game.y, 0);
    near(game.width, 1408);
    near(game.height, 1056);

    const center = ratio_to_css(game, { x: 0.5, y: 0.5 });

    near(center.x, 769);
    near(center.y, 528);
    assert.equal(fully_visible(game, viewport), true);
});

test("위아래 검은 여백을 제외한다", () => {
    const game = contain_rect({
        x: 10,
        y: 20,
        width: 1200,
        height: 1000
    }, GAME_SOURCE);

    assert.deepEqual(game, {
        x: 10,
        y: 70,
        width: 1200,
        height: 900
    });
});

test("상하좌우 잘림을 모두 차단한다", () => {
    const viewport = { width: 1440, height: 1080 };
    const game = { x: 0, y: 0, ...viewport };

    assert.equal(fully_visible(game, viewport), true);

    for (const change of [
        { x: -1.1 },
        { y: -1.1 },
        { x: 1.1 },
        { y: 1.1 },
        { width: 1441.1 },
        { height: 1081.1 },
        { width: 0 },
        { height: Number.NaN }
    ]) {
        assert.equal(fully_visible({ ...game, ...change }, viewport), false);
    }
});

test("125% 배율에서 생기는 1px 이하 오차를 허용한다", () => {
    const viewport = { width: 1538, height: 1056 };

    assert.equal(fully_visible({
        x: 0,
        y: 0,
        width: 1538.4,
        height: 1056
    }, viewport), true);

    assert.equal(fully_visible({
        x: -1,
        y: -1,
        width: 1540,
        height: 1058
    }, viewport), true);

    assert.equal(fully_visible({
        x: 0,
        y: 0,
        width: 1539.01,
        height: 1056
    }, viewport), false);

    assert.equal(fully_visible({
        x: -1.01,
        y: 0,
        width: 1538,
        height: 1056
    }, viewport), false);
});

test("캡처 프레임의 위아래 여백과 크기 차이를 적용한다", () => {
    const viewport = { width: 1600, height: 900 };
    const frame = { width: 1920, height: 1440 };
    const game = { x: 200, y: 0, width: 1200, height: 900 };
    const captured = game_in_frame(game, viewport, frame);

    near(captured.x, 240);
    near(captured.y, 180);
    near(captured.width, 1440);
    near(captured.height, 1080);

    const region = quick_slot_in_frame(game, viewport, frame);

    near(region.x, 1365);
    near(region.y, 1046);
    near(region.width, 303);
    near(region.height, 144);
});

test("캡처 프레임의 좌우 여백을 적용한다", () => {
    const viewport = { width: 1440, height: 1080 };
    const frame = { width: 1920, height: 1080 };
    const game = { x: 0, y: 0, ...viewport };

    const captured = game_in_frame(game, viewport, frame);

    assert.deepEqual(captured, {
        x: 240,
        y: 0,
        width: 1440,
        height: 1080
    });

    const region = quick_slot_in_frame(game, viewport, frame);

    assert.deepEqual(region, {
        x: 1365,
        y: 866,
        width: 303,
        height: 144
    });
});

test("같은 크기의 화면에서 원본 퀵슬롯 좌표를 유지한다", () => {
    const game = { x: 0, y: 0, ...GAME_SOURCE };

    assert.deepEqual(source_region(game, QUICK_SLOT), QUICK_SLOT);
});

test("잘못된 크기와 화면 밖 좌표를 거절한다", () => {
    const game = { x: 0, y: 0, ...GAME_SOURCE };

    assert.equal(valid_ratio({ x: 0, y: 0 }), true);
    assert.equal(valid_ratio({ x: 0.999, y: 0.999 }), true);
    assert.equal(valid_ratio({ x: 1, y: 0 }), false);
    assert.equal(valid_ratio({ x: -1, y: 0 }), false);
    assert.equal(valid_ratio({ x: Number.NaN, y: 0 }), false);

    assert.throws(() => ratio_to_css(game, { x: 0, y: 1 }));
    assert.throws(() => contain_rect(game, { width: 0, height: 1 }));
    assert.throws(() => source_region(game, {
        x: 1400,
        y: 0,
        width: 100,
        height: 10
    }));
});
