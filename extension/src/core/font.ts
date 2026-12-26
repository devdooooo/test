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

    private _cell(g: Gray, x: number, y: number): Cell {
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

        for (let i = 0; i < 10; i++) {
            const score = dot(buf, this.templates[i]!);

            if (score > best) {
                second = best;
                best = score;
                digit = String(i);
            } else {
                second = Math.max(second, score);
            }
        }

        return {
            digit,
            score: best,
            margin: best - second,
            slash: dot(buf, this.templates[13]!),
            contrast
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
