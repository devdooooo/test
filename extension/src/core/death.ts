import type { Eyes } from "./eyes.ts";

export type DeathAct = "NONE" | "DEAD" | "CLOSE" | "NO_WINDOW";

export async function death_window(eyes: Eyes): Promise<boolean> {
    const restart = await eyes.find("menu_restart");

    if (restart.length === 0) {
        return false;
    }

    const cancel = await eyes.find("menu_cancel");

    return restart.some((top) => cancel.some((bottom) => bottom.y > top.y));
}

export class DeathWatch {
    static readonly FAST_MS = 600;
    static readonly SLOW_MS = 3000;

    private dead = 0;
    private alive = 0;
    private zero_since: number | null = null;
    private looked_at: number | null = null;

    reset(): void {
        this.dead = 0;
        this.alive = 0;
        this.zero_since = null;
        this.looked_at = null;
    }

    left(t: number, hp: number | null): number {
        if (this.looked_at === null) {
            return 0;
        }

        const fast = hp === null || hp === 0 || this.alive > 0 || this.dead > 0;
        const gap = fast ? DeathWatch.FAST_MS : DeathWatch.SLOW_MS;

        return this.looked_at + gap - t;
    }

    due(t: number, hp: number | null): boolean {
        return this.left(t, hp) <= 0;
    }

    feed(
        t: number,
        hp: number | null,
        mp: number | null,
        window: boolean,
        game: boolean
    ): DeathAct {
        this.looked_at = t;

        if (hp === 0 && window) {
            this.alive = 0;
            this.zero_since = null;
            this.dead++;

            if (this.dead >= 2) {
                this.reset();
                return "DEAD";
            }

            return "NONE";
        }

        this.dead = 0;

        if (hp === null || hp === 0) {
            this.alive = 0;

            if (!game || window) {
                this.zero_since = null;
                return "NONE";
            }

            this.zero_since ??= t;
            const limit = mp !== null && mp > 0 ? 10_000 : 15_000;

            if (t - this.zero_since > limit) {
                this.reset();
                return "NO_WINDOW";
            }

            return "NONE";
        }

        this.zero_since = null;

        if (!window || hp <= 3) {
            this.alive = 0;
            return "NONE";
        }

        this.alive++;

        if (this.alive >= 2) {
            this.alive = 0;
            return "CLOSE";
        }

        return "NONE";
    }
}
