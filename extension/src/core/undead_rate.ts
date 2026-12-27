import type { Point } from "./ports.ts";
import type { Raster } from "./pixels.ts";
import { exp_gain } from "./report.ts";
import type { Exp, UndeadTotal } from "./report.ts";

export interface UndeadSample {
    glow: number | null;
    exp: Exp | null;
}

// PC 판독 프레임은 이미 1440×1080 기준으로 맞춰져 있다.
export function undead_glow(image: Raster, point: Point): number | null {
    const x = Math.round(point.x);
    const y = Math.round(point.y);
    const right = Math.min(image.width, x + 75);
    const bottom = Math.min(850, image.height, y + 80);
    if (right <= 0 || bottom <= 0 || x - 75 >= right || y - 80 >= bottom) return null;
    let count = 0;
    for (let row = Math.max(0, y - 80); row < bottom; row++) {
        for (let col = Math.max(0, x - 75); col < right; col++) {
            const i = (row * image.width + col) * image.channels;
            const low = Math.min(image.data[i]!, image.data[i + 1]!);
            if (low > 150 && low - image.data[i + 2]! > 50) count++;
        }
    }
    return count;
}

interface Attempt {
    at: number;
    point: Point;
    mp: number | null;
    before: UndeadSample | null;
    dropped: boolean;
    lit: boolean;
    glow_read: boolean;
    raised: boolean;
    unchanged: boolean;
}

export class UndeadRate {
    private pending: Attempt | null = null;
    private counts = { tries: 0, hit: 0, miss: 0, up: 0, same: 0 };

    tap(at: number, point: Point, mp: number | null, before: UndeadSample | null): void {
        this.close(at);
        this.pending = { at, point, mp, before, dropped: false, lit: false,
            glow_read: false, raised: false, unchanged: false };
        this.counts.tries++;
    }

    waiting(at: number): Point | null {
        const a = this.pending;
        if (!a || at < a.at) return null;
        if (at - a.at <= 1700) return a.point;
        this.close(at);
        return null;
    }

    look(at: number, mp: number | null, sample: UndeadSample | null): void {
        const a = this.pending;
        if (!a || !this.waiting(at)) return;
        const elapsed = at - a.at;
        if (a.mp && mp && a.mp - mp >= 2) a.dropped = true;
        if (a.before?.glow != null && a.before.glow < 150 && sample?.glow != null) {
            if (sample.glow >= 150) a.lit = true;
            if (elapsed >= 600) a.glow_read = true;
        }
        if (elapsed <= 1200 && a.before?.exp && sample?.exp) {
            const gain = exp_gain(a.before.exp, sample.exp);
            if (gain !== null && gain > 0 && gain <= 5) a.raised = true;
            if (gain === 0 && elapsed >= 600) a.unchanged = true;
        }
    }

    close(at: number): void {
        const a = this.pending;
        if (!a) return;
        this.pending = null;
        if (a.lit) this.counts.hit++;
        else if (a.glow_read && a.dropped && at - a.at >= 600) this.counts.miss++;
        if (a.lit || a.dropped) {
            if (a.raised) this.counts.up++;
            else if (a.unchanged) this.counts.same++;
        }
    }

    total(at: number, end: number): UndeadTotal | null {
        this.close(at);
        return this.counts.tries ? { end, ...this.counts } : null;
    }
}
