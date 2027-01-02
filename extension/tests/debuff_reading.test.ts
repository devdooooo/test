import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";

import { DebuffReader } from "../src/core/buff_reading.ts";
import { finish } from "../src/core/match.ts";
import { pnm, resize } from "../src/core/pixels.ts";
import type { Raster } from "../src/core/pixels.ts";
import type { DebuffId } from "../src/core/eyes.ts";

const files = {
    silence: "debuff_silence", curse: "debuff_curse_paralyze", decay: "debuff_decay_potion"
} as const;

const sources = (Object.keys(files) as DebuffId[]).map((id) => [id, pnm(readFileSync(new URL(
    `../static/reader/tpl/${files[id]}.ppm`, import.meta.url
))) as Raster] as const);

// 잡음과 무늬가 섞인 1440×1080 화면
function screen(seed = 1): Raster {
    const data = new Uint8Array(1440 * 1080 * 4);
    let n = seed;

    for (let i = 0; i < data.length; i += 4) {
        n = (n * 1103515245 + 12345) & 0x7fffffff;
        const x = (i / 4) % 1440;
        const base = 60 + 40 * Math.sin(x / 9) + (n >> 16) % 40;
        data[i] = base;
        data[i + 1] = base * 0.9;
        data[i + 2] = base * 0.7;
        data[i + 3] = 255;
    }

    return { width: 1440, height: 1080, channels: 4, data };
}

function paste(image: Raster, source: Raster, left: number, top: number, scale: number): void {
    const w = Math.round(source.width * scale);
    const h = Math.round(source.height * scale);
    const px = resize(source, { x: 0, y: 0, width: source.width, height: source.height }, w, h);
    const data = image.data as Uint8Array;

    for (let y = 0; y < h; y++) {
        for (let x = 0; x < w; x++) {
            const p = ((top + y) * 1440 + left + x) * 4;
            const c = px[y * w + x]!;
            data[p] = c >>> 16;
            data[p + 1] = (c >>> 8) & 255;
            data[p + 2] = c & 255;
        }
    }
}

test("디버프가 없으면 아무것도 찾지 않는다", () => {
    const reader = new DebuffReader(sources);
    assert.deepEqual(finish(reader.read(screen())), []);
});

test("버프 줄의 디버프를 크기와 자리에 관계없이 찾는다", () => {
    for (const [id, source] of sources) {
        for (const [left, top, scale] of [[431, 7, 0.7], [902, 52, 1], [1203, 95, 0.9], [77, 3, 0.65]] as const) {
            const image = screen(left);
            paste(image, source, left, top, scale);
            const reader = new DebuffReader(sources);
            assert.deepEqual(finish(reader.read(image)), [id], `${id} ${left},${top} ${scale}`);
            assert.deepEqual(finish(reader.read(image, id)), [id]);
        }
    }
});

test("함께 걸린 디버프를 모두 찾고 버프 줄 아래는 보지 않는다", () => {
    const image = screen();
    paste(image, sources[0]![1], 300, 4, 0.8);
    paste(image, sources[1]![1], 380, 4, 0.8);
    paste(image, sources[2]![1], 700, 400, 1);
    const reader = new DebuffReader(sources);
    assert.deepEqual(finish(reader.read(image)), ["silence", "curse"]);
    assert.deepEqual(finish(reader.read(image, "decay")), []);
});

test("한 번 보는 시간이 너무 길지 않다", () => {
    const reader = new DebuffReader(sources);
    const image = screen();
    finish(reader.read(image));
    const start = performance.now();
    finish(reader.read(image, "curse"));
    const curse = performance.now() - start;
    finish(reader.read(image));
    console.log(`커스 ${curse.toFixed(0)}ms · 전부 ${(performance.now() - start - curse).toFixed(0)}ms`);
    assert.ok(curse < 2000);
});
