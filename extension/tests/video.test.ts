import test from "node:test";
import assert from "node:assert/strict";
import { game_crop } from "../src/core/pixels.ts";
import type { Raster } from "../src/core/pixels.ts";
import {
    band_crop,
    band_top,
    solid_pixels,
    video_size_ok,
    VideoFreshness
} from "../src/core/video.ts";
import { ReadingManager } from "../src/core/reader.ts";
import type { ReaderSource } from "../src/core/reader.ts";
import { valid_video_report } from "../src/ext/reading_validation.ts";

test("원본 영상은 4대3과 조금 어긋난 작은 영상까지 허용한다", () => {
    assert.equal(video_size_ok(1440, 1080), true);
    assert.equal(video_size_ok(960, 720), true);
    assert.equal(video_size_ok(800, 600), true);
    assert.equal(video_size_ok(1920, 1080), false);
    // 실제 퍼플온에서 나온 크기
    assert.equal(video_size_ok(1078, 808), true);
    assert.equal(video_size_ok(1441, 1080), true);
    assert.equal(video_size_ok(1450, 1080), false);
    assert.equal(video_size_ok(1280, 720), false);
    assert.equal(video_size_ok(720, 540), false);
    assert.equal(video_size_ok(0, 0), false);
    assert.equal(video_size_ok(Number.NaN, 1080), false);
});

test("아래쪽 띠에서 자른 화소와 전체 영상의 game_crop이 같다", () => {
    const regions = [
        [-4, 802, 228, 48],
        [450, 850, 166, 34],
        [780, 850, 166, 34],
        [312, 871, 318, 16],
        [747, 871, 306, 16],
        [1140, 835, 130, 35],
        [1127, 912, 80, 28],
        [1355, 986, 80, 28],
        [1365, 950, 62, 60],
        [0, 1078, 1440, 2]
    ] as const;

    for (const [width, height] of [
        [1440, 1080],
        [960, 720],
        [856, 642],
        [1920, 1440]
    ] as const) {
        const data = new Uint8ClampedArray(width * height * 4);

        for (let y = 0; y < height; y++) {
            for (let x = 0; x < width; x++) {
                const i = (y * width + x) * 4;
                data[i] = (x * 17 + y * 3) & 255;
                data[i + 1] = (x * 7 + y * 11) & 255;
                data[i + 2] = (x + y * 19) & 255;
                data[i + 3] = 255;
            }
        }

        const full: Raster = { width, height, data, channels: 4 };
        const top = band_top(height);
        const band: Raster = {
            width,
            height: height - top,
            data: data.subarray(top * width * 4),
            channels: 4
        };

        const expected = game_crop(full, { x: 0, y: 0, width, height });
        const actual = band_crop(band, height);

        for (const [x, y, w, h] of regions) {
            const a = actual(x, y, w, h);
            const b = expected(x, y, w, h);
            const name = `${width}×${height} 위치 ${x},${y}`;

            if (height === 1080) {
                assert.deepEqual(a, b, name);
                continue;
            }

            // 크기를 바꿀 때는 소수점 반올림으로 1까지 다를 수 있다.
            assert.equal(a.length, b.length, name);

            for (let i = 0; i < a.length; i++) {
                for (const shift of [16, 8, 0]) {
                    const gap = ((a[i]! >>> shift) & 255) - ((b[i]! >>> shift) & 255);
                    assert.ok(Math.abs(gap) <= 1, `${name} 화소 ${i}`);
                }
            }
        }
    }
});

test("단색 판정은 RGB 전체를 확인하고 알파는 무시한다", () => {
    const data = new Uint8ClampedArray([
        30, 50, 70, 255,
        30, 50, 70, 0,
        30, 50, 70, 128,
        30, 50, 70, 255
    ]);

    const image: Raster = { width: 2, height: 2, channels: 4, data };

    assert.equal(solid_pixels(image), true);

    data[14] = 71;
    assert.equal(solid_pixels(image), false);

    data.fill(0);
    assert.equal(solid_pixels(image), true);

    data[12] = 1;
    assert.equal(solid_pixels(image), false);

    assert.equal(solid_pixels({
        width: 2,
        height: 1,
        channels: 3,
        data: new Uint8Array([1, 2, 3, 1, 2, 3])
    }), true);
});

test("새 프레임이 없으면 같은 화면을 두 번 확정하지 않는다", () => {
    const video = new VideoFreshness();

    assert.equal(video.fresh(0), false);
    assert.equal(video.take(0), false);

    video.frame(100);
    assert.equal(video.take(100), true);
    assert.equal(video.take(300), false);
    assert.equal(video.take(500), false);
    assert.equal(video.fresh(2100), true);
    assert.equal(video.fresh(2101), false);
    assert.equal(video.take(2101), false);

    video.frame(2200);
    assert.equal(video.take(2200), true);
    assert.equal(video.take(2300), false);

    video.reset();
    assert.equal(video.fresh(2300), false);
    assert.equal(video.take(2300), false);
});

test("멈춘 영상은 확정값을 비우고 재생 뒤 다시 두 번 확인한다", () => {
    const video = new VideoFreshness();
    let manager = new ReadingManager();

    const source: ReaderSource = {
        bars: () => [100, 50],
        amount: (kind) => kind === "hp"
            ? { current: 290, maximum: 290 }
            : { current: 50, maximum: 100 },
        name_pixels: () => new Uint32Array(228 * 48),
        place: () => "OREN",
        tab: () => 2,
        slot: () => 136
    };

    function tick(now: number) {
        if (!video.fresh(now)) {
            manager = new ReadingManager();
            return null;
        }

        if (manager.due(now) && video.take(now)) {
            manager.read(now, source);
        }

        return manager.result(now);
    }

    video.frame(0);
    assert.equal(tick(0)?.hp_bar, null);

    video.frame(200);
    assert.equal(tick(200)?.hp_bar, 100);

    video.frame(500);
    assert.equal(tick(500)?.place, "OREN");

    video.frame(1000);
    assert.deepEqual(tick(1000)?.hp, { current: 290, maximum: 290 });
    assert.equal(tick(3001), null);

    video.frame(3200);
    const first = tick(3200);
    assert.equal(first?.hp, null);
    assert.equal(first?.tab, null);
    assert.equal(first?.place, null);
    assert.equal(first?.hp_bar, null);
    assert.ok(first?.slots.every((v) => v === null));

    video.frame(3400);
    assert.equal(tick(3400)?.hp_bar, 100);
});

test("원본 영상 보고서의 값과 허용 항목을 검사한다", () => {
    const now = 10000;
    const report = {
        source: "video",
        at: now,
        width: 1440,
        height: 1080,
        game_height: 1080,
        average_ms: 4,
        maximum_ms: 12,
        warning: "",
        hp_bar: 100,
        mp_bar: 50,
        hp: { current: 290, maximum: 290 },
        mp: { current: 50, maximum: 100 },
        place: "OREN",
        tab: 2,
        slots: ["empty", 136, "none", null, 5, 6, 7, 8]
    };

    assert.equal(valid_video_report(report, now), true);

    for (const change of [
        { source: "tab" },
        { at: now - 2000 },
        { width: 1920 },
        { game_height: 641 },
        { tab: 4 },
        { tab: null },
        { hp_bar: 40 },
        { hp: { current: 301, maximum: 300 } },
        { mp: { current: 50, maximum: 0 } },
        { slots: [1, 2, 3] },
        { slots: Array(8).fill(-1) },
        { place: "UNKNOWN" },
        { warning: "임의 문구" },
        { maximum_ms: Infinity },
        { average_ms: -1 },
        { pixels: [0, 1, 2] }
    ]) {
        assert.equal(valid_video_report({ ...report, ...change }, now), false);
    }
});
