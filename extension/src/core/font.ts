import { dot, glyphs, gray, normalize, pgm } from "./pixels.ts";
import type { Crop, Gray } from "./pixels.ts";

export interface Amount {
    current: number;
    maximum: number;
}

export function checked_amount(
    value: Amount | null,
    bar: number | null
): Amount | null {
    if (!value
        || !Number.isInteger(value.current)
        || !Number.isInteger(value.maximum)
        || value.current < 0
        || value.maximum <= 0
        || value.maximum > 99999
        || value.current > value.maximum) {
        return null;
    }

    if (bar !== null && (!Number.isFinite(bar) || bar < 0 || bar > 100
        || Math.abs(value.current * 100 - bar * value.maximum)
            > 10 * value.maximum)) {
        return null;
    }

    return value;
}

interface Cell {
    digit: string;
    score: number;
    margin: number;
    slash: number;
    contrast: number;
}

const ORDER = "0123456789.%,/";
const PITCH = 11.25;
const W = 11;
const H = 16;

function digit_ok(c: Cell): boolean {
    return c.contrast >= 18
        && c.score >= 0.6
        && c.margin >= 0.015
        && c.score > c.slash + 0.015;
}

function slash_ok(c: Cell, mp: boolean, light = false): boolean {
    // 빈 막대에서는 얇은 빗금이 거의 지워진다. 숫자가 아닌 획이 한 칸 있는지만 본다.
    if (light) {
        return c.contrast >= 8 && c.score < 0.5 && c.slash >= 0.1;
    }

    if (mp) {
        // 작은 화면에서는 얇은 빗금이 흐려지므로 숫자보다 뚜렷한지로 가린다.
        return c.contrast >= 10
            && c.slash >= 0.35
            && c.slash >= c.score + 0.25;
    }

    return c.contrast >= 18 && c.slash >= 0.6 && c.slash > c.score + 0.015;
}

export class PixelFont {
    private readonly templates: Float32Array[];
    private readonly buf = new Float32Array(W * H);

    constructor(sheet: Gray) {
        this.templates = glyphs(sheet, ORDER.length, W, H);
    }

    static load(bytes: Uint8Array): PixelFont {
        return new PixelFont(pgm(bytes));
    }

    private _cell(
        g: Gray,
        x: number,
        y: number,
        allowed = "0123456789"
    ): Cell {
        const x0 = Math.floor(x);
        const y0 = Math.floor(y);
        const fx = x - x0;
        const fy = y - y0;
        const buf = this.buf;

        for (let j = 0; j < H; j++) {
            const row = (y0 + j) * g.w + x0;

            for (let i = 0; i < W; i++) {
                const a = row + i;
                const b = a + g.w;
                buf[j * W + i] =
                    (g.v[a]! * (1 - fx) + g.v[a + 1]! * fx) * (1 - fy)
                    + (g.v[b]! * (1 - fx) + g.v[b + 1]! * fx) * fy;
            }
        }

        const contrast = normalize(buf);
        let best = -1;
        let second = -1;
        let digit = "";

        for (const c of allowed) {
            const score = dot(buf, this.templates[ORDER.indexOf(c)]!);

            if (score > best) {
                second = best;
                best = score;
                digit = c;
            } else {
                second = Math.max(second, score);
            }
        }

        return {
            digit,
            score: best,
            margin: allowed.length === 1 ? 1 : best - second,
            slash: dot(buf, this.templates[13]!),
            contrast
        };
    }

    private _align(
        g: Gray,
        positions: readonly (readonly [number, string])[],
        y: number,
        radius = 3.5,
        cx = 0,
        cy = 0
    ): [number, number] {
        let best = -Infinity;
        let bx = cx;
        let by = cy;

        for (let i = -radius * 2; i <= radius * 2; i++) {
            for (let j = -radius * 2; j <= radius * 2; j++) {
                const dx = cx + i / 2;
                const dy = cy + j / 2;
                let score = 0;

                for (const [x, allowed] of positions) {
                    score += this._cell(g, x + dx, y + dy, allowed).score;
                }

                if (score > best) {
                    best = score;
                    bx = dx;
                    by = dy;
                }
            }
        }

        return [bx, by];
    }

    private _money(text: string): number | null {
        const digits = text.replaceAll(",", "");

        if (!/^\d+$/.test(digits)) {
            return null;
        }

        const value = Number(digits);
        return Number.isSafeInteger(value) && value <= 2147483647
            ? value : null;
    }

    price(g: Gray): number | null {
        if (g.w !== 150 || g.h !== 40) {
            return null;
        }

        const digits = "0123456789";
        const x = (i: number) => 130 - 51.1 - i * PITCH;
        const [dx, dy] = this._align(g, [
            [x(0), digits], [x(1), digits]
        ], 12);

        let text = "";

        for (let i = 0; i < 7; i++) {
            const c = this._cell(g, x(i) + dx, 12 + dy, digits + ",");

            if (c.score < 0.6 || c.contrast < 18) {
                break;
            }

            text = c.digit + text;
        }

        return this._money(text);
    }

    total(g: Gray): number | null {
        if (g.w !== 170 || g.h !== 40) {
            return null;
        }

        const allowed = "0123456789,/";
        const x = (i: number) => 3.75 + i * PITCH;
        const [dx, dy] = this._align(g,
            [0, 1, 2].map((i) => [x(i), allowed] as const), 15);
        let text = "";

        for (let i = 0; i < 12; i++) {
            const c = this._cell(g, x(i) + dx, 15 + dy, allowed);

            if (c.score < 0.6 || c.contrast < 18) {
                return null;
            }

            if (c.digit === "/") {
                return this._money(text);
            }

            text += c.digit;
        }

        return null;
    }

    hunger(crop: Crop): number | null {
        const g = gray(crop(170, 950, 80, 50), 80);
        const [dx, dy] = this._align(g, [[52, "%"], [40.75, "0123456789"]], 17, 4);
        const mark = this._cell(g, 52 + dx, 17 + dy, "0123456789%");
        if (mark.digit !== "%" || !digit_ok(mark)) return null;
        let text = "";
        for (let i = 1; i <= 3; i++) {
            const c = this._cell(g, 52 + dx - i * PITCH, 17 + dy);
            if (c.contrast < 18 || c.score < 0.45) break;
            if (!digit_ok(c) || c.score < 0.68) return null;
            text = c.digit + text;
        }
        if (!/^(100|[1-9]?\d)$/.test(text)) return null;
        const bar = crop(172, 983 + Math.round(dy), 65, 2);
        let orange = 0;
        for (const c of bar) {
            const r = c >>> 16, g = c >> 8 & 255, b = c & 255;
            if (r - g > 30 && g - b > 20) orange++;
        }
        return Math.abs(orange * 100 / bar.length - Number(text)) <= 10 ? Number(text) : null;
    }

    pickup_count(g: Gray): number {
        const x = 8 + PITCH;
        const [dx, dy] = this._align(g, [[x, "0123456789"]], 12);
        let value = 0;
        for (let i = 0; i < 5; i++) {
            const c = this._cell(g, x + i * PITCH + dx, 12 + dy);
            if (c.score < 0.8 || c.contrast < 18) break;
            value = value * 10 + Number(c.digit);
        }
        return value;
    }

    tooltip_count(g: Gray, x: number, y: number, length: number): number | null {
        const pos = Array.from({ length }, (_, i) => [x + i * PITCH, "0123456789"] as const);
        const [dx, dy] = this._align(g, pos, y, 2);
        if (Math.abs(dx) > 1.5) return null;
        let text = "";
        for (const [left] of pos) {
            const c = this._cell(g, left + dx, y + dy);
            if (!digit_ok(c)) return null;
            text += c.digit;
        }
        return /^[1-9]\d*$/.test(text) ? Number(text) : null;
    }

    exp(g: Gray): { level: number | null; pct: number } | null {
        if (g.w !== 250 || g.h !== 42) {
            return null;
        }

        const digits = "0123456789";
        const positions = Array.from({ length: 8 }, (_, i) => [
            124.6 + i * PITCH,
            i === 2 ? "." : i === 7 ? "%" : digits
        ] as const);

        const [dx, dy] = this._align(g, positions.slice(1), 13);
        const cells = positions.map(([x, allowed]) =>
            this._cell(g, x + dx, 13 + dy, allowed));
        const blank = (c: Cell) => c.contrast < 18 || c.score < 0.5;
        const used = blank(cells[0]!) ? cells.slice(1) : cells;

        if (used.some((c) => c.score < 0.6 || c.margin < 0.015)) {
            return null;
        }

        const text = used.slice(0, -1).map((c) => c.digit).join("");

        if (!/^\d{1,2}\.\d{4}$/.test(text)) {
            return null;
        }

        const pct = Number(text);
        const levels = [29, 40.25].map((x) => [x, digits] as const);
        const [lx, ly] = this._align(g, levels, 13, 0.5, dx, dy);
        let level_text = "";

        for (const [x] of levels) {
            const c = this._cell(g, x + lx, 13 + ly);

            if (blank(c)) {
                break;
            }

            if (c.margin < 0.015) {
                level_text = "";
                break;
            }

            level_text += c.digit;
        }

        const level = Number(level_text);

        return {
            level: level >= 1 && level <= 99 ? level : null,
            pct
        };
    }

    // HP는 오른쪽 끝부터, MP는 접두사 세 글자 다음부터 읽는다.
    read(crop: Crop, kind: "hp" | "mp", bar: number | null): Amount | null {
        const value = this._read(crop, kind, bar, false);

        // MP가 낮으면 숫자 뒤가 밝은 빈 막대라서, 푸른 글자만 남기고 다시 읽는다.
        return value ?? (kind === "mp" && bar !== null && bar <= 45
            ? this._read(crop, kind, bar, true) : null);
    }

    private _read(
        crop: Crop,
        kind: "hp" | "mp",
        bar: number | null,
        light: boolean
    ): Amount | null {
        const hp = kind === "hp";
        const mp = !hp;
        const left = hp ? 450 : 780;
        const pixels = crop(left, 850, 166, 34);
        const g = gray(pixels, 166, mp);

        // MP는 파란 막대와 밝은 빈 막대 사이의 배경 차이를 줄인다.
        if (mp) {
            for (let i = 0; i < g.v.length; i++) {
                const c = pixels[i]!;
                const plain = light && (c & 255) - (c >>> 16) < 8;
                g.v[i] = plain ? 120 : Math.max(120, g.v[i]!);
            }
        }

        const anchor = (hp ? 603 - W : 770 + 3 * PITCH) - left;
        const direction = hp ? -1 : 1;
        const candidates = new Map<string, { value: Amount; score: number }>();

        for (let dy = -8; dy <= 8; dy++) {
            for (let dx = -8; dx <= 8; dx++) {
                const x = anchor + dx / 2;
                const y = 8 + dy / 2;
                const cells: Cell[] = [];

                for (let i = 0; i < 12; i++) {
                    const xx = x + direction * i * PITCH;

                    if (xx < 0 || xx + W >= g.w) {
                        break;
                    }

                    const c = this._cell(g, xx, y);
                    cells.push(c);

                    if (!digit_ok(c) && !slash_ok(c, mp, light)) {
                        break;
                    }
                }

                let slash = -1;
                let text = "";
                let sum = 0;
                let minimum = 1;

                for (let i = 0; i < cells.length; i++) {
                    const c = cells[i]!;

                    if (slash_ok(c, mp, light)) {
                        if (slash !== -1 || i < 1 || i > 5) {
                            break;
                        }

                        slash = i;
                        text += "/";

                        // MP 빗금은 위에서 따로 확인했으므로 숫자 점수에 넣지 않는다.
                        if (!mp) {
                            sum += c.slash;
                            minimum = Math.min(minimum, c.slash);
                        }

                        continue;
                    }

                    if (!digit_ok(c)) {
                        break;
                    }

                    text += c.digit;
                    sum += c.score;
                    minimum = Math.min(minimum, c.score);

                    if (slash < 1 || i - slash > 5) {
                        continue;
                    }

                    // 다음 자리에도 숫자 획이 있으면 짧게 잘라 읽지 않는다.
                    const next = cells[i + 1];

                    if (!next || digit_ok(next) || slash_ok(next, mp, light)
                        || (next.contrast >= 18 && next.score >= 0.5)) {
                        continue;
                    }

                    const normal = hp ? [...text].reverse().join("") : text;

                    if (!/^(0|[1-9]\d{0,4})\/[1-9]\d{0,4}$/.test(normal)) {
                        continue;
                    }

                    const [current, maximum] = normal.split("/").map(Number);
                    const value = checked_amount({
                        current: current!,
                        maximum: maximum!
                    }, bar);

                    if (!value) {
                        continue;
                    }

                    const count = mp ? i : i + 1;
                    const score = sum / count * 0.75 + minimum * 0.25;
                    const previous = candidates.get(normal);

                    if (!previous || previous.score < score) {
                        candidates.set(normal, { value, score });
                    }
                }
            }
        }

        const sorted = [...candidates.values()].sort((a, b) => b.score - a.score);
        const best = sorted[0];

        if (!best || best.score < 0.69
            || (sorted[1] && best.score - sorted[1].score < 0.035)) {
            return null;
        }

        return best.value;
    }
}
