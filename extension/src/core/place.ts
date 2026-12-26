import { gray, normalize } from "./pixels.ts";
import type { Gray } from "./pixels.ts";

const PLACES = [
    ["OREN", "오렌 마을", 50, 112],
    ["TALK", "말하는 섬 마을", 104, 166],
    ["TRIA", "트리아 마을", 72, 132],
    ["KENT", "켄트 마을", 50, 112],
    ["HEINE", "하이네 마을", 72, 132],
    ["GIRAN", "기란 마을", 50, 112],
    ["SILVER", "은기사 마을", 72, 132],
    ["WALL", "오렌 설벽", 50, 112],
    ["INN", "여관", 50, 100],
    ["LAND", "버림받은 자들의 땅", 212, 212],
    ["SHADOW", "그림자 신전", 188, 188]
] as const;

export type Place = typeof PLACES[number][0];

export const TOWNS: ReadonlySet<Place> = new Set<Place>([
    "OREN", "TALK", "TRIA", "KENT", "HEINE", "GIRAN", "SILVER"
]);

export function place_label(place: Place): string {
    return PLACES.find((p) => p[0] === place)?.[1] ?? "못 읽음";
}

export interface Found {
    place: Place;
    zone: "NORMAL" | "SAFE" | "COMBAT";
    score: number;
}

interface Part {
    dx: number;
    w: number;
    v: Float32Array;
}

interface Template {
    place: Place;
    all: Part;
    first: Part;
    rest: Part | null;
    color: Part;
}

const W = 228;
const H = 48;
const TH = 32;

function pass(
    a: Float32Array,
    vertical: boolean,
    minimum: boolean
): Float32Array {
    const out = new Float32Array(a.length);
    const step = vertical ? W : 1;
    const size = vertical ? H : W;

    for (let i = 0; i < a.length; i++) {
        const c = vertical ? Math.floor(i / W) : i % W;
        let v = a[i]!;

        for (let k = Math.max(-3, -c); k <= Math.min(3, size - c - 1); k++) {
            const q = a[i + k * step]!;
            v = minimum ? Math.min(v, q) : Math.max(v, q);
        }

        out[i] = v;
    }

    return out;
}

function strokes(px: Uint32Array): Float32Array {
    const m = gray(px, W).v;
    const open = pass(pass(pass(pass(m, false, true), true, true),
        false, false), true, false);

    for (let i = 0; i < m.length; i++) {
        m[i] = m[i]! - open[i]!;
    }

    const out = new Float32Array(m.length);

    for (let y = 0; y < H; y++) {
        for (let x = 0; x < W; x++) {
            let sum = 0;

            for (let j = -1; j <= 1; j++) {
                const row = Math.max(0, Math.min(H - 1, y + j)) * W;
                const weight = j === 0 ? 2 : 1;

                for (let i = -1; i <= 1; i++) {
                    const xx = Math.max(0, Math.min(W - 1, x + i));
                    sum += m[row + xx]! * weight * (i === 0 ? 2 : 1);
                }
            }

            out[y * W + x] = sum / 16;
        }
    }

    return out;
}

function ncc(img: Float32Array, x: number, y: number, part: Part): number {
    let s = 0;
    let ss = 0;
    let st = 0;
    let k = 0;

    for (let j = 0; j < TH; j++) {
        let offset = (y + j) * W + x + part.dx;

        for (let i = 0; i < part.w; i++) {
            const a = img[offset++]!;
            s += a;
            ss += a * a;
            st += a * part.v[k++]!;
        }
    }

    const n = part.w * TH;
    const d = ss - s * s / n;
    return d < n * 0.5 ? 0 : st / Math.sqrt(d);
}

export class PlaceReader {
    private readonly templates: Template[];
    private other = false;

    get other_name(): boolean {
        return this.other;
    }

    constructor(sheet: Gray) {
        if (sheet.w < 212 || sheet.h !== PLACES.length * TH * 2) {
            throw new Error("지역 이름 자료 크기가 다릅니다.");
        }

        function part(row: number, x0: number, x1: number): Part {
            const w = x1 - x0;
            const v = new Float32Array(w * TH);

            for (let i = 0; i < v.length; i++) {
                v[i] = sheet.v[
                    (row * TH + Math.floor(i / w)) * sheet.w + x0 + i % w
                ]!;
            }

            normalize(v);
            return { dx: x0, w, v };
        }

        this.templates = PLACES.map(([place, , first, width], i) => ({
            place,
            all: part(i * 2, 0, width),
            first: part(i * 2, 0, first),
            rest: first < width && place !== "INN"
                ? part(i * 2, first, width)
                : null,
            color: part(i * 2 + 1, 0, width)
        }));
    }

    read(px: Uint32Array): Found | null {
        this.other = false;

        if (px.length !== W * H) {
            return null;
        }

        let wall_top = -1;
        let town_match = false;
        const light = strokes(px);
        const color = Float32Array.from(px, (c) => (c >>> 16) - (c & 255));
        let best: Found | null = null;
        let best_score = -1;
        let second = -1;

        for (const t of this.templates) {
            let top = -1;
            let bx = 0;
            let by = 0;

            for (let y = 6; y <= 10; y++) {
                for (let x = 6; x <= 10; x++) {
                    const s = ncc(light, x, y, t.all);

                    if (s > top) {
                        top = s;
                        bx = x;
                        by = y;
                    }
                }
            }

            if (t.place === "WALL") {
                wall_top = top;
            }

            if (TOWNS.has(t.place) && top >= 0.5) {
                town_match = true;
            }

            if (top < 0.5) {
                second = Math.max(second, top);
                continue;
            }

            let score = Math.min(top, ncc(light, bx, by, t.first));

            if (t.rest) {
                score = Math.min(score, ncc(light, bx, by, t.rest));
            }

            if (score <= best_score) {
                second = Math.max(second, score);
                continue;
            }

            second = Math.max(second, best_score);
            best_score = score;
            const c = ncc(color, bx, by, t.color);
            const zone = t.place === "WALL" ? "NORMAL"
                : c >= 0.5 ? "COMBAT"
                : c <= -0.5 ? "SAFE" : null;

            best = zone ? { place: t.place, zone, score } : null;
        }

        const found = best_score >= 0.5 && best_score - second >= 0.12
            ? best : null;

        if (wall_top < 0.35 && !town_match
            && (found === null || found.zone === "NORMAL")) {
            let count = 0;

            for (let y = 8; y <= 39; y++) {
                for (let x = 8; x < W; x++) {
                    if (light[y * W + x]! > 40 && ++count >= 150) {
                        this.other = true;
                        return found;
                    }
                }
            }
        }

        return found;
    }
}
