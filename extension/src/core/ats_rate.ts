import type { Raster } from "./pixels.ts";
import { exp_gain } from "./report.ts";
import type { Exp, UndeadTotal } from "./report.ts";

export interface AtsSample {
    exp: Exp | null;
    light: number[];
    cooldown?: boolean | null;
}

// 화면 테두리와 상태창을 제외하고 150×160 영역마다 4픽셀 간격으로 표본을 얻는다.
export function field_light(image: Raster): number[] {
    const cells = Array<number>(32).fill(0);
    for (let y = 100; y < 740; y += 4) {
        for (let x = 120; x < 1320; x += 4) {
            const i = (y * image.width + x) * image.channels;
            const low = Math.min(image.data[i]!, image.data[i + 1]!);
            if (low > 150 && low - image.data[i + 2]! > 50) {
                const k = Math.floor((y - 100) / 160) * 8 + Math.floor((x - 120) / 150);
                cells[k] = cells[k]! + 1;
            }
        }
    }
    return cells;
}

interface Frame extends AtsSample { at: number; mp: number }
interface Cast {
    before: Frame;
    at: number;
    drop: number;
    flash: boolean;
    after: Frame[];
}

// ATS는 시전 대상을 알려주지 않으므로 연속된 화면에서 반복된 MP 소모만 추정한다.
export class AtsRate {
    private previous: Frame | null = null;
    private pending: Cast | null = null;
    private blocked_until = 0;
    private results: { drop: number; raised: boolean; flash: boolean }[] = [];

    interrupt(at: number): void {
        this.previous = null;
        this.pending = null;
        this.blocked_until = at + 1500;
    }

    private settle(): void {
        const cast = this.pending;
        this.pending = null;
        if (!cast || !cast.before.exp) return;
        const last = cast.after.at(-1);
        const prior = cast.after.at(-2);
        if (!last?.exp || !prior?.exp || last.at - cast.at < 400
            || last.exp.pct !== prior.exp.pct || last.exp.level !== prior.exp.level) return;
        const gain = exp_gain(cast.before.exp, last.exp);
        if (gain === null || gain > 1 || (gain === 0 && cast.flash)) return;
        this.results.push({ drop: cast.drop, raised: gain > 0, flash: cast.flash });
    }

    observe(at: number, mp: number, sample: AtsSample): void {
        if (at < this.blocked_until) return;
        const before = this.previous;
        if (before && at <= before.at) return;
        const frame = { ...sample, mp, at };
        this.previous = frame;
        if (!before || at - before.at > 1000 || mp <= 0) {
            this.pending = null;
            return;
        }
        const drop = before.mp - mp;
        if (drop >= 2 || (this.pending && at - this.pending.at > 1300)) this.settle();
        if (drop >= 2 && drop <= 6 && before.exp) {
            this.pending = { before, at, drop, after: [], flash: false };
        }
        const cast = this.pending;
        if (!cast) return;
        if (mp > cast.before.mp - 2) {
            this.pending = null;
            return;
        }
        const changed = frame.light.filter((v, i) => v - cast.before.light[i]! >= 10).length;
        if (changed > 0 && changed <= 3) cast.flash = true;
        cast.after.push(frame);
    }

    combine(direct: UndeadTotal | null, end: number): UndeadTotal | null {
        this.settle();
        const center = [4, 3, 5, 2, 6].map(n =>
            this.results.filter(r => Math.abs(r.drop - n) <= 1))
            .sort((a, b) => b.length - a.length)[0]!;
        if (center.length < 2) return direct;
        const hit = center.filter(r => r.raised).length;
        const miss = center.length - hit;
        return { end, tries: (direct?.tries ?? 0) + center.length,
            hit: (direct?.hit ?? 0) + hit, miss: (direct?.miss ?? 0) + miss,
            up: (direct?.up ?? 0) + hit, same: (direct?.same ?? 0) + miss,
            auto: center.length, flashes: center.filter(r => r.flash).length };
    }
}
