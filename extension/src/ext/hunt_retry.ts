import { BLOCK, InputBlocked } from "../core/guard.ts";
import type { Clock } from "../core/ports.ts";

export const HUNT_RETRY_MS = 3000;

export interface RetryOptions {
    clock: Clock;
    current(): boolean;
    sent(): number;
    skip_covered?: (() => void) | undefined;
    covered?: (() => Promise<void>) | undefined;
    focus(): Promise<boolean>;
    still_open?: (() => Promise<boolean>) | undefined;
}

export async function retry_hunt_input(
    options: RetryOptions,
    action: () => Promise<void>
): Promise<void> {
    const { clock } = options;
    const initial = options.sent();
    const started = clock.now();
    const deadline = started + HUNT_RETRY_MS;
    let checked_cover = false;
    let focused = false;
    let previous: InputBlocked | null = null;

    function check(): void {
        if (!options.current()) {
            throw new InputBlocked(BLOCK.cancelled);
        }

        if (options.sent() !== initial) {
            throw previous ?? new InputBlocked(BLOCK.cancelled);
        }

        const now = clock.now();

        if (now < started || now >= deadline) {
            throw previous ?? new InputBlocked(BLOCK.stream);
        }
    }

    for (;;) {
        check();

        if (previous && options.still_open) {
            if (!await options.still_open()) {
                throw new InputBlocked("상점 입력 창이 닫혀 키 입력을 중단했어요");
            }
            check();
        }

        try {
            await action();
            return;
        } catch (error) {
            if (!(error instanceof InputBlocked) || !options.current()) throw error;

            // 선택 클릭은 마지막 전송 검사에서 막혀도 다시 보내지 않는다.
            if (error.message === BLOCK.covered && options.skip_covered) {
                options.skip_covered();
                return;
            }

            if (options.sent() !== initial) throw error;

            previous = error;

            if (error.message === BLOCK.covered && options.covered && !checked_cover) {
                checked_cover = true;
                await options.covered();
            }

            if (error.message === BLOCK.focus) {
                if (focused) {
                    throw error;
                }

                focused = true;
                check();

                if (!await options.focus()) {
                    throw error;
                }
            } else if (error.message !== BLOCK.frame
                && error.message !== BLOCK.stream
                && error.message !== BLOCK.cancelled
                && error.message !== BLOCK.missing
                && error.message !== BLOCK.clipped
                && error.message !== BLOCK.covered) {
                throw error;
            }

            check();

            const remaining = deadline - clock.now();

            if (remaining <= 0) {
                throw error;
            }

            await clock.wait(Math.min(100, remaining));
        }
    }
}
