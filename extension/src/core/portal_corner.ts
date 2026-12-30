// 포탈(공간의 일그러짐)에서 먼저 누를 모서리를 고른다. 폰 앱의 portalCorner와 같은 규칙이다.
// 가운데에 있는 하얀 몬스터는 색으로 가려내지 못하므로 가운데를 피해 모서리부터 누른다.
import type { Gray } from "./pixels.ts";
import type { Point } from "./ports.ts";

// 가운데에서 좌우, 위아래로 떨어진 거리. 실제로 눌리는 끝에서 40 넘게 안쪽이다.
export const CORNER_X = 62;
export const CORNER_Y = 90;

const LOOK = 30;
const SAME = 6;

const CORNERS: readonly Point[] = [
    { x: -CORNER_X, y: CORNER_Y },
    { x: CORNER_X, y: CORNER_Y },
    { x: -CORNER_X, y: -CORNER_Y },
    { x: CORNER_X, y: -CORNER_Y }
];

function same(a: Point, b: Point): boolean {
    return Math.abs(a.x - b.x) <= SAME && Math.abs(a.y - b.y) <= SAME;
}

/**
 * 비어 있고 아직 누르지 않은 모서리(가운데 기준)를 돌려준다. 없으면 null이다.
 * 안 열렸으면 마지막에 누른 곳의 대각선 반대쪽, 아니면 원본과 둘레 무늬가 가장 비슷한 곳이다.
 */
export function portal_corner(
    image: { w: number; h: number; v: ArrayLike<number> },
    clean: Gray | null,
    tried: readonly Point[],
    open: (x: number, y: number) => boolean
): Point | null {
    const { w, h, v } = image;
    const cx = w >> 1;
    const cy = h >> 1;
    const left = CORNERS.filter((point) => open(cx + point.x, cy + point.y)
        && !tried.some((other) => same(point, other)));
    const last = tried.at(-1);
    const across = last && left.find((point) =>
        same(point, { x: -last.x, y: -last.y }));

    if (across || left.length < 2
        || !clean || clean.w !== w || clean.h !== h) {
        return across ?? left[0] ?? null;
    }

    // 밤낮 밝기 차이는 전체 차이의 중간값으로 맞춘다.
    const hist = new Uint32Array(511);

    for (let i = 0; i < w * h; i++) {
        const at = v[i]! - clean.v[i]! + 255;
        hist[at] = hist[at]! + 1;
    }

    let middle = 0;
    let count = hist[0]!;

    while (count < w * h / 2) {
        middle++;
        count += hist[middle]!;
    }

    const base = middle - 255;
    let best: Point | null = null;
    let least = Infinity;

    for (const point of left) {
        let sum = 0;
        let area = 0;

        for (let y = Math.max(0, cy + point.y - LOOK);
            y <= Math.min(h - 1, cy + point.y + LOOK); y++) {
            for (let x = Math.max(0, cx + point.x - LOOK);
                x <= Math.min(w - 1, cx + point.x + LOOK); x++) {
                const i = y * w + x;
                sum += Math.abs(v[i]! - clean.v[i]! - base);
                area++;
            }
        }

        if (sum / area < least) {
            least = sum / area;
            best = point;
        }
    }

    return best;
}
