import type {
    Eyes,
    Hit,
    ImageName,
    Look,
    MenuLine,
    PortalView
} from "../core/eyes.ts";
import type { Clock, Point } from "../core/ports.ts";
import type { SlotView } from "../core/eyes.ts";
import { BLOCK, InputBlocked } from "../core/guard.ts";

export const ASK_TOTAL_MS = 5000;
export const ASK_ATTEMPTS = 3;

export interface HuntEyesOptions {
    eyes: Eyes;
    clock: Clock;
    current(): boolean;
}

export class HuntEyes implements Eyes {
    private readonly eyes: Eyes;
    private readonly clock: Clock;
    private readonly current: () => boolean;

    constructor(options: HuntEyesOptions) {
        this.eyes = options.eyes;
        this.clock = options.clock;
        this.current = options.current;
    }

    private check(): void {
        if (!this.current()) {
            throw new InputBlocked(BLOCK.cancelled);
        }
    }

    look(): Look | null {
        return this.current() ? this.eyes.look() : null;
    }

    next(after: number, timeout: number): Promise<Look | null> {
        if (!this.current()) {
            return Promise.reject(new InputBlocked(BLOCK.cancelled));
        }

        return this.eyes.next(after, timeout);
    }

    private async ask<T>(action: (timeout: number) => Promise<T>): Promise<T> {
        const started = this.clock.now();
        const deadline = started + ASK_TOTAL_MS;
        let last_error: unknown = new Error("사냥 화면을 읽지 못했습니다.");

        for (let attempt = 0; attempt < ASK_ATTEMPTS; attempt++) {
            this.check();

            const now = this.clock.now();

            if (now < started || now >= deadline) {
                break;
            }

            try {
                const value = await action(deadline - now);

                this.check();

                if (this.clock.now() > deadline) {
                    throw new Error("사냥 화면 판독이 5초를 넘었습니다.");
                }

                return value;
            } catch (error) {
                this.check();

                if (error instanceof InputBlocked) {
                    throw error;
                }

                last_error = error;

                if (attempt + 1 >= ASK_ATTEMPTS) {
                    break;
                }

                const remaining = deadline - this.clock.now();

                if (remaining <= 0) {
                    break;
                }

                // 실패한 뒤에 들어온 새 화면에서만 다시 찾는다.
                const after = this.eyes.look()?.sequence ?? 0;
                const next = await this.eyes.next(after, remaining);

                this.check();

                if (!next || next.sequence <= after) {
                    break;
                }
            }
        }

        throw last_error;
    }

    find(name: ImageName): Promise<Hit[]> {
        return this.ask((timeout) => this.eyes.find(name, timeout));
    }

    portal(
        previous: boolean,
        avoid: readonly Point[]
    ): Promise<PortalView | null> {
        return this.ask((timeout) =>
            this.eyes.portal(previous, avoid, timeout)
        );
    }

    slots(timeout = 1000): Promise<SlotView> {
        this.check();

        // 탭 확인의 제한 시간은 사이클이 관리한다.
        return this.eyes.slots(timeout);
    }

    equip(): Promise<1 | 2 | null> {
        return this.ask((timeout) => this.eyes.equip(timeout));
    }

    lines(): Promise<MenuLine[]> {
        return this.ask((timeout) => this.eyes.lines(timeout));
    }

    thumb(): Promise<Uint8Array | null> {
        return this.ask((timeout) => this.eyes.thumb(timeout));
    }
}
