import test from "node:test";
import assert from "node:assert/strict";

import { BLOCK, InputBlocked } from "../src/core/guard.ts";
import type { Clock } from "../src/core/ports.ts";
import {
    HUNT_RETRY_MS,
    retry_hunt_input
} from "../src/ext/hunt_retry.ts";
import type { RetryOptions } from "../src/ext/hunt_retry.ts";

function fixture() {
    const state = {
        now: 10000,
        sent: 0,
        active: true,
        focuses: 0,
        attempts: 0
    };

    const clock: Clock = {
        now: () => state.now,
        async wait(ms) {
            state.now += ms;
        }
    };

    const options: RetryOptions = {
        clock,
        current: () => state.active,
        sent: () => state.sent,
        async focus() {
            state.focuses++;
            return true;
        }
    };

    return { state, options };
}

test("선택 클릭이 가려지면 기다리거나 다시 보내지 않는다", async () => {
    const { state, options } = fixture();
    await assert.rejects(retry_hunt_input({ ...options, cursor: true }, async () => {
        state.attempts++;
        throw new InputBlocked(BLOCK.covered);
    }), new InputBlocked(BLOCK.covered));
    assert.equal(state.attempts, 1);
    assert.equal(state.now, 10000);
});

test("필수 클릭은 가림 정리를 한 번만 하고 위치를 다시 검사한다", async () => {
    const { state, options } = fixture();
    let closes = 0;
    await retry_hunt_input({ ...options, covered: async () => { closes++; } }, async () => {
        if (++state.attempts <= 2) throw new InputBlocked(BLOCK.covered);
    });
    assert.equal(closes, 1);
    assert.equal(state.attempts, 3);
});

test("화면이 잠깐 쉬면 입력을 보내기 전에 다시 확인한다", async () => {
    const { state, options } = fixture();

    await retry_hunt_input(options, async () => {
        state.attempts++;

        if (state.now < 11000) {
            throw new InputBlocked(BLOCK.frame);
        }

        state.sent++;
    });

    assert.equal(state.now, 11000);
    assert.equal(state.sent, 1);
    assert.equal(state.attempts, 11);
});

test("검사 순서가 겹친 거절은 다시 시도한다", async () => {
    const { state, options } = fixture();

    await retry_hunt_input(options, async () => {
        state.attempts++;

        if (state.attempts === 1) {
            throw new InputBlocked(BLOCK.cancelled);
        }

        state.sent++;
    });

    assert.equal(state.sent, 1);
    assert.equal(state.attempts, 2);
});

test("3초가 지나면 입력을 더 시도하지 않는다", async () => {
    const { state, options } = fixture();

    await assert.rejects(
        retry_hunt_input(options, async () => {
            state.attempts++;
            throw new InputBlocked(BLOCK.stream);
        }),
        (error: unknown) => error instanceof InputBlocked
            && error.message === BLOCK.stream
    );

    assert.equal(state.now, 10000 + HUNT_RETRY_MS);
    assert.equal(state.attempts, 30);
    assert.equal(state.sent, 0);
});

test("키를 보낸 뒤 거절되면 다시 보내지 않는다", async () => {
    const { state, options } = fixture();

    await assert.rejects(
        retry_hunt_input(options, async () => {
            state.attempts++;
            state.sent++;
            throw new InputBlocked(BLOCK.cancelled);
        }),
        InputBlocked
    );

    assert.equal(state.attempts, 1);
    assert.equal(state.sent, 1);
});

test("첫 클릭이 나간 뒤에는 더블클릭 전체를 반복하지 않는다", async () => {
    const { state, options } = fixture();

    await assert.rejects(
        retry_hunt_input(options, async () => {
            state.attempts++;
            state.sent++;
            throw new InputBlocked(BLOCK.focus);
        }),
        InputBlocked
    );

    assert.equal(state.attempts, 1);
    assert.equal(state.focuses, 0);
    assert.equal(state.sent, 1);
});

test("포커스는 클릭 없이 한 번만 복구한다", async () => {
    const { state, options } = fixture();

    await retry_hunt_input(options, async () => {
        state.attempts++;

        if (state.focuses === 0) {
            throw new InputBlocked(BLOCK.focus);
        }

        state.sent++;
    });

    assert.equal(state.focuses, 1);
    assert.equal(state.attempts, 2);
    assert.equal(state.sent, 1);
});

test("포커스가 계속 빠지면 복구를 반복하지 않는다", async () => {
    const { state, options } = fixture();

    await assert.rejects(
        retry_hunt_input(options, async () => {
            state.attempts++;
            throw new InputBlocked(BLOCK.focus);
        }),
        InputBlocked
    );

    assert.equal(state.focuses, 1);
    assert.equal(state.attempts, 2);
});

test("기다리는 중 정지하면 입력하지 않는다", async () => {
    const { state, options } = fixture();

    options.clock.wait = async (ms) => {
        state.now += ms;
        state.active = false;
    };

    await assert.rejects(
        retry_hunt_input(options, async () => {
            state.attempts++;
            throw new InputBlocked(BLOCK.frame);
        }),
        InputBlocked
    );

    assert.equal(state.attempts, 1);
    assert.equal(state.sent, 0);
});

test("다른 기기 연결과 입력 오류는 재시도하지 않는다", async () => {
    for (const error of [
        new InputBlocked(BLOCK.other_device),
        new InputBlocked(BLOCK.disconnected),
        new InputBlocked(BLOCK.stopped),
        new Error("입력 전송 실패")
    ]) {
        const { state, options } = fixture();

        await assert.rejects(
            retry_hunt_input(options, async () => {
                state.attempts++;
                throw error;
            }),
            (caught: unknown) => caught === error
        );

        assert.equal(state.attempts, 1);
    }
});

test("포커스 복구 중 구매·검색 창이 닫히면 키를 다시 보내지 않는다", async () => {
    const { state, options } = fixture();
    options.still_open = async () => state.focuses === 0;
    await assert.rejects(retry_hunt_input(options, async () => {
        if (++state.attempts === 1) throw new InputBlocked(BLOCK.focus);
        state.sent++;
    }), /상점 입력 창/);
    assert.equal(state.focuses, 1);
    assert.equal(state.attempts, 1);
    assert.equal(state.sent, 0);
});
