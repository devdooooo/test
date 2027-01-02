export type RefillAct = "DONE" | "SOUL" | "HEAL" | "WAIT";

const SOUL_HP = 40;
const HEAL_TO = 90;
const HEAL_MP = 6;
const MP_PER_HP = 0.34;
export const REFILL_MISS = 5;

// 폰 ATS 매니저(Refill.kt)처럼 마을에서 소울과 힐을 번갈아 써서 HP와 MP를 채운다.
export class Refill {
    gave_up: RefillAct | null = null;

    private finishing = false;
    private healing = true;
    private last: RefillAct | null = null;
    private before_hp = 0;
    private before_mp = 0;
    private soul_miss = 0;
    private heal_miss = 0;
    private soul: boolean;
    private heal: boolean;
    private readonly hp_goal: number;
    private readonly mp_goal: number;
    private readonly finish: boolean;

    constructor(soul: boolean, heal: boolean, hp_goal: number, mp_goal: number, finish = false) {
        this.soul = soul;
        this.heal = heal;
        this.hp_goal = hp_goal;
        this.mp_goal = mp_goal;
        this.finish = finish;
    }

    full(hp: number, mp: number): boolean {
        return hp >= this.hp_goal && mp >= this.mp_goal;
    }

    next(hp: number, mp: number): RefillAct {
        this.gave_up = null;

        if (this.last === "SOUL") {
            this.soul_miss = mp > this.before_mp || mp >= 98 ? 0 : this.soul_miss + 1;
            if (this.soul_miss >= REFILL_MISS) {
                this.soul = false;
                this.gave_up = "SOUL";
            }
        } else if (this.last === "HEAL") {
            this.heal_miss = hp > this.before_hp || hp >= 98 ? 0 : this.heal_miss + 1;
            if (this.heal_miss >= REFILL_MISS) {
                this.heal = false;
                this.gave_up = "HEAL";
            }
        }

        this.last = this._pick(hp, mp);
        this.before_hp = hp;
        this.before_mp = mp;
        return this.last;
    }

    private _pick(hp: number, mp: number): RefillAct {
        if (this.finish && hp >= 90 && mp >= 98) this.finishing = true;
        if (this.full(hp, mp)) return "DONE";
        if (!this.heal) return "WAIT";

        const can_heal = mp >= HEAL_MP && hp < this.hp_goal;
        const only_heal = can_heal ? "HEAL" : "WAIT";

        // 마무리에 들어가면 소울을 더 쓰지 않는다.
        if (this.finishing || !this.soul || this.mp_goal <= 0) return only_heal;

        // 남은 HP를 힐로 채우고도 MP가 목표만큼 남는지 본다.
        if (mp - Math.max(0, this.hp_goal - hp) * MP_PER_HP >= this.mp_goal + 1) return only_heal;

        const can_soul = hp >= SOUL_HP && mp < 98;

        if (this.healing && (hp >= Math.min(HEAL_TO, this.hp_goal) || !can_heal)) {
            this.healing = false;
        } else if (!this.healing && !can_soul) {
            this.healing = true;
        }

        if (this.healing && can_heal) return "HEAL";
        return can_soul ? "SOUL" : only_heal;
    }
}
