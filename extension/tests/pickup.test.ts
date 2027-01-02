import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { PixelFont } from "../src/core/font.ts";
import { gunzipSync } from "node:zlib";
import { game_crop, pgm } from "../src/core/pixels.ts";
import { PickupReader, pickup_crop } from "../src/core/pickup.ts";

const names = pgm(readFileSync("static/reader/pickup.pgm"));
const font = PixelFont.load(readFileSync("static/reader/pixelfont.pgm"));
const rgb = readFileSync("tests/chat.ppm").subarray(-460 * 270 * 3);

function read_chat(data: Uint8Array) {
    const size = { width: 1440, height: 1080 };
    return pickup_crop(game_crop({ ...size, data, channels: 3 }, { ...size, x: 0, y: 0 }));
}

function screen(rows: number[], mode = "") {
    const px = new Uint8Array(1440 * 1080 * 3).fill(60);
    if (mode === "공지와 입력 칸") {
        // 위 공지와 아래 입력 칸에 노란 글자가 있어도 네 줄은 비어 있다.
        for (const y of [915, 1046]) {
            for (let j = 0; j < 22; j++) {
                const p = ((2 * 27 + 3 + j) * 460) * 3;
                px.set(rgb.subarray(p, p + 460 * 3), ((y + j) * 1440 + 245) * 3);
            }
        }
    }
    rows.forEach((row, k) => {
        for (let i = 0; i < 27 * 460; i++) {
            const p = (row * 27 * 460 + i) * 3;
            let r = rgb[p]!, g = rgb[p + 1]!, b = rgb[p + 2]!;
            if (mode === "흰색" && k === 3) r = g = b = Math.max(r, g, b);
            if (mode === "연두" && k === 3) { r *= 0.7; b *= 0.7; }
            if (mode === "가림" && i % 460 < 58) { r *= 0.3; g *= 0.3; b *= 0.3; }
            if (mode === "이름만" && k === 3 && i % 460 > 172) r = g = b = 60;
            const x = 245 + i % 460;
            const y = 938 + Math.round(k * 80 / 3) + Math.floor(i / 460);
            const dst = (1440 * y + x) * 3;
            if (k === 3 && mode.startsWith("다른") && i % 460 < 51) {
                const q = (2 * 27 * 460 + i) * 3;
                r = rgb[q]!;
                g = rgb[q + 1]!;
                b = rgb[q + 2]!;
            }
            if (k === 3 && mode === "다른 이름만" && i % 460 > 132) r = g = b = 60;
            px[dst] = r;
            px[dst + 1] = g;
            px[dst + 2] = b;
        }
    });
    return read_chat(px);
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
check("빈 채팅 위아래 제외", [a, b, [], [], b], 1, 0, "공지와 입력 칸");
check("일시 가림", [a,b,[],b,[4,5,4,5],b], 1);
for (const mode of ["흰색", "연두", "이름만"]) check(mode, [a,b], 0, 0, mode);
check("조이스틱", [a,b,c], 1, 0, "가림");

for (const mode of ["다른 이름만", "다른 이름과 획득"]) {
    check(mode + " 뒤의 의 기운 제외", [a, [6,0,1,8]], 0, 0, mode);
}

// PC 실측 화면에서 x=220, y=900부터 폭 510, 높이 170인 RGB 영역 세 장.
const strips = gunzipSync(readFileSync("tests/pc_real.rgb.gz"));
function real(index: number, dx: number, dy: number) {
    const data = new Uint8Array(1440 * 1080 * 3);
    for (let y = 0; y < 170; y++) {
        const p = (index * 170 + y) * 510 * 3;
        data.set(strips.subarray(p, p + 510 * 3), ((900 + y + dy) * 1440 + 220 + dx) * 3);
    }
    return read_chat(data);
}

for (const index of [1, 2]) {
    test("실제 게임 좌표에서 " + (index === 1 ? "날빠" : "마물") + " 한 번만 집계", () => {
        for (const [dx, dy] of [[0, 0], [-8, -6], [8, 6]] as const) {
            const reader = new PickupReader(names, font);
            for (const [step, frame] of [0, index, index].entries()) {
                const work = reader.feed(real(frame, dx, dy));
                let next = work.next();
                while (!next.done) next = work.next();
                assert.deepEqual(next.value, {
                    nalppa: Number(step === 1 && index === 1),
                    mamul: Number(step === 1 && index === 2),
                    strange: false
                });
            }
        }
    });
}
