import type { Raster } from "./pixels.ts";
import type { Point } from "./ports.ts";

// 기억 목록 아래 개수 줄에는 일반 대화창과 달리 스크롤바가 없다.
export function bookmark_top(image: Raster): Point | null {
    function gray(x: number, y: number): number {
        const i = (y * image.width + x) * image.channels;
        return (image.data[i]! * 77 + image.data[i + 1]! * 150 + image.data[i + 2]! * 29) >> 8;
    }
    for (let x = 424; x <= 464; x++) {
        const rail = (y: number) => gray(x, y) >= 135 && gray(x, y) - gray(x - 4, y) >= 55
            && gray(x - 24, y) < 100;
        let track = 0;
        let footer = 0;
        for (let y = 100; y <= 535; y += 15) if (rail(y)) track++;
        if (track < 22) continue;
        for (let y = 606; y <= 633; y += 3) if (rail(y)) footer++;
        if (footer > 2) continue;
        const cap = (top: number) => {
            for (let y = top; y <= top + 36; y++) {
                if (gray(x - 4, y) >= 148 && gray(x - 7, y) >= 130 && gray(x, y) >= 130) return true;
            }
            return false;
        };
        if (cap(34) && cap(554)) return { x: x - 3, y: 84 };
    }
    return null;
}
