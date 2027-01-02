import test from "node:test";
import assert from "node:assert/strict";

import type { Eyes, Look } from "../src/core/eyes.ts";
import type { Clock } from "../src/core/ports.ts";
import { InputBlocked } from "../src/core/guard.ts";
import { HuntEyes } from "../src/ext/hunt_eyes.ts";
import { RemoteEyes } from "../src/ext/remote_eyes.ts";
import type { SceneAsk } from "../src/ext/protocol.ts";

function look(sequence: number, at: number): Look {
    return {
        at,
        sequence,
        hp: 90,
        mp: 70,
        zone: "COMBAT",
        zone_seen: true,
        town_combat: false,
        place: "LAND",
        other_place: false,
        ats: true,
        ats_time: true,
        black: 0
    };
}

function fixture() {
    const state = {
        now: 10000,
        sequence: 1,
        active: true,
        attempts: 0,
        waits: 0,
        failures: 0,
        request_ms: 100,
        frame_ms: 100,
        limits: [] as number[],
        after: [] as number[]
    };

    const clock: Clock = {
        now: () => state.now,
        async wait(ms) {
            state.now += ms;
        }
    };

    async function request<T>(value: T, timeout = 3000): Promise<T> {
        state.attempts++;
        state.limits.push(timeout);

        const elapsed = Math.min(timeout, state.request_ms);
        state.now += elapsed;

        if (state.request_ms > timeout || state.attempts <= state.failures) {
            throw new Error("화면 판독 실패");
        }

        return value;
    }

    const source: Eyes = {
        look: () => look(state.sequence, state.now),

        async next(after, timeout) {
            state.waits++;
            state.after.push(after);

            if (state.frame_ms > timeout) {
                state.now += timeout;
                return null;
            }

            state.now += state.frame_ms;
            state.sequence++;

            return look(state.sequence, state.now);
        },

        find: (_name, timeout) => request([], timeout),
        portal: (_previous, _avoid, timeout) => request(null, timeout),
        equip: (timeout) => request<1 | 2 | null>(2, timeout),
        slots: (timeout) => request({
            tab: 1 as const,
            slots: Array<number>(8).fill(10)
        }, timeout),
        lines: (timeout) => request([], timeout),
        thumb: (timeout) => request(new Uint8Array(72 * 42), timeout)
    };

    const eyes = new HuntEyes({
        eyes: source,
        clock,
        current: () => state.active
    });

    return { state, source, eyes };
}

test("그림 찾기 실패 뒤 새 화면을 기다려 성공한다", async () => {
    const { state, eyes } = fixture();
    state.failures = 1;

    assert.deepEqual(await eyes.find("bookmark"), []);
    assert.equal(state.attempts, 2);
    assert.equal(state.waits, 1);
    assert.deepEqual(state.after, [1]);
});

test("모든 사냥 화면 요청에 재시도를 적용한다", async () => {
    const requests = [
        (eyes: Eyes) => eyes.find("opt_land"),
        (eyes: Eyes) => eyes.portal(true, [{ x: 12, y: 34 }]),
        (eyes: Eyes) => eyes.equip(),
        (eyes: Eyes) => eyes.lines(),
        (eyes: Eyes) => eyes.thumb()
    ];

    for (const request of requests) {
        const { state, eyes } = fixture();
        state.failures = 2;

        await request(eyes);

        assert.equal(state.attempts, 3);
        assert.equal(state.waits, 2);
        assert.deepEqual(state.after, [1, 2]);
    }
});

test("빈 목록과 null은 정상 판독으로 처리한다", async () => {
    const { state, eyes } = fixture();

    assert.equal(await eyes.portal(false, []), null);
    assert.deepEqual(await eyes.lines(), []);
    assert.equal(state.attempts, 2);
    assert.equal(state.waits, 0);
});

test("세 번 실패하면 네 번째 요청을 보내지 않는다", async () => {
    const { state, eyes } = fixture();
    state.failures = 10;

    await assert.rejects(eyes.equip(), /판독 실패/);

    assert.equal(state.attempts, 3);
    assert.equal(state.waits, 2);
});

test("첫 요청이 3초 걸리면 다음 요청은 남은 시간만 사용한다", async () => {
    const { state, eyes } = fixture();

    state.request_ms = 3000;
    state.frame_ms = 150;
    state.failures = 5;

    await assert.rejects(eyes.equip(), /판독 실패/);

    assert.equal(state.now, 15000);
    assert.equal(state.attempts, 2);
    assert.deepEqual(state.limits, [5000, 1850]);
});

test("새 화면이 오지 않으면 5초 안에 끝낸다", async () => {
    const { state, eyes } = fixture();

    state.failures = 1;
    state.frame_ms = 10000;

    await assert.rejects(eyes.find("bookmark"), /판독 실패/);

    assert.equal(state.attempts, 1);
    assert.equal(state.waits, 1);
    assert.equal(state.now, 15000);
});

test("요청 도중 정지하면 새 화면을 기다리지 않는다", async () => {
    const { state, source, eyes } = fixture();

    source.equip = async () => {
        state.active = false;
        throw new Error("화면 판독 취소");
    };

    await assert.rejects(eyes.equip(), InputBlocked);
    assert.equal(state.waits, 0);
});

test("새 화면을 기다리는 중 정지하면 다시 요청하지 않는다", async () => {
    const { state, source, eyes } = fixture();

    state.failures = 1;

    source.next = async () => {
        state.active = false;
        return look(2, state.now);
    };

    await assert.rejects(eyes.thumb(), InputBlocked);
    assert.equal(state.attempts, 1);
});

test("연결이 끊기면 대기 중인 요청을 즉시 끝낸다", async () => {
    const sent: SceneAsk[] = [];
    const remote = new RemoteEyes((message) => sent.push(message));
    let active = true;

    const eyes = new HuntEyes({
        eyes: remote,
        clock: {
            now: () => Date.now(),
            wait: async () => undefined
        },
        current: () => active
    });

    const result = eyes.find("bookmark");

    active = false;
    remote.disconnect();

    await assert.rejects(result, InputBlocked);
    assert.equal(sent.length, 1);
    assert.equal(eyes.look(), null);
});

test("응답이 없는 요청에도 남은 시간 제한이 적용된다", async () => {
    const sent: SceneAsk[] = [];
    const remote = new RemoteEyes((message) => sent.push(message));

    await assert.rejects(remote.equip(20), /시간/);

    assert.equal(sent.length, 1);
    remote.disconnect();
});

test("낮은 순위 판독의 양보 시간은 요청과 재시도 한도에서 모두 뺀다", async t => {
    t.mock.timers.enable({ apis: ["Date", "setTimeout"], now: 10000 });
    let id = 0;
    const remote = new RemoteEyes(message => { id = message.id; });
    const eyes = new HuntEyes({
        eyes: remote,
        current: () => true,
        clock: { now: () => Date.now(), wait: async () => {} }
    });
    const answer = eyes.exp_recover(250);
    t.mock.timers.tick(100);
    remote.receive({ action: "defer", id, paused: true });
    t.mock.timers.tick(800);
    remote.receive({ action: "defer", id, paused: false });
    t.mock.timers.tick(100);
    remote.receive({ action: "answer", id, value: true });
    assert.equal(await answer, true);
});
