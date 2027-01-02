import {
    COMBO_GOALS, COMBO_KINDS, ComboRun, SoulHeal, combo_cfg, combo_guide
} from "./combo.ts";
import type { ComboCfg } from "./combo.ts";
import { NONE, soul_heal } from "./turn_settings.ts";
import type { TurnSettings } from "./turn_settings.ts";

export type ElfSkill = "soul" | "heal" | "gheal";

/** 사냥 중 소울과 힐. 자동 조합을 켜면 조합 규칙으로, 끄면 정한 간격으로 쓴다. */
export class ElfSkills {
    private soul_at: number;
    private heal_at: number;
    private act_at = 0;
    private readonly start_at: number;
    private set: SoulHeal | null = null;
    private set_used = false;
    private set_skill: "gheal" | "heal" = "heal";
    private combo: ComboRun | null = null;
    private combo_key = "";
    private first = true;
    private changed = false;
    private note: (message: string) => void;

    constructor(at: number, note: (message: string) => void = () => {}) {
        this.soul_at = this.heal_at = this.start_at = at;
        this.note = note;
    }

    /** 소울 뒤 힐을 기다리는 중이면 시간 귀환을 잠깐 미룬다. */
    get waiting(): boolean {
        return this.set?.waiting === true || this.combo?.waiting === true;
    }

    /** 자동 조합으로도 HP와 MP를 채울 수 없는 상태 */
    get stuck(): boolean {
        return this.combo?.stuck === true;
    }

    private _sync(s: TurnSettings, now: number, mp: number): void {
        if (this.waiting) return;

        const cfg: ComboCfg | null = s.combo_on ? combo_cfg(s) : null;
        const key = cfg ? JSON.stringify(cfg) : "";

        if (key === this.combo_key) {
            this.first = false;
            return;
        }

        const old = this.combo;
        const changed = !this.first;
        this.first = false;
        this.combo_key = key;
        this.changed ||= changed;
        if (old) this.note(old.summary());

        if (!cfg) {
            this.combo = null;
            if (old) {
                this.soul_at = now;
                this.heal_at = old.last_heal_at;
            }
            this.note("자동 조합을 껐어요. 게임 ATS의 트리플도 꺼 주세요.");
            return;
        }

        const start = changed ? now : this.start_at;
        const end = Math.max(start + 1, this.start_at + cfg.hunt_ms);
        const heal = old?.last_heal_at ?? (this.act_at > 0 ? this.heal_at : 0);
        this.combo = new ComboRun({ ...cfg, hunt_ms: end - start }, start, end, mp,
            heal, old?.last_action_at ?? this.act_at);
        this.note(`자동 조합 · ${COMBO_GOALS[cfg.goal]} · ${COMBO_KINDS[s.combo_kind]} · ${combo_guide(s)}`);
    }

    next(s: TurnSettings, now: number, hp: number, mp: number): ElfSkill | null {
        this._sync(s, now, mp);
        if (hp <= s.hp_return || (s.mp_return > 0 && mp <= s.mp_return)) return null;

        if (this.combo) {
            const act = this.combo.next(now, hp, mp);
            const note = this.combo.note();
            if (note) this.note(note);
            return act === "SOUL" ? "soul"
                : act === "HEAL" ? this.combo.cfg.gheal ? "gheal" : "heal" : null;
        }

        if (this.set?.waiting) {
            if (!this.set.take(now, hp)) return null;
            this.set_used = true;
            return this.set_skill;
        }

        const sec = mp <= s.soul_low_mp ? s.soul_low
            : mp >= s.soul_high_mp ? s.soul_high : s.soul_sec;

        if (s.soul_on && s.soul !== NONE && hp >= s.soul_hp && mp < 100
            && now - this.soul_at >= sec * 1000) return "soul";

        return s.heal_on && s.heal !== NONE && hp < s.heal_hp && mp >= s.heal_mp
            && now - this.heal_at >= s.heal_sec * 1000 ? "heal" : null;
    }

    sent(s: TurnSettings, skill: ElfSkill, now: number): void {
        this.act_at = now;

        if (this.combo) {
            this.combo.did(skill === "soul" ? "SOUL" : "HEAL", now);
            return;
        }

        if (skill !== "soul") {
            // 소울 뒤의 힐은 주기 힐 간격에 넣지 않는다.
            if (!this.set_used) this.heal_at = now;
            this.set_used = false;
            return;
        }

        this.soul_at = now;
        const heal = soul_heal(s);
        if (!heal) return;
        this.set_skill = heal;
        this.set = new SoulHeal((heal === "gheal" ? s.gheal_delay : s.heal_delay) * 1000,
            Math.max(10, s.soul_hp - 15), heal === "gheal" ? 1 : 2);
        this.set.souled(now);
    }

    teleported(): void {
        this.combo?.teleported();
    }

    /** 사냥이 끝나면 이번 판 요약과 다음 트리플 추천을 남긴다. */
    finish(now: number): void {
        if (!this.combo) return;
        this.note(this.combo.summary());
        const tip = this.changed ? { kind: "skip" as const, why: "사냥 중 설정 변경" }
            : this.combo.tip(now);
        this.note("다음 추천 · " + (tip.kind === "off" ? "게임 ATS의 트리플을 꺼 주세요."
            : tip.kind === "keep" ? "게임 ATS의 트리플을 그대로 두세요."
            : tip.kind === "sec" ? `게임 ATS의 트리플을 ${tip.sec}초로 넣어 주세요.`
            : `이번에는 추천을 쉬어요 (${tip.why}).`));
    }
}

/** 화살 개수. 잠깐 잘못 읽은 값으로 귀환하지 않도록 이어서 확인한다. */
export class ArrowGuard {
    private low = 0;
    private last: number | null = null;
    private empty_at: number | null = null;
    private empties = 0;
    unread = 0;

    check(value: unknown, min: number, now: number): string | null {
        let n = value;

        if (value === "empty") {
            this.empty_at ??= now;
            this.empties++;

            // 잠깐 어두워진 칸은 0발로 보지 않는다.
            if (this.empties < 3 || now - this.empty_at < 8000) return null;
            n = 0;
        } else {
            this.empty_at = null;
            this.empties = 0;
        }

        if (typeof n !== "number" || !Number.isSafeInteger(n) || n < 0) {
            this.low = 0;
            this.unread++;
            return null;
        }

        this.unread = 0;
        const jump = this.last !== null && this.last - n > 100;

        if (n > min) {
            this.low = 0;
            if (!jump) this.last = n;
            else if (++this.jumps >= 3) {
                this.last = n;
                this.jumps = 0;
            }
            return null;
        }

        this.low++;
        // 갑자기 크게 줄어 보이면 더 여러 번 확인한다.
        return value === "empty" || this.low >= (jump ? 4 : 2)
            ? `화살 ${n}발 · 보충이 필요해요` : null;
    }

    private jumps = 0;
}
