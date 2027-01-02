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

/** 소울 뒤 급감 비교를 쉬는 시간 */
export const SOUL_REST_MS = 800;
const SOUL_DROP_MAX_MS = 4000;
const SOUL_DROP_PCT = 20;

/** 소울로 깎인 HP가 돌아올 때까지 급감 기준을 20%로 봐준다. 폰 DangerTele.kt의 SoulDrop과 같은 규칙 */
export class SoulDrop {
    private readonly start: number;
    private readonly before: number | null;
    private readonly log: (message: string) => void;
    private fell = false;
    private logged = false;
    ended = false;

    constructor(start: number, before: number | null, log: (message: string) => void) {
        this.start = start;
        this.before = before;
        this.log = log;
    }

    update(t: number, hp: number): void {
        if (t < this.start) return;
        if (this.before !== null && hp <= this.before - 5) this.fell = true;
        this.ended = t - this.start >= SOUL_DROP_MAX_MS
            || (this.before !== null && this.fell && hp >= this.before - 3);
    }

    report(t: number, top: number, hp: number): void {
        if (this.logged) return;
        this.logged = true;
        this.log(`소울 뒤 ${Math.round(t - this.start)}ms · HP ${top}% → ${hp}% · 급감 기준 ${SOUL_DROP_PCT}%로 봐줌`);
    }
}

/** 소울 뒤 힐로 회복할 때까지 HP 기준을 10% 낮춘다. 폰 DangerTele.kt의 SoulPass와 같은 규칙 */
export class SoulPass {
    private readonly start: number;
    private readonly until: number;
    private heal_at: number | null = null;
    private high = 0;
    private bottom = 101;
    private fell = false;
    ended = false;

    constructor(start: number, delay_ms: number) {
        this.start = start;
        this.until = start + Math.min(delay_ms + 1000, 3000);
    }

    heal(t: number): void {
        if (!this.ended && this.heal_at === null && t >= this.start && t < this.until) {
            this.heal_at = t;
        }
    }

    active(t: number, hp: number, limit: number): boolean {
        if (this.ended || t < this.start) return false;

        this.high = Math.max(this.high, hp);
        this.bottom = Math.min(this.bottom, hp);
        if (this.high - hp >= 5) this.fell = true;

        if (t < this.until && !(this.fell && this.heal_at !== null && t >= this.heal_at
            && hp >= this.bottom + 2 && hp > limit)) {
            return true;
        }

        this.ended = true;
        return false;
    }
}

export class DangerTele {
    private soul_drop: SoulDrop | null = null;
    private soul_pass: SoulPass | null = null;
    private rest_until = -Infinity;
    private original_at: number | null = null;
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

    /** 소울 키를 누르기 직전. [delay_ms]는 소울 뒤 힐까지의 시간, 힐이 없으면 null */
    begin_soul(t: number, before: number | null, delay_ms: number | null, log: (message: string) => void): void {
        this.soul_drop = new SoulDrop(t, before, log);
        this.soul_pass = delay_ms === null ? null : new SoulPass(t, delay_ms);
        this.rest_until = Math.max(this.rest_until, t + SOUL_REST_MS);
        this.clear_drop();
        this.clear_fall();
    }

    soul_heal(t: number): void {
        this.soul_pass?.heal(t);
    }

    cancel_soul(): void {
        this.soul_drop = null;
        this.soul_pass = null;
        this.rest_until = -Infinity;
        this.clear_drop();
    }

    /** 사냥 중 설정을 바꿔 감시를 새로 만들어도 소울 뒤 봐주기는 잇는다 */
    take_soul(old: DangerTele): void {
        this.soul_drop = old.soul_drop;
        this.soul_pass = old.soul_pass;
        this.rest_until = old.rest_until;
    }

    private clear_drop(): void {
        this.history = [];
        this.drop_hits = 0;
        this.drop_at = 0;
        this.original_at = null;
    }

    private clear_fall(): void {
        this.fall = [];
        this.fall_hits = 0;
        this.fall_at = 0;
    }

    /** 이동한 뒤에도 HP가 이어서 줄었는지. 폰 DangerTele.kt와 같은 규칙 */
    private fall_top(t: number, hp: number, below: boolean, can: boolean): number {
        if (this.fired_hp < 0 || !below || t < this.rest_until) {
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
        this.clear_drop();
        this.low = 0;
        this.low_at = 0;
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
        const resting = t < this.rest_until;

        this.soul_drop?.update(t, hp);

        const ended = this.soul_drop?.ended === true;

        if (ended) this.soul_drop = null;

        const relaxed = this.soul_drop;
        // 끊긴 뒤의 감소도 소울 휴식이 끝난 뒤의 두 판독 사이에서만 비교한다.
        const after_gap = !ended && !resting && this.min_ms > 0 && previous !== null
            && previous.at >= this.rest_until
            && gap > 500 && gap <= 5000 && previous.hp - hp > 10;

        if (this.min_ms > 0 && gap > 500) {
            this.original_at = null;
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

        // 쉬는 동안의 HP는 급감 기록에 넣지 않는다.
        if (resting) this.clear_drop();
        else this.history.push(this.previous);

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

        // 재발동은 원래 기준으로 보고, 첫 순간이동의 기준만 낮춘다.
        const pass = this.soul_pass;
        const limit = pass?.active(t, hp, this.hp_pct) ? this.hp_pct - 10 : this.hp_pct;
        const low_hp = this.hp_pct > 0 && hp <= limit;
        const gap_hit = after_gap && pass === null
            && (relaxed === null || previous.hp - hp >= SOUL_DROP_PCT);

        if (pass?.ended) this.soul_pass = null;

        if (low_hp) {
            if (this.low === 0) {
                this.low_at = t;
            }

            this.low++;
        } else {
            this.low = 0;
        }

        const old_drop = !resting && this.drop_pct > 0 && top - hp >= this.drop_pct;
        const first = this.original_at;
        const dropped = old_drop && (relaxed === null || top - hp >= SOUL_DROP_PCT);

        this.original_at = relaxed !== null && old_drop ? first ?? t : null;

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
        } else if (low_hp && this.fired_hp < 0
            && (gap_hit || (this.low >= 2 && t - this.low_at >= this.min_ms))) {
            this.since_value = gap_hit ? t : this.low_at;
            why = `HP ${hp}% (기준 ${limit}%)`;
        } else if (falling && this.fall_hits >= 2
            && t - this.fall_at >= this.min_ms && t - this.fired_at >= AGAIN_MS) {
            this.since_value = this.fall_at;
            why = `HP ${hp}% (기준 ${this.hp_pct}%) · 텔레포트 뒤에도 ${fall_top}% → ${hp}%`;
        } else {
            if (old_drop && (this.min_ms <= 0 || (first !== null && t - first >= this.min_ms))) {
                relaxed?.report(t, top, hp);
            }

            return null;
        }

        this.clear_drop();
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
    private last_hp: number | null = null;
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

    begin_soul(t: number, delay_ms: number | null, log: (message: string) => void): void {
        this.tele.begin_soul(t, this.last_hp, delay_ms, log);
    }

    soul_heal(t: number): void {
        this.tele.soul_heal(t);
    }

    cancel_soul(): void {
        this.tele.cancel_soul();
    }

    take_soul(old: HuntGuard): void {
        this.last_hp = old.last_hp;
        this.tele.take_soul(old.tele);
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
        if (hp !== null && hp > 3) this.last_hp = hp;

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
