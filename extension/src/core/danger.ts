import type { Look } from "./eyes.ts";

interface HpRead {
    at: number;
    hp: number;
}

export interface Urgent {
    why: string;
    home: boolean;
    since: number;
}

const REARM = 10;
const FALL = 3;
const AGAIN_MS = 1500;

export class DangerTele {
    private readonly hp_pct: number;
    private readonly drop_pct: number;
    private readonly min_ms: number;

    private history: HpRead[] = [];
    private low = 0;
    private low_at = 0;
    private drop_hits = 0;
    private drop_at = 0;
    private previous: HpRead | null = null;
    private fired_hp = -1;
    private fired_at = 0;
    private fall: HpRead[] = [];
    private fall_hits = 0;
    private fall_at = 0;
    private since_value = 0;

    constructor(hp_pct: number, drop_pct: number, min_ms = 120) {
        this.hp_pct = hp_pct;
        this.drop_pct = drop_pct;
        this.min_ms = min_ms;
    }

    get pending(): boolean {
        return this.drop_hits > 0 || this.fall_hits > 0 || (this.low > 0 && this.fired_hp < 0);
    }

    get since(): number {
        return this.since_value;
    }

    private clear_fall(): void {
        this.fall = [];
        this.fall_hits = 0;
        this.fall_at = 0;
    }

    /** 이동한 뒤에도 HP가 이어서 줄었는지. 폰 DangerTele.kt와 같은 규칙 */
    private fall_top(t: number, hp: number, below: boolean, can: boolean): number {
        if (this.fired_hp < 0 || !below) {
            this.clear_fall();
            return hp;
        }

        // 이동하기 전에 맞은 값은 비교하지 않는다.
        if (t - this.fired_at < 500) {
            return hp;
        }

        const span = can ? 3000 : 1000;

        this.fall.push({ at: t, hp });
        this.fall = this.fall.filter((sample) => t - sample.at <= span);

        return Math.max(...this.fall.map((sample) => sample.hp));
    }

    reset_samples(): void {
        this.clear_fall();
        this.history = [];
        this.low = 0;
        this.low_at = 0;
        this.drop_hits = 0;
        this.drop_at = 0;
        this.previous = null;
        this.since_value = 0;
    }

    feed(t: number, hp: number | null, can: boolean): string | null {
        this.since_value = 0;

        if (hp === null || hp <= 0 || (this.min_ms > 0 && hp <= 3)) {
            this.reset_samples();
            return null;
        }

        if (this.previous !== null && t < this.previous.at) {
            this.reset_samples();
        }

        const previous = this.previous;
        const gap = previous === null ? 0 : t - previous.at;
        const after_gap = this.min_ms > 0 && previous !== null
            && gap > 500 && gap <= 5000 && previous.hp - hp > 10;

        if (this.min_ms > 0 && gap > 500) {
            this.drop_hits = 0;
            this.fall_hits = 0;
        }

        if (gap > 5000) {
            this.clear_fall();

            if (this.min_ms > 0) {
                this.low = 0;
            }
        }

        this.previous = { at: t, hp };
        this.history.push(this.previous);

        while (this.history.length > 0) {
            const first = this.history[0];

            if (!first || t - first.at <= 1000) {
                break;
            }

            this.history.shift();
        }

        let top = hp;

        for (const sample of this.history) {
            top = Math.max(top, sample.hp);
        }

        if (this.fired_hp >= 0
            && (hp > Math.min(this.hp_pct + REARM, 99) || hp <= this.fired_hp - REARM)) {
            this.fired_hp = -1;
        }

        const below = this.hp_pct > 0 && hp <= this.hp_pct;

        const fall_top = this.fall_top(t, hp, below, can);
        const falling = fall_top - hp >= FALL;

        if (falling) {
            if (this.fall_hits === 0) {
                this.fall_at = t;
            }

            this.fall_hits++;
        } else {
            this.fall_hits = 0;
        }

        if (below) {
            if (this.low === 0) {
                this.low_at = t;
            }

            this.low++;
        } else {
            this.low = 0;
        }

        const dropped = this.drop_pct > 0 && top - hp >= this.drop_pct;

        if (dropped) {
            if (this.drop_hits === 0) {
                this.drop_at = t;
            }

            this.drop_hits++;
        } else {
            this.drop_hits = 0;
        }

        if (!can) {
            return null;
        }

        let why: string;

        if (dropped && (this.min_ms <= 0
            || (this.drop_hits >= 2 && t - this.drop_at >= this.min_ms))) {
            this.since_value = this.drop_at;
            why = `1초 안에 HP ${top}% → ${hp}%`;
        } else if (below && this.fired_hp < 0
            && (after_gap || (this.low >= 2 && t - this.low_at >= this.min_ms))) {
            this.since_value = after_gap ? t : this.low_at;
            why = `HP ${hp}% (기준 ${this.hp_pct}%)`;
        } else if (falling && this.fall_hits >= 2
            && t - this.fall_at >= this.min_ms && t - this.fired_at >= AGAIN_MS) {
            this.since_value = this.fall_at;
            why = `HP ${hp}% (기준 ${this.hp_pct}%) · 텔레포트 뒤에도 ${fall_top}% → ${hp}%`;
        } else {
            return null;
        }

        this.history = [];
        this.drop_hits = 0;
        this.clear_fall();

        if (below) {
            this.fired_hp = hp;
            this.fired_at = t;
        }

        return why;
    }
}

export class HuntGuard {
    get tele_pending(): boolean {
        return this.tele.pending;
    }

    private readonly home_pct: number;
    private readonly home_hits: number;
    private readonly tele: DangerTele;
    private readonly min_ms: number;

    private last_sequence: number | null = null;
    private last_at: number | null = null;
    private low = 0;
    private low_at = 0;
    private near = 0;
    private near_at = 0;

    constructor(home_pct: number, home_hits: number, tele: DangerTele, min_ms = 120) {
        this.home_pct = home_pct;
        this.home_hits = home_hits;
        this.tele = tele;
        this.min_ms = min_ms;
    }

    reset_samples(): void {
        this.last_sequence = null;
        this.last_at = null;
        this.low = 0;
        this.near = 0;
        this.tele.reset_samples();
    }

    check(t: number, r: Look | null, can_tele: boolean): Urgent | null {
        if (r === null || r.sequence === this.last_sequence) {
            return null;
        }

        this.last_sequence = r.sequence;
        return this.check_hp(t, r.hp, can_tele);
    }

    check_hp(t: number, hp: number | null, can_tele: boolean): Urgent | null {
        const previous = this.last_at;

        if (previous !== null) {
            if (t < previous || (this.min_ms > 0 && t - previous > 5000)) {
                this.low = 0;
            }

            if (t < previous || (this.min_ms > 0 && t - previous > 500)) {
                this.near = 0;
            }
        }

        this.last_at = t;

        if (hp === null || hp <= 0) {
            this.low = 0;
            this.near = 0;
            this.tele.reset_samples();
            return null;
        }

        if (hp <= 3) {
            this.low = 0;
            this.tele.reset_samples();

            if (this.near === 0) {
                this.near_at = t;
            }

            this.near++;

            if (this.near >= 3 && (this.min_ms <= 0 || t - this.near_at >= 500)) {
                return { why: `HP 위험 ${hp}%`, home: true, since: this.near_at };
            }

            return null;
        }

        this.near = 0;
        const danger = hp <= this.home_pct;

        if (danger) {
            if (this.low === 0) {
                this.low_at = t;
            }

            this.low++;
        } else {
            this.low = 0;
        }

        if (danger && this.low >= this.home_hits && t - this.low_at >= this.min_ms) {
            return { why: `HP 위험 ${hp}%`, home: true, since: this.low_at };
        }

        const why = this.tele.feed(t, hp, !danger && can_tele);

        return why === null ? null : { why, home: false, since: this.tele.since };
    }
}
