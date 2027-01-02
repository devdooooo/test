import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { finish } from "../src/core/match.ts";
import {
    game_crop, pgm, pnm, resize
} from "../src/core/pixels.ts";
import type { Gray, Raster } from "../src/core/pixels.ts";
import {
    IMAGE_NAMES, TAP_OFFSETS, USER_TEMPLATE_NAMES
} from "../src/core/eyes.ts";
import type { UserTemplates } from "../src/core/eyes.ts";
import { SceneReader, SHOP_NAMES } from "../src/core/scene.ts";
import type { SceneAssets } from "../src/core/scene.ts";
import { ScreenReader } from "../src/core/reader.ts";
import { SlotFont, SlotNet, sure_blank } from "../src/core/slots.ts";
import { list_moved, LIST_SIZE } from "../src/core/shop_reading.ts";
import { valid_template, valid_templates } from "../src/core/user_templates.ts";
import { RemoteEyes, valid_slot_view } from "../src/ext/remote_eyes.ts";
import { valid_scene_ask } from "../src/ext/protocol.ts";
import type { SceneAsk } from "../src/ext/protocol.ts";

function file(name: string): Uint8Array {
    return readFileSync(new URL(
        `../static/reader/${name}`, import.meta.url
    ));
}

const colors = new Set([
    "shadow_hdr", "equip1", "equip2", "zone_safe", "zone_combat_c",
    "exp_recover"
]);

const names = [
    ...IMAGE_NAMES.filter((name) => name !== "portal"),
    "lbl_a", "lbl_b", "lbl_a2", "lbl_b2",
    "equip1", "equip2", "zone_safe", "zone_combat_c",
    "exp_recover", "blue_potion", "yes_no2",
    ...Array.from({ length: 10 }, (_, i) => `sq_${i}`),
];

const assets = Object.fromEntries(names.map((name) => [
    name, file(`tpl/${name}.${colors.has(name) ? "ppm" : "pgm"}`)
])) as SceneAssets;

const screen = new ScreenReader({
    pixel: file("pixelfont.pgm"),
    slot: file("slotfont.pgm"),
    net: file("slotnet.bin"),
    place: file("place.pgm")
});

function frame(value = 20): Raster {
    const width = 1440;
    const height = 1080;
    const data = new Uint8Array(width * height * 4).fill(value);

    for (let i = 3; i < data.length; i += 4) {
        data[i] = 255;
    }

    return { width, height, channels: 4, data };
}

function crop_of(image: Raster) {
    return game_crop(image, {
        x: 0, y: 0, width: image.width, height: image.height
    });
}

function put(
    image: Raster,
    x: number,
    y: number,
    r: number,
    g = r,
    b = r
): void {
    const p = (y * image.width + x) * 4;

    image.data[p] = Math.round(Math.max(0, Math.min(255, r)));
    image.data[p + 1] = Math.round(Math.max(0, Math.min(255, g)));
    image.data[p + 2] = Math.round(Math.max(0, Math.min(255, b)));
}

function fill(
    image: Raster,
    x: number,
    y: number,
    w: number,
    h: number,
    value: number
): void {
    for (let j = 0; j < h; j++) {
        for (let i = 0; i < w; i++) {
            put(image, x + i, y + j, value);
        }
    }
}

function paste(
    image: Raster,
    tpl: Gray,
    x: number,
    y: number,
    scale = 1,
    gain = 1,
    offset = 0
): void {
    for (let j = 0; j < tpl.h; j++) {
        for (let i = 0; i < tpl.w; i++) {
            const v = tpl.v[j * tpl.w + i]! * gain + offset;
            fill(image, x + i * scale, y + j * scale, scale, scale, v);
        }
    }
}

function paste_color(image: Raster, tpl: Raster, x: number, y: number): void {
    for (let j = 0; j < tpl.height; j++) {
        for (let i = 0; i < tpl.width; i++) {
            const p = (j * tpl.width + i) * tpl.channels;

            put(image, x + i, y + j,
                tpl.data[p]!, tpl.data[p + 1]!, tpl.data[p + 2]!);
        }
    }
}

function glyph(sheet: Gray, index: number, w: number): Gray {
    const v = new Float32Array(w * sheet.h);

    for (let y = 0; y < sheet.h; y++) {
        const start = y * sheet.w + index * w;
        v.set(sheet.v.subarray(start, start + w), y * w);
    }

    return { w, h: sheet.h, v };
}

function text_at(
    image: Raster,
    text: string,
    x: number,
    y: number,
    direction = 1
): void {
    const sheet = pgm(file("pixelfont.pgm"));
    const order = "0123456789.%,/";

    for (let i = 0; i < text.length; i++) {
        const item = glyph(sheet, order.indexOf(text[i]!), 11);

        paste(image, item, Math.round(x + direction * i * 11.25), y);
    }
}

test("상점 그림을 PC 좌표에서 찾는다", () => {
    const scene = new SceneReader(assets);

    const positions: Partial<Record<typeof SHOP_NAMES[number], number[]>> = {
        sug_scroll: [20, 110],
        filt_opt: [20, 160],
        res_row: [20, 190],
        yes_no: [700, 960],
        buy_btn: [20, 590],
        buy_ok: [20, 930],
        ime_ko: [253, 1040],
        inv_close: [1020, 10],
        dmg_lbl: [1200, 300],
        party_elf: [700, 300],
        party_join: [300, 980],
        party_earth: [300, 980],
        party_left: [300, 980],
        party_end: [300, 980],
        wh_title: [20, 20],
        arrow_npc: [550, 180],
        arrow_title: [20, 20],
        arrow_buy_ok: [270, 590],
        sell_ok: [270, 590]
    };

    for (const name of SHOP_NAMES) {
        // 이 둘은 아래에서 따로 시험한다.
        if (name === "yes_no2" || name === "pc_only") {
            continue;
        }

        const image = frame();
        const [x, y] = positions[name] ?? [20, 200];
        const tpl = pgm(assets[name]!);

        paste(image, tpl, x!, y!);
        const hits = finish(scene.find(image, name));

        assert.ok(hits.some((hit) =>
            hit.left === x && hit.top === y && hit.score >= 0.99
        ), name);
    }

    assert.deepEqual(TAP_OFFSETS.filt_bless, { x: 97, y: 16 });
    assert.deepEqual(TAP_OFFSETS.shop_row, { x: 67, y: 28 });
    assert.deepEqual(TAP_OFFSETS.yes_no, { x: 36, y: 12 });
    assert.deepEqual(TAP_OFFSETS.buy_btn, { x: 38, y: 15 });

    for (const name of ["exp_recover", "blue_potion", "sq_0"]) {
        assert.equal(IMAGE_NAMES.some((item) => item === name), false);
    }
});

function paste_tint(
    image: Raster, tpl: Gray, x: number, y: number,
    r: number, g: number, b: number
): void {
    for (let j = 0; j < tpl.h; j++) {
        for (let i = 0; i < tpl.w; i++) {
            const v = tpl.v[j * tpl.w + i]!;
            put(image, x + i, y + j, v * r, v * g, v * b);
        }
    }
}

test("PC방 전용 안내는 왼쪽 끝의 노란 줄만 인정한다", () => {
    const scene = new SceneReader(assets);
    const tpl = pgm(assets.pc_only!);

    const system = frame();
    paste_tint(system, tpl, 253, 967, 1.06, 1, 0.75);
    assert.equal(finish(scene.find(system, "pc_only"))[0]?.top, 967);

    const white = frame();
    paste(white, tpl, 253, 967);
    assert.deepEqual(finish(scene.find(white, "pc_only")), []);

    // 이름 뒤에 같은 말을 쓴 다른 사람 채팅
    const chat = frame();
    paste_tint(chat, tpl, 340, 967, 1.06, 1, 0.75);
    assert.deepEqual(finish(scene.find(chat, "pc_only")), []);
});

test("마우스가 올라가 하얘진 Yes도 알아본다", () => {
    const scene = new SceneReader(assets);
    const hover = frame();
    paste(hover, pgm(assets.yes_no2!), 939, 979);
    assert.equal(finish(scene.find(hover, "yes_no"))[0]?.left, 939);
});

test("상점 검색 결과를 위에서 아래로 모두 반환한다", () => {
    const scene = new SceneReader(assets);
    const image = frame();
    const tpl = pgm(assets.res_row!);

    for (const y of [420, 150, 280]) {
        paste(image, tpl, 25, y);
    }

    const hits = finish(scene.find(image, "res_row"));
    const rows = hits.filter((hit) => hit.score >= 0.99);

    assert.deepEqual(rows.map((hit) => hit.top), [150, 280, 420]);
});

test("상점 검색 영역 밖의 그림은 무시한다", () => {
    const scene = new SceneReader(assets);
    const image = frame();

    paste(image, pgm(assets.sug_scroll!), 20, 300);
    assert.deepEqual(finish(scene.find(image, "sug_scroll")), []);
});

test("수량 숫자와 붙어 있는 커서를 지운다", () => {
    const scene = new SceneReader(assets);
    const image = frame(0);
    const point = { x: 300, y: 300 };
    const one = pgm(assets.sq_1!);
    const six = pgm(assets.sq_6!);
    const left = point.x - Math.floor((one.w + six.w + 2) / 2);
    const top = point.y - Math.floor(one.h / 2);

    paste(image, one, left, top);
    paste(image, six, left + one.w + 2, top);
    fill(image, left + one.w + 2 + six.w, point.y - 11, 1, 22, 255);

    assert.equal(finish(scene.shop_qty(image, point)), 16);
    assert.equal(finish(scene.shop_qty(frame(0), point)), null);
    assert.equal(finish(scene.shop_qty(image, { x: 1, y: 2 })), null);
});

test("단가와 합계의 쉼표와 빗금을 구별한다", () => {
    const image = frame(0);
    const point = { x: 400, y: 300 };

    text_at(image, "540,1", point.x - 51.1, point.y - 8, -1);
    text_at(image, "1,045/2", 83.75, 615);

    assert.equal(screen.unit_price(crop_of(image), point.x, point.y), 1045);
    assert.equal(screen.buy_total(crop_of(image)), 1045);
    assert.equal(screen.buy_total(crop_of(frame(0))), null);
    assert.equal(screen.unit_price(crop_of(image), 10, 10), null);
});

test("경험치 소수 네 자리와 레벨을 읽는다", () => {
    const image = frame(0);

    text_at(image, "56", 20 + 29, 873);
    text_at(image, "45.2323%", 20 + 124.6, 873);

    assert.deepEqual(screen.exp(crop_of(image)), {
        level: 56, pct: 45.2323
    });

    fill(image, 40, 866, 45, 32, 0);

    assert.deepEqual(screen.exp(crop_of(image)), {
        level: null, pct: 45.2323
    });

    assert.equal(screen.exp(crop_of(frame(0))), null);
});

test("무게 막대는 왼쪽부터 이어진 부분만 센다", () => {
    const scene = new SceneReader(assets);
    const image = frame(0);

    assert.equal(scene.weight(image), 0);

    fill(image, 48, 965, 33, 3, 160);
    assert.equal(scene.weight(image), 50);

    fill(image, 92, 965, 10, 3, 160);
    assert.equal(scene.weight(image), 50);

    fill(image, 48, 965, 66, 3, 160);
    assert.equal(scene.weight(image), 100);
});

test("상점 목록의 밝기 변화가 3%를 넘어야 움직임으로 본다", () => {
    const scene = new SceneReader(assets);
    const image = frame(10);
    const a = finish(scene.shop_list(image));

    assert.equal(a.length, LIST_SIZE);
    assert.equal(list_moved(a, a.slice()), false);
    assert.equal(list_moved(null, a), true);
    assert.equal(list_moved(a, new Uint8Array(1)), true);

    const b = a.slice();
    b.fill(51, 0, Math.floor(b.length * 0.03));
    assert.equal(list_moved(a, b), false);

    b[Math.floor(b.length * 0.03)] = 51;
    assert.equal(list_moved(a, b), true);

    fill(image, 35, 75, 360, 100, 200);
    assert.equal(list_moved(a, finish(scene.shop_list(image))), true);
});

test("파란물약의 줄과 선 밝기를 함께 확인한다", () => {
    const scene = new SceneReader(assets);
    const tpl = pgm(assets.blue_potion!);
    const values = tpl.v.slice().sort();
    const line = values[Math.floor(values.length * 0.9)]!;

    assert.ok(line > 0);

    const on = frame(0);
    const off = frame(0);

    paste(on, tpl, 150, 4, 1, 220 / line);
    paste(off, tpl, 190, 54, 1, 70 / line);

    assert.equal(finish(scene.blue_potion(on)), "ON");
    assert.equal(finish(scene.blue_potion(off)), "OFF");
    assert.equal(finish(scene.blue_potion(frame(0))), "UNKNOWN");
});

test("복구 표시의 크기와 축소 격자 위치가 달라도 원본에서 확인한다", () => {
    const scene = new SceneReader(assets);
    const tpl = pnm(assets.exp_recover!);
    if ("v" in tpl) assert.fail("컬러 복구 표시 필요");
    const image = frame();
    for (const scale of [0.5, 0.6, 0.7, 0.8, 0.9, 1, 1.1, 1.2]) {
        const w = Math.round(tpl.width * scale);
        const h = Math.round(tpl.height * scale);
        const pixels = resize(tpl, { x: 0, y: 0, width: tpl.width, height: tpl.height }, w, h);
        for (let shift = 0; shift < 3; shift++) {
            image.data.fill(25, 0, 1440 * 216 * 4);
            const x = 1440 - w - shift;
            const y = 216 - h - shift;
            pixels.forEach((p, i) => put(image, x + i % w, y + Math.floor(i / w),
                p >>> 16, (p >>> 8) & 255, p & 255));
            assert.equal(finish(scene.exp_recover(image)), true, `크기 ${scale}, 이동 ${shift}`);
        }
    }
});

test("경험치 복구 표시는 위쪽 버프 줄에서만 찾는다", () => {
    const scene = new SceneReader(assets);
    const tpl = pnm(assets.exp_recover!);

    if ("v" in tpl) {
        assert.fail("복구 표시가 컬러 그림이 아닙니다.");
    }

    const image = frame(0);
    paste_color(image, tpl, 300, 10);

    assert.equal(finish(scene.exp_recover(image)), true);

    const lower = frame(0);
    paste_color(lower, tpl, 1200, 128);
    assert.equal(finish(scene.exp_recover(lower)), true);

    const outside = frame(0);
    paste_color(outside, tpl, 300, 260);

    assert.equal(finish(scene.exp_recover(outside)), false);
    assert.equal(finish(scene.exp_recover(frame(0))), false);
});

test("앞자리의 약한 흰 획은 빈칸으로 인정하지 않는다", () => {
    const g: Gray = { w: 80, h: 28, v: new Float32Array(80 * 28) };

    assert.equal(sure_blank(g, 40, 0.1, 0.99), true);
    assert.equal(sure_blank(g, 40, 0.7, 0.99), false);
    assert.equal(sure_blank(g, 40, 0.1, 0.6), false);

    for (let y = 8; y <= 21; y++) {
        g.v[y * 80 + 44] = 210;
    }

    assert.equal(sure_blank(g, 40, 0.3, 0.99), false);
});

test("밝은 아이콘에 묻힌 757의 앞자리를 빼고 57로 확정하지 않는다", () => {
    const image = frame(20);
    const sheet = pgm(file("slotfont.pgm"));
    const seven = glyph(sheet, 7, 10);
    const five = glyph(sheet, 5, 10);
    const x = 1139 - 12;
    const y = 912;

    paste(image, seven, x + 62, y + 7);
    paste(image, five, x + 51, y + 7);

    // 앞자리만 밝은 배경 위에 대비 55 미만으로 그린다.
    fill(image, x + 40, y + 7, 10, 16, 190);
    paste(image, seven, x + 40, y + 7, 1, 0.16, 190);

    const crop = crop_of(image);
    const plain = new SlotFont(sheet);
    const model = new SlotFont(sheet, new SlotNet(file("slotnet.bin")));

    const result = plain.read_detail(crop, 5);

    assert.equal(result.value, null);
    assert.deepEqual(result.range, { lo: 57, hi: 99999 });

    for (const font of [plain, model]) {
        const detail = font.read_detail(crop, 5);
        assert.notEqual(detail.value, 57);

        if (detail.range) {
            assert.ok(detail.range.lo <= 757);
            assert.ok(detail.range.hi >= 757);
        }
    }
});

test("확실히 빈 앞자리와 정상적인 세 자리 숫자를 구별한다", () => {
    const image = frame(0);
    const sheet = pgm(file("slotfont.pgm"));
    const font = new SlotFont(sheet);
    const x = 1139 - 12;
    const y = 912;

    paste(image, glyph(sheet, 7, 10), x + 62, y + 7);
    paste(image, glyph(sheet, 5, 10), x + 51, y + 7);

    assert.deepEqual(font.read_detail(crop_of(image), 5), {
        value: 57, range: { lo: 57, hi: 57 }
    });

    paste(image, glyph(sheet, 7, 10), x + 40, y + 7);

    assert.deepEqual(font.read_detail(crop_of(image), 5), {
        value: 757, range: { lo: 757, hi: 757 }
    });
});

test("등록 그림은 기본 크기로 자르고 등록 해제하면 원래 그림을 쓴다", () => {
    const scene = new SceneReader(assets);
    const image = frame(0);
    const original = pgm(assets.bookmark);
    const custom: Gray = {
        w: original.w,
        h: original.h,
        v: Float32Array.from(original.v, (v) => 255 - v)
    };

    paste(image, custom, 60, 150);

    const point = {
        x: 60 + Math.floor(custom.w / 2),
        y: 150 + Math.floor(custom.h / 2)
    };
    const item = finish(scene.crop_template(image, "bookmark", point));

    assert.ok(item);
    assert.equal(item.w, original.w);
    assert.equal(item.h, original.h);
    assert.deepEqual(item.v, Array.from(custom.v));

    assert.equal(scene.set_templates({ bookmark: item }), true);

    const found = finish(scene.find(image, "bookmark"));

    assert.ok(found.some((hit) => hit.left === 60 && hit.top === 150));

    item.v.fill(0);

    assert.ok(finish(scene.find(image, "bookmark")).some((hit) =>
        hit.left === 60 && hit.top === 150
    ));

    assert.equal(scene.set_templates({}), true);

    assert.equal(finish(scene.find(image, "bookmark")).some((hit) =>
        hit.left === 60 && hit.top === 150
    ), false);

    assert.equal(finish(scene.crop_template(
        image, "bookmark", { x: 0, y: 0 }
    )), null);
});

test("등록 가능한 열한 가지 그림만 기본 크기로 받는다", () => {
    const scene = new SceneReader(assets);
    const image = frame(30);
    const items: UserTemplates = {};

    for (const name of USER_TEMPLATE_NAMES) {
        const item = finish(scene.crop_template(
            image, name, { x: 720, y: 390 }
        ));

        assert.ok(item, name);
        items[name] = item;
    }

    assert.equal(Object.keys(items).length, 11);
    assert.equal(scene.set_templates(items), true);

    const size_of = (name: typeof USER_TEMPLATE_NAMES[number]) =>
        scene.template_size(name);
    const item = items.bookmark!;

    assert.equal(valid_templates(items, size_of), true);
    assert.equal(valid_templates({ shadow_hdr: item }, size_of), false);
    assert.equal(valid_templates({ ...items, extra: item }, size_of), false);
    assert.equal(valid_templates({
        bookmark: { ...item, w: item.w + 1 }
    }, size_of), false);

    assert.equal(valid_template({ ...item, extra: 1 }), false);
    assert.equal(valid_template({ ...item, v: item.v.slice(1) }), false);

    for (const bad of [-1, 256, 1.1, NaN, Infinity]) {
        const v = item.v.slice();
        v[0] = bad;
        assert.equal(valid_template({ ...item, v }), false);
    }
});

test("판독 요청의 모르는 필드와 범위 밖 좌표를 거절한다", () => {
    const request = {
        action: "ask",
        id: 1,
        kind: "shop_qty",
        point: { x: 300, y: 200 }
    };

    assert.equal(valid_scene_ask(request), true);
    assert.equal(valid_scene_ask({ ...request, extra: true }), false);
    assert.equal(valid_scene_ask({ ...request, id: 0 }), false);
    assert.equal(valid_scene_ask({ ...request, kind: "unknown" }), false);

    for (const point of [
        { x: -1, y: 2 },
        { x: 1440, y: 2 },
        { x: 0, y: 1080 },
        { x: NaN, y: 2 },
        { x: 1, y: 2, extra: 3 }
    ]) {
        assert.equal(valid_scene_ask({ ...request, point }), false);
    }

    assert.equal(valid_scene_ask({
        ...request, kind: "crop_template", name: "portal"
    }), true);

    assert.equal(valid_scene_ask({
        ...request, kind: "crop_template", name: "shadow_hdr"
    }), false);
});

test("슬롯 범위의 순서와 확정값의 일치를 검사한다", () => {
    const slots = [null, 17, "empty", "none", null, null, null, null];
    const ranges = [
        { lo: 57, hi: 99999 },
        { lo: 17, hi: 17 },
        { lo: 0, hi: 0 },
        null, null, null, null, null
    ];

    assert.equal(valid_slot_view({ tab: 1, slots, ranges }), true);
    assert.equal(valid_slot_view({ tab: 1, slots }), true);
    assert.equal(valid_slot_view({
        tab: 1, slots, ranges: ranges.slice(1)
    }), false);

    for (const range of [
        { lo: -1, hi: 10 },
        { lo: 100, hi: 99 },
        { lo: 1, hi: 100000 },
        { lo: 1, hi: 10, extra: true }
    ]) {
        assert.equal(valid_slot_view({
            tab: 1, slots, ranges: [range, ...ranges.slice(1)]
        }), false);
    }

    assert.equal(valid_slot_view({
        tab: 1, slots,
        ranges: [ranges[0], { lo: 18, hi: 18 }, ...ranges.slice(2)]
    }), false);
});

test("원격 판독의 새 요청과 응답을 연결한다", async () => {
    const sent: SceneAsk[] = [];
    const eyes = new RemoteEyes((message) => sent.push(message));
    const point = { x: 300, y: 200 };

    function answer(value: unknown): void {
        eyes.receive({
            action: "answer",
            id: sent.at(-1)!.id,
            value
        });
    }

    const quantity = eyes.shop_qty(point);
    assert.equal(sent.at(-1)!.kind, "shop_qty");
    answer(16);
    assert.equal(await quantity, 16);

    const price = eyes.unit_price(point);
    answer(1045);
    assert.equal(await price, 1045);

    const total = eyes.buy_total();
    answer(16720);
    assert.equal(await total, 16720);

    const exp = eyes.exp();
    answer({ level: null, pct: 45.2323 });
    assert.deepEqual(await exp, { level: null, pct: 45.2323 });

    const weight = eyes.weight();
    answer(50);
    assert.equal(await weight, 50);

    const list = eyes.shop_list();
    answer(Array(LIST_SIZE).fill(42));
    assert.equal((await list)?.length, LIST_SIZE);

    const potion = eyes.blue_potion();
    answer("OFF");
    assert.equal(await potion, "OFF");

    const recover = eyes.exp_recover();
    answer(null);
    assert.equal(await recover, null);

    const passive = eyes.ats_sample();
    assert.equal(sent.at(-1)!.kind, "ats_sample");
    const observation = { light: Array(32).fill(0), exp: { level: 40, pct: 7.57 } };
    answer(observation);
    assert.deepEqual(await passive, observation);
    const sample = eyes.undead_sample(point);
    assert.equal(sent.at(-1)!.kind, "undead_sample");
    answer({ glow: 150, exp: null });
    assert.deepEqual(await sample, { glow: 150, exp: null });

    const template = eyes.crop_template("bookmark", point);
    const tpl = pgm(assets.bookmark);
    const item = { w: tpl.w, h: tpl.h, v: Array.from(tpl.v) };
    answer(item);
    assert.deepEqual(await template, item);

    eyes.disconnect();
});

test("새 판독의 잘못된 응답을 거절한다", async () => {
    const sent: SceneAsk[] = [];
    const eyes = new RemoteEyes((message) => sent.push(message));
    const point = { x: 300, y: 200 };

    async function reject(
        pending: Promise<unknown>,
        value: unknown
    ): Promise<void> {
        eyes.receive({
            action: "answer",
            id: sent.at(-1)!.id,
            value
        });

        await assert.rejects(pending, /올바르지/);
    }

    await reject(eyes.shop_qty(point), 1.5);
    await reject(eyes.unit_price(point), -1);
    await reject(eyes.buy_total(), "1");
    await reject(eyes.weight(), -1);
    await reject(eyes.exp(), { level: 100, pct: 20 });
    await reject(eyes.exp(), { level: 1, pct: 20, extra: true });
    await reject(eyes.exp(), { level: null, pct: NaN });
    await reject(eyes.shop_list(), [1, 2]);
    await reject(eyes.blue_potion(), "YES");
    await reject(eyes.exp_recover(), 1);
    await reject(eyes.ats_sample(), { light: [], exp: null });
    await reject(eyes.undead_sample(point), { glow: 24001, exp: null });
    await reject(eyes.undead_sample(point), { glow: 100, exp: { level: 20, pct: -1 } });
    await reject(eyes.crop_template("rent", point), {
        w: 2, h: 2, v: [0, 1, 2, 256]
    });

    eyes.disconnect();
});

import { SlotIdentity } from "../src/core/slot_identity.ts";

test("은 화살이 1픽셀 어긋나고 흐려도 화살로 알아본다", () => {
    const atlas = file("slot_icons.ppm");
    const ids = new SlotIdentity(atlas, file("slot_glow.pgm"));
    const start = atlas.length - 41 * 1680 + 17 * 1680;
    const at = (x: number, y: number, c: number) => x < 0 || y < 0 || x > 27 || y > 19
        ? 25 : atlas[start + (y * 28 + x) * 3 + c]!;

    for (const shift of [0, 1, 2, 3]) {
        const image = frame(25);

        for (let y = 0; y < 42; y++) for (let x = 0; x < 58; x++) {
            // 반 칸 어긋난 그림을 흐리게 늘린다.
            const u = (x - shift) / 2 - 0.25;
            const v = (y - shift) / 2 - 0.25;
            const i = Math.floor(u);
            const j = Math.floor(v);
            const mix = [0, 1, 2].map((c) => Math.round(
                (at(i, j, c) * (1 - u + i) + at(i + 1, j, c) * (u - i)) * (1 - v + j)
                + (at(i, j + 1, c) * (1 - u + i) + at(i + 1, j + 1, c) * (u - i)) * (v - j)
            ));
            put(image, 1216 + x, 878 + y, mix[0]!, mix[1]!, mix[2]!);
        }

        assert.equal(ids.read(crop_of(image), 1).id, "ARROW", String(shift));
    }
});

test("귀환과 화살 그림이 가로·세로로 밀려도 그림에 맞춰 수량을 판독한다", () => {
    const atlas = file("slot_icons.ppm");
    const ids = new SlotIdentity(atlas, file("slot_glow.pgm"));
    const sheet = pgm(file("slotfont.pgm"));
    for (const [index, kind, row, number] of [[7, "RET", 15, "6"], [2, "ARROW", 17, "2492"], [1, "RET", 16, "49"]] as const) {
        for (const [dx, dy] of [[0, 0], [4, 2], [-4, -4], [5, -3], [-3, 3], [6, 4]] as const) {
            const image = frame(25);
            const x = 1140 + index % 4 * 76 + dx;
            const y = 878 + Math.floor(index / 4) * 74 + dy;
            for (let i = 0; i < 2240; i++) {
                const p = atlas.length - 41 * 1680 + (row * 560 + Math.floor(i / 112) * 28 + Math.floor(i % 56 / 2)) * 3;
                put(image, x + i % 56, y + Math.floor(i / 56), atlas[p]!, atlas[p+1]!, atlas[p+2]!);
            }
            const last = [50, 47.6, 46, 44.3, 50, 47, 46.2, 44.2][index]!;
            Array.from(number).reverse().forEach((d, i) =>
                paste(image, glyph(sheet, Number(d), 10), x - 1 + Math.round(last - i * 10.85), y + 41));
            const crop = crop_of(image);
            const m = ids.read(crop, index);
            assert.equal(m.id, kind, JSON.stringify({ index, dx, dy, m }));
            assert.equal(screen.aligned_slot(crop, index + 5, m.dx, m.dy).value,
                Number(number), JSON.stringify({ index, dx, dy, m }));
        }
    }
});

test("잘린 숫자와 여섯 자리 숫자는 응답 검사에서 거절되지 않게 못 읽음으로 낸다", async () => {
    const { valid_slot_view } = await import("../src/ext/remote_eyes.ts");
    const font = new SlotFont(pgm(file("slotfont.pgm")));
    const crop = (_x: number, _y: number, w: number, h: number) => new Uint32Array(w * h);

    for (const text of ["?99999", "123456", "12*", "1234"]) {
        font["_read"] = () => ({ text, plain: text, net: "", last: text.at(-1)!, score: 1 }) as never;
        const { value, range } = font.read_detail(crop, 5);
        assert.ok(valid_slot_view({
            tab: 1, slots: Array(8).fill(value), ranges: Array(8).fill(range)
        }), text);
        assert.equal(value, text === "1234" ? 1234 : null, text);
    }
});
