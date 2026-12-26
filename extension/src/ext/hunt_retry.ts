import { BLOCK, InputBlocked } from "../core/guard.ts";
import type { Clock } from "../core/ports.ts";

export const HUNT_RETRY_MS = 3000;

export interface RetryOptions {
    clock: Clock;
    current(): boolean;
    sent(): number;
    focus(): Promise<boolean>;
}

export async function retry_hunt_input(
    options: RetryOptions,
    action: () => Promise<void>
): Promise<void> {
    const { clock } = options;
    const initial = options.sent();
    const started = clock.now();
    const deadline = started + HUNT_RETRY_MS;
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

        try {
            await action();
            return;
        } catch (error) {
            if (!(error instanceof InputBlocked)
                || !options.current()
                || options.sent() !== initial) {
                throw error;
            }

            previous = error;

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
