import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { PixelFont } from "../src/core/font.ts";
import { pgm } from "../src/core/pixels.ts";
import { PickupReader } from "../src/core/pickup.ts";

const names = pgm(readFileSync("static/reader/pickup.pgm"));
const font = PixelFont.load(readFileSync("static/reader/pixelfont.pgm"));
const rgb = readFileSync("tests/chat.ppm").subarray(-460 * 270 * 3);

function screen(rows: number[], mode = "") {
    const px = new Uint32Array(460 * 120).fill(0x3c3c3c);
    rows.forEach((row, k) => {
        for (let i = 0; i < 27 * 460; i++) {
            const p = (row * 27 * 460 + i) * 3;
            let r = rgb[p]!, g = rgb[p + 1]!, b = rgb[p + 2]!;
            if (mode === "흰색" && k === 3) r = g = b = Math.max(r, g, b);
            if (mode === "연두" && k === 3) { r *= 0.7; b *= 0.7; }
            if (mode === "가림" && i % 460 < 58) { r *= 0.3; g *= 0.3; b *= 0.3; }
            if (mode === "이름만" && k === 3 && i % 460 > 172) r = g = b = 60;
            px[(7 + Math.round(k * 80 / 3)) * 460 + i] = r << 16 | g << 8 | b;
        }
    });
    return px;
}

function check(name: string, rows: number[][], nalppa = 0, mamul = 0, mode = "") {
    test("채팅 획득 " + name, () => {
        const reader = new PickupReader(names, font);
        const sum = { nalppa: 0, mamul: 0, strange: false };
        for (const lines of rows) {
            const work = reader.feed(screen(lines, lines === rows[0] && mode !== "가림" ? "" : mode));
            let step = work.next();
            while (!step.done) step = work.next();
            sum.nalppa += step.value.nalppa;
            sum.mamul += step.value.mamul;
            sum.strange ||= step.value.strange;
        }
        assert.deepEqual(sum, { nalppa, mamul, strange: mode === "이름만" });
    });
}

const a = [4, 6, 0, 1], b = [6, 0, 1, 2], c = [0, 1, 2, 3];
check("새 줄 한 번", [a, b, b, c, [1,2,3,4], [2,3,4,6], [3,4,6,0]], 1);
check("이전 줄 제외", [c, c, [1,2,3,4]]);
check("두 줄", [a, [0,1,2,2]], 2);
check("같은 줄 반복", [a, b, [0,1,2,2], [1,2,2,2]], 3);
check("마물 한 개와 세 개", [a, [6,0,1,8], [0,1,8,9]], 0, 4);
check("다른 물건", [[0,1,3,0], [3,0,4,5], [4,5,6,1]]);
check("네 줄 교체", [[4,5,6,1], [0,2,3,0], [0,2,3,0]], 1);
check("일시 가림", [a,b,[],b,[4,5,4,5],b], 1);
for (const mode of ["흰색", "연두", "이름만"]) check(mode, [a,b], 0, 0, mode);
check("조이스틱", [a,b,c], 1, 0, "가림");
