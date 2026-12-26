import test from "node:test";
import assert from "node:assert/strict";
import { existsSync, readFileSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

import {
    capture_size,
    game_crop,
    gray,
    packed,
    pgm,
    pixel,
    pnm,
    resize
} from "../src/core/pixels.ts";
import type { Gray, Raster } from "../src/core/pixels.ts";
import { checked_amount, PixelFont } from "../src/core/font.ts";
import { average3, grey_hp_pct, hp_pct, mp_pct } from "../src/core/bars.ts";
import { PlaceReader } from "../src/core/place.ts";
import {
    SlotFont,
    SlotNet,
    SlotNum,
    SlotTab
} from "../src/core/slots.ts";
import {
    ReadingManager,
    ScreenReader
} from "../src/core/reader.ts";
import type {
    ReaderAssets,
    ReaderSource
} from "../src/core/reader.ts";

const ASSETS = fileURLToPath(new URL("../static/reader/", import.meta.url));
const APP = process.env.DUDU_APP_FIXTURES;
const SCREEN = process.env.DUDU_SCREEN_FIXTURES;

function bytes(path: string): Uint8Array {
    return new Uint8Array(readFileSync(path));
}

function assets(): ReaderAssets {
    return {
        pixel: bytes(join(ASSETS, "pixelfont.pgm")),
        place: bytes(join(ASSETS, "place.pgm")),
        slot: bytes(join(ASSETS, "slotfont.pgm")),
        net: bytes(join(ASSETS, "slotnet.bin"))
    };
}

function lines(path: string): string[] {
    return readFileSync(path, "utf8").split(/\r?\n/)
        .map((s) => s.trim()).filter(Boolean);
}

function parts(path: string, height: number): Gray[] {
    const image = pgm(bytes(path));
    assert.equal(image.h % height, 0);
    const size = image.w * height;

    return Array.from({ length: image.h / height }, (_, i) => ({
        w: image.w,
        h: height,
        v: image.v.slice(i * size, (i + 1) * size)
    }));
}

function ppm(path: string): Raster {
    const image = pnm(bytes(path));
    assert.ok("data" in image);
    return image;
}

test("넓이 평균과 선형 보간", () => {
    const image: Raster = {
        width: 2,
        height: 2,
        channels: 3,
        data: new Uint8Array([
            0, 0, 0, 100, 0, 0,
            0, 100, 0, 100, 100, 0
        ])
    };
    const region = { x: 0, y: 0, width: 2, height: 2 };

    assert.deepEqual([...resize(image, region, 1, 1)], [packed(50, 50, 0)]);
    assert.deepEqual([...resize(image, region, 2, 2)], [
        packed(0, 0, 0), packed(100, 0, 0),
        packed(0, 100, 0), packed(100, 100, 0)
    ]);

    const up = resize(image, region, 4, 4);
    assert.equal(up[0], packed(0, 0, 0));
    assert.equal(up[5], packed(25, 25, 0));
    assert.equal(up[10], packed(75, 75, 0));
    assert.equal(up[15], packed(100, 100, 0));

    assert.equal(resize(image, {
        x: 0.5, y: 0, width: 1, height: 2
    }, 1, 1)[0], packed(50, 50, 0));

    const edge = resize(image, {
        x: -1, y: 0, width: 2, height: 1
    }, 2, 1);

    assert.deepEqual([...edge], [0, 0]);
});

test("받는 크기는 게임 원본과 실제 화면 크기를 넘지 않는다", () => {
    assert.deepEqual(capture_size(), { width: 3840, height: 2160 });

    assert.deepEqual(capture_size(
        { width: 2082, height: 1055 },
        { width: 1406.6666666666667, height: 1055 },
        1
    ), { width: 2082, height: 1055 });

    const large = capture_size(
        { width: 2082, height: 1055 },
        { width: 1406.6666666666667, height: 1055 },
        2
    );

    assert.equal(large.height, 1080);
    assert.equal(large.width, Math.floor(2082 * (1080 / 1055)));

    assert.deepEqual(capture_size(
        { width: 1600, height: 900 },
        { width: 1200, height: 900 },
        1
    ), { width: 1600, height: 900 });

    assert.deepEqual(capture_size(
        { width: 2560, height: 1440 },
        { width: 1920, height: 1440 },
        1
    ), { width: 1920, height: 1080 });

    assert.deepEqual(capture_size(
        { width: 1000, height: 600 },
        { width: 800, height: 600 },
        1.25
    ), { width: 1250, height: 750 });

    assert.deepEqual(capture_size(
        { width: 0, height: 600 },
        { width: 800, height: 600 },
        1
    ), { width: 3840, height: 2160 });
});

test("숫자와 막대의 차이가 10%p를 넘으면 버린다", () => {
    const half = { current: 50, maximum: 100 };
    assert.deepEqual(checked_amount(half, 40), half);
    assert.deepEqual(checked_amount(half, 60), half);
    assert.equal(checked_amount(half, 39), null);
    assert.equal(checked_amount(half, 61), null);
    assert.deepEqual(checked_amount(half, null), half);
    assert.equal(checked_amount({ current: 101, maximum: 100 }, null), null);
    assert.equal(checked_amount({ current: 0, maximum: 0 }, null), null);
    assert.equal(checked_amount({ current: -1, maximum: 10 }, null), null);
    assert.equal(checked_amount({ current: 0.5, maximum: 10 }, null), null);
    assert.equal(checked_amount({ current: 1, maximum: 100000 }, null), null);
    assert.deepEqual(checked_amount({ current: 0, maximum: 10 }, 0),
        { current: 0, maximum: 10 });
});

test("MP 막대 경계가 숫자를 지나도 다른 값으로 읽지 않는다", () => {
    const sheet = pgm(bytes(join(ASSETS, "pixelfont.pgm")));
    const font = new PixelFont(sheet);
    const order = "0123456789.%,/";
    const text = "110/291";
    const expected = { current: 110, maximum: 291 };
    const pitch = 11.25;
    const anchor = 770 + 3 * pitch;
    const glyph_w = 11;
    const glyph_h = 16;

    // 실제 글꼴의 밝기 범위를 글자마다 0~1로 맞춘다.
    const letters = [...text].map((c) => {
        const index = order.indexOf(c);
        assert.ok(index >= 0);
        const values = new Float32Array(glyph_w * glyph_h);
        let low = 255;
        let high = 0;

        for (let y = 0; y < glyph_h; y++) {
            for (let x = 0; x < glyph_w; x++) {
                const v = sheet.v[y * sheet.w + index * glyph_w + x]!;
                values[y * glyph_w + x] = v;
                low = Math.min(low, v);
                high = Math.max(high, v);
            }
        }

        assert.ok(high > low);

        for (let i = 0; i < values.length; i++) {
            values[i] = (values[i]! - low) / (high - low);
        }

        return values;
    });

    function read(boundary: number) {
        return font.read((left, top, w, h) => {
            const px = new Uint32Array(w * h);

            for (let y = 0; y < h; y++) {
                for (let x = 0; x < w; x++) {
                    const game_x = left + x;
                    px[y * w + x] = game_x < boundary
                        ? packed(35, 53, 82)
                        : packed(159, 149, 152);
                }
            }

            for (let i = 0; i < letters.length; i++) {
                const letter = letters[i]!;
                const x0 = Math.round(anchor + i * pitch) - left;
                const y0 = 858 - top;

                for (let y = 0; y < glyph_h; y++) {
                    for (let x = 0; x < glyph_w; x++) {
                        const xx = x0 + x;
                        const yy = y0 + y;

                        if (xx < 0 || xx >= w || yy < 0 || yy >= h) {
                            continue;
                        }

                        const p = yy * w + xx;
                        const background = px[p]!;
                        const alpha = letter[y * glyph_w + x]!;

                        function blend(channel: number): number {
                            return Math.round(channel * (1 - alpha) + 255 * alpha);
                        }

                        px[p] = packed(
                            blend(background >>> 16),
                            blend((background >>> 8) & 255),
                            blend(background & 255)
                        );
                    }
                }
            }

            return px;
        }, "mp", 38);
    }

    // 전부 null을 반환하는 구현이 시험을 통과하지 못하게 한다.
    assert.deepEqual(read(1000), expected, "경계 없는 MP 숫자");

    const nine_x = Math.round(anchor + 5 * pitch);
    let correct = 0;
    let unknown = 0;

    // 최대값 291의 9와 마지막 1에 경계를 걸친다.
    for (let boundary = nine_x - 2; boundary <= nine_x + 23; boundary++) {
        const got = read(boundary);

        if (got === null) {
            unknown++;
            continue;
        }

        assert.deepEqual(got, expected, `MP 경계 x=${boundary}`);
        correct++;
    }

    console.log(`MP 합성 경계 시험 · 정답 ${correct}개 · 못 읽음 ${unknown}개`);
});

test("빈 MP 막대의 푸른 숫자를 읽는다", () => {
    const sheet = pgm(assets().pixel);
    const font = new PixelFont(sheet);
    const order = "0123456789.%,/";

    for (const [text, bar, current] of [
        ["7/291", 2, 7],
        ["28/291", 10, 28]
    ] as const) {
        const got = font.read((left, top, w, h) => {
            const pixels = new Uint32Array(w * h);

            for (let y = 0; y < h; y++) {
                for (let x = 0; x < w; x++) {
                    const v = 185 + (x * 7 + y * 13) % 25;
                    pixels[y * w + x] = packed(v, v, v);
                }
            }

            for (let i = 0; i < text.length; i++) {
                const index = order.indexOf(text[i]!);
                const start = Math.round(770 + (3 + i) * 11.25) - left;
                let low = 255;
                let high = 0;

                for (let y = 0; y < 16; y++) {
                    for (let x = 0; x < 11; x++) {
                        const v = sheet.v[y * sheet.w + index * 11 + x]!;
                        low = Math.min(low, v);
                        high = Math.max(high, v);
                    }
                }

                for (let y = 0; y < 16; y++) {
                    for (let x = 0; x < 11; x++) {
                        const v = sheet.v[y * sheet.w + index * 11 + x]!;
                        const alpha = (v - low) / (high - low);

                        if (alpha > 0.04) {
                            const b = Math.round(120 + 135 * alpha);
                            pixels[(858 - top + y) * w + start + x] =
                                packed(b - 20, b - 10, b);
                        }
                    }
                }
            }

            return pixels;
        }, "mp", bar);

        assert.deepEqual(got, { current, maximum: 291 }, text);
    }
});

test("낮은 MP라도 빈 막대 무늬만 있으면 숫자로 읽지 않는다", () => {
    const font = PixelFont.load(assets().pixel);

    const got = font.read((_left, _top, w, h) => {
        const pixels = new Uint32Array(w * h);

        for (let i = 0; i < pixels.length; i++) {
            const v = 180 + i % 29;
            pixels[i] = packed(v, v, v);
        }

        return pixels;
    }, "mp", 3);

    assert.equal(got, null);
});

test("SlotNum 범위와 확실한 개수", () => {
    for (const [text, lo, hi, exact] of [
        ["**55", 1055, 9955, null],
        ["1*", 10, 19, null],
        ["234", 234, 234, 234],
        ["?34", 34, 934, null],
        ["*", 0, 9, null]
    ] as const) {
        const n = new SlotNum(text);
        assert.deepEqual([n.lo, n.hi, n.exact], [lo, hi, exact]);
    }

    assert.equal(SlotNum.NONE.known, false);
    assert.equal(SlotNum.NONE.exact, null);
    assert.equal(SlotNum.ZERO.exact, 0);
    assert.equal(new SlotNum("5*1").only(535, 543), 541);
    assert.equal(new SlotNum("5*1").only(500, 543), null);
    assert.equal(new SlotNum("***").only(543, 543), null);
    assert.equal(new SlotNum("?41").only(500, 541), null);

    assert.equal(SlotFont.pick("541", "5*1"), "541");
    assert.equal(SlotFont.pick("511", "3*4"), "");
    assert.equal(SlotFont.pick("**1", "5*1"), "5*1");
    assert.equal(SlotFont.pick("541", "?"), "541");
    assert.equal(SlotFont.pick("*48", "*8"), "");
    assert.equal(SlotFont.join_net(["1", "?", "5", "?", " "]), "?5*1");
    assert.equal(SlotFont.join_net(Array<string>(5).fill(" ")), "");
});

test("빈 칸과 단색 화면을 구분한다", () => {
    const g = { w: 62, h: 60, v: new Float32Array(62 * 60) };
    assert.equal(SlotFont.is_empty(g), false);

    for (let i = 0; i < g.v.length; i++) {
        g.v[i] = i % 2 === 0 ? 35 : 60;
    }

    assert.equal(SlotFont.is_empty(g), true);
    assert.equal(SlotFont.is_empty(g, 4), true);
    assert.equal(SlotFont.is_empty(g, 30), false);
    g.v.fill(200);
    assert.equal(SlotFont.is_empty(g), false);
});

test("탭 글자가 하나만 밝아야 한다", () => {
    const g = { w: 130, h: 35, v: new Float32Array(130 * 35) };

    function light(center: number): void {
        for (let y = 13; y < 26; y++) {
            g.v.fill(180, y * 130 + center - 10, y * 130 + center + 11);
        }
    }

    assert.equal(SlotTab.read(g), null);
    light(106);
    assert.equal(SlotTab.read(g), 3);
    light(61);
    assert.equal(SlotTab.read(g), null);
});

test("HP 빨강과 회색 막대", () => {
    assert.equal(hp_pct(0, 300, 10, 10, 1, (x) =>
        x >= 150 ? packed(150, 50, 50) : packed(120, 120, 120)), 50);

    const grey = (x: number, y: number) => {
        if (x < 150) {
            const v = y === 7 ? 180 : y === 10 ? 130 : y === 13 ? 80 : 45;
            return packed(v, v, v);
        }

        const v = y === 7 ? 70 : y === 10 ? 65 : y === 13 ? 42 : 25;
        return packed(v, v + 4, v - 2);
    };

    assert.equal(grey_hp_pct(0, 300, 10, 10, 1, grey), 50);
    assert.equal(hp_pct(0, 300, 10, 10, 1, () => 0), null);
    assert.equal(grey_hp_pct(0, 300, 10, 10, 1, (x, y) => grey(300 - x, y)),
        null);
});

test("관리자의 주기와 두 번 확정, 만료, 탭 전환", () => {
    const manager = new ReadingManager();
    let tab: number | null = 1;
    let count = 136;
    let place: "OREN" | "KENT" | null = "OREN";
    let name_color = 0;
    let hp: number | null = 100;
    let maximum = 290;
    let bars = 0;
    let numbers = 0;
    let names = 0;
    let slots = 0;

    const source: ReaderSource = {
        bars: () => {
            bars++;
            return [hp, 50];
        },
        amount: (kind) => {
            numbers++;
            return kind === "hp"
                ? hp === null ? null : { current: maximum, maximum }
                : { current: 50, maximum: 100 };
        },
        name_pixels: () => new Uint32Array(228 * 48).fill(name_color),
        place: () => {
            names++;
            return place;
        },
        tab: () => tab,
        slot: (k) => {
            slots++;
            return k === 5 ? "empty" : k === 6 ? count : "none";
        }
    };

    const first = manager.read(0, source);
    assert.equal(first.hp, null);
    assert.equal(first.hp_bar, null);
    assert.equal(first.place, null);
    assert.equal(first.tab, null);
    assert.deepEqual([bars, numbers, names, slots], [1, 2, 1, 8]);

    manager.read(100, source);
    assert.deepEqual([bars, numbers, names, slots], [1, 2, 1, 8]);

    const second = manager.read(200, source);
    assert.equal(second.hp_bar, 100);
    assert.equal(second.tab, 1);
    assert.equal(second.slots[1], null);

    const confirmed = manager.read(500, source);
    assert.equal(confirmed.place, "OREN");
    assert.equal(confirmed.slots[0], "empty");
    assert.equal(confirmed.slots[1], 136);
    assert.equal(confirmed.slots[2], "none");
    assert.equal(slots, 16);

    const number = manager.read(1000, source);
    assert.deepEqual(number.hp, { current: 290, maximum: 290 });
    assert.deepEqual(number.mp, { current: 50, maximum: 100 });

    maximum = 300;
    assert.equal(manager.read(2000, source).hp, null);
    assert.deepEqual(manager.read(3000, source).hp,
        { current: 300, maximum: 300 });

    tab = 3;
    count = 24;
    const switched = manager.read(3200, source);
    assert.equal(switched.tab, null);
    assert.ok(switched.slots.every((v) => v === null));
    assert.equal(manager.read(3400, source).tab, 3);
    assert.equal(manager.read(3700, source).slots[1], 24);

    name_color = 0xffffff;
    place = "KENT";
    assert.equal(manager.read(3900, source).place, null);
    assert.equal(manager.read(4400, source).place, "KENT");

    tab = null;
    const covered = manager.read(4600, source);
    assert.equal(covered.tab, null);
    assert.ok(covered.slots.every((v) => v === null));

    hp = null;
    assert.equal(manager.result(5600).hp_bar, null);
    assert.equal(manager.result(9600).hp, null);
    assert.equal(manager.result(14400).place, null);
    assert.throws(() => manager.read(4200, source), RangeError);
});

test("불확실한 판독 사이에 있는 두 값은 연속 확정하지 않는다", () => {
    const manager = new ReadingManager();
    let valid = true;
    const source: ReaderSource = {
        bars: () => [valid ? 50 : null, null],
        amount: () => null,
        name_pixels: () => new Uint32Array(228 * 48),
        place: () => null,
        tab: () => null,
        slot: () => null
    };

    manager.read(0, source);
    valid = false;
    manager.read(200, source);
    valid = true;
    assert.equal(manager.read(400, source).hp_bar, null);
    assert.equal(manager.read(600, source).hp_bar, 50);
    assert.equal(manager.result(1599).hp_bar, 50);
    assert.equal(manager.result(1600).hp_bar, null);
});

test("퀵슬롯 재확인은 한 번만 하고 10초 뒤 만료한다", () => {
    const manager = new ReadingManager();
    let count = 10;
    let calls = 0;
    const source: ReaderSource = {
        bars: () => [null, null],
        amount: () => null,
        name_pixels: () => new Uint32Array(228 * 48),
        place: () => null,
        tab: () => 2,
        slot: () => {
            calls++;
            return count;
        }
    };

    manager.read(0, source);
    assert.equal(manager.read(500, source).slots[0], 10);
    assert.equal(calls, 16);
    count = 9;
    assert.equal(manager.read(3500, source).slots[0], null);
    count = 8;
    assert.equal(manager.read(4000, source).slots[0], null);
    manager.read(4500, source);
    assert.equal(calls, 32);
    assert.equal(manager.read(7000, source).slots[0], 8);
    assert.equal(manager.result(16999).slots[0], 8);
    assert.equal(manager.result(17000).slots[0], null);
});

test("앱 퀵슬롯 원본과 흐린 숫자", {
    skip: !APP || !existsSync(APP)
}, () => {
    const root = APP!;
    const data = assets();
    const slot = new SlotFont(pgm(data.slot), new SlotNet(data.net));
    const want = lines(join(root, "slot.txt")).map((s) => s.split(/\s+/));
    const normal = parts(join(root, "slot.pgm"), 28);
    const blurred = parts(join(root, "slot_blur.pgm"), 28);

    assert.equal(normal.length, want.length);
    assert.equal(blurred.length, want.length);

    for (let i = 0; i < want.length; i++) {
        const row = want[i]!;
        const k = Number(row[0]);
        const expected = row[1]!;
        const got = new SlotNum(slot.read(normal[i]!, k));

        assert.equal(got.exact, Number(expected), `원본 ${i} ${got.text}`);

        const blur = new SlotNum(slot.read(blurred[i]!, k));
        const n = Number(expected);
        assert.ok(n >= blur.lo && n <= blur.hi,
            `흐림 ${i} ${expected} → ${blur.text}`);

        const sure = blur.text.replace(/^\?+/, "");

        if (sure.length === expected.length) {
            assert.ok([...sure].every((c, j) => c === "*" || c === expected[j]),
                `흐림 ${i} ${expected} → ${sure}`);
        }
    }
});

test("앱 퀵슬롯 모델과 글꼴 일치", {
    skip: !APP || !existsSync(APP)
}, () => {
    const root = APP!;
    const data = assets();
    const font = new SlotFont(pgm(data.slot), new SlotNet(data.net));
    const want = lines(join(root, "slotnet.txt")).map((s) => s.split(/\s+/));
    const images = parts(join(root, "slotnet.pgm"), 28);
    assert.equal(images.length, want.length);
    const differences: number[] = [];

    for (let i = 0; i < images.length; i++) {
        const got = font.read(images[i]!, Number(want[i]![0])) || "-";

        if (got !== want[i]![2]) {
            differences.push(i);
            assert.equal(got, "-", `모델 ${i}`);
        }
    }

    assert.ok(differences.length <= 3, `차이 ${differences.join(",")}`);
});

test("앱 빈 칸 판정", {
    skip: !APP || !existsSync(APP)
}, () => {
    const root = APP!;
    const want = lines(join(root, "slot_box.txt"));
    const got = parts(join(root, "slot_box.pgm"), 60)
        .map((g) => SlotFont.is_empty(g) ? "빈칸" : "물건");
    assert.deepEqual(got, want);
});

test("앱 MP 막대와 흐린 막대", {
    skip: !APP || !existsSync(APP)
}, () => {
    const image = ppm(join(APP!, "mp_bar.ppm"));
    assert.equal(image.width, 330);
    assert.equal(image.height, 12 * 18);
    const expected = [100, 80, 61, 46, 36, 26, 15, 11, 5];

    for (let i = 0; i < 18; i++) {
        const avg = average3((x, y) => pixel(
            image,
            x - 1185,
            i * 12 + Math.max(0, Math.min(11, y - 872))
        ));
        const got = mp_pct(1200, 1500, 880, 880, 1, avg);
        const want = expected[Math.floor(i / 2)]!;
        assert.ok(Math.abs(got - want) <= 3, `${i} ${want} → ${got}`);
    }
});

test("앱 MP 막대 물결무늬", {
    skip: !APP || !existsSync(APP)
}, () => {
    const image = ppm(join(APP!, "mp_wave.ppm"));
    assert.equal(image.width, 520);
    assert.equal(image.height, 20);

    const scale = 1752 / 1080;
    const offset = (2800 - 2340 * scale) / 2;

    function read(cut: number): number {
        const avg = average3((x, y) => x > cut
            ? packed(150, 140, 143)
            : pixel(image, x - 1430, y - 1412));

        return mp_pct(
            offset + 1200 * scale,
            offset + 1500 * scale,
            880 * scale,
            880 * scale,
            scale,
            avg
        );
    }

    const full = read(1949);
    const short = read(1546);
    assert.ok(full >= 83 && full <= 89, `86 → ${full}`);
    assert.ok(short >= 15 && short <= 23, `20 → ${short}`);
    assert.equal(read(1431), 0);
});

test("앱 지역 이름과 존", {
    skip: !APP || !existsSync(APP)
}, () => {
    const root = APP!;
    const image = ppm(join(root, "place.ppm"));
    const want = lines(join(root, "place.txt"));
    const reader = new PlaceReader(pgm(assets().place));
    const size = 228 * 48;
    assert.equal(image.width * image.height, size * want.length);

    for (let i = 0; i < want.length; i++) {
        const px = new Uint32Array(size);

        for (let j = 0; j < size; j++) {
            const offset = (i * size + j) * 3;
            px[j] = packed(image.data[offset]!, image.data[offset + 1]!,
                image.data[offset + 2]!);
        }

        const found = reader.read(px);
        const got = found ? `${found.place} ${found.zone}` : "- -";
        assert.equal(got, want[i], `지역 ${i}`);

        if (i % 3 !== 1) {
            continue;
        }

        for (const scale of [1, 1440 / 1080, 1752 / 1080]) {
            const width = Math.round(228 * scale);
            const height = Math.round(48 * scale);
            const rgb = new Uint8Array(size * 3);

            for (let j = 0; j < size; j++) {
                rgb[j * 3] = px[j]! >>> 16;
                rgb[j * 3 + 1] = (px[j]! >>> 8) & 255;
                rgb[j * 3 + 2] = px[j]! & 255;
            }

            const enlarged = resize({
                width: 228, height: 48, data: rgb, channels: 3
            }, { x: 0, y: 0, width: 228, height: 48 }, width, height);

            const raw = new Uint8Array(width * height * 3);

            for (let j = 0; j < enlarged.length; j++) {
                raw[j * 3] = enlarged[j]! >>> 16;
                raw[j * 3 + 1] = (enlarged[j]! >>> 8) & 255;
                raw[j * 3 + 2] = enlarged[j]! & 255;
            }

            const restored = resize({
                width, height, data: raw, channels: 3
            }, { x: 0, y: 0, width, height }, 228, 48);

            const result = reader.read(restored);
            assert.equal(result ? `${result.place} ${result.zone}` : "- -",
                want[i], `지역 ${i} 배율 ${scale}`);
        }
    }
});

interface Meta {
    name: string;
    width: number;
    height: number;
    game_height: number;
    top: number;
}

interface Truth {
    hp: string;
    mp: string;
    place: string | null;
    tab: number;
    slots: Record<string, number>;
    empty: number[];
    gold: number[];
}

test("실제 PC 화면과 퍼플온 화면 조각", {
    skip: !SCREEN || !existsSync(SCREEN)
}, () => {
    const root = SCREEN!;
    const meta = JSON.parse(readFileSync(join(root, "meta.json"), "utf8")) as Meta[];
    const truth = JSON.parse(readFileSync(
        join(root, "truth.json"), "utf8"
    )) as Record<string, Truth>;
    const reader = new ScreenReader(assets());

    assert.ok(meta.length > 0);
    let total = 0;
    let read = 0;
    const errors: string[] = [];

    for (const item of meta) {
        assert.match(item.name, /^[A-Za-z0-9_-]+$/);
        const expected = truth[item.name];
        assert.ok(expected, `${item.name} 정답 없음`);
        const data = bytes(join(root, `${item.name}.rgb`));
        assert.equal(data.length, item.width * item.height * 3);
        assert.ok(item.top >= 0 && item.top + item.height <= item.game_height);
        assert.ok(item.top <= Math.floor(802 * item.game_height / 1080));

        const crop = game_crop({
            width: item.width,
            height: item.height,
            channels: 3,
            data
        }, {
            x: 0,
            y: -item.top,
            width: item.width,
            height: item.game_height
        });

        const got = reader.read_once(crop);
        const group = item.name.split("_", 1)[0]!;
        const strict = item.name.startsWith("pc_")
            || ["r2", "r3", "r5"].includes(group);
        const strict_mp = strict && group !== "r3";

        let local_total = 0;
        let local_read = 0;

        function check(
            field: string,
            actual: string | number | null,
            want: string | number | null
        ): void {
            total++;
            local_total++;

            if (actual !== null) {
                read++;
                local_read++;
            }

            // r3은 MP 숫자만 미판독을 허용한다.
            const required = field === "MP" ? strict_mp : strict;

            if (actual !== want && (required || actual !== null)) {
                errors.push(`${item.name} ${field} ${want} → ${actual}`);
            }
        }

        const amount = (v: typeof got.hp) => v
            ? `${v.current}/${v.maximum}` : null;

        check("HP", amount(got.hp), expected.hp);
        check("MP", amount(got.mp), expected.mp);
        check("지역", got.place, expected.place);
        check("탭", got.tab, expected.tab);

        for (const [key, count] of Object.entries(expected.slots)) {
            const k = Number(key);
            assert.ok(k >= 5 && k <= 12);
            check(`F${k}`, got.slots[k - 5] ?? null, count);
        }

        for (const k of expected.empty ?? []) {
            check(`F${k}`, got.slots[k - 5] ?? null, "empty");
        }

        for (const k of expected.gold ?? []) {
            const value = got.slots[k - 5] ?? null;
            total++;
            local_total++;

            if (value === "none") {
                read++;
                local_read++;
            }

            if (value !== null && value !== "none") {
                errors.push(`${item.name} F${k} 만 단위 → ${value}`);
            }
        }

        console.log(`${item.name} ${local_read}/${local_total}개 읽음`
            + ` · HP 막대 ${got.hp_bar ?? "-"}%`
            + ` · MP 막대 ${got.mp_bar ?? "-"}%`);
    }

    console.log(`전체 ${read}/${total}개 읽음 · 오류 ${errors.length}개`);
    assert.deepEqual(errors, []);
});

test("회색 밝기는 채널 최솟값과 최댓값을 구분한다", () => {
    const px = new Uint32Array([packed(50, 120, 220)]);
    assert.equal(gray(px, 1).v[0], 50);
    assert.equal(gray(px, 1, true).v[0], 220);
});
