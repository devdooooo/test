import { checkpoint, cut_gray, match, TimeSlice } from "./match.ts";
import type { Work } from "./match.ts";
import { gray, resize } from "./pixels.ts";
import type { Crop, Gray, Raster } from "./pixels.ts";
import type { DebuffId, PotionState } from "./eyes.ts";

export function* blue_potion(
    crop: Crop,
    tpl: Gray
): Work<PotionState> {
    const clock = new TimeSlice();
    const g = gray(crop(0, 0, 800, 95), 800, true);

    if (tpl.w > g.w || tpl.h > g.h || tpl.w < 1 || tpl.h < 1) {
        return "UNKNOWN";
    }

    let best = -1;
    let bx = 0;
    let by = 0;

    for (const start of [1, 51]) {
        for (let y = start; y <= start + 7; y++) {
            if (y + tpl.h > g.h) {
                continue;
            }

            const strip = cut_gray(g, 0, y, g.w, tpl.h);
            const peak = (yield* match(strip, tpl, 0.62, {
                exact: true, limit: 1
            }, clock))[0];

            if (peak && peak.std >= 1 && peak.score > best) {
                best = peak.score;
                bx = peak.x;
                by = y;
            }

            yield* checkpoint(clock);
        }
    }

    // 실제 PC 화면으로 확인 필요
    if (best < 0.62) {
        return "UNKNOWN";
    }

    const values = cut_gray(g, bx, by, tpl.w, tpl.h).v;
    values.sort();
    const line = values[Math.floor(values.length * 0.9)]!;

    // 실제 PC 화면으로 확인 필요
    if (by >= 51 && by <= 58 && line < 100) {
        return "OFF";
    }

    if (by >= 1 && by <= 8 && line > 180) {
        return "ON";
    }

    return "UNKNOWN";
}

// 후보 찾기만 3×3 평균으로 줄이고 실제 판정은 원본에서 한다.
const STEP = 3;

function compact(w: number, h: number, pixels: Float32Array): Gray {
    const width = Math.floor(w / STEP);
    const height = Math.floor(h / STEP);
    const v = new Float32Array(width * height);
    for (let y = 0; y < height; y++) {
        for (let x = 0; x < width; x++) {
            let sum = 0;
            for (let j = 0; j < STEP; j++) {
                const p = (y * STEP + j) * w + x * STEP;
                for (let i = 0; i < STEP; i++) sum += pixels[p + i]!;
            }
            v[y * width + x] = sum / (STEP * STEP);
        }
    }
    return { w: width, h: height, v };
}

interface ColorPattern {
    w: number;
    h: number;
    weights: Float32Array;
    energy: number;
    candidates: Gray[];
}

function color_pattern(image: Raster, scale: number): ColorPattern {
    const w = Math.max(1, Math.round(image.width * scale));
    const h = Math.max(1, Math.round(image.height * scale));
    const pixels = resize(image, {
        x: 0, y: 0, width: image.width, height: image.height
    }, w, h);
    const n = w * h;
    const weights = new Float32Array(n * 3);
    const means = [0, 0, 0];
    const red = new Float32Array(n);
    const light = new Float32Array(n);

    for (let i = 0; i < n; i++) {
        const c = pixels[i]!;
        const r = c >>> 16;
        const g = (c >>> 8) & 255;
        const b = c & 255;

        weights[i * 3] = r;
        weights[i * 3 + 1] = g;
        weights[i * 3 + 2] = b;
        means[0] = means[0]! + r;
        means[1] = means[1]! + g;
        means[2] = means[2]! + b;
        red[i] = r - b;
        light[i] = (r + g + b) / 3;
    }

    let energy = 0;

    for (let i = 0; i < weights.length; i++) {
        const v = weights[i]! - means[i % 3]! / n;
        weights[i] = v;
        energy += v * v;
    }

    return {
        w, h, weights, energy,
        candidates: [compact(w, h, red), compact(w, h, light)]
    };
}

// 채널마다 평균을 따로 빼고 세 채널의 내적을 합친다.
function color_score(
    image: Raster,
    tpl: ColorPattern,
    x: number,
    y: number
): number {
    const data = image.data;
    let sr = 0;
    let sg = 0;
    let sb = 0;
    let square = 0;
    let product = 0;
    let k = 0;

    for (let j = 0; j < tpl.h; j++) {
        let p = ((y + j) * image.width + x) * image.channels;

        for (let i = 0; i < tpl.w; i++, p += image.channels) {
            const r = data[p]!;
            const g = data[p + 1]!;
            const b = data[p + 2]!;

            sr += r;
            sg += g;
            sb += b;
            square += r * r + g * g + b * b;
            product += r * tpl.weights[k++]!
                + g * tpl.weights[k++]!
                + b * tpl.weights[k++]!;
        }
    }

    const variance = square
        - (sr * sr + sg * sg + sb * sb) / (tpl.w * tpl.h);

    return variance <= 1e-8 || tpl.energy <= 1e-8
        ? 0 : product / Math.sqrt(variance * tpl.energy);
}

export class ExpRecoverReader {
    private readonly source: Raster;
    private readonly patterns = new Map<number, ColorPattern>();
    private best_scale = -1;

    constructor(source: Raster) {
        this.source = source;
    }

    *read(image: Raster): Work<boolean | null> {
        if (image.width !== 1440 || image.height < 108
            || image.data.length < image.width * image.height * image.channels) {
            return null;
        }

        const clock = new TimeSlice();
        const w = 1440;
        // 버프가 여러 줄로 밀리는 경우까지 포함한다.
        const h = Math.min(216, image.height);
        const red = new Float32Array(w * h);
        const light = new Float32Array(w * h);

        for (let i = 0; i < red.length; i++) {
            const p = i * image.channels;
            const r = image.data[p]!;
            const g = image.data[p + 1]!;
            const b = image.data[p + 2]!;

            red[i] = r - b;
            light[i] = (r + g + b) / 3;

            if ((i & 16383) === 16383) {
                yield* checkpoint(clock);
            }
        }

        const areas = [compact(w, h, red), compact(w, h, light)];
        const scales = [0.6, 0.7, 0.8, 0.9, 1, 1.1, 0.5, 1.2];

        if (this.best_scale >= 0) {
            scales.splice(scales.indexOf(this.best_scale), 1);
            scales.unshift(this.best_scale);
        }

        let compared = false;
        let best = -1;

        for (const scale of scales) {
            let tpl = this.patterns.get(scale);

            if (!tpl) {
                tpl = color_pattern(this.source, scale);
                this.patterns.set(scale, tpl);
            }

            if (tpl.w > w || tpl.h > h || tpl.energy <= 1e-8) {
                continue;
            }

            compared = true;
            const checked = new Set<number>();

            for (let channel = 0; channel < areas.length; channel++) {
                // 실제 PC 화면으로 확인 필요
                const peaks = yield* match(
                    areas[channel]!, tpl.candidates[channel]!, 0.42,
                    { limit: 24, radius_x: 1, radius_y: 1 }, clock
                );

                for (const peak of peaks) {
                    yield* checkpoint(clock);
                    for (let y = Math.max(0, peak.y * STEP - 2);
                        y <= Math.min(h - tpl.h, peak.y * STEP + 2); y++) {
                        for (let x = Math.max(0, peak.x * STEP - 2);
                            x <= Math.min(w - tpl.w, peak.x * STEP + 2); x++) {
                            const key = y * w + x;

                            if (checked.has(key)) {
                                continue;
                            }

                            checked.add(key);
                            const score = color_score(image, tpl, x, y);
                            best = Math.max(best, score);

                            if (score >= 0.8) {
                                this.best_scale = scale;
                                return true;
                            }
                        }
                    }

                    yield* checkpoint(clock);
                }
            }
        }

        // 실제 PC 화면으로 확인 필요
        return compared ? best >= 0.78 : null;
    }
}

// 폰 앱과 같은 기준값. 아이콘 크기를 몰라 여러 크기로 비교하고 찾은 크기를 기억한다.
const DEBUFF_MIN: Record<DebuffId, number> = { silence: 0.70, curse: 0.82, decay: 0.70 };
const DEBUFF_SCALES = [1, 0.95, 0.9, 1.05, 0.85, 0.8, 1.1, 0.75, 0.7, 0.65, 0.6];
// 버프 줄이 놓이는 높이. PC 화면은 폰보다 좁아 세 줄까지 밀릴 수 있다.
const DEBUFF_H = 160;

export class DebuffReader {
    private readonly sources: readonly (readonly [DebuffId, Raster])[];
    private readonly patterns = new Map<string, ColorPattern>();
    private readonly scales = new Map<DebuffId, number>();

    constructor(sources: readonly (readonly [DebuffId, Raster])[]) {
        this.sources = sources;
    }

    *read(image: Raster, only?: DebuffId): Work<DebuffId[]> {
        if (image.width !== 1440 || image.height < DEBUFF_H) {
            return [];
        }

        const clock = new TimeSlice();
        const w = 1440;
        const h = DEBUFF_H;
        const red = new Float32Array(w * h);
        const light = new Float32Array(w * h);

        for (let i = 0; i < red.length; i++) {
            const p = i * image.channels;
            const r = image.data[p]!;
            const g = image.data[p + 1]!;
            const b = image.data[p + 2]!;

            red[i] = r - b;
            light[i] = (r + g + b) / 3;
        }

        yield* checkpoint(clock);

        const areas = [compact(w, h, red), compact(w, h, light)];
        const found: DebuffId[] = [];

        for (const [id, source] of this.sources) {
            if ((only === undefined || only === id)
                && (yield* this.seen(image, areas, id, source, clock))) {
                found.push(id);
            }
        }

        return found;
    }

    private *seen(
        image: Raster,
        areas: readonly Gray[],
        id: DebuffId,
        source: Raster,
        clock: TimeSlice
    ): Work<boolean> {
        const known = this.scales.get(id);
        const scales = known === undefined ? DEBUFF_SCALES
            : [known, ...DEBUFF_SCALES.filter((scale) => scale !== known)];

        for (const scale of scales) {
            const key = `${id}/${scale}`;
            let tpl = this.patterns.get(key);

            if (!tpl) {
                tpl = color_pattern(source, scale);
                this.patterns.set(key, tpl);
            }

            for (let channel = 0; channel < areas.length; channel++) {
                const peaks = yield* match(areas[channel]!, tpl.candidates[channel]!,
                    0.5, { limit: 8, radius_x: 2, radius_y: 2 }, clock);

                for (const peak of peaks) {
                    for (let y = Math.max(0, peak.y * STEP - 2);
                        y <= Math.min(DEBUFF_H - tpl.h, peak.y * STEP + 2); y++) {
                        for (let x = Math.max(0, peak.x * STEP - 2);
                            x <= Math.min(1440 - tpl.w, peak.x * STEP + 2); x++) {
                            if (color_score(image, tpl, x, y) >= DEBUFF_MIN[id]) {
                                this.scales.set(id, scale);
                                return true;
                            }
                        }
                    }

                    yield* checkpoint(clock);
                }
            }
        }

        return false;
    }
}
