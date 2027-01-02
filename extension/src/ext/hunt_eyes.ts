import type {
    Eyes,
    Hit,
    ImageName,
    Look,
    MenuLine,
    PortalView
} from "../core/eyes.ts";
import type { Clock, Point } from "../core/ports.ts";
import type {
    DamageView, DebuffId,
    SlotView, ExpView, PotionState,
    UserTemplate, UserTemplateName
} from "../core/eyes.ts";
import { deferred_ms } from "./remote_eyes.ts";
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

    private async ask<T>(
        action: (timeout: number) => Promise<T>,
        timeout = ASK_TOTAL_MS
    ): Promise<T> {
        if (!Number.isFinite(timeout) || timeout <= 0) {
            throw new Error("화면 판독 시간이 지났습니다.");
        }

        const started = this.clock.now();
        let deadline = started + Math.min(timeout, ASK_TOTAL_MS);
        let last_error: unknown = new Error("사냥 화면을 읽지 못했습니다.");

        for (let attempt = 0; attempt < ASK_ATTEMPTS; attempt++) {
            this.check();

            const now = this.clock.now();

            if (now < started || now >= deadline) {
                break;
            }

            try {
                const request = action(deadline - now);
                let value: T;
                try {
                    value = await request;
                } finally {
                    deadline += deferred_ms(request);
                }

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

    slots(timeout = 1000, spellCell?: number, iconCell?: number): Promise<SlotView> {
        this.check();

        // 탭 확인의 제한 시간은 사이클이 관리한다.
        return this.eyes.slots(timeout, spellCell, iconCell);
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

    shop_qty(point: Point, timeout?: number): Promise<number | null> {
        return this.ask((ms) => this.eyes.shop_qty(point, ms), timeout);
    }

    unit_price(point: Point, timeout?: number): Promise<number | null> {
        return this.ask((ms) => this.eyes.unit_price(point, ms), timeout);
    }

    buy_total(timeout?: number): Promise<number | null> {
        return this.ask((ms) => this.eyes.buy_total(ms), timeout);
    }

    exp(timeout?: number): Promise<ExpView | null> {
        return this.ask((ms) => this.eyes.exp(ms), timeout);
    }

    async entry_scan(enabled: boolean): Promise<void> {
        await this.ask(async () => this.eyes.entry_scan?.(enabled));
    }

    async pickup(fresh: boolean) {
        this.check();
        return this.eyes.pickup!(fresh);
    }

    debuffs(only?: DebuffId, timeout?: number) {
        return this.ask(ms => this.eyes.debuffs?.(only, ms) ?? Promise.resolve([]), timeout);
    }

    damage(timeout?: number) {
        return this.ask(ms => this.eyes.damage!(ms), timeout);
    }

    meat(timeout?: number) {
        return this.ask(ms => this.eyes.meat!(ms), timeout);
    }

    weight(timeout?: number): Promise<number | null> {
        return this.ask((ms) => this.eyes.weight(ms), timeout);
    }

    shop_list(timeout?: number): Promise<Uint8Array | null> {
        return this.ask((ms) => this.eyes.shop_list(ms), timeout);
    }

    blue_potion(timeout?: number): Promise<PotionState> {
        return this.ask((ms) => this.eyes.blue_potion(ms), timeout);
    }

    exp_recover(timeout?: number): Promise<boolean | null> {
        return this.ask((ms) => this.eyes.exp_recover(ms), timeout);
    }

    bookmark_top(timeout?: number): Promise<Point | null> {
        return this.ask((ms) => this.eyes.bookmark_top?.(ms) ?? Promise.resolve(null), timeout);
    }

    ats_sample(timeout = 100) {
        this.check();
        return this.eyes.ats_sample?.(timeout) ?? Promise.resolve(null);
    }

    undead_sample(point: Point, timeout = 150) {
        this.check();
        return this.eyes.undead_sample?.(point, timeout) ?? Promise.resolve(null);
    }

    crop_template(
        name: UserTemplateName,
        point: Point,
        timeout?: number
    ): Promise<UserTemplate | null> {
        return this.ask(
            (ms) => this.eyes.crop_template(name, point, ms),
            timeout
        );
    }
}
