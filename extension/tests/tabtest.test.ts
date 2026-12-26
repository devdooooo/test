import test from "node:test";
import assert from "node:assert/strict";
import { Guard } from "../src/core/guard.ts";
import type {
    Clock,
    PixelSample
} from "../src/core/ports.ts";
import {
    mean_absolute_difference,
    run_tab_test,
    test_keys,
    TEST_KEYS
} from "../src/core/tabtest.ts";

interface FakeOptions {
    current_tab?: number;
    missed?: number[];
    stop_after?: number;
    change?: number;
    stop_during_wait?: boolean;
}

function fake_game(options: FakeOptions = {}) {
    const guard = new Guard();
    const token = guard.start();
    const sent: string[] = [];
    const times: number[] = [];

    let now = 10000;
    let focus_count = 0;
    let color = 20;
    let pending_at = Infinity;
    let pending_color = color;
    let sequence = 0;

    function update(): void {
        if (now >= pending_at) {
            color = pending_color;
            pending_at = Infinity;
        }
    }

    const clock: Clock = {
        now: () => now,

        async wait(ms) {
            now += ms;
            update();

            if (options.stop_during_wait && sent.length === 2) {
                guard.stop();
            }
        }
    };

    async function focus(): Promise<void> {
        focus_count++;
    }

    async function press(key: string): Promise<number> {
        const sent_at = now;
        sent.push(key);
        times.push(now);

        if (!options.missed?.includes(sent.length)) {
            pending_at = now + 106;
            pending_color = color === 20
                ? 20 + (options.change ?? 30)
                : 20;
        }

        await clock.wait(50);
        return sent_at;
    }

    async function sample(): Promise<PixelSample> {
        update();
        sequence++;

        return {
            at: now,
            sequence,
            pixels: Array.from({ length: 48 }, () => color)
        };
    }

    async function run(threshold = 8) {
        return run_tab_test({
            guard,
            token,
            clock,
            focus,
            press,
            sample,
            threshold,
            current_tab: () => options.current_tab ?? null,
            progress(step) {
                if (options.stop_after === sent.length && step.changed) {
                    guard.stop();
                }
            }
        });
    }

    return {
        guard,
        token,
        clock,
        sent,
        times,
        run,
        focus_count: () => focus_count
    };
}

test("색 평균 절대차를 계산한다", () => {
    assert.equal(mean_absolute_difference(
        [0, 10, 20, 30],
        [10, 0, 30, 20]
    ), 10);

    assert.equal(mean_absolute_difference([0, 255], [255, 0]), 255);
    assert.equal(mean_absolute_difference([10], [10]), 0);

    assert.throws(() => mean_absolute_difference([], []));
    assert.throws(() => mean_absolute_difference([1], [1, 2]));
});

test("F2부터 시작해 9번 모두 성공한다", async () => {
    const game = fake_game();
    const result = await game.run();

    assert.deepEqual(game.sent, [...TEST_KEYS]);
    assert.equal(game.focus_count(), 1);
    assert.equal(result.total, 9);
    assert.equal(result.success, 9);
    assert.equal(result.missed, 0);
    assert.equal(result.cancelled, false);
    assert.equal(result.threshold, 8);
    assert.equal(result.average_ms, 110);
    assert.equal(result.longest_ms, 110);

    for (let index = 1; index < game.times.length; index++) {
        assert.equal(game.times[index]! - game.times[index - 1]!, 700);
    }

    for (const step of result.steps) {
        assert.equal(step.changed, true);
        assert.equal(step.difference, 30);
        assert.equal(step.latency_ms, 110);
    }
});

test("현재 탭의 다음 탭부터 9번 시험한다", async () => {
    for (const [tab, cycle] of [
        [1, ["F2", "F3", "F1"]],
        [2, ["F3", "F1", "F2"]],
        [3, ["F1", "F2", "F3"]]
    ] as const) {
        const game = fake_game({ current_tab: tab });
        const result = await game.run();

        assert.deepEqual(game.sent, [...cycle, ...cycle, ...cycle]);
        assert.notEqual(game.sent[0], `F${tab}`);
        assert.equal(result.total, 9);
        assert.equal(result.success, 9);
        assert.equal(result.missed, 0);
        assert.equal(result.threshold, 8);

        for (let i = 1; i < game.times.length; i++) {
            assert.equal(game.times[i]! - game.times[i - 1]!, 700);
        }
    }

    assert.deepEqual(test_keys(null), TEST_KEYS);
    assert.deepEqual(test_keys(0), TEST_KEYS);
    assert.deepEqual(test_keys(4), TEST_KEYS);
});

test("시작 탭을 바꿔도 화면 변화가 없으면 실패한다", async () => {
    const game = fake_game({ current_tab: 2, missed: [1, 9] });
    const result = await game.run();

    assert.equal(game.sent[0], "F3");
    assert.equal(result.total, 9);
    assert.equal(result.success, 7);
    assert.equal(result.missed, 2);
    assert.equal(result.steps[0]?.changed, false);
    assert.equal(result.steps[8]?.changed, false);
});

test("일부 화면 변화가 없으면 누락으로 센다", async () => {
    const game = fake_game({ missed: [2, 5, 9] });
    const result = await game.run();

    assert.equal(result.total, 9);
    assert.equal(result.success, 6);
    assert.equal(result.missed, 3);
    assert.equal(result.average_ms, 110);
    assert.equal(result.cancelled, false);

    for (const index of [1, 4, 8]) {
        assert.equal(result.steps[index]?.changed, false);
        assert.equal(result.steps[index]?.latency_ms, null);
    }

    for (let index = 1; index < game.times.length; index++) {
        assert.equal(game.times[index]! - game.times[index - 1]!, 700);
    }
});

test("기준보다 작은 애니메이션 변화는 성공으로 보지 않는다", async () => {
    const game = fake_game({ change: 4 });
    const result = await game.run();

    assert.equal(result.success, 0);
    assert.equal(result.missed, 9);
    assert.equal(result.average_ms, null);
    assert.equal(result.longest_ms, null);
});

test("설정한 변화 기준을 적용한다", async () => {
    const game = fake_game({ change: 4 });
    const result = await game.run(4);

    assert.equal(result.success, 9);
    assert.equal(result.threshold, 4);
});

test("기준이 0이어도 같은 화면은 성공으로 보지 않는다", async () => {
    const game = fake_game({ change: 0 });
    const result = await game.run(0);

    assert.equal(result.success, 0);
    assert.equal(result.missed, 9);
});

test("세 번째 입력 뒤 멈추면 네 번째 키를 보내지 않는다", async () => {
    const game = fake_game({ stop_after: 3 });
    const result = await game.run();

    assert.equal(result.cancelled, true);
    assert.equal(result.total, 3);
    assert.equal(result.success, 3);
    assert.deepEqual(game.sent, ["F2", "F3", "F1"]);
    assert.equal(game.guard.state, "stopped");
});

test("변화를 기다리는 도중 멈추면 다음 입력을 보내지 않는다", async () => {
    const game = fake_game({ stop_during_wait: true });
    const result = await game.run();

    assert.equal(result.cancelled, true);
    assert.equal(result.total, 1);
    assert.deepEqual(game.sent, ["F2", "F3"]);
});

test("시작 전에 멈춘 경우 포커스 클릭도 하지 않는다", async () => {
    const game = fake_game();
    game.guard.stop();

    const result = await game.run();

    assert.equal(result.cancelled, true);
    assert.equal(result.total, 0);
    assert.equal(game.focus_count(), 0);
    assert.deepEqual(game.sent, []);
});

test("화면을 받지 못하면 키를 보내지 않는다", async () => {
    const game = fake_game();

    const result = await run_tab_test({
        guard: game.guard,
        token: game.token,
        clock: game.clock,
        focus: async () => {},
        press: async () => {
            assert.fail("화면 없이 키를 보내면 안 됩니다.");
        },
        sample: async () => null
    });

    assert.equal(result.cancelled, true);
    assert.equal(result.total, 0);
    assert.match(result.reason, /퀵슬롯/);
});

test("입력 전 검사 시간은 지연에서 빼고 키를 누른 동안의 첫 변화를 찾는다", async () => {
    const guard = new Guard();
    const token = guard.start();
    let now = 10000;
    let sequence = 0;
    let color = 20;
    const history: PixelSample[] = [];
    const dispatch_times: number[] = [];

    const clock: Clock = {
        now: () => now,

        async wait(ms) {
            now += ms;
        }
    };

    function add_sample(at: number, value: number): void {
        history.push({
            at,
            sequence: ++sequence,
            pixels: [value, value, value]
        });

        if (history.length > 40) {
            history.shift();
        }
    }

    const result = await run_tab_test({
        guard,
        token,
        clock,

        async focus() {},

        async press() {
            await clock.wait(85);

            // 입력 전 발생한 변화는 지연 측정에서 제외한다.
            add_sample(now - 10, 240);

            const sent_at = now;
            dispatch_times.push(sent_at);

            add_sample(sent_at + 5, color);

            color = color === 20 ? 100 : 20;

            add_sample(sent_at + 17, color);
            add_sample(sent_at + 35, color);

            await clock.wait(50);

            return sent_at;
        },

        async sample(after_sequence?: number, after_at?: number) {
            if (after_sequence === undefined) {
                add_sample(now, color);
                return history.at(-1) ?? null;
            }

            return history.find((sample) =>
                sample.sequence > after_sequence
                && sample.at >= (after_at ?? 0)
            ) ?? null;
        }
    });

    assert.equal(result.total, 9);
    assert.equal(result.success, 9);
    assert.equal(result.average_ms, 17);
    assert.equal(result.longest_ms, 17);

    for (const [index, step] of result.steps.entries()) {
        assert.equal(step.sent_at, dispatch_times[index]);
        assert.equal(step.latency_ms, 17);
    }
});

test("변화 기준의 범위를 검사한다", async () => {
    const game = fake_game();

    await assert.rejects(game.run(-1), RangeError);
    await assert.rejects(game.run(256), RangeError);
    await assert.rejects(game.run(Number.NaN), RangeError);
});
