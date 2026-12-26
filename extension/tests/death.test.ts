import { test } from "node:test";
import assert from "node:assert/strict";
import { DeathWatch, death_window } from "../src/core/death.ts";
import type { Eyes, Hit, ImageName } from "../src/core/eyes.ts";

function hit(y: number): Hit {
    return {
        x: 100,
        y,
        left: 80,
        top: y - 10,
        width: 40,
        height: 20,
        score: 1,
        yellow: false
    };
}

function menu(restart: number[], cancel: number[]): Eyes {
    return {
        look: () => null,
        next: async () => null,
        find: async (name: ImageName) => {
            if (name === "menu_restart") {
                return restart.map(hit);
            }

            return name === "menu_cancel" ? cancel.map(hit) : [];
        },
        portal: async () => null,
        equip: async () => null,
        lines: async () => [],
        thumb: async () => null
    };
}

test("리스타트 아래 취소가 있어야 사망창이다", async () => {
    assert.equal(await death_window(menu([100], [200])), true);
    assert.equal(await death_window(menu([200], [100])), false);
    assert.equal(await death_window(menu([100], [])), false);
    assert.equal(await death_window(menu([], [200])), false);
});

test("HP 0과 창이 두 번 이어지면 사망이다", () => {
    const watch = new DeathWatch();

    assert.equal(watch.feed(0, 0, 20, true, true), "NONE");
    assert.equal(watch.due(599, 0), false);
    assert.equal(watch.due(600, 0), true);
    assert.equal(watch.feed(600, 0, 20, true, true), "DEAD");
});

test("중간에 살아 있는 판독이 오면 사망 횟수를 초기화한다", () => {
    const watch = new DeathWatch();

    watch.feed(0, 0, 30, true, true);
    watch.feed(600, 80, 30, false, true);

    assert.equal(watch.feed(1200, 0, 30, true, true), "NONE");
});

test("살아 있을 때 창은 두 번 확인한다", () => {
    const watch = new DeathWatch();

    assert.equal(watch.feed(0, 80, 60, true, true), "NONE");
    assert.equal(watch.feed(600, 80, 60, true, true), "CLOSE");
});

test("HP가 1~3%면 창 닫기 판정을 하지 않는다", () => {
    const watch = new DeathWatch();

    assert.equal(watch.feed(0, 1, 60, true, true), "NONE");
    assert.equal(watch.feed(600, 3, 60, true, true), "NONE");
});

test("HP 0이고 창이 없으면 10초를 넘겨 확인한다", () => {
    const watch = new DeathWatch();

    assert.equal(watch.feed(0, 0, 60, false, true), "NONE");
    assert.equal(watch.feed(10_000, 0, 60, false, true), "NONE");
    assert.equal(watch.feed(10_001, 0, 60, false, true), "NO_WINDOW");
});

test("HP와 MP가 모두 0이면 15초를 넘겨 확인한다", () => {
    const watch = new DeathWatch();

    watch.feed(0, 0, 0, false, true);

    assert.equal(watch.feed(15_000, 0, 0, false, true), "NONE");
    assert.equal(watch.feed(15_001, 0, 0, false, true), "NO_WINDOW");
});

test("HP를 못 읽어도 사망으로 단정하지 않는다", () => {
    const watch = new DeathWatch();

    assert.equal(watch.feed(0, null, 40, true, true), "NONE");
    assert.equal(watch.feed(600, null, 40, true, true), "NONE");

    watch.reset();

    assert.equal(watch.feed(1000, null, 40, false, true), "NONE");
    assert.equal(watch.feed(11_001, null, 40, false, true), "NO_WINDOW");
});

test("게임 화면이 아니면 HP 0 시간을 초기화한다", () => {
    const watch = new DeathWatch();

    watch.feed(0, 0, 20, false, true);
    watch.feed(9000, 0, 20, false, false);

    assert.equal(watch.feed(15_000, 0, 20, false, true), "NONE");
});

test("평소 사망창 확인 간격은 3초다", () => {
    const watch = new DeathWatch();

    watch.feed(0, 100, 100, false, true);

    assert.equal(watch.due(2999, 100), false);
    assert.equal(watch.due(3000, 100), true);
});
