import { game_crop } from "./pixels.ts";
import type { Crop, Raster } from "./pixels.ts";

// 이보다 작은 영상에서는 숫자를 확인해 보지 않았다.
const MIN_HEIGHT = 600;

// 퍼플온은 화질에 따라 1440×1080 대신 1078×808처럼 4:3에서 조금 어긋난 영상을 보낸다.
export function video_size_ok(width: number, height: number): boolean {
    return Number.isSafeInteger(width)
        && Number.isSafeInteger(height)
        && height >= MIN_HEIGHT
        && Math.abs(width * 3 - height * 4) <= 12;
}

export function band_top(height: number): number {
    return Math.max(0, Math.floor(height * 795 / 1080) - 1);
}

export function band_crop(image: Raster, full_height: number): Crop {
    const top = band_top(full_height);

    if (!video_size_ok(image.width, full_height)
        || image.height !== full_height - top
        || image.data.length !== image.width * image.height * image.channels) {
        throw new RangeError("원본 영상의 아래쪽 영역을 확인할 수 없습니다.");
    }

    return game_crop(image, {
        x: 0,
        y: -top,
        width: image.width,
        height: full_height
    });
}

// 알파 값은 비교하지 않는다.
export function solid_pixels(image: Raster): boolean {
    const { data, channels } = image;

    if (data.length === 0) {
        return true;
    }

    for (let i = channels; i < data.length; i += channels) {
        if (data[i] !== data[0]
            || data[i + 1] !== data[1]
            || data[i + 2] !== data[2]) {
            return false;
        }
    }

    return true;
}

export class VideoFreshness {
    private last_frame_at = -Infinity;
    private sequence = 0;
    private consumed = 0;

    frame(now: number): void {
        if (Number.isFinite(now)) {
            this.last_frame_at = now;
            this.sequence++;
        }
    }

    fresh(now: number): boolean {
        return Number.isFinite(now)
            && now >= this.last_frame_at
            && now - this.last_frame_at <= 2000;
    }

    take(now: number): boolean {
        if (!this.fresh(now) || this.sequence === this.consumed) {
            return false;
        }

        this.consumed = this.sequence;
        return true;
    }

    reset(): void {
        this.last_frame_at = -Infinity;
        this.sequence = 0;
        this.consumed = 0;
    }
}
