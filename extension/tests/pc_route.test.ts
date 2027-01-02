import { CHAT_POINT } from "../src/core/geometry.ts";
import test from "node:test";
import assert from "node:assert/strict";

import {
    PcRoute,
    PcNormalArrival,
    PC_NO_TALK,
    PC_BAD_PLACE,
    PcFloorFailure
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

function fixture(place = 0) {
    const state = {
        unexpected_floor: false,
        single_row: false,
        wrong_digit: false,
        tied_digit: false,
        white_floor: false,
        change_digit: false,
        floor_stuck: false,
        floor_reads: 0,
        floor_clicks: [] as number[],
        floor_sequences: [] as number[],
        time: 0,
        sequence: 1,
        stage: "inn",
        npc: true,
        miss: false,
        clears: 0,
        reveal_after: 1,
        no_title: false,
        direct_floor: false,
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
        const town = ["oracle", "dialog", "floor"].includes(state.stage);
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

        if (name === "ora_title" && !state.no_title && state.stage === "dialog") {
            return [hit(60, 90)];
        }

        if (state.stage === "dialog") {
            const expected = [
                "ora_land", "ora_abyss", "ora_shadow",
                "ora_shadow", "ora_shadow_abyss"
            ][place];

            if (name === expected) {
                return [hit(60, 320, !state.white)];
            }
        }

        if (state.stage === "floor") {
            if (name === "ora_floor_ask") {
                return [hit(60, 150)];
            }

            if (name === "ora_floor_row") {
                state.floor_reads++;
                state.floor_sequences.push(state.sequence);

                const first = hit(80, 300, !state.white_floor);
                const second = hit(80, 350, !state.white_floor);

                // 故의로 역순을 돌려줘서 화면 y 좌표로 정렬하는지 본다.
                return state.single_row ? [first] : [second, first];
            }

            if (name === "ora_fl1" || name === "ora_fl2") {
                const reverse = state.wrong_digit
                    || (state.change_digit && state.floor_reads % 2 === 0);
                const one = name === "ora_fl1";

                function score(first: boolean): number {
                    if (state.tied_digit) {
                        return 0.85;
                    }

                    return (one === first) !== reverse ? 0.98 : 0.72;
                }

                return [
                    { ...hit(240, 300), score: score(true) },
                    { ...hit(240, 350), score: score(false) },
                    // 선택 줄 왼쪽의 높은 점수는 무시한다.
                    { ...hit(10, 300), score: 1 },
                    { ...hit(10, 350), score: 1 }
                ];
            }
        }

        return [];
    }

    const route = new PcRoute({
        place,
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

            if (point === CHAT_POINT && state.miss && ++state.clears >= state.reveal_after) {
                state.miss = false;
                state.npc = true;
            } else if (point.x === 97 && point.y === 186) {
                state.stage = "oracle";
            } else if (point.x === 703 && point.y === 362) {
                if (state.miss) state.npc = false;
                else state.stage = state.direct_floor ? "floor" : "dialog";
            } else if (point.x === 110 && point.y === 332 && !state.stuck) {
                state.stage = place === 2 || place === 3 || state.unexpected_floor
                    ? "floor" : "land";
            } else if (state.stage === "floor" && point.x === 130) {
                assert.ok(point.y === 312 || point.y === 362);

                state.floor_clicks.push(point.y === 312 ? 1 : 2);

                if (!state.floor_stuck) {
                    state.stage = "land";
                }
            }

            state.sequence++;
        },

        async close() {
            state.close++;

            if (state.stage === "dialog" || state.stage === "floor") {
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

test("첫 클릭 뒤 가린 이름표를 다시 찾아 두루마리를 재사용하지 않는다", async () => {
    const { state, route } = fixture();
    state.miss = true;
    await route.run();
    assert.equal(state.talk, 1);
    assert.equal(state.clicks[2], CHAT_POINT);
    assert.equal(state.clicks.filter(p => p.x === 703).length, 2);
    assert.ok(state.entry_at >= 0);
});

test("다음 시도에서 커서를 치워 이름표가 돌아오면 두루마리를 아낀다", async () => {
    const { state, route } = fixture();
    state.miss = true;
    state.reveal_after = 2;
    await route.run();
    assert.equal(state.close, 1);
    assert.equal(state.talk, 1);
    assert.ok(state.logs.some(line => line.includes("시도 1/3 실패 · 오라클 대화창")));
    assert.ok(state.entry_at >= 0);
});

test("제목 없이 목적지 줄만 보여도 입장한다", async () => {
    const { state, route } = fixture();
    state.no_title = true;
    await route.run();
    assert.equal(state.clicks.length, 3);
    assert.ok(state.entry_at >= 0);
});

test("제목 없이 층 창이 먼저 열려도 층을 검증한다", async () => {
    const { state, route } = fixture(3);
    state.direct_floor = true;
    await route.run();
    assert.deepEqual(state.floor_clicks, [2]);
    assert.ok(state.entry_at >= 0);
});

test("오라클을 못 찾으면 세 번 시도하고 멈춘다", async () => {
    const { state, route } = fixture();

    state.npc = false;

    await assert.rejects(route.run(), /3번 실패/);

    assert.equal(state.talk, 3);
    assert.equal(state.logs.filter(line => line.includes("/3 실패 ·")).length, 3);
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

test("PC방 그림자 신전 세 곳을 선택할 수 있다", () => {
    for (const place of [2, 3, 4]) {
        const result = check_turn_settings({
            ...DEFAULT_TURN_SETTINGS,
            route: "PC",
            place
        });

        assert.equal(result.error, null);
        assert.equal(result.settings.place, place);
    }
});

test("범위 밖 사냥터와 정수가 아닌 사냥터를 거절한다", () => {
    for (const place of [-1, 5, 1.5, NaN, Infinity, "3", null]) {
        const result = check_turn_settings({ route: "PC", place });

        assert.equal(result.error, PC_BAD_PLACE);
    }

    assert.throws(() => fixture(5), /사냥터/);
    assert.throws(() => fixture(-1), /사냥터/);
});

for (const [place, floor] of [[2, 1], [3, 2]] as const) {
    test(`PC방 그림자 신전 ${floor}층은 두 화면 확인 뒤 해당 줄만 누른다`,
        async () => {
            const { state, route } = fixture(place);

            await route.run();

            assert.deepEqual(state.floor_clicks, [floor]);
            assert.ok(state.floor_reads >= 2);
            assert.ok(state.floor_sequences[1]! > state.floor_sequences[0]!);
            assert.ok(state.arrived_at >= 0);
            assert.equal(state.entry_at - state.arrived_at, 1200);
            assert.equal(state.talk, 1);
        });
}

test("PC방 그림자 신전 심연은 층 선택 없이 입장한다", async () => {
    const { state, route } = fixture(4);

    await route.run();

    assert.equal(state.floor_reads, 0);
    assert.deepEqual(state.floor_clicks, []);
    assert.equal(state.clicks.length, 3);
    assert.ok(state.entry_at >= 0);
});

for (const property of [
    "single_row", "wrong_digit", "tied_digit", "change_digit"
] as const) {
    test(`층 판독 실패 ${property}이면 층을 누르지 않는다`, async () => {
        const { state, route } = fixture(3);

        state[property] = true;

        await assert.rejects(route.run(), /층 선택|3번 실패/);

        assert.equal(state.floor_clicks.length, 0);
        assert.equal(state.arrived_at, -1);
        assert.equal(state.entry_at, -1);
    });
}

test("그림자 신전의 흰 사냥터 줄은 누르지 않는다", async () => {
    const { state, route } = fixture(2);

    state.white = true;

    await assert.rejects(route.run(), /고를 수 없어요/);

    assert.equal(state.clicks.length, 2);
    assert.equal(state.floor_clicks.length, 0);
});

test("그림자 신전의 흰 층 줄은 누르지 않고 닫는다", async () => {
    const { state, route } = fixture(3);

    state.white_floor = true;

    await assert.rejects(route.run(), /2층을 고를 수 없어요/);

    assert.equal(state.floor_clicks.length, 0);
    assert.equal(state.close, 1);
    assert.equal(state.entry_at, -1);
});

for (const place of [0, 1, 4]) {
    test(`사냥터 ${place}에서 예상하지 못한 층 창은 닫고 정지`,
        async () => {
            const { state, route } = fixture(place);

            state.unexpected_floor = true;

            await assert.rejects(route.run(), PcFloorFailure);

            assert.equal(state.floor_clicks.length, 0);
            assert.equal(state.floor_reads, 0);
            assert.equal(state.close, 1);
            assert.equal(state.stage, "oracle");
            assert.equal(state.arrived_at, -1);
            assert.equal(state.entry_at, -1);
        });
}

test("층 창이 그대로여도 최대 세 번만 누른다", async () => {
    const { state, route } = fixture(2);

    state.floor_stuck = true;

    await assert.rejects(route.run(), /3번/);

    assert.deepEqual(state.floor_clicks, [1, 1, 1]);
    assert.equal(state.entry_at, -1);
});

test("그림자 신전 층 이동 뒤 노멀존이면 귀환 요청을 한다", async () => {
    const { state, route } = fixture(3);

    state.normal = true;

    await assert.rejects(route.run(), PcNormalArrival);

    assert.deepEqual(state.floor_clicks, [2]);
    assert.equal(state.entry_at, -1);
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
