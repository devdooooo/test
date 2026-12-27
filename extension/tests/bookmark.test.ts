import test from "node:test";
import assert from "node:assert/strict";
import { bookmark_top } from "../src/core/bookmark.ts";

test("기억 목록 위쪽을 찾고 일반 대화창과 빈 화면에는 클릭하지 않는다", () => {
    const image = { width: 1440, height: 1080, channels: 4 as const, data: new Uint8Array(1440 * 1080 * 4) };
    function draw(left: number, top: number, width: number, height: number) {
        for (let y = top; y < top + height; y++) {
            const index = (y * image.width + left) * 4;
            image.data.fill(200, index, index + width * 4);
        }
    }
    assert.equal(bookmark_top(image), null);
    draw(446, 60, 5, 510);
    assert.equal(bookmark_top(image), null);
    draw(439, 48, 14, 8);
    draw(439, 574, 14, 8);
    assert.deepEqual(bookmark_top(image), { x: 443, y: 84 });
    draw(446, 570, 5, 75);
    assert.equal(bookmark_top(image), null);
});
