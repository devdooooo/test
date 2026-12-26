import test from "node:test";
import assert from "node:assert/strict";

import {
    PcRoute,
    PcNormalArrival,
    PC_NO_TALK,
    PC_SHADOW
} from "../src/core/pc_route.ts";

import type { Hit, ImageName, Look } from "../src/core/eyes.ts";
import type { Point } from "../src/core/ports.ts";

import {
    check_turn_settings,
    DEFAULT_TURN_SETTINGS,
    NONE
} from "../src/core/turn_settings.ts";

function hit(left: number, top: number, yellow = true): Hit {
    return {
        left,
        top,
        x: left + 50,
        y: top + 12,
        width: 100,
        height: 25,
        score: 1,
        yellow
    };
}

function fixture() {
    const state = {
        time: 0,
        sequence: 1,
        stage: "inn",
        npc: true,
        white: false,
        stuck: false,
        normal: false,
        stopped: false,
        arrived_at: -1,
        entry_at: -1,
        talk: 0,
        close: 0,
        clicks: [] as Point[],
        logs: [] as string[]
    };

    function read(): Look {
        const town = state.stage === "oracle" || state.stage === "dialog";
        const land = state.stage === "land";

        return {
            at: state.time,
            sequence: state.sequence,
            hp: 100,
            mp: 100,
            zone: land && state.normal ? "NORMAL"
                : town || land ? "COMBAT" : "SAFE",
            zone_seen: true,
            town_combat: false,
            place: town ? "TALK" : land ? null : "INN",
            other_place: false,
            ats: false,
            ats_time: false,
            black: 0.5
        };
    }

    async function find(name: ImageName): Promise<Hit[]> {
        if (name === "talk_inn" && state.stage === "book") {
            return [hit(70, 120)];
        }

        if (name === "ora_npc" && state.npc
            && ["oracle", "dialog"].includes(state.stage)) {
            return [hit(600, 300)];
        }

        if (name === "ora_title" && state.stage === "dialog") {
            return [hit(60, 90)];
        }

        if (name === "ora_land" && state.stage === "dialog") {
            return [hit(60, 320, !state.white)];
        }

        return [];
    }

    const route = new PcRoute({
        place: 0,
        now: () => state.time,

        check() {
            if (state.stopped) {
                throw new Error("정지했어요");
            }
        },

        async read() {
            return read();
        },

        async pause(ms) {
            state.time += ms;
            state.sequence++;
            return read();
        },

        find,

        async talk() {
            state.talk++;
            state.stage = "book";
            state.sequence++;
        },

        async click(point) {
            state.clicks.push(point);

            if (point.x === 97 && point.y === 186) {
                state.stage = "oracle";
            } else if (point.x === 703 && point.y === 362) {
                state.stage = "dialog";
            } else if (point.x === 110 && point.y === 332 && !state.stuck) {
                state.stage = "land";
            }

            state.sequence++;
        },

        async close() {
            state.close++;

            if (state.stage === "dialog") {
                state.stage = "oracle";
            } else if (state.stage === "book") {
                state.stage = "inn";
            }

            state.sequence++;
        },

        status(message) {
            state.logs.push(message);
        },

        log(message) {
            state.logs.push(message);
        },

        arrived() {
            state.arrived_at = state.time;
        },

        async entry() {
            state.entry_at = state.time;
        }
    });

    return { state, route };
}

test("PC방 이동은 여관과 오라클의 지정 위치를 누른다", async () => {
    const { state, route } = fixture();

    await route.run();

    assert.equal(state.talk, 1);
    assert.deepEqual(state.clicks.map(({ x, y }) => ({ x, y })), [
        { x: 97, y: 186 },
        { x: 703, y: 362 },
        { x: 110, y: 332 }
    ]);

    assert.ok(state.arrived_at >= 0);
    assert.equal(state.entry_at - state.arrived_at, 1200);
});

test("오라클을 못 찾으면 세 번 시도하고 멈춘다", async () => {
    const { state, route } = fixture();

    state.npc = false;

    await assert.rejects(route.run(), /3번 실패/);

    assert.equal(state.talk, 3);
    assert.equal(state.arrived_at, -1);
    assert.equal(state.entry_at, -1);
});

test("흰 줄은 누르지 않는다", async () => {
    const { state, route } = fixture();

    state.white = true;

    await assert.rejects(route.run(), /고를 수 없어요/);

    assert.equal(state.clicks.length, 2);
    assert.equal(state.arrived_at, -1);
    assert.equal(state.entry_at, -1);
});

test("오라클 앞 전투존을 사냥터 도착으로 보지 않는다", async () => {
    const { state, route } = fixture();

    state.stuck = true;

    await assert.rejects(route.run(), /3번 실패/);

    assert.equal(state.arrived_at, -1);
    assert.equal(state.entry_at, -1);
    assert.equal(state.talk, 1);
});

test("노멀존 도착은 일반 입장으로 이어 가지 않는다", async () => {
    const { state, route } = fixture();

    state.normal = true;

    await assert.rejects(route.run(), PcNormalArrival);

    assert.equal(state.entry_at, -1);
});

test("정지한 뒤에는 말하는 두루마리를 누르지 않는다", async () => {
    const { state, route } = fixture();

    state.stopped = true;

    await assert.rejects(route.run(), /정지/);

    assert.equal(state.talk, 0);
    assert.equal(state.clicks.length, 0);
});

test("예전 설정에는 일반 축순 길을 적용한다", () => {
    const result = check_turn_settings({
        place: 0,
        scroll_tab: "F2",
        scroll: "F6"
    });

    assert.equal(result.error, null);
    assert.equal(result.settings.route, "SCROLL");
});

test("PC방에서 두 버땅 사냥터를 선택할 수 있다", () => {
    for (const place of [0, 1]) {
        const result = check_turn_settings({
            ...DEFAULT_TURN_SETTINGS,
            route: "PC",
            place
        });

        assert.equal(result.error, null);
        assert.equal(result.settings.place, place);
    }
});

test("PC방 그림자 신전은 시작 전에 막는다", () => {
    for (const place of [2, 3, 4]) {
        const result = check_turn_settings({
            ...DEFAULT_TURN_SETTINGS,
            route: "PC",
            place
        });

        assert.equal(result.error, PC_SHADOW);
    }
});

test("PC방 말하는 두루마리 안 씀은 시작 전에 막는다", () => {
    for (const talk of [NONE, "안 씀"]) {
        const result = check_turn_settings({
            ...DEFAULT_TURN_SETTINGS,
            route: "PC",
            talk
        });

        assert.equal(result.error, PC_NO_TALK);
    }
});

test("PC방에서는 사용하지 않는 축순 자리의 겹침을 무시한다", () => {
    const result = check_turn_settings({
        ...DEFAULT_TURN_SETTINGS,
        route: "PC",
        scroll: "F8",
        scroll_tab: "F2"
    });

    assert.equal(result.error, null);
});

test("일반에서는 말하는 두루마리를 안 써도 된다", () => {
    const result = check_turn_settings({
        ...DEFAULT_TURN_SETTINGS,
        route: "SCROLL",
        talk: NONE
    });

    assert.equal(result.error, null);
});
