import type { Look } from "./eyes.ts";

// 메디테이션에 드는 MP (사용자 확인 2026-12-26)
export const MEDI_MP = 9;

// 마법 한 번에 줄어드는 MP. 한 번은 기준을 건너뛸 때, 한 번은 귀환하는 동안을 위해 남긴다.
const WINDOW_MS = 1500;
const LOW_STEP = 0.03;
const HIGH_STEP = 0.08;

// 숫자를 못 읽을 때 쓰는 막대 기준
const BAR_RETURN = 10;
const BAR_CAST = 4;

interface Sample {
    at: number;
    current: number;
}

/** 숫자가 막대와 맞을 때만 믿는다. */
export function mp_count(r: Look): { current: number; maximum: number } | null {
    const count = r.mp_count;

    if (!count || count.maximum <= 0 || count.current > count.maximum) {
        return null;
    }

    if (r.mp !== null
        && Math.abs(count.current * 100 / count.maximum - r.mp) > 10) {
        return null;
    }

    return count;
}

/** 여관에 도착해서 메디테이션을 쓸 MP가 남도록 귀환 시점을 정한다. */
export class MpReserve {
    private samples: Sample[] = [];
    private readonly percent: number;
    private readonly keep: boolean;

    constructor(percent: number, keep: boolean) {
        this.percent = percent;
        this.keep = keep;
    }

    low(r: Look, now: number): boolean {
        if (r.mp === null) {
            return false;
        }

        const count = mp_count(r);

        if (count) {
            this.samples.push({ at: now, current: count.current });
        }

        this.samples = this.samples.filter((item) => now - item.at <= WINDOW_MS);

        if (r.mp <= this.percent) {
            return true;
        }

        if (!this.keep) {
            return false;
        }

        if (!count) {
            return r.mp <= BAR_RETURN;
        }

        const highest = Math.max(...this.samples.map((item) => item.current));
        const step = Math.min(
            count.maximum * HIGH_STEP,
            Math.max(count.maximum * LOW_STEP, highest - count.current)
        );

        return count.current <= MEDI_MP + step * 2;
    }
}

export function can_medi(r: Look): boolean {
    const count = mp_count(r);

    return count ? count.current >= MEDI_MP : r.mp !== null && r.mp >= BAR_CAST;
}
