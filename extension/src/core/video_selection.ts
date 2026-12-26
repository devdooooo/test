import { video_size_ok } from "./video.ts";

export type VideoSide = "left" | "right";

export interface VideoCandidate<T> {
    element: T;
    x: number;
    y: number;
    width: number;
    height: number;
    source_width: number;
    source_height: number;
    visible: boolean;
}

export function video_candidates<T>(
    items: readonly VideoCandidate<T>[],
    viewport_width: number,
    viewport_height: number
): VideoCandidate<T>[] {
    return items.filter((item) =>
        item.visible
        && Number.isFinite(item.x)
        && Number.isFinite(item.y)
        && Number.isFinite(item.width)
        && Number.isFinite(item.height)
        && item.width > 0
        && item.height > 0
        && item.x < viewport_width
        && item.y < viewport_height
        && item.x + item.width > 0
        && item.y + item.height > 0
        && video_size_ok(item.source_width, item.source_height)
    ).sort((a, b) => a.x - b.x || a.y - b.y);
}

export function choose_video<T>(
    candidates: readonly VideoCandidate<T>[],
    side: VideoSide = "left"
): VideoCandidate<T> | null {
    if (candidates.length === 0) {
        return null;
    }

    return side === "right"
        ? candidates[candidates.length - 1]!
        : candidates[0]!;
}

export function same_video_layout<T>(
    before: readonly VideoCandidate<T>[],
    after: readonly VideoCandidate<T>[]
): boolean {
    return before.length === after.length
        && before.every((item, index) => {
            const next = after[index];

            return next !== undefined
                && item.element === next.element
                && item.x === next.x
                && item.y === next.y
                && item.width === next.width
                && item.height === next.height;
        });
}
