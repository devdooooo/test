import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { finish } from "../src/core/match.ts";
import { pgm } from "../src/core/pixels.ts";
import { QTY_H, QTY_W, shop_qty } from "../src/core/shop_reading.ts";

const digits = Array.from({ length: 10 }, (_, i) => pgm(readFileSync(
    new URL(`../static/reader/tpl/sq_${i}.pgm`, import.meta.url)
)));

// 게임처럼 숫자를 좁은 간격으로 그린다. 넓은 4는 옆 숫자와 붙는다.
function read(value: number, pitch: number): number | null {
    const px = new Uint8Array(QTY_W * QTY_H).fill(35);
    const text = String(value);
    const left = QTY_W / 2 - text.length * pitch / 2;

    [...text].forEach((c, i) => {
        const tpl = digits[Number(c)]!;
        const x0 = Math.round(left + i * pitch + (pitch - tpl.w) / 2);

        for (let y = 0; y < tpl.h; y++) {
            for (let x = 0; x < tpl.w; x++) {
                const at = (y + 7) * QTY_W + x0 + x;
                px[at] = Math.max(px[at]!, tpl.v[y * tpl.w + x]!);
            }
        }
    });

    return finish(shop_qty(
        () => Uint32Array.from(px, (v) => v << 16 | v << 8 | v),
        { x: 362, y: 300 }, digits
    ));
}

test("붙어 보이는 944와 떨어져 보이는 11까지 1~999를 모두 읽는다", () => {
    for (const pitch of [11, 11.25, 11.5]) {
        for (let value = 1; value <= 999; value++) {
            assert.equal(read(value, pitch), value, `간격 ${pitch}`);
        }
    }
});
