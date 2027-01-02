import type { Crop, Gray } from "./pixels.ts";
import type { PixelFont } from "./font.ts";
import type { Work } from "./match.ts";

export interface Picked {
    nalppa: number;
    mamul: number;
    strange: boolean;
}

const W = 460, H = 120, TH = 22;
const top = (k: number) => 10 + Math.round(k * 80 / 3);

export function pickup_crop(crop: Crop) {
    return crop(245, 931, W, H);
}

function frame(px: Uint32Array) {
    const v = new Uint8Array(px.length);
    for (let i = 0; i < px.length; i++) {
        const p = px[i]!;
        v[i] = Math.max(p >>> 16 & 255, p >> 8 & 255, p & 255);
    }
    const lines = Array.from({ length: 4 }, (_, k) => {
        const y = top(k) - 3;
        const bits = new Uint8Array(24 * W);
        let count = 0;
        for (let i = 0; i < bits.length; i++) {
            if (v[y * W + i]! > 165) {
                bits[i] = 1;
                count++;
            }
        }
        return count < 40 ? null : bits;
    });
    return { v, px, lines };
}

type Frame = ReturnType<typeof frame>;

function moved(a: Frame, b: Frame): number | null {
    const scores = a.lines.map((_, shift) => {
        let worst = -1;
        for (let k = 0; k < 4 - shift; k++) {
            const x = a.lines[k + shift], y = b.lines[k];
            if (!x && !y) continue;
            if (!x || !y) return 1;
            let best = 1;
            for (const dy of [-W, 0, W]) {
                let union = 0, diff = 0;
                for (let i = 2 * W; i < 22 * W; i++) {
                    union += x[i + dy]! | y[i]!;
                    diff += x[i + dy]! ^ y[i]!;
                }
                if (union) best = Math.min(best, diff / union);
            }
            worst = Math.max(worst, best);
        }
        return worst < 0 ? 1 : worst;
    });
    const best = Math.min(...scores);
    return best >= 0.55 ? null : scores.findIndex(s => s < 0.55 && s < best + 0.08);
}

function cut(g: Gray, row: number, w: number) {
    const v = Float32Array.from({ length: w * TH }, (_, i) =>
        g.v[(row * TH + Math.floor(i / w)) * g.w + i % w]!);
    const mean = v.reduce((s, x) => s + x, 0) / v.length;
    const sd = Math.sqrt(v.reduce((s, x) => s + (x - mean) ** 2, 0));
    return { w, v: v.map(x => (x - mean) / sd) };
}

function* search(f: Frame, t: ReturnType<typeof cut>, left: number, right: number,
    y0: number, radius: number) {
    let best = { score: -1, x: 0, y: 0 };
    for (let step = 0; step <= radius * 2; step++) {
        const y = y0 + (step % 2 ? -(step + 1) / 2 : step / 2);
        if (y < 0 || y + TH > H) continue;
        for (let x = left; x <= Math.min(right, W - t.w); x++) {
            let sum = 0, sq = 0, dot = 0;
            for (let j = 0; j < TH; j++) {
                const p = (y + j) * W + x;
                for (let i = 0; i < t.w; i++) {
                    const v = f.v[p + i]!;
                    sum += v;
                    sq += v * v;
                    dot += v * t.v[j * t.w + i]!;
                }
            }
            const score = dot / Math.sqrt(Math.max(1, sq - sum * sum / t.v.length));
            if (score >= 0.92) return { score, x, y };
            if (score > best.score) best = { score, x, y };
        }
        yield;
    }
    return best;
}

function yellow(f: Frame, x: number, y: number, w: number) {
    let n = 0, r = 0, g = 0, b = 0;
    for (let j = y; j < y + TH; j++) for (let i = j * W + x; i < j * W + x + w; i++) {
        if (f.v[i]! < 165) continue;
        const p = f.px[i]!;
        n++;
        r += p >>> 16 & 255;
        g += p >> 8 & 255;
        b += p & 255;
    }
    return n >= 30 && r - b > 22 * n && r >= g - 3 * n;
}

export class PickupReader {
    private readonly names;
    private readonly font: PixelFont;
    private previous?: Frame;
    private odd: Frame | null = null;

    constructor(names: Gray, font: PixelFont) {
        this.names = [cut(names, 0, 106), cut(names, 1, 78), cut(names, 2, 47), cut(names, 3, 40)] as const;
        this.font = font;
    }

    *feed(px: Uint32Array): Work<Picked> {
        const result = { nalppa: 0, mamul: 0, strange: false };
        if (px.length !== W * H) return result;
        const cur = frame(px);
        if (!cur.lines.some(Boolean)) return result;
        if (!this.previous) {
            this.previous = cur;
            return result;
        }
        yield;
        const n = moved(this.previous, cur);
        if (n === null) {
            if (!this.odd) {
                this.odd = cur;
                return result;
            }
            yield* this.count(this.odd, 4, result);
            yield* this.count(cur, moved(this.odd, cur) ?? 4, result);
        } else {
            yield* this.count(cur, n, result);
        }
        this.previous = cur;
        this.odd = null;
        return result;
    }

    private *count(f: Frame, n: number, result: Picked): Work<void> {
        const [nalppa, mamul, got, prefix] = this.names;
        for (let k = 4 - n; k < 4; k++) {
            if (!f.lines[k]) continue;
            const a = yield* search(f, nalppa, 54, 70, top(k), 6);
            // 마물 그림은 날빠보다 윗여백이 2픽셀 더 있다.
            const b = a.score >= 0.9 ? null : yield* search(f, mamul, 44, 60, top(k) - 2, 6);
            const m = !b || a.score >= b.score ? a : b;
            const w = m === a ? nalppa.w : mamul.w;
            if (m.score < 0.72 || !yellow(f, m.x, m.y, w)) continue;
            // '의 기운' 앞의 두 글자도 확인해야 회복 메시지를 걸러낼 수 있다.
            if (m === b) {
                const start = b.x - prefix.w;
                const head = yield* search(f, prefix, start - 1, start + 1, b.y, 1);
                if (head.score < 0.72) continue;
            }
            const end = m.x + w;
            const g = yield* search(f, got, end, end + 110, m.y, 2);
            if (g.score < 0.72) {
                result.strange = true;
                continue;
            }
            result[m === a ? "nalppa" : "mamul"] += this.quantity(f, end, g.x, m.y);
        }
    }

    private quantity(f: Frame, end: number, got: number, y: number): number {
        if (got - end < 34) return 1;
        const possible = [];
        for (const digits of [1, 2]) {
            const left = Math.round(got - (digits + 3) * 11.25 - 8);
            const v = Float32Array.from({ length: 4000 }, (_, i) => {
                const x = left + i % 100, row = y - 10 + Math.floor(i / 100);
                return x < end + 3 || x >= got - 3 || row < 0 || row >= H ? 60 : f.v[row * W + x]!;
            });
            const n = this.font.pickup_count({ w: 100, h: 40, v });
            if (n >= 2 && n <= 99 && String(n).length === digits) possible.push(n);
        }
        return possible.length === 1 ? possible[0]! : 1;
    }
}
