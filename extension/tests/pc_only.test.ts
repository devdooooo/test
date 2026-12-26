import test from "node:test";
import assert from "node:assert/strict";
import {
    PcRoute, PcOnlyFailure
} from "../src/core/pc_route.ts";
import type { Hit, ImageName, Look } from "../src/core/eyes.ts";

function fixture(system_message: boolean, old_message: boolean) {
    const s = {
        time: 0,
        stage: "oracle",
        choices: 0,
        entered: 0,
        closes: 0
    };

    function hit(top: number): Hit {
        return {
            left: 60,
            top,
            x: 110,
            y: top + 13,
            width: 100,
            height: 26,
            score: 1,
            yellow: true
        };
    }

    function read(): Look {
        const field = s.stage === "field";

        return {
            at: s.time,
            sequence: s.time + s.choices + 1,
            hp: 100,
            mp: 100,
            zone: "COMBAT",
            zone_seen: true,
            town_combat: false,
            place: field ? "LAND" : "TALK",
            other_place: false,
            ats: field,
            ats_time: field,
            black: 0
        };
    }

    async function find(name: ImageName): Promise<Hit[]> {
        if (name === "ora_npc" && s.stage !== "field") {
            return [hit(200)];
        }

        if (name === "ora_title" && s.stage === "dialog") {
            return [hit(100)];
        }

        if (name === "ora_land" && s.stage === "dialog") {
            return [hit(300)];
        }

        if (name === "pc_only") {
            if (s.choices > 0 && system_message) {
                return [hit(1015)];
            }

            if (old_message) {
                return [hit(s.choices > 0 ? 955 : 980)];
            }
        }

        // 일반 채팅은 시스템 안내 그림과 일치하지 않는다.
        return [];
    }

    const route = new PcRoute({
        place: 0,
        now: () => s.time,
        check: () => {},
        read: async () => read(),
        pause: async (ms) => {
            s.time += ms;
            return read();
        },
        find,
        click: async () => {
            if (s.stage === "oracle") {
                s.stage = "dialog";
            } else if (s.stage === "dialog") {
                s.choices++;
                s.stage = system_message ? "denied" : "field";
            }
        },
        talk: async () => {},
        close: async () => {
            s.closes++;
        },
        status: () => {},
        log: () => {},
        arrived: () => {
            s.entered++;
        },
        entry: async () => {}
    });

    return { s, route };
}

test("오라클 선택 뒤 PC방 전용 안내가 뜨면 한 번에 멈춘다", async () => {
    const { s, route } = fixture(true, false);

    await assert.rejects(route.run(), (error: unknown) =>
        error instanceof PcOnlyFailure
            && error.message.includes("PC방 전용 콘텐츠라서 들어갈 수 없어")
    );

    assert.equal(s.choices, 1);
    assert.equal(s.entered, 0);
    assert.equal(s.closes, 0);
});

test("기존 안내가 위로 밀려도 정상 입장한다", async () => {
    const { s, route } = fixture(false, true);

    await route.run();

    assert.equal(s.choices, 1);
    assert.equal(s.entered, 1);
});

test("다른 사람의 일반 채팅은 입장을 막지 않는다", async () => {
    const { s, route } = fixture(false, false);

    await route.run();

    assert.equal(s.entered, 1);
});
