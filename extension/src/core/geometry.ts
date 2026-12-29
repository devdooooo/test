import type { Point, Rect, Size } from "./ports.ts";

export const GAME_SOURCE: Size = {
    width: 1440,
    height: 1080
};

export const QUICK_SLOT: Rect = {
    x: 1125,
    y: 866,
    width: 303,
    height: 144
};

export const FOCUS_POINT: Point = {
    x: 0.655,
    y: 0.931
};

// 누르면 커서만 옮겨지는 채팅 기록 자리. 게임 화면(1440x1080) 좌표
export const CHAT_POINT: Point = {
    x: Math.round(FOCUS_POINT.x * GAME_SOURCE.width),
    y: Math.round(FOCUS_POINT.y * GAME_SOURCE.height)
};

export function valid_size(size: Size): boolean {
    return Number.isFinite(size.width)
        && Number.isFinite(size.height)
        && size.width > 0
        && size.height > 0;
}

export function valid_rect(rect: Rect): boolean {
    return valid_size(rect)
        && Number.isFinite(rect.x)
        && Number.isFinite(rect.y);
}

export function valid_ratio(point: Point): boolean {
    return Number.isFinite(point.x)
        && Number.isFinite(point.y)
        && point.x >= 0
        && point.x < 1
        && point.y >= 0
        && point.y < 1;
}

export function contain_rect(container: Rect, source: Size): Rect {
    if (!valid_rect(container) || !valid_size(source)) {
        throw new RangeError("화면 크기를 확인할 수 없습니다.");
    }

    const scale = Math.min(
        container.width / source.width,
        container.height / source.height
    );
    const width = source.width * scale;
    const height = source.height * scale;

    return {
        x: container.x + (container.width - width) / 2,
        y: container.y + (container.height - height) / 2,
        width,
        height
    };
}

export function ratio_to_css(game: Rect, ratio: Point): Point {
    if (!valid_rect(game) || !valid_ratio(ratio)) {
        throw new RangeError("좌표는 0% 이상 100% 미만이어야 합니다.");
    }

    return {
        x: game.x + game.width * ratio.x,
        y: game.y + game.height * ratio.y
    };
}

export function fully_visible(game: Rect, viewport: Size): boolean {
    if (!valid_rect(game) || !valid_size(viewport)) {
        return false;
    }

    const epsilon = 1;

    return game.x >= -epsilon
        && game.y >= -epsilon
        && game.x + game.width <= viewport.width + epsilon
        && game.y + game.height <= viewport.height + epsilon;
}

export function game_in_frame(
    game: Rect,
    viewport: Size,
    frame: Size
): Rect {
    if (!valid_rect(game)
        || !valid_size(viewport)
        || !valid_size(frame)) {
        throw new RangeError("캡처 화면 크기를 확인할 수 없습니다.");
    }

    const content = contain_rect({
        x: 0,
        y: 0,
        width: frame.width,
        height: frame.height
    }, viewport);

    return {
        x: content.x + game.x * content.width / viewport.width,
        y: content.y + game.y * content.height / viewport.height,
        width: game.width * content.width / viewport.width,
        height: game.height * content.height / viewport.height
    };
}

export function source_region(
    game: Rect,
    region: Rect,
    source: Size = GAME_SOURCE
): Rect {
    if (!valid_rect(game)
        || !valid_rect(region)
        || !fully_visible(region, source)) {
        throw new RangeError("게임 안의 영역을 확인할 수 없습니다.");
    }

    return {
        x: game.x + region.x * game.width / source.width,
        y: game.y + region.y * game.height / source.height,
        width: region.width * game.width / source.width,
        height: region.height * game.height / source.height
    };
}

export function quick_slot_in_frame(
    game: Rect,
    viewport: Size,
    frame: Size
): Rect {
    return source_region(game_in_frame(game, viewport, frame), QUICK_SLOT);
}
