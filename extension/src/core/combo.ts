import type { TurnSettings } from "./turn_settings.ts";

// 폰 ATS 매니저의 자동 조합과 같은 규칙이다. 숫자를 바꿀 때는 폰 쪽(ComboRules.kt)과 함께 바꾼다.
export const RECOVER = 0;
export const KEEP = 1;
export const DRAIN = 2;

export const COMBO_GOALS = ["회복형", "유지형", "소진형"] as const;
export const COMBO_KINDS = [
    "소울 + 힐 2번", "소울 + 익힐", "소울 + 힐 2번 + 트리플", "소울 + 익힐 + 트리플"
] as const;
export const COMBO_POLYS = [
    "안 고름", "샤르나", "불타는 궁수", "다크 엘프", "다크레인저", "직접"
] as const;

const TIP_MAX = 120;
const GAP_MS = 1000;

export interface ComboStats {
    max_hp: number;
    max_mp: number;
    soul_hp: number;
    soul_mp: number;
    heal_mp: number;
    gheal_mp: number;
    triple_mp: number;
}

export interface ComboCfg {
    gheal: boolean;
    triple: boolean;
    goal: number;
    stats: ComboStats;
    triple_sec: number;
    soul_min_hp: number;
    stuck_hp: number;
    hunt_ms: number;
}

export type ComboTip =
    | { kind: "off" }
    | { kind: "keep" }
    | { kind: "sec"; sec: number }
    | { kind: "skip"; why: string };

export function soul_pct(s: ComboStats): number {
    return Math.trunc((s.soul_hp * 100 + s.max_hp - 1) / s.max_hp);
}

export function soul_min_hp(
    s: ComboStats, user_min: number, tele_hp: number, hp_return: number
): number {
    const cost = soul_pct(s);
    const tele = tele_hp > 0 ? tele_hp + cost + 2 : 0;
    return Math.min(101, Math.max(user_min, tele, hp_return + cost + 5));
}

export function triple_sec(
    goal: number, s: ComboStats, start_mp: number, hunt_sec: number, heal_cost = 0
): number | null {
    if (goal !== DRAIN || s.triple_mp <= 0 || hunt_sec <= 0) return null;
    const available = (start_mp - 5) * s.max_mp - heal_cost * 100;
    if (available <= 0) return null;
    const budget = Math.trunc(available / (100 * s.triple_mp));
    if (budget <= 0) return null;
    const sec = Math.trunc(hunt_sec / budget) + 1;
    return sec <= TIP_MAX ? sec : null;
}

export function combo_arrows(
    rate1000: number, hunt_sec: number, triple: number, arrow_min: number
): number {
    const shots = triple > 0 ? Math.trunc(hunt_sec / triple) + 1 : 0;
    const spare = Math.max(500, arrow_min + 200);
    const total = rate1000 * hunt_sec + (shots * 2 + spare) * 1000;
    return Math.trunc((total + 4999) / 5000) * 5;
}

/** 소울 1번 → 잠시 뒤 힐. HP가 급하면 첫 힐은 기다리지 않는다. */
export class SoulHeal {
    readonly delay_ms: number;
    private readonly urgent_hp: number;
    private readonly shots: number;
    private due = 0;
    private left = 0;

    constructor(delay_ms: number, urgent_hp: number, shots: number) {
        this.delay_ms = delay_ms;
        this.urgent_hp = urgent_hp;
        this.shots = shots;
    }

    get waiting(): boolean {
        return this.left > 0;
    }

    souled(at: number): void {
        this.due = at + this.delay_ms;
        this.left = this.shots;
    }

    take(now: number, hp: number): boolean {
        if (!this.waiting
            || (now < this.due && (this.left < this.shots || hp > this.urgent_hp))) return false;
        this.left--;
        this.due = now + GAP_MS;
        return true;
    }
}

export type ComboAct = "NONE" | "SOUL" | "HEAL";

/** 한 판 동안 읽은 값과 실제로 누른 키를 따로 기억한다. */
export class ComboRun {
    readonly cfg: ComboCfg;
    last_heal_at: number;
    souls = 0;
    sets = 0;
    lone_heals = 0;
    unknown = 0;
    last_mp: number;
    last_hp = 100;
    set_heal = false;
    stuck = false;

    private readonly start_at: number;
    private readonly end_at: number;
    private readonly initial_mp: number;
    private readonly heal_cost: number;
    private readonly soul_pct: number;
    private readonly drain: boolean;
    private readonly cap: number;
    private readonly duration: number;
    private set: SoulHeal;
    private second = false;
    private first_hp: number | null = null;
    private last_act: number | null;
    private soul_at = 0;
    private before_hp = 0;
    private before_mp = 0;
    private checking = false;
    private misses = 0;
    private rest_until = -Infinity;
    private after_tele = false;
    private candidate: ComboAct = "NONE";
    private start_pair = false;
    private earned = 0;
    private blocked_at: number | null = null;
    private read_at: number | null = null;
    private empty_ms = 0;
    private high_ms = 0;
    private empty_at: number | null = null;
    private warned = false;
    private readonly notes: string[] = [];

    constructor(
        cfg: ComboCfg, start_at: number, end_at: number, start_mp: number,
        last_heal_at = 0, previous_act_at = last_heal_at
    ) {
        const s = cfg.stats;
        this.cfg = cfg;
        this.start_at = start_at;
        this.end_at = end_at;
        this.initial_mp = this.last_mp = start_mp;
        this.last_heal_at = last_heal_at;
        this.heal_cost = cfg.gheal ? s.gheal_mp : s.heal_mp;
        this.soul_pct = soul_pct(s);
        this.drain = cfg.goal === DRAIN;
        this.cap = cfg.goal === RECOVER ? 97 : (s.max_mp - s.soul_mp) * 100 / s.max_mp;
        this.duration = Math.max(1, end_at - start_at);
        this.last_act = previous_act_at > 0 ? previous_act_at : null;
        this.set = this._new_set();
    }

    get waiting(): boolean {
        return this.set.waiting || this.second;
    }

    get last_action_at(): number {
        return this.last_act ?? 0;
    }

    get soul_delay_ms(): number {
        return this.set.delay_ms;
    }

    private _new_set(): SoulHeal {
        return new SoulHeal(
            1000, Math.max(10, this.cfg.soul_min_hp - this.soul_pct - 5), this.cfg.gheal ? 1 : 2
        );
    }

    private _amount(pct: number): number {
        return pct * this.cfg.stats.max_mp / 100;
    }

    // 첫 발은 시작할 때 쏜다. 이미 쏜 발은 뺀다.
    private _remaining_shots(now: number): number {
        if (this.cfg.triple_sec <= 0 || now >= this.end_at) return 0;
        const interval = this.cfg.triple_sec * 1000;
        const total = Math.trunc((this.duration - 1) / interval) + 1;
        const fired = Math.trunc(Math.max(0, now - this.start_at) / interval) + 1;
        return Math.max(0, total - fired);
    }

    // 한 세트를 더 쓰면 귀환할 때 MP가 10%를 넘는지 본다.
    private _skip_drain_set(now: number, mp: number): boolean {
        if (!this.drain || this.cfg.triple_sec <= 0) return false;
        const s = this.cfg.stats;
        const gain = s.soul_mp - this.heal_cost * (this.cfg.gheal ? 1 : 2);
        return (mp - 10) * s.max_mp
            + (gain - this._remaining_shots(now) * s.triple_mp) * 100 > 0;
    }

    private _target(now: number): number {
        const progress = Math.min(1, Math.max(0, (now - this.start_at) / this.duration));
        if (this.cfg.goal === KEEP) return Math.min(90, Math.max(50, this.initial_mp));
        if (this.cfg.goal === RECOVER) {
            return this.initial_mp + (100 - this.initial_mp) * Math.min(1, progress / 0.8);
        }
        return this.initial_mp + (5 - this.initial_mp) * progress;
    }

    // 다음 판독까지는 앞에서 읽은 값으로 시간을 센다.
    private _count_time(now: number): void {
        const prev = this.read_at;
        if (prev === null) return;
        if (this.last_mp <= 1) this.empty_ms += Math.max(0, now - prev);
        if (this.last_mp >= 95) {
            this.high_ms += Math.max(0, now - Math.max(prev, this.start_at + 120_000));
        }
    }

    private _observe(now: number, hp: number, mp: number, can_heal: boolean): void {
        this._count_time(now);
        this.read_at = now;
        this.first_hp ??= hp;
        this.last_hp = hp;
        this.last_mp = mp;
        const blocked = hp < this.cfg.soul_min_hp && !can_heal && hp <= this.cfg.stuck_hp;
        this.blocked_at = blocked ? this.blocked_at ?? now : null;
        this.stuck = this.blocked_at !== null && now - this.blocked_at >= 10_000;
        this.empty_at = mp <= 1 ? this.empty_at ?? now : null;

        if (this.drain && !this.warned && now - this.start_at < this.duration * 0.8
            && this.empty_at !== null && now - this.empty_at >= 30_000) {
            this.warned = true;
            const sec = this.cfg.triple_sec > 0
                ? ` ${Math.ceil(this.cfg.triple_sec * 1.25)}초로` : " 더 길게";
            this.notes.push(`MP가 일찍 떨어졌어요. 게임 ATS의 트리플을${sec} 늘려 주세요`);
        }
    }

    private _uncertain(): void {
        this.checking = false;
        this.misses = 0;
        this.unknown++;
    }

    private _verify(now: number, hp: number, mp: number): void {
        if (!this.checking || now - this.soul_at < 700) return;
        this.checking = false;
        const s = this.cfg.stats;
        const loss = this.before_hp - hp;
        const gain = mp - this.before_mp;
        const expected = Math.min(s.soul_mp, this._amount(100 - this.before_mp));

        if (Math.abs(loss - this.soul_pct) <= 3
            && Math.abs(gain - expected * 100 / s.max_mp) <= 2) {
            this.sets++;
            this.earned += expected;
            this.misses = 0;
        } else if (Math.abs(loss) <= 1 && Math.abs(gain) <= 1) {
            if (++this.misses >= 3) {
                this.misses = 0;
                this.rest_until = now + 60_000;
                this.notes.push("소울을 3번 눌러도 HP·MP가 그대로예요. 1분 쉬고 다시 해요 (키 확인)");
            }
        } else {
            this._uncertain();
        }
    }

    private _ready(now: number, gap: number): boolean {
        return this.last_act === null || now - this.last_act >= gap;
    }

    private _decide(now: number, act: ComboAct, gap = 0): ComboAct {
        const same = this.candidate === act;
        this.candidate = act;
        return same && this._ready(now, gap) ? act : "NONE";
    }

    next(now: number, hp: number, mp: number): ComboAct {
        const s = this.cfg.stats;
        const min_hp = this.cfg.soul_min_hp;
        const can_heal = Math.trunc(mp * s.max_mp / 100) >= this.heal_cost;
        this._observe(now, hp, mp, can_heal);
        this._verify(now, hp, mp);
        this.set_heal = false;
        this.start_pair = false;

        const moved = this.after_tele && hp >= 90;
        if (moved || (this.set.waiting && now - this.soul_at >= 5000)) {
            this.set = this._new_set();
            if (moved) this.second = false;
        }
        this.after_tele = false;

        if (hp <= 3) return this._decide(now, "NONE");

        if (this.set.waiting) {
            this.candidate = "NONE";
            if (!can_heal || !this.set.take(now, hp)) return "NONE";
            this.set_heal = true;
            return "HEAL";
        }

        if (this.second) {
            this.candidate = "NONE";
            if (hp < min_hp) {
                if (!this._ready(now, 1000)) return "NONE";
                this.second = false;
                if (can_heal) return "HEAL";
            } else {
                this.second = false;
            }
        }

        const heal = (gap: number) => this._decide(now, can_heal ? "HEAL" : "NONE", gap);

        if (hp < min_hp) {
            this.start_pair = true;
            return heal(15_000);
        }

        if (mp > this.cap) return hp < 90 ? heal(30_000) : this._decide(now, "NONE");

        const e = mp - this._target(now);
        const go = this.drain ? -5 : -3;

        if (now >= this.rest_until && !this._skip_drain_set(now, mp)) {
            if (e <= go - 5) return this._decide(now, "SOUL", 15_000);
            if ((this.drain ? e < -5 : e <= -3)
                || (!this.drain && hp < 90 && e - this.heal_cost * 100 / s.max_mp < -5)) {
                return this._decide(now, "SOUL", 20_000);
            }
        }

        return hp < 80 ? heal(20_000) : hp < 90 ? heal(30_000) : this._decide(now, "NONE");
    }

    did(act: ComboAct, now: number): void {
        if (act === "NONE") return;
        this.last_act = now;
        this.candidate = "NONE";

        if (act === "SOUL") {
            this.souls++;
            this.before_hp = this.last_hp;
            this.before_mp = this.last_mp;
            this.checking = true;
            this.soul_at = now;
            this.set.souled(now);
            return;
        }

        this.last_heal_at = now;
        if (this.checking) this._uncertain();
        if (this.set_heal) {
            this.earned -= this.heal_cost;
        } else {
            this.lone_heals++;
            this.second = this.start_pair;
        }
    }

    teleported(): void {
        this.after_tele = true;
    }

    note(): string | null {
        return this.notes.shift() ?? null;
    }

    tip(now: number): ComboTip {
        const skip = (why: string): ComboTip => ({ kind: "skip", why });
        if (!this.drain) return this.cfg.triple ? { kind: "off" } : skip("트리플 없음");
        const elapsed = now - this.start_at;
        if (elapsed < 600_000) return skip("사냥이 10분보다 짧아요");
        if (this.cfg.triple_sec <= 0) return skip("트리플 초를 적어 주세요");
        if (this.souls > 0 && this.unknown * 10 >= this.souls) return skip("소울 확인이 부족해요");
        const prev = this.read_at ?? now;
        const empty = this.empty_ms + (this.last_mp <= 1 ? Math.max(0, now - prev) : 0);
        const high = this.high_ms + (this.last_mp >= 95
            ? Math.max(0, now - Math.max(prev, this.start_at + 120_000)) : 0);
        if (empty * 10 >= elapsed) return skip("MP가 오래 바닥났어요");
        if (high * 10 >= elapsed) return skip("MP가 오래 가득 찼어요");
        const cost = this.lone_heals * this.heal_cost;
        const used = this._amount(this.initial_mp - this.last_mp) + this.earned - cost;
        const need = this._amount(this.initial_mp - 5) - cost;
        if (need <= 0) return { kind: "off" };
        if (used <= 0) return skip("소모를 못 잼");
        if (this.last_mp <= 10 && this.sets <= 10) return { kind: "keep" };
        const old = this.cfg.triple_sec;
        const sec = Math.min(Math.floor(old * 1.25),
            Math.max(Math.ceil(old * 0.75), Math.round(old * used / need)));
        if (sec > TIP_MAX) return { kind: "off" };
        return sec === old ? { kind: "keep" } : { kind: "sec", sec };
    }

    summary(): string {
        return `${COMBO_GOALS[this.cfg.goal]} · 소울 + ${this.cfg.gheal ? "익힐 1번" : "힐 2번"}`
            + ` · MP ${this.initial_mp}→${this.last_mp}%`
            + ` · HP ${this.first_hp ?? this.last_hp}→${this.last_hp}%`
            + ` · 세트 ${this.sets}번 · 힐만 ${this.lone_heals}번`;
    }
}

export function combo_gheal(s: TurnSettings): boolean {
    return s.combo_kind % 2 === 1;
}

export function combo_triple(s: TurnSettings): boolean {
    return s.combo_kind >= 2;
}

export function combo_drain(s: TurnSettings): boolean {
    return s.product === "ats" && s.combo_on && s.combo_goal === DRAIN;
}

function combo_stats(s: TurnSettings): ComboStats {
    return {
        max_hp: s.combo_max_hp, max_mp: s.combo_max_mp,
        soul_hp: s.combo_soul_hp, soul_mp: s.combo_soul_mp,
        heal_mp: s.combo_heal_mp, gheal_mp: s.combo_gheal_mp, triple_mp: s.combo_triple_mp
    };
}

export function combo_cfg(s: TurnSettings): ComboCfg {
    const stats = combo_stats(s);
    return {
        gheal: combo_gheal(s),
        triple: combo_triple(s),
        goal: s.combo_goal,
        stats,
        triple_sec: s.combo_triple_sec,
        soul_min_hp: soul_min_hp(stats, s.soul_hp, s.hp_tele_on ? s.tele_hp : 0, s.hp_return),
        stuck_hp: s.hp_return + 15,
        hunt_ms: s.loop_min * 60_000
    };
}

function combo_tip(s: TurnSettings): number | null {
    return combo_triple(s)
        ? triple_sec(s.combo_goal, combo_stats(s), 100, s.loop_min * 60) : null;
}

export function combo_guide(s: TurnSettings): string {
    if (!combo_triple(s)) return "게임 ATS의 트리플을 꺼 주세요.";
    if (s.combo_goal !== DRAIN) return "이 목표는 트리플을 빼는 게 화살을 더 쏴요.";
    const sec = combo_tip(s);
    return sec ? `게임 ATS의 트리플을 ${sec}초로 넣어 주세요.` : "게임 ATS의 트리플을 꺼 주세요.";
}

const POLY_RATES = [0, 1537, 1644, 1779, 1841] as const;

/** 자동 조합으로 한 판을 도는 데 필요한 출발 화살. 계산할 수 없으면 null */
export function combo_need_arrows(s: TurnSettings): number | null {
    if (s.product !== "ats" || !s.combo_on || !(s.loop_on || combo_drain(s))) return null;
    const rate = s.combo_poly === 5 ? s.combo_rate : POLY_RATES[s.combo_poly];
    if (!rate) return null;
    const triple = combo_triple(s) ? s.combo_triple_sec || combo_tip(s) || 0 : 0;
    return combo_arrows(rate, s.loop_min * 60, triple, s.arrow_on ? s.arrow_min : 0);
}
