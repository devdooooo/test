import test from "node:test";
import assert from "node:assert/strict";

import type { Work } from "../src/core/match.ts";
import type { Raster } from "../src/core/pixels.ts";

import {
    name_pixels,
    run_work
} from "../src/ext/scene_work.ts";

test("지역 이름은 화면 왼쪽 밖 네 칸을 가장자리 화소로 채운다", () => {
    const data = new Uint8ClampedArray(1440 * 1080 * 4);

    function put(x: number, y: number, red: number): void {
        const offset = (y * 1440 + x) * 4;
        data[offset] = red;
        data[offset + 3] = 255;
    }

    put(0, 802, 10);
    put(1, 802, 20);
    put(223, 849, 30);

    const image: Raster = {
        width: 1440,
        height: 1080,
        channels: 4,
        data
    };

    const pixels = name_pixels(image);

    assert.equal(pixels.length, 228 * 48);

    for (let x = 0; x <= 4; x++) {
        assert.equal(pixels[x], 10 << 16);
    }

    assert.equal(pixels[5], 20 << 16);
    assert.equal(pixels[pixels.length - 1], 30 << 16);
});

test("긴 그림 찾기 사이에 새 화면 판독을 실행할 수 있다", async () => {
    const events: string[] = [];

    function* find(): Work<number> {
        events.push("찾기 시작");
        yield;
        events.push("찾기 계속");
        yield;
        events.push("찾기 끝");
        return 7;
    }

    const result = await run_work(
        find(),
        () => true,
        async () => {
            events.push("새 화면 판독");
        }
    );

    assert.equal(result, 7);
    assert.deepEqual(events, [
        "찾기 시작",
        "새 화면 판독",
        "찾기 계속",
        "새 화면 판독",
        "찾기 끝"
    ]);
});

test("판독 도중 정지하면 다음 조각을 실행하지 않는다", async () => {
    let current = true;
    let steps = 0;

    function* work(): Work<number> {
        steps++;
        yield;
        steps++;
        return 1;
    }

    await assert.rejects(
        run_work(
            work(),
            () => current,
            async () => {
                current = false;
            }
        ),
        /취소/
    );

    assert.equal(steps, 1);
});
