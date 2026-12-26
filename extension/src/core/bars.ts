import { packed } from "./pixels.ts";

export type Average = (x: number, y: number) => number;
export type ReadPixel = (x: number, y: number) => number;

const SAMPLES = 60;

export function average3(px: ReadPixel): Average {
    return (x, y) => {
        let r = 0;
        let g = 0;
        let b = 0;

        for (let j = -1; j <= 1; j++) {
            for (let i = -1; i <= 1; i++) {
                const c = px(x + i, y + j);
                r += c >>> 16;
                g += (c >>> 8) & 255;
                b += c & 255;
            }
        }

        return packed(Math.floor(r / 9), Math.floor(g / 9), Math.floor(b / 9));
    };
}

function grey_light(c: number): number {
    const r = c >>> 16;
    const g = (c >>> 8) & 255;
    const b = c & 255;

    return Math.max(r, g, b) - Math.min(r, g, b) > 24
        ? -1
        : Math.floor((r + g + b) / 3);
}

export function grey_hp_pct(
    x0: number,
    x1: number,
    y0: number,
    y1: number,
    scale: number,
    avg: Average
): number | null {
    if (x1 <= x0 || scale <= 0) {
        return null;
    }

    let empty = 0;
    let filled = 0;
    let gb = 0;
    let bc = 0;
    let cd = 0;
    let unknown = 0;

    for (let i = 0; i < SAMPLES; i++) {
        const t = (i + 0.5) / SAMPLES;
        const x = Math.floor(x0 + (x1 - x0) * t);
        const y = y0 + (y1 - y0) * t;
        const a = grey_light(avg(x, Math.floor(y - 3 * scale)));
        const mid = avg(x, Math.floor(y));
        const b = grey_light(mid);
        const c = grey_light(avg(x, Math.floor(y + 3 * scale)));
        const d = grey_light(avg(x, Math.floor(y + 6 * scale)));

        if (a >= 140 && a <= 235 && b >= 100 && b <= 185
            && c >= 55 && c <= 110 && d >= 28 && d <= 70
            && a - b >= 10 && b - c >= 30) {
            if (filled > 0) {
                return null;
            }

            empty++;
        } else if (a >= 15 && a <= 100 && b >= 36 && b <= 105
            && c >= 22 && c <= 65 && d >= 12 && d <= 45) {
            filled++;
            bc += b - c;
            cd += c - d;
            gb += ((mid >>> 8) & 255) - (mid & 255);
        } else if (++unknown > SAMPLES / 10) {
            return null;
        }
    }

    if (filled === 0) {
        return 0;
    }

    if (bc < filled * 12 || cd < filled * 6 || gb < filled * 3) {
        return null;
    }

    return Math.floor(filled * 100 / (empty + filled));
}

export function hp_pct(
    x0: number,
    x1: number,
    y0: number,
    y1: number,
    scale: number,
    avg: Average
): number | null {
    if (x1 <= x0 || scale <= 0) {
        return null;
    }

    let red = 0;

    for (let i = 0; i < SAMPLES; i++) {
        const t = (i + 0.5) / SAMPLES;
        const c = avg(
            Math.floor(x0 + (x1 - x0) * t),
            Math.floor(y0 + (y1 - y0) * t)
        );

        const r = c >>> 16;

        if (r >= 50 && r - Math.max((c >>> 8) & 255, c & 255) >= 30) {
            red++;
        }
    }

    return red > 0
        ? Math.floor(red * 100 / SAMPLES)
        : grey_hp_pct(x0, x1, y0, y1, scale, avg);
}

export function mp_filled(c: number): boolean {
    const r = c >>> 16;
    const g = (c >>> 8) & 255;
    const b = c & 255;
    const a = Math.floor((r + g + b) / 3);

    return a >= 25 && a <= 95 && (b - r >= 4 || a < 80);
}

export function mp_pct(
    x0: number,
    x1: number,
    y0: number,
    y1: number,
    scale: number,
    avg: Average
): number {
    const rows = new Uint8Array(SAMPLES);

    for (let i = 0; i < SAMPLES; i++) {
        const t = (i + 0.5) / SAMPLES;
        const x = Math.floor(x0 + (x1 - x0) * t);
        const y = y0 + (y1 - y0) * t;
        let count = 0;

        for (let j = 1; j <= 5; j++) {
            if (mp_filled(avg(x, Math.floor(y - j * scale)))) {
                count++;
            }
        }

        rows[i] = count;
    }

    let end = 0;

    for (let i = 0; i < SAMPLES; i++) {
        if (i - end > 6) {
            break;
        }

        if (rows[i]! >= 3) {
            end = i + 1;
        }
    }

    for (let i = SAMPLES - 1; i >= SAMPLES / 2; i--) {
        if (rows[i]! < 2) {
            continue;
        }

        const far = i + 1;
        let count = 0;

        for (let j = 0; j < far; j++) {
            if (rows[j]! >= 1) {
                count++;
            }
        }

        if (far > end && count >= far * 0.9) {
            end = far;
        }

        break;
    }

    return Math.floor(end * 100 / SAMPLES);
}
