export const BIUS_MAX = 999;
export const LAND_MAX_LEVEL = 50;

export const PORTAL_PLACES = [
    "버림받은 자들의 땅",
    "버림받은 자들의 땅:심연",
    "그림자 신전 1층",
    "그림자 신전 2층",
    "그림자 신전:심연"
] as const;

export const PC_PLACES = [
    { name: PORTAL_PLACES[0], tpl: "ORA_LAND", floor: 0 },
    { name: PORTAL_PLACES[1], tpl: "ORA_ABYSS", floor: 0 },
    { name: PORTAL_PLACES[2], tpl: "ORA_SHADOW", floor: 1 },
    { name: PORTAL_PLACES[3], tpl: "ORA_SHADOW", floor: 2 },
    { name: PORTAL_PLACES[4], tpl: "ORA_SHADOW_ABYSS", floor: 0 }
] as const;

export function place_blocked(place: number, level: number): boolean {
    return place === 0 && level >= LAND_MAX_LEVEL;
}

export function hunt_loop_due(
    on: boolean,
    min: number,
    start_at: number,
    now: number
): boolean {
    if (!on || !Number.isInteger(min) || min < 1 || min > 600) {
        return false;
    }

    if (!Number.isSafeInteger(start_at) || !Number.isSafeInteger(now)
        || start_at <= 0 || now < start_at) {
        return false;
    }

    return now - start_at >= min * 60_000;
}

// 문제로 귀환한 뒤 실제 사냥을 재개한 시각만 넣는다.
export class ResumeLimit {
    private times: number[] = [];

    full(t: number): boolean {
        while (this.times.length > 0
            && t - this.times[0]! >= 600_000) {
            this.times.shift();
        }

        return this.times.length >= 2;
    }

    add(t: number): void {
        this.times.push(t);
    }

    clear(): void {
        this.times.length = 0;
    }
}

export const ENTRY_LIMIT = 3;
export const ENTRY_AGAIN_MS = 5_000;
export const ENTRY_REST_MS = 300_000;

/** 입장 실패는 5초 뒤 다시, 3번이면 5분 쉬고 처음부터, 또 3번이면 멈춘다. */
export class EntryTries {
    fails = 0;
    private rested = false;

    failed(): "again" | "rest" | "stop" {
        if (++this.fails < ENTRY_LIMIT) {
            return "again";
        }

        if (this.rested) {
            return "stop";
        }

        this.rested = true;
        this.fails = 0;
        return "rest";
    }

    reset(): void {
        this.fails = 0;
        this.rested = false;
    }
}

export function resume_hp_goal(hp_return: number): number {
    return Math.min(95, Math.max(80, hp_return + 10));
}

export function refill_enough(
    hp: number,
    mp: number,
    hp_goal: number,
    mp_goal: number
): boolean {
    return hp >= hp_goal - 5 && mp >= mp_goal - 5;
}

export interface SlotRange {
    lo: number;
    hi: number;
    known: boolean;
}

export type StockCount = number | SlotRange | null;

function stock_range(have: StockCount): SlotRange | null {
    if (have === null) {
        return null;
    }

    const range = typeof have === "number"
        ? { lo: have, hi: have, known: true }
        : have;

    if (!range.known || !Number.isSafeInteger(range.lo)
        || !Number.isSafeInteger(range.hi)
        || range.lo < 0 || range.hi < range.lo) {
        return null;
    }

    return range;
}

// 폰의 buyCount는 min 이하를 구매 대상으로 받는다.
// 0은 구매할 필요 없음, null은 판독 결과가 불확실함이다.
export function buy_count(
    have: StockCount,
    min: number,
    keep: number
): number | null {
    const range = stock_range(have);

    if (range === null || !Number.isSafeInteger(min)
        || !Number.isSafeInteger(keep)) {
        return null;
    }

    if (range.lo > min) {
        return 0;
    }

    if (range.hi > min) {
        return null;
    }

    return Math.min(9999, Math.max(0, keep - range.hi));
}

// 설정 화면의 기준은 미만이다. 내부 계산에는 기준에서 1을 뺀다.
export function buy_need(
    have: StockCount,
    min: number,
    keep: number,
    on: boolean = true,
    magic: boolean = false,
    max: number = 9999
): number | null {
    if (!on || magic || min === 0) {
        return 0;
    }

    if (!Number.isSafeInteger(min) || min < 0
        || !Number.isSafeInteger(keep) || keep < 1
        || !Number.isSafeInteger(max) || max < 1) {
        return null;
    }

    const count = buy_count(have, min - 1, keep);

    return count === null ? null : Math.min(count, max);
}

export function qty_target(
    want: number,
    mode: number,
    max: number = BIUS_MAX,
    partial: boolean = false
): number | null {
    if (!Number.isSafeInteger(want) || !Number.isSafeInteger(max)
        || !Number.isInteger(mode)
        || want <= 0 || max <= 0 || mode < 0 || mode > 4) {
        return null;
    }

    const n = Math.min(want, max);

    if (mode !== 2) {
        return n;
    }

    const down = Math.floor(n / 10) * 10;
    const up = down + 10;

    if (partial || n === down || up > max) {
        return down > 0 ? down : null;
    }

    return up;
}

export function qty_tenfold(
    mode: number,
    want: number,
    got: number | null
): boolean {
    return mode === 1 && want > 0 && got !== null && got === want * 10;
}

export function qty_order(
    saved: number,
    want: number,
    max: number = BIUS_MAX,
    partial: boolean = false,
    tenfold: boolean = false,
    tried: ReadonlySet<number> = new Set<number>()
): number[] {
    const allow_two = saved === 2 || tenfold || want % 10 === 0;
    const order: number[] = [];

    if (tenfold) {
        order.push(2);
    }

    order.push(saved, 1);

    if (allow_two) {
        order.push(2);
    }

    order.push(0, 3, 4);

    return [...new Set(order)].filter((mode) =>
        !tried.has(mode)
        && (mode !== 2 || allow_two)
        && qty_target(want, mode, max, partial) !== null
    );
}

// 개인 상점은 두 번 이어서 똑같이 적게 들어가면 파는 사람이 가진 전부로 본다.
export function qty_accepted(
    want: number,
    got: number | null,
    last: number | null,
    partial: boolean
): boolean {
    return got === want
        || (partial && got !== null && got >= 1 && got < want && got === last);
}

export class BiusFailures {
    private counts = new Map<string, number>();

    failed(label: string): string | null {
        const n = (this.counts.get(label) ?? 0) + 1;
        this.counts.set(label, n);

        if (n < 3) {
            return null;
        }

        const last = label.charCodeAt(label.length - 1);
        const particle = last >= 0xac00 && last <= 0xd7a3
            && (last - 0xac00) % 28 !== 0
            ? "을"
            : "를";

        return `${label}${particle} 3번 연속 못 샀어요. 직접 사 두고 다시 시작해 주세요`;
    }

    success(label: string): void {
        this.counts.delete(label);
    }
}
