import type { Rect, Size } from "./ports.ts";

export interface Gray {
    w: number;
    h: number;
    v: Float32Array;
}

export interface Raster extends Size {
    data: Uint8Array | Uint8ClampedArray;
    channels: 3 | 4;
}

export type Crop = (x: number, y: number, w: number, h: number) => Uint32Array;

export function capture_size(
    viewport?: Size,
    game?: Size,
    scale = 1
): Size {
    if (!viewport || !game || [
        viewport.width, viewport.height, game.width, game.height, scale
    ].some((n) => !Number.isFinite(n) || n <= 0)) {
        return { width: 3840, height: 2160 };
    }

    const ratio = Math.min(scale, 1440 / game.width, 1080 / game.height);

    return {
        width: Math.max(1, Math.floor(viewport.width * ratio)),
        height: Math.max(1, Math.floor(viewport.height * ratio))
    };
}

export function packed(r: number, g: number, b: number): number {
    return (r << 16) | (g << 8) | b;
}

export function pixel(image: Raster, x: number, y: number): number {
    const xx = Math.max(0, Math.min(image.width - 1, x));
    const yy = Math.max(0, Math.min(image.height - 1, y));
    const i = (yy * image.width + xx) * image.channels;
    return packed(image.data[i]!, image.data[i + 1]!, image.data[i + 2]!);
}

interface Span {
    indices: number[];
    weights: number[];
}

function spans(start: number, length: number, count: number, limit: number): Span[] {
    const step = length / count;
    const clamp = (i: number) => Math.max(0, Math.min(limit - 1, i));

    return Array.from({ length: count }, (_, i) => {
        const a = start + i * step;
        const b = start + (i + 1) * step;

        if (step < 1) {
            const center = (a + b) / 2 - 0.5;
            const left = Math.floor(center);
            const f = center - left;
            return {
                indices: [clamp(left), clamp(left + 1)],
                weights: [1 - f, f]
            };
        }

        const indices: number[] = [];
        const weights: number[] = [];

        for (let j = Math.floor(a); j < Math.ceil(b); j++) {
            const weight = Math.min(b, j + 1) - Math.max(a, j);

            if (weight > 0) {
                indices.push(clamp(j));
                weights.push(weight / step);
            }
        }

        return { indices, weights };
    });
}

// 원본 사각형에서 한 번만 크기를 바꾼다.
export function resize(
    image: Raster,
    source: Rect,
    width: number,
    height: number
): Uint32Array {
    if (!Number.isSafeInteger(width) || !Number.isSafeInteger(height)
        || width <= 0 || height <= 0
        || image.width <= 0 || image.height <= 0
        || image.data.length < image.width * image.height * image.channels
        || ![source.x, source.y, source.width, source.height].every(Number.isFinite)
        || source.width <= 0 || source.height <= 0) {
        throw new RangeError("화소 영역을 확인할 수 없습니다.");
    }

    const xs = spans(source.x, source.width, width, image.width);
    const ys = spans(source.y, source.height, height, image.height);
    const out = new Uint32Array(width * height);

    for (let y = 0; y < height; y++) {
        const sy = ys[y]!;

        for (let x = 0; x < width; x++) {
            const sx = xs[x]!;
            let r = 0;
            let g = 0;
            let b = 0;

            for (let j = 0; j < sy.indices.length; j++) {
                const row = sy.indices[j]! * image.width;
                const wy = sy.weights[j]!;

                for (let k = 0; k < sx.indices.length; k++) {
                    const p = (row + sx.indices[k]!) * image.channels;
                    const q = wy * sx.weights[k]!;
                    r += image.data[p]! * q;
                    g += image.data[p + 1]! * q;
                    b += image.data[p + 2]! * q;
                }
            }

            out[y * width + x] = packed(
                Math.round(r), Math.round(g), Math.round(b)
            );
        }
    }

    return out;
}

export function game_crop(image: Raster, game: Rect): Crop {
    return (x, y, w, h) => resize(image, {
        x: game.x + x * game.width / 1440,
        y: game.y + y * game.height / 1080,
        width: w * game.width / 1440,
        height: h * game.height / 1080
    }, w, h);
}

export function gray(px: Uint32Array, w: number, max = false): Gray {
    const v = new Float32Array(px.length);

    for (let i = 0; i < px.length; i++) {
        const c = px[i]!;
        const r = c >>> 16;
        const g = (c >>> 8) & 255;
        const b = c & 255;
        v[i] = max ? Math.max(r, g, b) : Math.min(r, g, b);
    }

    return { w, h: px.length / w, v };
}

export function pnm(bytes: Uint8Array): Raster | Gray {
    let p = 0;

    function token(): string {
        while (p < bytes.length) {
            if (bytes[p] === 35) {
                while (p < bytes.length && bytes[p] !== 10) {
                    p++;
                }
            } else if (bytes[p]! <= 32) {
                p++;
            } else {
                break;
            }
        }

        const start = p;
        let value = "";

        while (p < bytes.length && bytes[p]! > 32) {
            value += String.fromCharCode(bytes[p++]!);
        }

        if (p === start) {
            throw new Error("그림 머리글이 잘못되었습니다.");
        }

        return value;
    }

    const kind = token();
    const width = Number(token());
    const height = Number(token());
    const depth = Number(token());

    if ((kind !== "P5" && kind !== "P6")
        || !Number.isSafeInteger(width) || !Number.isSafeInteger(height)
        || width <= 0 || height <= 0 || depth !== 255
        || p >= bytes.length || bytes[p]! > 32) {
        throw new Error("지원하지 않는 그림 자료입니다.");
    }

    if (bytes[p] === 13 && bytes[p + 1] === 10) {
        p++;
    }

    p++;
    const size = width * height * (kind === "P5" ? 1 : 3);

    if (bytes.length - p !== size) {
        throw new Error("그림 자료 크기가 다릅니다.");
    }

    const data = bytes.subarray(p);

    return kind === "P5"
        ? { w: width, h: height, v: Float32Array.from(data) }
        : { width, height, channels: 3, data };
}

export function pgm(bytes: Uint8Array): Gray {
    const image = pnm(bytes);

    if (!("v" in image)) {
        throw new Error("회색 글꼴 자료가 아닙니다.");
    }

    return image;
}

export function normalize(a: Float32Array): number {
    let sum = 0;

    for (let i = 0; i < a.length; i++) {
        sum += a[i]!;
    }

    const mean = sum / a.length;
    let q = 0;

    for (let i = 0; i < a.length; i++) {
        const v = a[i]! - mean;
        a[i] = v;
        q += v * v;
    }

    const length = Math.sqrt(q);

    if (length > 0.001) {
        for (let i = 0; i < a.length; i++) {
            a[i] = a[i]! / length;
        }
    }

    return length / Math.sqrt(a.length);
}

export function dot(a: Float32Array, b: Float32Array): number {
    let sum = 0;

    for (let i = 0; i < a.length; i++) {
        sum += a[i]! * b[i]!;
    }

    return sum;
}

export function glyphs(
    sheet: Gray,
    count: number,
    w: number,
    h: number
): Float32Array[] {
    if (sheet.w !== count * w || sheet.h !== h) {
        throw new Error("글꼴 자료 크기가 다릅니다.");
    }

    return Array.from({ length: count }, (_, k) => {
        const a = new Float32Array(w * h);

        for (let i = 0; i < a.length; i++) {
            a[i] = sheet.v[Math.floor(i / w) * sheet.w + k * w + i % w]!;
        }

        if (normalize(a) === 0) {
            throw new Error("글꼴 자료가 비어 있습니다.");
        }

        return a;
    });
}
