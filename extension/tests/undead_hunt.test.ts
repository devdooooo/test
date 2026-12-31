import test from "node:test";
import assert from "node:assert/strict";
import { UndeadHunt } from "../src/core/undead_hunt.ts";
import type { Look } from "../src/core/eyes.ts";

function fixture(fail_sample = false) {
    const s = {
        time: 1000,
        range: 3,
        ats: true,
        due: false,
        danger: false,
        keys: [] as string[],
        clicks: [] as number[]
    };

    function read(): Look {
        if (s.danger) {
            throw new Error("HP 위험");
        }

        return {
            at: s.time,
            sequence: s.time,
            hp: 100,
            mp: 80,
            zone: "COMBAT",
            zone_seen: true,
            town_combat: false,
            place: null,
            other_place: false,
            ats: s.ats,
            ats_time: s.ats,
            black: 0
        };
    }

    const hunt = new UndeadHunt({
        now: () => s.time,
        enabled: () => true,
        due: () => s.due,
        gap: () => 1000,
        range: () => s.range,
        sample: async () => {
            if (fail_sample) throw new Error("화면 없음");
            return { glow: s.clicks.length ? 150 : 0, exp: null };
        },
        read: async () => read(),
        pause: async (ms) => {
            s.time += ms;
            return read();
        },
        find: async () => [
            { x: 800, y: 390, score: 0.95 },
            { x: 1000, y: 390, score: 0.93 }
        ],
        prepare: async () => {
            s.keys.push("F2");
        },
        press: async () => {
            s.keys.push("F5");
        },
        click: async (point) => {
            s.clicks.push(point.x);
        }
    });

    return { s, hunt };
}

test("사냥 중 늘린 사정거리는 다음 찾기부터 적용된다", async () => {
    const { s, hunt } = fixture();
    s.range = 2;
    await hunt.step();
    s.time += 1000;
    assert.equal(await hunt.step(), false);
    s.range = 3;
    s.time += 1000;
    assert.equal(await hunt.step(), true);
    assert.deepEqual(s.clicks, [800, 1000]);
});

test("입력이 끝난 대상만 기록하고 판독 오류는 실패로 세지 않는다", async () => {
    for (const fail of [true, false]) {
        const { hunt } = fixture(fail);
        assert.equal(await hunt.step(), true);
        assert.deepEqual(hunt.finish(9000), {
            end: 9000, tries: 1, hit: fail ? 0 : 1, miss: 0, up: 0, same: 0
        });
        assert.equal(hunt.finish(9001), null);
    }
});

test("가까운 대상부터 누르고 3초 동안 같은 자리를 제외한다", async () => {
    const { s, hunt } = fixture();

    assert.equal(await hunt.step(), true);
    assert.equal(await hunt.step(), false);

    s.time += 1000;

    assert.equal(await hunt.step(), true);
    assert.deepEqual(s.clicks, [800, 1000]);

    s.time += 3100;

    assert.equal(await hunt.step(), true);
    assert.deepEqual(s.clicks, [800, 1000, 800]);
    assert.deepEqual(s.keys.slice(0, 2), ["F2", "F5"]);
});

test("ATS가 꺼졌거나 귀환 시간이면 턴 언데드를 쓰지 않는다", async () => {
    const { s, hunt } = fixture();

    s.ats = false;
    assert.equal(await hunt.step(), false);

    s.ats = true;
    s.due = true;
    assert.equal(await hunt.step(), false);

    assert.deepEqual(s.keys, []);
    assert.deepEqual(s.clicks, []);
});

test("HP 위험 예외는 무시하지 않는다", async () => {
    const { s, hunt } = fixture();

    s.danger = true;

    await assert.rejects(hunt.step(), /HP 위험/);
    assert.equal(hunt.finish(9000), null);

    assert.deepEqual(s.keys, []);
    assert.deepEqual(s.clicks, []);
});
