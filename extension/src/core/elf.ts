import type { TurnSettings } from "./turn_settings.ts";

export type ElfSkill = "soul" | "heal";

// 대기 중에도 사냥 루프가 위험과 예약 종료를 먼저 처리한다.
export class ElfSkills {
    private soul_at: number;
    private heal_at: number;
    private due = 0;
    private left = 0;
    private first = false;

    constructor(at: number) {
        this.soul_at = this.heal_at = at;
    }

    next(s: TurnSettings, now: number, hp: number, mp: number): ElfSkill | null {
        if (hp <= s.hp_return || mp <= s.mp_return) return null;
        if (!s.soul_on) this.left = 0;
        if (this.left) {
            const urgent = this.first && hp <= Math.max(10, s.soul_hp - 15);
            return urgent || now >= this.due ? "heal" : null;
        }
        if (s.heal_on && hp <= s.heal_hp && mp >= s.heal_mp
            && now - this.heal_at >= s.heal_sec * 1000) return "heal";
        const sec = mp <= 50 ? s.soul_low : mp >= 80 ? s.soul_high : s.soul_sec;
        return s.soul_on && hp >= s.soul_hp && mp < 100
            && now - this.soul_at >= sec * 1000 ? "soul" : null;
    }

    sent(s: TurnSettings, skill: ElfSkill, now: number): void {
        if (skill === "soul") {
            this.soul_at = now;
            this.left = s.greater ? 1 : 2;
            this.first = true;
            this.due = now + s.heal_delay * 1000;
        } else {
            this.heal_at = now;
            this.left = Math.max(0, this.left - 1);
            this.first = false;
            this.due = now + 1000;
        }
    }
}

export class ArrowGuard {
    private low = 0;
    private unread = 0;

    check(value: unknown, min: number): string | null {
        const n = value === "empty" ? 0 : value;
        if (typeof n !== "number" || !Number.isSafeInteger(n) || n < 0) {
            this.low = 0;
            return ++this.unread >= 3 ? "화살 수량을 연속 3회 읽지 못했어요" : null;
        }
        this.unread = 0;
        this.low = n <= min ? this.low + 1 : 0;
        return this.low >= 2 ? `화살 ${n}발 · 보충이 필요해요` : null;
    }
}
