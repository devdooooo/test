export const ME_X = 720;
export const ME_Y = 390;
export const CHARACTER_HEIGHT = 108;

export function range_px(multiplier: number): number {
    return CHARACTER_HEIGHT * multiplier;
}

export const OUTPUT_COLS = 83;
export const OUTPUT_ROWS = 44;
export const STEP = 16;
export const MIN_X = 64;
export const MIN_Y = 80;
export const MAX_X = (OUTPUT_COLS - 1) * STEP + MIN_X;
export const MAX_Y = (OUTPUT_ROWS - 1) * STEP + MIN_Y;
