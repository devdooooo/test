import type { Gray, Raster } from "./pixels.ts";
import type { Point, Rect } from "./ports.ts";

export type Work<T> = Generator<void, T, void>;

export interface Peak extends Point {
    score: number;
    std: number;
}

export interface MatchOptions {
    limit?: number;
    radius_x?: number;
    radius_y?: number;
    exact?: boolean;
}

export class TimeSlice {
    private until = Date.now() + 8;

    due(): boolean {
        return Date.now() >= this.until;
    }

    resume(): void {
        this.until = Date.now() + 8;
    }
}

export function finish<T>(work: Work<T>): T {
    for (;;) {
        const step = work.next();

        if (step.done) {
            return step.value;
        }
    }
}

export function* checkpoint(clock: TimeSlice): Work<void> {
    if (clock.due()) {
        yield;
        clock.resume();
    }
}

export function* luminance(
    image: Raster,
    rect: Rect,
    clock = new TimeSlice()
): Work<Gray> {
    const w = rect.width;
    const h = rect.height;
    const v = new Float32Array(w * h);
    const data = image.data;
    const channels = image.channels;

    if (rect.x < 0 || rect.y < 0
        || rect.x + w > image.width || rect.y + h > image.height) {
        throw new RangeError("찾을 영역이 화면 밖입니다.");
    }

    for (let y = 0; y < h; y++) {
        let p = ((rect.y + y) * image.width + rect.x) * channels;
        let k = y * w;

        for (let x = 0; x < w; x++, p += channels) {
            v[k++] = (data[p]! * 4899 + data[p + 1]! * 9617
                + data[p + 2]! * 1868 + 8192) >> 14;
        }

        if ((y & 15) === 15) {
            yield* checkpoint(clock);
        }
    }

    return { w, h, v };
}

export function cut_gray(
    source: Gray,
    x: number,
    y: number,
    w: number,
    h: number
): Gray {
    if (x < 0 || y < 0 || x + w > source.w || y + h > source.h) {
        throw new RangeError("회색 그림 영역이 잘못되었습니다.");
    }

    const v = new Float32Array(w * h);

    for (let j = 0; j < h; j++) {
        const start = (y + j) * source.w + x;
        v.set(source.v.subarray(start, start + w), j * w);
    }

    return { w, h, v };
}

function reflect(i: number, size: number): number {
    if (size <= 1) {
        return 0;
    }

    while (i < 0 || i >= size) {
        i = i < 0 ? -i : 2 * size - 2 - i;
    }

    return i;
}

// 5칸 가우시안 필터를 가로와 세로로 나누어 적용한다.
export function* blur(
    source: Gray,
    clock = new TimeSlice()
): Work<Gray> {
    const { w, h } = source;
    let input = source.v;

    for (let pass = 0; pass < 2; pass++) {
        const out = new Float32Array(w * h);
        const step = pass === 0 ? 1 : w;
        const size = pass === 0 ? w : h;

        for (let y = 0; y < h; y++) {
            for (let x = 0; x < w; x++) {
                const i = y * w + x;
                const p = pass === 0 ? x : y;

                if (p >= 2 && p + 2 < size) {
                    out[i] = (input[i - 2 * step]!
                        + 4 * input[i - step]! + 6 * input[i]!
                        + 4 * input[i + step]! + input[i + 2 * step]!) / 16;
                } else {
                    const base = i - p * step;
                    const at = (d: number) =>
                        input[base + reflect(p + d, size) * step]!;

                    out[i] = (at(-2) + 4 * at(-1) + 6 * at(0)
                        + 4 * at(1) + at(2)) / 16;
                }
            }

            if ((y & 7) === 7) {
                yield* checkpoint(clock);
            }
        }

        input = out;
    }

    return { w, h, v: input };
}

export function* half_gray(
    source: Gray,
    clock = new TimeSlice()
): Work<Gray> {
    const w = Math.floor(source.w / 2);
    const h = Math.floor(source.h / 2);
    const v = new Float32Array(w * h);
    const src = source.v;
    const stride = source.w;

    for (let y = 0; y < h; y++) {
        let p = y * 2 * stride;
        let k = y * w;

        for (let x = 0; x < w; x++, p += 2) {
            v[k++] = (src[p]! + src[p + 1]!
                + src[p + stride]! + src[p + stride + 1]!) * 0.25;
        }

        if ((y & 15) === 15) {
            yield* checkpoint(clock);
        }
    }

    return { w, h, v };
}

interface Pattern {
    offsets: Int32Array;
    weights: Float64Array;
    energy: number;
}

function pattern(
    tpl: Gray,
    stride: number,
    indices: readonly number[]
): Pattern {
    const offsets = new Int32Array(indices.length);
    const weights = new Float64Array(indices.length);
    let sum = 0;

    for (let i = 0; i < indices.length; i++) {
        const k = indices[i]!;
        offsets[i] = Math.floor(k / tpl.w) * stride + k % tpl.w;
        sum += tpl.v[k]!;
    }

    const mean = sum / indices.length;
    let energy = 0;

    for (let i = 0; i < indices.length; i++) {
        const d = tpl.v[indices[i]!]! - mean;
        weights[i] = d;
        energy += d * d;
    }

    return { offsets, weights, energy };
}

// 작은 칸마다 한 점씩 골라 글자 전체를 고르게 본다.
function sparse_indices(tpl: Gray, count: number): number[] {
    const cols = Math.min(tpl.w, Math.max(1,
        Math.round(Math.sqrt(count * tpl.w / tpl.h))));
    const rows = Math.min(tpl.h, Math.max(1, Math.ceil(count / cols)));
    const out: number[] = [];
    let seed = 173;

    function random(): number {
        seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
        return seed / 4294967296;
    }

    for (let y = 0; y < rows; y++) {
        for (let x = 0; x < cols; x++) {
            const xx = Math.floor((x + random()) * tpl.w / cols);
            const yy = Math.floor((y + random()) * tpl.h / rows);
            out.push(yy * tpl.w + xx);
        }
    }

    return out;
}

function coarse_score(
    image: Float32Array,
    start: number,
    p: Pattern
): number {
    const offsets = p.offsets;
    const weights = p.weights;
    const n = offsets.length;
    let sum = 0;
    let square = 0;
    let product = 0;

    // 합산 순서는 유지하면서 반복문의 분기 횟수를 줄인다.
    let i = 0;
    for (; i + 3 < n; i += 4) {
        const a = image[start + offsets[i]!]!;
        const b = image[start + offsets[i + 1]!]!;
        const c = image[start + offsets[i + 2]!]!;
        const d = image[start + offsets[i + 3]!]!;
        sum = sum + a + b + c + d;
        square = square + a * a + b * b + c * c + d * d;
        product = product + a * weights[i]! + b * weights[i + 1]!
            + c * weights[i + 2]! + d * weights[i + 3]!;
    }
    for (; i < n; i++) {
        const a = image[start + offsets[i]!]!;
        sum += a;
        square += a * a;
        product += a * weights[i]!;
    }

    const variance = square - sum * sum / n;

    if (variance <= 1e-8 || p.energy <= 1e-8) {
        return 0;
    }

    return product / Math.sqrt(variance * p.energy);
}

interface FullPattern {
    weights: Float64Array;
    energy: number;
}

function full_pattern(tpl: Gray): FullPattern {
    const weights = new Float64Array(tpl.v.length);
    let sum = 0;

    for (let i = 0; i < tpl.v.length; i++) {
        sum += tpl.v[i]!;
    }

    const mean = sum / tpl.v.length;
    let energy = 0;

    for (let i = 0; i < tpl.v.length; i++) {
        const d = tpl.v[i]! - mean;
        weights[i] = d;
        energy += d * d;
    }

    return { weights, energy };
}

function exact_score(
    image: Gray,
    tpl: Gray,
    p: FullPattern,
    x: number,
    y: number,
    result: Peak
): void {
    const src = image.v;
    const weights = p.weights;
    const n = weights.length;
    let sum = 0;
    let square = 0;
    let product = 0;
    let k = 0;

    for (let j = 0; j < tpl.h; j++) {
        let i = (y + j) * image.w + x;
        const end = i + tpl.w;

        while (i < end) {
            const a = src[i++]!;
            sum += a;
            square += a * a;
            product += a * weights[k++]!;
        }
    }

    const variance = Math.max(0, square - sum * sum / n);

    result.x = x;
    result.y = y;
    result.std = Math.sqrt(variance / n);
    result.score = variance <= 1e-8 || p.energy <= 1e-8
        ? 0
        : Math.max(-1, Math.min(1,
            product / Math.sqrt(variance * p.energy)));
}

interface CandidatePattern {
    first: Pattern;
    second: Pattern;
    full: FullPattern;
    tpl: Gray;
    nx: number;
    ny: number;
    candidates: Peak[];
}

// 낮과 밤 자료를 같은 축소 화면에서 검사한다.
export function* label_candidates(
    image: Gray,
    templates: readonly Gray[],
    wide: boolean,
    clock = new TimeSlice()
): Work<Peak[][]> {
    const patterns: CandidatePattern[] = templates.map((tpl) => ({
        first: pattern(tpl, image.w, sparse_indices(tpl, 32)),
        second: pattern(tpl, image.w, sparse_indices(tpl, 96)),
        full: full_pattern(tpl),
        tpl,
        nx: image.w - tpl.w + 1,
        ny: image.h - tpl.h + 1,
        candidates: []
    }));

    const first_min = wide ? 0.13 : 0.14;
    const second_min = wide ? 0.22 : 0.23;
    const minimum = wide ? 0.31 : 0.32;
    const point: Peak = { x: 0, y: 0, score: 0, std: 0 };
    let checked = 0;

    for (let y = 0; y < image.h; y++) {
        for (const p of patterns) {
            if (y >= p.ny || p.full.energy <= 1e-8) {
                continue;
            }

            const row = y * image.w;

            for (let x = 0; x < p.nx; x++) {
                const start = row + x;

                if (p.first.energy > 1e-8
                    && coarse_score(image.v, start, p.first) < first_min) {
                    continue;
                }

                if (p.second.energy > 1e-8
                    && coarse_score(image.v, start, p.second) < second_min) {
                    continue;
                }

                exact_score(image, p.tpl, p.full, x, y, point);

                if (point.score >= minimum) {
                    p.candidates.push({ ...point });
                }

                if ((++checked & 127) === 0) {
                    yield* checkpoint(clock);
                }
            }

            yield* checkpoint(clock);
        }
    }

    const result: Peak[][] = [];

    for (const p of patterns) {
        const selected: Peak[] = [];

        p.candidates.sort((a, b) => b.score - a.score);

        for (const candidate of p.candidates) {
            if (selected.some((q) =>
                Math.abs(q.x - candidate.x) <= 3
                && Math.abs(q.y - candidate.y) <= 2)) {
                continue;
            }

            selected.push(candidate);

            if (selected.length >= (wide ? 96 : 128)) {
                break;
            }
        }

        result.push(selected);
        yield* checkpoint(clock);
    }

    return result;
}

// 축소 좌표의 홀짝 차이까지 원본에서 다시 확인한다.
export function* refine_labels(
    image: Gray,
    tpl: Gray,
    candidates: readonly Peak[],
    threshold: number,
    limit: number,
    clock = new TimeSlice()
): Work<Peak[]> {
    const full = full_pattern(tpl);
    const checked = new Set<number>();
    const found: Peak[] = [];
    const point: Peak = { x: 0, y: 0, score: 0, std: 0 };
    const max_x = image.w - tpl.w;
    const max_y = image.h - tpl.h;

    for (const candidate of candidates) {
        const cx = candidate.x * 2;
        const cy = candidate.y * 2;

        for (let y = Math.max(0, cy - 3); y <= Math.min(max_y, cy + 3); y++) {
            for (let x = Math.max(0, cx - 3); x <= Math.min(max_x, cx + 3); x++) {
                const index = y * image.w + x;

                if (checked.has(index)) {
                    continue;
                }

                checked.add(index);
                exact_score(image, tpl, full, x, y, point);

                if (point.score >= threshold) {
                    found.push({ ...point });
                }
            }
        }

        yield* checkpoint(clock);
    }

    found.sort((a, b) => b.score - a.score || a.y - b.y || a.x - b.x);

    const peaks: Peak[] = [];

    for (const p of found) {
        if (peaks.some((q) =>
            Math.abs(q.x - p.x) <= 20 && Math.abs(q.y - p.y) <= 10)) {
            continue;
        }

        peaks.push(p);

        if (peaks.length >= limit) {
            break;
        }
    }

    return peaks;
}

// 원본 점수만 결과에 넣는다. 작은 영역은 모든 자리를 검사한다.
export function* match(
    image: Gray,
    tpl: Gray,
    threshold: number,
    options: MatchOptions = {},
    clock = new TimeSlice()
): Work<Peak[]> {
    const nx = image.w - tpl.w + 1;
    const ny = image.h - tpl.h + 1;
    const limit = options.limit ?? 8;

    if (nx <= 0 || ny <= 0 || limit <= 0
        || tpl.w <= 0 || tpl.h <= 0) {
        return [];
    }

    const full = full_pattern(tpl);

    if (full.energy <= 1e-8) {
        return [];
    }

    const exact = options.exact === true || nx * ny <= 1600
        || tpl.v.length <= 96 || threshold <= 0;
    const first = pattern(tpl, image.w, sparse_indices(tpl, 48));
    const second = pattern(tpl, image.w, sparse_indices(tpl, 192));
    const first_min = Math.max(0.08, threshold * 0.48 - 0.05);
    const second_min = Math.max(0.15, threshold * 0.7 - 0.06);
    const first_ok = first.energy > 1e-8;
    const second_ok = second.energy > 1e-8;
    const scores = new Float64Array(nx * ny);
    const deviations = new Float32Array(nx * ny);
    const point: Peak = { x: 0, y: 0, score: 0, std: 0 };
    let best = -Infinity;
    let best_index = -1;
    let checked = 0;

    scores.fill(-Infinity);

    for (let y = 0; y < ny; y++) {
        for (let x = 0; x < nx; x++) {
            const start = y * image.w + x;

            if (!exact) {
                if (first_ok
                    && coarse_score(image.v, start, first) < first_min) {
                    continue;
                }

                if (second_ok
                    && coarse_score(image.v, start, second) < second_min) {
                    continue;
                }
            }

            exact_score(image, tpl, full, x, y, point);

            if (point.score >= threshold) {
                const i = y * nx + x;
                scores[i] = point.score;
                deviations[i] = point.std;

                if (point.score > best) {
                    best = point.score;
                    best_index = i;
                }
            }

            if ((++checked & 31) === 0) {
                yield* checkpoint(clock);
            }
        }

        yield* checkpoint(clock);
    }

    const rx = options.radius_x ?? Math.floor(tpl.w / 2);
    const ry = options.radius_y ?? Math.floor(tpl.h / 2);
    const peaks: Peak[] = [];

    // 여러 줄을 찾을 때마다 화면 전체를 다시 훑지 않는다.
    if (limit > 32 && best_index >= 0) {
        const indices: number[] = [];

        for (let i = 0; i < scores.length; i++) {
            if (scores[i]! >= threshold) {
                indices.push(i);
            }

            if ((i & 32767) === 32767) {
                yield* checkpoint(clock);
            }
        }

        indices.sort((a, b) => scores[b]! - scores[a]! || a - b);

        let visited = 0;

        for (const index of indices) {
            if ((++visited & 255) === 0) {
                yield* checkpoint(clock);
            }

            if (scores[index] === -Infinity) {
                continue;
            }

            const x = index % nx;
            const y = Math.floor(index / nx);

            peaks.push({
                x, y, score: scores[index]!, std: deviations[index]!
            });

            if (peaks.length >= limit) {
                break;
            }

            for (let j = Math.max(0, y - ry);
                j <= Math.min(ny - 1, y + ry); j++) {
                scores.fill(-Infinity, j * nx + Math.max(0, x - rx),
                    j * nx + Math.min(nx, x + rx + 1));
            }
        }

        return peaks;
    }

    while (best_index >= 0 && peaks.length < limit) {
        const x = best_index % nx;
        const y = Math.floor(best_index / nx);

        peaks.push({ x, y, score: best, std: deviations[best_index]! });

        if (peaks.length >= limit) {
            break;
        }

        for (let j = Math.max(0, y - ry); j <= Math.min(ny - 1, y + ry); j++) {
            scores.fill(-Infinity, j * nx + Math.max(0, x - rx),
                j * nx + Math.min(nx, x + rx + 1));
        }

        best = -Infinity;
        best_index = -1;

        for (let i = 0; i < scores.length; i++) {
            if (scores[i]! > best) {
                best = scores[i]!;
                best_index = i;
            }

            if ((i & 32767) === 32767) {
                yield* checkpoint(clock);
            }
        }
    }

    return peaks;
}
