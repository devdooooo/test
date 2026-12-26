import type { Clock, PixelSample } from "./ports.ts";
import { Guard, InputBlocked } from "./guard.ts";

export const TEST_KEYS = [
    "F2", "F3", "F1",
    "F2", "F3", "F1",
    "F2", "F3", "F1"
] as const;

export const TEST_INTERVAL_MS = 700;
export const DEFAULT_THRESHOLD = 8;

export function test_keys(current_tab: number | null): readonly string[] {
    if (current_tab !== 1 && current_tab !== 2 && current_tab !== 3) {
        return TEST_KEYS;
    }

    return Array.from({ length: TEST_KEYS.length }, (_, i) =>
        `F${(current_tab + i) % 3 + 1}`);
}

export interface TestStep {
    key: string;
    sent_at: number;
    changed: boolean;
    latency_ms: number | null;
    difference: number;
}

export interface TestResult {
    started_at: number;
    finished_at: number;
    threshold: number;
    total: number;
    success: number;
    missed: number;
    average_ms: number | null;
    longest_ms: number | null;
    cancelled: boolean;
    reason: string;
    steps: TestStep[];
}

export interface TabTestOptions {
    guard: Guard;
    token: number;
    clock: Clock;
    focus(): Promise<void>;
    press(key: string): Promise<number>;
    sample(after_sequence?: number, after_at?: number): Promise<PixelSample | null>;
    threshold?: number;
    current_tab?(): number | null;
    progress?(step: TestStep): void;
}

export function mean_absolute_difference(
    before: readonly number[],
    after: readonly number[]
): number {
    if (before.length === 0 || before.length !== after.length) {
        throw new RangeError("비교할 화면 크기가 다릅니다.");
    }

    let sum = 0;

    for (let i = 0; i < before.length; i++) {
        sum += Math.abs(before[i]! - after[i]!);
    }

    return sum / before.length;
}

export async function run_tab_test(
    options: TabTestOptions
): Promise<TestResult> {
    const { guard, token, clock } = options;
    const threshold = options.threshold ?? DEFAULT_THRESHOLD;

    if (!Number.isFinite(threshold)
        || threshold < 0
        || threshold > 255) {
        throw new RangeError("변화 기준은 0부터 255까지입니다.");
    }

    const result: TestResult = {
        started_at: clock.now(),
        finished_at: 0,
        threshold,
        total: 0,
        success: 0,
        missed: 0,
        average_ms: null,
        longest_ms: null,
        cancelled: false,
        reason: "",
        steps: []
    };

    const check = () => guard.assert_current(token);

    async function wait_until(deadline: number): Promise<void> {
        while (clock.now() < deadline) {
            check();
            await clock.wait(Math.min(25, deadline - clock.now()));
        }

        check();
    }

    async function fresh_sample(after: number): Promise<PixelSample> {
        const deadline = clock.now() + 1000;

        while (clock.now() <= deadline) {
            check();
            const sample = await options.sample();
            check();

            if (sample
                && sample.at >= after
                && sample.at <= clock.now()
                && clock.now() - sample.at <= 200
                && sample.pixels.length > 0) {
                return sample;
            }

            await clock.wait(20);
        }

        throw new InputBlocked("퀵슬롯 화면을 받지 못했습니다.");
    }

    let latency_sum = 0;

    try {
        check();
        await options.focus();
        check();

        const focus_at = clock.now();
        await wait_until(focus_at + 200);

        let next_at = clock.now();

        const keys = test_keys(options.current_tab?.() ?? null);

        for (const key of keys) {
            await wait_until(next_at);

            const before = await fresh_sample(clock.now() - 150);
            check();

            const sent_at = await options.press(key);
            check();

            if (!Number.isFinite(sent_at)
                || sent_at < before.at
                || sent_at > clock.now()) {
                throw new InputBlocked("키를 보낸 시각을 확인할 수 없습니다.");
            }

            next_at = sent_at + TEST_INTERVAL_MS;

            let difference = 0;
            let latency: number | null = null;
            let previous_sequence = before.sequence;

            while (true) {
                check();

                const sample = await options.sample(
                    previous_sequence,
                    sent_at
                );

                check();

                if (sample
                    && sample.sequence > previous_sequence
                    && sample.at >= sent_at) {
                    previous_sequence = sample.sequence;

                    if (sample.at > next_at) {
                        break;
                    }

                    const value = mean_absolute_difference(
                        before.pixels,
                        sample.pixels
                    );

                    difference = Math.max(difference, value);

                    if (value >= threshold && value > 0) {
                        latency = Math.round(sample.at - sent_at);
                        break;
                    }

                    if (sample.at < clock.now()) {
                        continue;
                    }
                }

                const remaining = next_at - clock.now();

                if (remaining <= 0) {
                    break;
                }

                await clock.wait(Math.min(20, remaining));
            }

            check();

            const step: TestStep = {
                key,
                sent_at,
                changed: latency !== null,
                latency_ms: latency,
                difference: Math.round(difference * 100) / 100
            };

            result.steps.push(step);
            result.total++;

            if (latency === null) {
                result.missed++;
            } else {
                result.success++;
                latency_sum += latency;
                result.longest_ms = Math.max(
                    result.longest_ms ?? 0,
                    latency
                );
            }

            options.progress?.(step);
            check();
        }
    } catch (error) {
        if (!(error instanceof InputBlocked)
            && guard.current(token)) {
            throw error;
        }

        result.cancelled = true;
        result.reason = error instanceof InputBlocked
            ? error.message
            : "입력 시험을 멈췄습니다.";
    }

    if (result.success > 0) {
        result.average_ms = Math.round(latency_sum / result.success);
    }

    result.finished_at = clock.now();
    return result;
}
