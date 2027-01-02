import { checkpoint, cut_gray, match, TimeSlice } from "./match.ts";
import type { Work } from "./match.ts";
import { gray, pixel, resize } from "./pixels.ts";
import type { Crop, Gray, Raster } from "./pixels.ts";
import type { Point } from "./ports.ts";

export const LIST_W = 180;
export const LIST_H = 255;
export const LIST_SIZE = LIST_W * LIST_H;

// 폰과 같은 크기. 가장 어두운 색으로 읽어야 고른 줄의 파란 바탕과 구분된다.
export const QTY_W = 120;
export const QTY_H = 30;

// 개수 칸 숫자 한 글자의 간격. 44처럼 넓은 숫자가 이어지면 한 덩어리로 붙어 보인다.
const QTY_PITCH = 11.25;
const QTY_WIDE = 15;

interface Segment {
    x0: number;
    x1: number;
    y0: number;
    y1: number;
}

export function list_moved(
    a: Uint8Array | null,
    b: Uint8Array | null
): boolean {
    if (!a || !b || a.length === 0 || a.length !== b.length) {
        return true;
    }

    let changed = 0;

    for (let i = 0; i < a.length; i++) {
        if (Math.abs(a[i]! - b[i]!) > 40) {
            changed++;

            if (changed > a.length * 0.03) {
                return true;
            }
        }
    }

    return false;
}

export function* shop_list(image: Raster): Work<Uint8Array> {
    const clock = new TimeSlice();
    const out = new Uint8Array(LIST_SIZE);

    for (let y = 0; y < LIST_H; y++) {
        const row = resize(image, {
            x: 35,
            y: 75 + y * 2,
            width: 360,
            height: 2
        }, LIST_W, 1);

        for (let x = 0; x < LIST_W; x++) {
            const c = row[x]!;
            out[y * LIST_W + x] = Math.min(
                c >>> 16, (c >>> 8) & 255, c & 255
            );
        }

        if ((y & 7) === 7) {
            yield* checkpoint(clock);
        }
    }

    return out;
}

export function read_weight(image: Raster): number | null {
    if (image.width < 114 || image.height < 968) {
        return null;
    }

    let filled = 0;

    for (let x = 48; x <= 113; x++) {
        let sum = 0;

        for (let y = 965; y <= 967; y++) {
            const c = pixel(image, x, y);
            sum += Math.min(c >>> 16, (c >>> 8) & 255, c & 255);
        }

        // 실제 PC 화면으로 확인 필요
        if (Math.floor(sum / 3) >= 85) {
            filled = x - 47;
        } else if (x - 47 - filled > 3) {
            break;
        }
    }

    return Math.floor(filled * 100 / 66);
}

function quantity_groups(g: Gray): Segment[][] {
    const { w, h, v } = g;
    const top = new Int32Array(w).fill(h);
    const bottom = new Int32Array(w).fill(-1);

    for (let x = 0; x < w; x++) {
        let run = 0;
        let longest = 0;

        for (let y = 0; y < h; y++) {
            if (v[y * w + x]! > 140) {
                run++;
                longest = Math.max(longest, run);
                top[x] = Math.min(top[x]!, y);
                bottom[x] = y;
            } else {
                run = 0;
            }
        }

        // 숫자에 붙어 있는 입력 커서를 먼저 지운다.
        if (longest >= 19) {
            top[x] = h;
            bottom[x] = -1;

            for (let y = 0; y < h; y++) {
                v[y * w + x] = 0;
            }
        }
    }

    const groups: Segment[][] = [];
    let x = 0;

    while (x < w) {
        if (bottom[x]! < 0) {
            x++;
            continue;
        }

        const x0 = x;
        let y0 = h;
        let y1 = -1;

        while (x < w && bottom[x]! >= 0) {
            y0 = Math.min(y0, top[x]!);
            y1 = Math.max(y1, bottom[x]!);
            x++;
        }

        const height = y1 - y0 + 1;

        if (height < 9 || height > 18 || x - x0 < 4) {
            continue;
        }

        const count = x - x0 <= QTY_WIDE
            ? 1 : Math.max(2, Math.round((x - x0) / QTY_PITCH));
        const width = (x - x0) / count;
        const segments = Array.from({ length: count }, (_, i) => ({
            x0: Math.round(x0 + i * width),
            x1: Math.round(x0 + (i + 1) * width),
            y0, y1
        }));
        const last = groups.at(-1)?.at(-1);

        // 11처럼 좁은 숫자는 사이가 넓어서 글자 간격으로도 이어 준다.
        if (last && (x0 - last.x1 <= 5
            || segments[0]!.x0 + segments[0]!.x1 - last.x0 - last.x1 <= 25)) {
            groups.at(-1)!.push(...segments);
        } else {
            groups.push(segments);
        }
    }

    return groups;
}

export function* shop_qty(
    crop: Crop,
    point: Point,
    templates: readonly Gray[],
    minimum = 0.75
): Work<number | null> {
    const left = Math.round(point.x) - QTY_W / 2;
    const top = Math.round(point.y) - QTY_H / 2;

    if (!Number.isInteger(left) || !Number.isInteger(top)
        || left < 0 || top < 0
        || left + QTY_W > 1440 || top + QTY_H > 1080
        || templates.length !== 10) {
        return null;
    }

    const clock = new TimeSlice();
    const g = gray(crop(left, top, QTY_W, QTY_H), QTY_W);
    const groups = quantity_groups(g);
    const mid = QTY_W / 2;

    function distance(group: Segment[]): number {
        return Math.max(0, group[0]!.x0 - mid, mid - group.at(-1)!.x1);
    }

    groups.sort((a, b) => distance(a) - distance(b));
    const group = groups[0];

    if (!group || group.length > 4) {
        return null;
    }

    let result = 0;

    for (const segment of group) {
        const x = Math.max(0, segment.x0 - 3);
        const y = Math.max(0, segment.y0 - 3);
        const area = cut_gray(
            g, x, y,
            Math.min(g.w, segment.x1 + 3) - x,
            Math.min(g.h, segment.y1 + 4) - y
        );

        let best = -1;
        let digit = -1;

        for (let d = 0; d < 10; d++) {
            const tpl = templates[d]!;

            if (tpl.w > area.w || tpl.h > area.h) {
                continue;
            }

            const peak = (yield* match(area, tpl, -1, {
                exact: true, limit: 1
            }, clock))[0];

            if (peak && peak.score > best) {
                digit = d;
                best = peak.score;
            }
        }

        // 실제 PC 화면으로 확인 필요
        if (digit < 0 || best < minimum) {
            return null;
        }

        result = result * 10 + digit;
        yield* checkpoint(clock);
    }

    return result;
}
