import test from "node:test";
import assert from "node:assert/strict";
import {
    BLOCK,
    Guard,
    InputBlocked,
    RELEASE_MS,
    SafeInput
} from "../src/core/guard.ts";
import type { GuardFacts } from "../src/core/guard.ts";
import type { Clock, InputPort } from "../src/core/ports.ts";
import { require_key } from "../src/core/keys.ts";
import { TimeoutError, with_timeout } from "../src/core/timeout.ts";

function deferred() {
    let resolve!: () => void;
    let reject!: (error: Error) => void;

    const promise = new Promise<void>((yes, no) => {
        resolve = yes;
        reject = no;
    });

    return { promise, resolve, reject };
}

class ManualClock implements Clock {
    private time = 10000;
    private waits: Array<{ at: number; resolve: () => void }> = [];

    now(): number {
        return this.time;
    }

    wait(ms: number): Promise<void> {
        return new Promise((resolve) => {
            this.waits.push({ at: this.time + ms, resolve });
        });
    }

    advance(ms: number): void {
        this.time += ms;
        const ready = this.waits.filter((item) => item.at <= this.time);
        this.waits = this.waits.filter((item) => item.at > this.time);

        for (const item of ready) {
            item.resolve();
        }
    }
}

function make_port(events: string[]): InputPort {
    return {
        async key_down(key) {
            events.push(`누름 ${key.code}`);
        },
        async key_up(key) {
            events.push(`뗌 ${key.code}`);
        },
        async mouse_move() {
            events.push("이동");
        },
        async mouse_down() {
            events.push("마우스 누름");
        },
        async mouse_up() {
            events.push("마우스 뗌");
        }
    };
}

test("시간 제한 뒤 도착한 응답은 결과를 바꾸지 않는다", async () => {
    const clock = new ManualClock();
    const delayed = deferred();
    const task = with_timeout(delayed.promise, clock, 700, "시간 초과");

    clock.advance(699);

    let finished = false;
    void task.then(
        () => { finished = true; },
        () => { finished = true; }
    );

    await Promise.resolve();
    assert.equal(finished, false);

    clock.advance(1);
    await assert.rejects(task, TimeoutError);

    delayed.resolve();
    await assert.rejects(task, TimeoutError);
});

test("원본 영상이 미확인이면 키와 두 종류의 클릭을 모두 막는다", () => {
    const guard = new Guard();
    guard.start();

    const facts: GuardFacts = {
        game_found: true,
        fully_visible: true,
        last_frame_at: 9900,
        video_live: false,
        video_focused: true,
        disconnected: false,
        click_on_video: true
    };

    for (const kind of ["key", "focus", "click"] as const) {
        assert.equal(guard.reason(facts, 10000, kind), BLOCK.stream);
        assert.equal(guard.reason({
            ...facts,
            video_live: true
        }, 10000, kind), null);
    }

    const unknown = { ...facts } as Partial<GuardFacts>;
    delete unknown.video_live;

    assert.equal(guard.reason(unknown as GuardFacts, 10000), BLOCK.stream);
});

test("key_down 응답이 걸려도 즉시 떼고 늦게 G를 보내지 않는다", async () => {
    const guard = new Guard();
    const token = guard.start();
    const clock = new ManualClock();
    const events: string[] = [];
    const port = make_port(events);
    const sent = deferred();
    const blocked = deferred();

    port.key_down = async (key) => {
        events.push(`누름 ${key.code}`);
        sent.resolve();
        await blocked.promise;
    };

    const input = new SafeInput(guard, port, clock);
    const pressing = input.press(require_key("Alt+G"), token, async () => {});
    const cancelled = assert.rejects(pressing, InputBlocked);

    await sent.promise;
    await input.stop();

    assert.equal(guard.state, "stopped");
    assert.equal(clock.now(), 10000);
    assert.deepEqual(events, ["누름 AltLeft", "뗌 AltLeft"]);

    blocked.resolve();
    await cancelled;

    assert.deepEqual(events, ["누름 AltLeft", "뗌 AltLeft"]);
});

test("G 떼기 응답이 걸려도 Alt 떼기를 보내고 700ms에 끝낸다", async () => {
    const guard = new Guard();
    const token = guard.start();
    const clock = new ManualClock();
    const events: string[] = [];
    const port = make_port(events);
    const both_down = deferred();
    const blocked = deferred();

    port.key_down = async (key) => {
        events.push(`누름 ${key.code}`);

        if (key.code === "KeyG") {
            both_down.resolve();
        }
    };

    port.key_up = async (key) => {
        events.push(`뗌 ${key.code}`);

        if (key.code === "KeyG") {
            await blocked.promise;
        }
    };

    const input = new SafeInput(guard, port, clock);
    const pressing = input.press(require_key("Alt+G"), token, async () => {});
    const cancelled = assert.rejects(pressing, InputBlocked);

    await both_down.promise;

    const stopping = input.stop();
    const timed_out = assert.rejects(stopping, TimeoutError);

    assert.equal(guard.state, "stopped");
    assert.deepEqual(events, [
        "누름 AltLeft",
        "누름 KeyG",
        "뗌 KeyG",
        "뗌 AltLeft"
    ]);

    clock.advance(RELEASE_MS);
    await timed_out;

    assert.equal(clock.now(), 10700);

    blocked.resolve();
    await cancelled;

    assert.equal(events.length, 4);
});

test("일반 떼기가 이미 걸린 경우에도 정지 제한 시간을 적용한다", async () => {
    const guard = new Guard();
    const token = guard.start();
    const clock = new ManualClock();
    const events: string[] = [];
    const port = make_port(events);
    const waiting = deferred();
    const released = deferred();
    const pressed = deferred();

    port.key_down = async (key) => {
        events.push(`누름 ${key.code}`);
        pressed.resolve();
    };

    port.key_up = async (key) => {
        events.push(`뗌 ${key.code}`);
        waiting.resolve();
        await released.promise;
    };

    const input = new SafeInput(guard, port, clock);
    const pressing = input.press(require_key("F1"), token, async () => {});
    const cancelled = assert.rejects(pressing, InputBlocked);

    await pressed.promise;

    // 누름 응답 뒤 50ms 대기가 등록될 때까지 진행한다.
    for (let i = 0; i < 10; i++) {
        await Promise.resolve();
    }

    clock.advance(50);
    await waiting.promise;

    const stopping = assert.rejects(input.stop(), TimeoutError);

    clock.advance(RELEASE_MS);
    await stopping;

    assert.deepEqual(events, ["누름 F1", "뗌 F1"]);

    released.resolve();
    await cancelled;
});

test("검사 응답이 정지 뒤 도착해도 새 누름이 나가지 않는다", async () => {
    const guard = new Guard();
    const token = guard.start();
    const clock = new ManualClock();
    const events: string[] = [];
    const input = new SafeInput(guard, make_port(events), clock);
    const check = deferred();

    const pressing = input.press(
        require_key("F1"),
        token,
        () => check.promise
    );

    const cancelled = assert.rejects(pressing, InputBlocked);

    await input.stop();
    guard.start();
    check.resolve();

    await cancelled;
    assert.deepEqual(events, []);
});

test("마우스 누름 응답이 걸려도 떼기를 전송한다", async () => {
    const guard = new Guard();
    const token = guard.start();
    const clock = new ManualClock();
    const events: string[] = [];
    const port = make_port(events);
    const down = deferred();
    const sent = deferred();

    port.mouse_down = async () => {
        events.push("마우스 누름");
        sent.resolve();
        await down.promise;
    };

    const input = new SafeInput(guard, port, clock);
    const clicking = input.click(token, async () => ({ x: 5, y: 10 }));
    const cancelled = assert.rejects(clicking, InputBlocked);

    await sent.promise;
    await input.stop();

    assert.deepEqual(events, ["이동", "마우스 누름", "마우스 뗌"]);

    down.resolve();
    await cancelled;
    assert.equal(events.length, 3);
});

test("한 떼기 요청이 실패해도 나머지 조합키를 모두 뗀다", async () => {
    const guard = new Guard();
    const token = guard.start();
    const clock = new ManualClock();
    const events: string[] = [];
    const port = make_port(events);
    const sent = deferred();

    port.key_down = async (key) => {
        events.push(`누름 ${key.code}`);

        if (key.code === "KeyG") {
            sent.resolve();
        }
    };

    port.key_up = async (key) => {
        events.push(`뗌 ${key.code}`);

        if (key.code === "KeyG") {
            throw new Error("시험용 실패");
        }
    };

    const input = new SafeInput(guard, port, clock);
    const pressing = input.press(require_key("Alt+G"), token, async () => {});
    const rejected = assert.rejects(pressing);

    await sent.promise;
    await assert.rejects(input.stop(), /모두 떼지 못했습니다/);
    await rejected;

    assert.deepEqual(events, [
        "누름 AltLeft",
        "누름 KeyG",
        "뗌 KeyG",
        "뗌 AltLeft"
    ]);
});
