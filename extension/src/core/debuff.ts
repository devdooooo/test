import type { DebuffHit, DebuffStep } from "./attack_report.ts";
import type { DebuffId } from "./eyes.ts";

export const DEBUFF_NAMES: Readonly<Record<DebuffId, string>> = {
    silence: "사일런스",
    curse: "커스 패럴라이즈",
    decay: "디케이 포션"
};

export function debuff_names(found: readonly DebuffId[]): string[] {
    return found.map((id) => DEBUFF_NAMES[id]);
}

const CURSE_MS = 1000;
const ALL_MS = 2000;
// 같은 디버프가 이 안에 다시 보이면 한 건으로 본다.
const SAME_MS = 12_000;

/**
 * 사냥을 멈추지 않고 뒤에서 버프 줄을 본다. 걸린 것 같으면 부른 쪽이 새 화면에서 다시 확인한다.
 */
export class DebuffWatch {
    private readonly ask: (only?: DebuffId) => Promise<DebuffId[]>;
    private busy = false;
    private curse_at = -Infinity;
    private all_at = -Infinity;
    private found: DebuffId[] = [];

    constructor(ask: (only?: DebuffId) => Promise<DebuffId[]>) {
        this.ask = ask;
    }

    /** 뒤에서 본 결과를 한 번만 돌려주고, 때가 되면 다음 확인을 시작한다 */
    poll(t: number): DebuffId[] {
        const found = this.found;
        this.found = [];

        if (!this.busy && !found.length) {
            const all = t - this.all_at >= ALL_MS;

            if (all || t - this.curse_at >= CURSE_MS) {
                this.curse_at = t;
                if (all) this.all_at = t;
                this.busy = true;

                void this.ask(all ? undefined : "curse").then((value) => {
                    this.found = value;
                }).catch(() => undefined).finally(() => {
                    this.busy = false;
                });
            }
        }

        return found;
    }
}

/** 디버프 한 건을 감지부터 결과까지 묶는다 */
export class DebuffTrack {
    private readonly write: (row: DebuffHit) => void;
    private readonly clock: () => number;
    private row: DebuffHit | null = null;
    private open = false;
    private seen_at = 0;

    constructor(clock: () => number, write: (row: DebuffHit) => void) {
        this.clock = clock;
        this.write = write;
    }

    private put(): void {
        if (this.row) {
            this.write({ ...this.row, names: [...this.row.names], did: [...this.row.did] });
        }
    }

    seen(names: readonly string[], place: string, pc: boolean): void {
        if (!names.length) return;
        const now = this.clock();
        const since = now - this.seen_at;

        if (this.open && since >= 0 && since <= SAME_MS
            && names.some((name) => this.row?.names.includes(name))) {
            this.still(names);
            return;
        }

        this.row = { at: Math.max(now, (this.row?.at ?? 0) + 1), names: [...names], place, pc, did: [] };
        this.seen_at = now;
        this.open = true;
        this.put();
    }

    /** 처리하는 동안 아직 보이는 디버프. 새로 보인 이름은 같은 건에 더한다 */
    still(names: readonly string[]): void {
        if (!this.open || !this.row || !names.length) return;
        this.seen_at = this.clock();
        const more = names.filter((name) => !this.row!.names.includes(name));

        if (more.length) {
            this.row.names.push(...more);
            this.put();
        }
    }

    mark(step: DebuffStep): void {
        if (this.open && this.row && !this.row.did.includes(step)) {
            this.row.did.push(step);
            this.put();
        }

        if (step === "gone") this.open = false;
    }

    end(): void {
        this.open = false;
    }
}

/** 소울 직후의 HP 감소였는지 3초 동안 본다. 더 깎이면 공격으로 센다 */
export class SoulCheck {
    private high: number;
    private readonly until: number;
    private safe = true;

    constructor(hp: number, at: number) {
        this.high = hp;
        this.until = at + 3000;
    }

    /** 아직 모르면 null */
    sample(at: number, hp: number | null): boolean | null {
        if (hp !== null && hp > 0 && at <= this.until) {
            this.high = Math.max(this.high, hp);
            if (this.high - hp >= 5) this.safe = false;
        }

        return !this.safe ? false : at >= this.until ? true : null;
    }
}
