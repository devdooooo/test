import type { Work } from "../core/match.ts";
import type { Raster } from "../core/pixels.ts";
import { game_crop } from "../core/pixels.ts";

export const SCENE_WIDTH = 1440;
export const SCENE_HEIGHT = 1080;

export function name_pixels(image: Raster): Uint32Array {
    const crop = game_crop(image, {
        x: 0,
        y: 0,
        width: image.width,
        height: image.height
    });

    return crop(-4, 802, 228, 48);
}

export async function run_work<T>(
    work: Work<T>,
    current: () => boolean,
    pause: () => Promise<void>
): Promise<T> {
    for (;;) {
        if (!current()) {
            throw new Error("화면 판독을 취소했습니다.");
        }

        const step = work.next();

        if (step.done) {
            return step.value;
        }

        await pause();
    }
}
