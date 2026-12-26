import test from "node:test";
import assert from "node:assert/strict";
import {
    BLOCK,
    Guard,
    InputBlocked,
    SafeInput
} from "../src/core/guard.ts";
import type { GuardFacts } from "../src/core/guard.ts";
import type {
    Clock,
    InputPort
} from "../src/core/ports.ts";
import { require_key } from "../src/core/keys.ts";

const facts: GuardFacts = {
    game_found: true,
    fully_visible: true,
    last_frame_at: 9500,
    video_live: true,
    video_focused: true,
    disconnected: false,
    click_on_video: true
};

function make_port(events: string[]): InputPort {
    return {
        async key_down(key) {
            events.push(`누름 ${key.code}`);
        },

        async key_up(key) {
            events.push(`뗌 ${key.code}`);
        },

        async mouse_move() {
            events.push("마우스 이동");
        },

        async mouse_down() {
            events.push("마우스 누름");
        },

        async mouse_up() {
            events.push("마우스 뗌");
        }
    };
}

function make_clock(): Clock {
    let now = 10000;

    return {
        now: () => now,
        async wait(ms) {
            now += ms;
        }
    };
}

test("더블클릭은 위치를 네 번 확인하고 80ms 뒤 두 번째로 누른다", async () => {
    const guard = new Guard();
    const clock = make_clock();
    const events: string[] = [];
    const port = make_port(events);
    let checks = 0;

    port.mouse_down = async (_point, count) => {
        events.push(`누름 ${count} ${clock.now()}`);
    };

    port.mouse_up = async (_point, count) => {
        events.push(`뗌 ${count}`);
    };

    const input = new SafeInput(guard, port, clock);
    const token = guard.start();

    await input.click(token, async () => {
        checks++;
        guard.check(facts, clock.now(), "click", token);
        return { x: 100, y: 200 };
    }, 2);

    assert.equal(checks, 4);
    assert.equal(input.sent, 2);
    assert.deepEqual(events, [
        "마우스 이동",
        "누름 1 10000",
        "뗌 1",
        "마우스 이동",
        "누름 2 10080",
        "뗌 2"
    ]);
});

test("더블클릭 도중 정지하면 두 번째로 누르지 않는다", async () => {
    const guard = new Guard();
    const events: string[] = [];
    const clock = make_clock();
    const wait = clock.wait;

    clock.wait = async (ms) => {
        await wait(ms);

        if (ms === 80) {
            guard.stop();
        }
    };

    const input = new SafeInput(guard, make_port(events), clock);
    const token = guard.start();

    await assert.rejects(
        input.click(token, async () => ({ x: 100, y: 200 }), 2),
        (error: unknown) => error instanceof InputBlocked
            && error.message === BLOCK.stopped
    );

    assert.equal(input.sent, 1);
    assert.deepEqual(events, [
        "마우스 이동",
        "마우스 누름",
        "마우스 뗌"
    ]);
});

test("더블클릭 두 번째 위치가 바뀌면 다시 누르지 않는다", async () => {
    const guard = new Guard();
    const events: string[] = [];
    const input = new SafeInput(guard, make_port(events), make_clock());
    const token = guard.start();
    let checks = 0;

    await assert.rejects(
        input.click(token, async () => {
            checks++;
            return { x: checks >= 3 ? 150 : 100, y: 200 };
        }, 2),
        InputBlocked
    );

    assert.equal(input.sent, 1);
    assert.deepEqual(events, [
        "마우스 이동",
        "마우스 누름",
        "마우스 뗌"
    ]);
});

test("더블클릭 두 번째 검사에서 포커스가 빠지면 누르지 않는다", async () => {
    const guard = new Guard();
    const events: string[] = [];
    const clock = make_clock();
    const input = new SafeInput(guard, make_port(events), clock);
    const token = guard.start();
    let checks = 0;

    await assert.rejects(
        input.click(token, async () => {
            checks++;

            guard.check({
                ...facts,
                video_focused: checks < 4
            }, clock.now(), "click", token);

            return { x: 100, y: 200 };
        }, 2),
        (error: unknown) => error instanceof InputBlocked
            && error.message === BLOCK.focus
    );

    assert.equal(input.sent, 1);
    assert.deepEqual(events, [
        "마우스 이동",
        "마우스 누름",
        "마우스 뗌",
        "마우스 이동"
    ]);
});

test("대기와 멈춤에는 입력할 수 없다", () => {
    const guard = new Guard();

    assert.equal(guard.state, "waiting");
    assert.equal(guard.reason(facts, 10000), BLOCK.waiting);

    guard.start();

    assert.equal(guard.state, "running");
    assert.equal(guard.reason(facts, 10000), null);

    guard.stop();

    assert.equal(guard.state, "stopped");
    assert.equal(guard.reason(facts, 10000), BLOCK.stopped);
});

test("모든 입력 차단 이유를 구분한다", () => {
    const guard = new Guard();
    guard.start();

    assert.equal(guard.reason({
        ...facts,
        game_found: false
    }, 10000), BLOCK.missing);

    assert.equal(guard.reason({
        ...facts,
        fully_visible: false
    }, 10000), BLOCK.clipped);

    assert.equal(guard.reason({
        ...facts,
        last_frame_at: 8999
    }, 10000), BLOCK.frame);

    assert.equal(guard.reason({
        ...facts,
        last_frame_at: 9000
    }, 10000), null);

    assert.equal(guard.reason({
        ...facts,
        last_frame_at: 0
    }, 10000), BLOCK.frame);

    assert.equal(guard.reason({
        ...facts,
        last_frame_at: 10001
    }, 10000), BLOCK.frame);

    assert.equal(guard.reason({
        ...facts,
        video_focused: false
    }, 10000), BLOCK.focus);

    assert.equal(guard.reason({
        ...facts,
        disconnected: true
    }, 10000), BLOCK.disconnected);

    assert.equal(guard.reason({
        ...facts,
        click_on_video: false
    }, 10000, "click"), BLOCK.covered);
});

test("포커스 클릭만 VIDEO 포커스 조건에서 제외한다", () => {
    const guard = new Guard();
    guard.start();

    const unfocused = { ...facts, video_focused: false };

    assert.equal(guard.reason(unfocused, 10000, "focus"), null);
    assert.equal(guard.reason(unfocused, 10000, "key"), BLOCK.focus);
    assert.equal(guard.reason(unfocused, 10000, "click"), BLOCK.focus);

    assert.equal(guard.reason({
        ...unfocused,
        click_on_video: false
    }, 10000, "focus"), BLOCK.covered);

    assert.equal(guard.reason({
        ...unfocused,
        last_frame_at: 1
    }, 10000, "focus"), BLOCK.frame);
});

test("멈춤이 다른 차단 이유보다 우선한다", () => {
    const guard = new Guard();
    const token = guard.start();
    guard.stop();

    assert.equal(guard.reason({
        game_found: false,
        fully_visible: false,
        last_frame_at: 0,
        video_live: false,
        video_focused: false,
        disconnected: true,
        click_on_video: false
    }, 10000, "focus", token), BLOCK.stopped);

    assert.throws(() => guard.assert_current(token), InputBlocked);
});

test("다시 시작해도 이전 순서를 이어서 실행하지 않는다", () => {
    const guard = new Guard();
    const old = guard.start();

    guard.stop();
    const fresh = guard.start();

    assert.notEqual(old, fresh);
    assert.equal(guard.current(old), false);
    assert.equal(guard.current(fresh), true);
    assert.equal(guard.reason(facts, 10000, "key", old), BLOCK.cancelled);
});

test("키를 50ms 누르고 다음 키까지 100ms 이상 띄운다", async () => {
    const events: string[] = [];
    const guard = new Guard();
    const token = guard.start();
    const clock = make_clock();
    const port = make_port(events);
    const times: number[] = [];

    port.key_down = async () => {
        times.push(clock.now());
    };

    const input = new SafeInput(guard, port, clock);

    await input.press(require_key("F1"), token, async () => {});
    assert.equal(clock.now(), 10050);

    await input.press(require_key("F2"), token, async () => {});

    assert.deepEqual(times, [10000, 10100]);
    assert.equal(clock.now(), 10150);
});

test("입력 직전 검사가 끝난 뒤 실제 키 누름 시각을 돌려준다", async () => {
    const events: string[] = [];
    const guard = new Guard();
    const token = guard.start();
    const clock = make_clock();
    const input = new SafeInput(guard, make_port(events), clock);

    const sent_at = await input.press(
        require_key("F2"),
        token,
        async () => {
            await clock.wait(83);
        }
    );

    assert.equal(sent_at, 10083);
    assert.equal(clock.now(), 10133);
    assert.deepEqual(events, ["누름 F2", "뗌 F2"]);
});

test("조합키는 마지막 G를 누른 시각을 돌려준다", async () => {
    const events: string[] = [];
    const guard = new Guard();
    const token = guard.start();
    const clock = make_clock();
    const input = new SafeInput(guard, make_port(events), clock);

    const sent_at = await input.press(
        require_key("Alt+G"),
        token,
        async () => {
            await clock.wait(30);
        }
    );

    assert.equal(sent_at, 10060);
    assert.equal(clock.now(), 10110);

    assert.deepEqual(events, [
        "누름 AltLeft",
        "누름 KeyG",
        "뗌 KeyG",
        "뗌 AltLeft"
    ]);
});

test("키가 눌린 동안 멈추면 키를 떼고 다음 입력을 취소한다", async () => {
    const events: string[] = [];
    const guard = new Guard();
    const token = guard.start();

    let input: SafeInput;

    const clock: Clock = {
        now: () => 10000,
        async wait(ms) {
            if (ms === 50) {
                await input.stop();
                return;
            }

            // 정상 떼기 응답보다 시간 제한을 먼저 완료하지 않는다.
            await new Promise<void>(() => {});
        }
    };

    input = new SafeInput(guard, make_port(events), clock);

    await assert.rejects(
        input.press(require_key("F1"), token, async () => {}),
        InputBlocked
    );

    await assert.rejects(
        input.press(require_key("F2"), token, async () => {}),
        InputBlocked
    );

    assert.deepEqual(events, ["누름 F1", "뗌 F1"]);
});

test("Alt+G를 누르고 G와 Alt 순서로 뗀다", async () => {
    const events: string[] = [];
    const guard = new Guard();
    const token = guard.start();
    const input = new SafeInput(guard, make_port(events), make_clock());

    await input.press(require_key("Alt+G"), token, async () => {});

    assert.deepEqual(events, [
        "누름 AltLeft",
        "누름 KeyG",
        "뗌 KeyG",
        "뗌 AltLeft"
    ]);
});

test("Alt를 누른 뒤 멈추면 G를 보내지 않는다", async () => {
    const events: string[] = [];
    const guard = new Guard();
    const token = guard.start();
    const port = make_port(events);

    port.key_down = async (key) => {
        events.push(`누름 ${key.code}`);
        guard.stop();
    };

    const input = new SafeInput(guard, port, make_clock());

    await assert.rejects(
        input.press(require_key("Alt+G"), token, async () => {}),
        InputBlocked
    );

    assert.deepEqual(events, ["누름 AltLeft", "뗌 AltLeft"]);
});

test("입력 직전 검사 중 멈추면 키를 보내지 않는다", async () => {
    const events: string[] = [];
    const guard = new Guard();
    const token = guard.start();
    const input = new SafeInput(guard, make_port(events), make_clock());

    await assert.rejects(input.press(
        require_key("F1"),
        token,
        async () => {
            guard.stop();
        }
    ), InputBlocked);

    assert.deepEqual(events, []);
});

test("마우스 이동 뒤 위치가 바뀌면 누르지 않는다", async () => {
    const events: string[] = [];
    const guard = new Guard();
    const token = guard.start();
    const input = new SafeInput(guard, make_port(events), make_clock());
    let x = 10;

    await assert.rejects(input.click(token, async () => {
        x += 10;
        return { x, y: 20 };
    }), InputBlocked);

    assert.deepEqual(events, ["마우스 이동"]);
});

test("마우스가 눌린 직후 멈춰도 뗀다", async () => {
    const events: string[] = [];
    const guard = new Guard();
    const token = guard.start();
    const port = make_port(events);

    port.mouse_down = async () => {
        events.push("마우스 누름");
        guard.stop();
    };

    const input = new SafeInput(guard, port, make_clock());

    await assert.rejects(
        input.click(token, async () => ({ x: 10, y: 20 })),
        InputBlocked
    );

    assert.deepEqual(events, [
        "마우스 이동",
        "마우스 누름",
        "마우스 뗌"
    ]);
});
