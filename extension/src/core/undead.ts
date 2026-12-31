import { ME_X, ME_Y, range_px } from "./undead_range.ts";
import {
    checkpoint, half_gray, label_candidates, luminance,
    refine_labels, TimeSlice
} from "./match.ts";
import type { Work } from "./match.ts";
import type { Gray, Raster } from "./pixels.ts";
import type { Point } from "./ports.ts";
import type { UndeadSpot } from "./eyes.ts";

export interface UndeadSource {
    read(image: Raster): Work<UndeadSpot[]>;
}

export function pick_undead(
    all: readonly UndeadSpot[],
    tried: readonly Point[],
    multiplier: number
): UndeadSpot | null {
    const radius = range_px(multiplier);
    let best: UndeadSpot | null = null;
    let distance = Infinity;

    for (const spot of all) {
        if (tried.some((p) =>
            Math.abs(p.x - spot.x) < 80
            && Math.abs(p.y - spot.y) < 80)) {
            continue;
        }

        const d = Math.hypot(spot.x - ME_X, spot.y - ME_Y);

        if (d <= radius && d < distance) {
            distance = d;
            best = spot;
        }
    }

    return best;
}

export class PictureUndead implements UndeadSource {
    private readonly templates: readonly Gray[];
    private small: Gray[] | null = null;

    constructor(templates: readonly Gray[]) {
        if (templates.length !== 12 || templates.some((t) =>
            t.w !== 90 || t.h !== 67 || t.v.length !== 90 * 67)) {
            throw new Error("언데드 그림 크기나 개수가 다릅니다.");
        }

        this.templates = templates;
    }

    *read(image: Raster): Work<UndeadSpot[]> {
        const clock = new TimeSlice();
        const world = yield* luminance(image, {
            x: 0, y: 0, width: 1440, height: 850
        }, clock);
        const half = yield* half_gray(world, clock);
        const small_world = yield* half_gray(half, clock);

        if (!this.small) {
            const small: Gray[] = [];

            for (const tpl of this.templates) {
                small.push(yield* half_gray(tpl, clock));
            }

            this.small = small;
        }

        // 360×212에서 후보를 찾고 720×425에서 원래 그림으로 확인한다.
        const groups = yield* label_candidates(
            small_world, this.small, false, clock
        );
        const found: UndeadSpot[] = [];

        for (let i = 0; i < this.templates.length; i++) {
            const tpl = this.templates[i]!;
            const candidates = groups[i]!;

            if (candidates.length === 0) {
                continue;
            }

            // 실제 PC 화면으로 확인 필요
            const peaks = yield* refine_labels(
                half, tpl, candidates, 0.66, 16, clock
            );
            const selected: Point[] = [];

            for (const peak of peaks) {
                if (selected.some((p) =>
                    Math.abs(p.x - peak.x) <= 30
                    && Math.abs(p.y - peak.y) <= 30)) {
                    continue;
                }

                if (selected.length >= 4) {
                    break;
                }

                selected.push(peak);
                const x = peak.x * 2 + tpl.w;
                const y = peak.y * 2 + tpl.h;

                // 실제 PC 화면으로 확인 필요
                if (peak.std < 8
                    || (Math.abs(x - ME_X) < 50
                        && Math.abs(y - ME_Y) < 70)) {
                    continue;
                }

                found.push({ x, y, score: peak.score });
            }

            yield* checkpoint(clock);
        }

        found.sort((a, b) => b.score - a.score || a.y - b.y || a.x - b.x);
        const out: UndeadSpot[] = [];

        for (const spot of found) {
            if (!out.some((p) =>
                Math.abs(p.x - spot.x) < 70
                && Math.abs(p.y - spot.y) < 70)) {
                out.push(spot);
            }
        }

        return out;
    }
}
