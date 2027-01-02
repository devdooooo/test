import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { performance } from "node:perf_hooks";
import { blur, finish, luminance, match } from "../src/core/match.ts";
import { pgm, pnm } from "../src/core/pixels.ts";
import type { Gray, Raster } from "../src/core/pixels.ts";
import { SceneReader } from "../src/core/scene.ts";
import type { SceneAssets } from "../src/core/scene.ts";
import type { Look, Zone } from "../src/core/eyes.ts";
import { RemoteEyes } from "../src/ext/remote_eyes.ts";
import { PlaceReader } from "../src/core/place.ts";
import { ZoneMemory } from "../src/core/zone_memory.ts";

const NAMES = [
    "bookmark", "opt_land", "opt_abyss", "opt_step", "portal_title",
    "lbl_a", "lbl_b", "lbl_a2", "lbl_b2", "menu_restart",
    "menu_cancel", "time_over", "shadow_hdr", "equip1", "equip2",
    "zone_safe", "zone_combat_c", "shadow_abyss",
    "talk_inn", "ora_npc", "ora_title", "ora_land", "ora_abyss",
    "ora_shadow", "ora_shadow_abyss", "ora_floor_ask",
    "ora_floor_row", "ora_fl1", "ora_fl2",
    "innkeeper", "rent", "already", "qty_ok", "rented", "enter_room"
] as const;

const COLOR = new Set<string>([
    "shadow_hdr", "equip1", "equip2", "zone_safe", "zone_combat_c"
]);

const ASSETS = Object.fromEntries(NAMES.map((name) => {
    const suffix = COLOR.has(name) ? "ppm" : "pgm";
    const url = new URL(`../static/reader/tpl/${name}.${suffix}`, import.meta.url);
    return [name, readFileSync(url)];
})) as SceneAssets;

const ATS = { x: 1120, y: 700 };

test("PC방과 여관 그림을 합성 화면에서 읽는다", () => {
    const scene = reader();

    for (const [name, left, top] of [
        ["talk_inn", 71, 121],
        ["ora_npc", 701, 231],
        ["ora_title", 61, 91],
        ["ora_land", 61, 321],
        ["ora_abyss", 61, 371],
        ["ora_shadow", 61, 421],
        ["ora_shadow_abyss", 61, 471],
        ["ora_floor_ask", 61, 151],
        ["ora_floor_row", 81, 301],
        ["ora_fl1", 221, 301],
        ["ora_fl2", 221, 351],
        ["innkeeper", 801, 301],
        ["rent", 61, 321],
        ["already", 61, 241],
        ["qty_ok", 591, 421],
        ["rented", 61, 251],
        ["enter_room", 61, 391]
    ] as const) {
        const image = frame();
        const tpl = pgm(ASSETS[name]);
        const yellow = [
            "ora_land", "ora_abyss", "ora_shadow", "ora_shadow_abyss",
            "ora_floor_row", "ora_fl1", "ora_fl2"
        ].includes(name);

        for (let y = 0; y < tpl.h; y++) {
            for (let x = 0; x < tpl.w; x++) {
                const v = tpl.v[y * tpl.w + x]!;

                put(image, left + x, top + y,
                    v, yellow ? v * 0.94 : v, yellow ? v * 0.72 : v);
            }
        }

        const found = finish(scene.find(image, name)).find((item) =>
            Math.abs(item.left - left) <= 2 && Math.abs(item.top - top) <= 2
        );

        assert.ok(found, `${name} 위치`);
        assert.ok(found.score >= (name === "qty_ok" ? 0.80 : 0.75));

        if (yellow) {
            assert.equal(found.yellow, true, `${name} 노란 줄`);
        }
    }
});

function oracle_picture(
    image: Raster,
    name: "ora_land" | "ora_abyss" | "ora_shadow" | "ora_shadow_abyss"
        | "ora_floor_ask" | "ora_floor_row" | "ora_fl1" | "ora_fl2",
    left: number,
    top: number,
    colored = true
): void {
    const tpl = pgm(ASSETS[name]);

    for (let y = 0; y < tpl.h; y++) {
        for (let x = 0; x < tpl.w; x++) {
            const v = tpl.v[y * tpl.w + x]!;

            put(image, left + x, top + y,
                v, colored ? v * 0.94 : v, colored ? v * 0.72 : v);
        }
    }
}

test("오라클 네 사냥터를 같은 목록에서 구별한다", () => {
    const scene = reader();
    const image = frame();
    const choices = [
        "ora_land", "ora_abyss", "ora_shadow", "ora_shadow_abyss"
    ] as const;

    for (const [index, name] of choices.entries()) {
        oracle_picture(image, name, 61, 221 + index * 50);
    }

    for (const [index, name] of choices.entries()) {
        const hits = finish(scene.find(image, name));
        const top = 221 + index * 50;

        assert.ok(hits.some((item) =>
            Math.abs(item.top - top) <= 2 && item.yellow
        ), `${name} 자기 줄`);

        for (const [other, rival] of choices.entries()) {
            if (index === other) {
                continue;
            }

            assert.equal(hits.some((item) =>
                Math.abs(item.top - (221 + other * 50)) <= 3
            ), false, `${name}이 ${rival} 줄과 겹침`);
        }
    }
});

test("층 선택 창의 두 줄과 오른쪽 층 숫자를 구별한다", () => {
    const scene = reader();
    const image = frame();

    oracle_picture(image, "ora_floor_ask", 61, 151, false);
    oracle_picture(image, "ora_floor_row", 81, 301);
    oracle_picture(image, "ora_floor_row", 81, 351);
    oracle_picture(image, "ora_fl1", 221, 301);
    oracle_picture(image, "ora_fl2", 221, 351);

    assert.ok(finish(scene.find(image, "ora_floor_ask")).length > 0);

    const rows = finish(scene.find(image, "ora_floor_row"));

    assert.equal(rows.length, 2);
    assert.ok(rows[0]!.y < rows[1]!.y);
    assert.ok(rows.every((item) => item.yellow));

    const one = finish(scene.find(image, "ora_fl1"));
    const two = finish(scene.find(image, "ora_fl2"));

    for (const [i, row] of rows.entries()) {
        const best = (hits: typeof one) => Math.max(0, ...hits
            .filter((item) => item.x > row.x
                && Math.abs(item.y - row.y) < row.height / 2)
            .map((item) => item.score));

        if (i === 0) {
            assert.ok(best(one) > best(two));
        } else {
            assert.ok(best(two) > best(one));
        }
    }
});

test("층 선택 창의 흰 줄과 노란 줄을 구별한다", () => {
    const image = frame();

    oracle_picture(image, "ora_floor_row", 81, 301, false);
    oracle_picture(image, "ora_floor_row", 81, 351, true);

    const rows = finish(reader().find(image, "ora_floor_row"));

    assert.equal(rows.length, 2);
    assert.equal(rows[0]!.yellow, false);
    assert.equal(rows[1]!.yellow, true);
});

test("오라클 흰 줄은 선택 가능한 줄로 읽지 않는다", () => {
    const image = frame();
    const tpl = pgm(ASSETS.ora_land);

    for (let y = 0; y < tpl.h; y++) {
        for (let x = 0; x < tpl.w; x++) {
            const v = tpl.v[y * tpl.w + x]!;
            put(image, 61 + x, 321 + y, v, v, v);
        }
    }

    const hits = finish(reader().find(image, "ora_land"));

    assert.ok(hits.length > 0);
    assert.equal(hits.some((item) => item.yellow), false);
});

function reader(): SceneReader {
    return new SceneReader(ASSETS, ATS);
}

function frame(pattern = true): Raster {
    const width = 1440;
    const height = 1080;
    const data = new Uint8Array(width * height * 4);
    let seed = 123456;

    for (let i = 0; i < data.length; i += 4) {
        seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
        const value = pattern ? 18 + (seed >>> 28) : 0;

        data[i] = value;
        data[i + 1] = value;
        data[i + 2] = value;
        data[i + 3] = 255;
    }

    return { width, height, channels: 4, data };
}

function put(
    image: Raster,
    x: number,
    y: number,
    r: number,
    g: number,
    b: number
): void {
    if (x < 0 || y < 0 || x >= image.width || y >= image.height) {
        return;
    }

    const i = (y * image.width + x) * image.channels;
    image.data[i] = Math.round(r);
    image.data[i + 1] = Math.round(g);
    image.data[i + 2] = Math.round(b);
}

function fill(
    image: Raster,
    left: number,
    top: number,
    w: number,
    h: number,
    r: number,
    g: number,
    b: number
): void {
    for (let y = 0; y < h; y++) {
        for (let x = 0; x < w; x++) {
            put(image, left + x, top + y, r, g, b);
        }
    }
}

function paste_gray(
    image: Raster,
    tpl: Gray,
    left: number,
    top: number,
    scale = 1,
    offset = 0
): void {
    for (let y = 0; y < tpl.h; y++) {
        for (let x = 0; x < tpl.w; x++) {
            const v = Math.max(0, Math.min(255,
                tpl.v[y * tpl.w + x]! * scale + offset));

            put(image, left + x, top + y, v, v, v);
        }
    }
}

function color_template(name: keyof SceneAssets): Raster {
    const result = pnm(ASSETS[name]);

    if ("v" in result) {
        throw new Error("컬러 그림이 필요합니다.");
    }

    return result;
}

function paste_color(
    image: Raster,
    tpl: Raster,
    left: number,
    top: number,
    scale = 1
): void {
    for (let y = 0; y < tpl.height; y++) {
        for (let x = 0; x < tpl.width; x++) {
            const i = (y * tpl.width + x) * tpl.channels;

            fill(image, left + x * scale, top + y * scale, scale, scale,
                tpl.data[i]!, tpl.data[i + 1]!, tpl.data[i + 2]!);
        }
    }
}

function dialog(image: Raster): Gray {
    return finish(luminance(image, {
        x: 0, y: 0, width: 600, height: 720
    }));
}

test("어두운 무늬에서 홀수 좌표와 여러 봉우리를 찾는다", () => {
    const image = frame();
    const tpl = pgm(ASSETS.bookmark);

    paste_gray(image, tpl, 73, 121);
    paste_gray(image, tpl, 91, 431);

    const peaks = finish(match(dialog(image), tpl, 0.85));

    assert.equal(peaks.length, 2);

    for (const [x, y] of [[73, 121], [91, 431]] as const) {
        const hit = peaks.find((p) => p.x === x && p.y === y);
        assert.ok(hit);
        assert.ok(hit.score >= 0.99999);
    }
});

test("밝기와 대비가 달라도 원본 점수가 유지된다", () => {
    const image = frame();
    const tpl = pgm(ASSETS.opt_step);

    paste_gray(image, tpl, 101, 205, 0.7, 31);

    const hit = finish(match(dialog(image), tpl, 0.85))[0];

    assert.ok(hit);
    assert.equal(hit.x, 101);
    assert.equal(hit.y, 205);
    assert.ok(hit.score > 0.99);
});

test("약하게 흐린 글자도 정확한 자리에서 찾는다", () => {
    const image = frame();
    const tpl = pgm(ASSETS.opt_land);
    const soft = finish(blur(tpl));
    const mixed: Gray = {
        w: tpl.w,
        h: tpl.h,
        v: Float32Array.from(tpl.v,
            (v, i) => v * 0.65 + soft.v[i]! * 0.35)
    };

    paste_gray(image, mixed, 57, 331);

    const hit = finish(match(dialog(image), tpl, 0.85))[0];

    assert.ok(hit);
    assert.equal(hit.x, 57);
    assert.equal(hit.y, 331);
    assert.ok(hit.score >= 0.85);
});

test("땅과 심연을 구분하고 땅은 위쪽 줄부터 돌려준다", () => {
    const scene = reader();
    const image = frame();
    const land = pgm(ASSETS.opt_land);
    const abyss = pgm(ASSETS.opt_abyss);

    paste_gray(image, land, 61, 321);
    paste_gray(image, land, 61, 141, 0.8, 12);
    paste_gray(image, abyss, 61, 501);

    const lands = finish(scene.find(image, "opt_land"));
    const depths = finish(scene.find(image, "opt_abyss"));

    assert.deepEqual(lands.map((p) => p.top), [141, 321]);
    assert.deepEqual(depths.map((p) => p.top), [501]);
    assert.equal(lands[0]!.left, 61);
    assert.equal(lands[0]!.x, 61 + Math.floor(land.w / 2));
    assert.equal(lands[0]!.yellow, false);
});

test("그림이 없는 무늬와 단색에서는 찾지 않는다", () => {
    const scene = reader();

    for (const image of [frame(), frame(false)]) {
        assert.deepEqual(finish(scene.find(image, "bookmark")), []);
        assert.deepEqual(finish(scene.find(image, "opt_land")), []);
        assert.deepEqual(finish(scene.find(image, "opt_abyss")), []);
    }
});

test("영역 마지막 자리도 검사한다", () => {
    const image = frame();
    const tpl = pgm(ASSETS.portal_title);
    const left = 600 - tpl.w;
    const top = 720 - tpl.h;

    paste_gray(image, tpl, left, top);

    const hit = finish(match(dialog(image), tpl, 0.85))[0];

    assert.ok(hit);
    assert.equal(hit.x, left);
    assert.equal(hit.y, top);
});

test("ATS 아이콘과 남은시간을 따로 읽는다", () => {
    const scene = reader();
    const image = frame();

    const off = finish(scene.look(image, 1000, 1));

    assert.equal(off.ats, false);
    assert.equal(off.ats_time, false);

    fill(image, ATS.x - 12, ATS.y - 12, 24, 24, 220, 40, 35);

    const on = finish(scene.look(image, 1200, 2));

    assert.equal(on.ats, true);
    assert.equal(on.ats_time, false);

    fill(image, ATS.x - 60, ATS.y + 36, 120, 8, 205, 155, 135);

    const timed = finish(scene.look(image, 1400, 3));

    assert.equal(timed.ats, true);
    assert.equal(timed.ats_time, true);
    assert.equal(timed.sequence, 3);
    assert.equal(timed.at, 1400);
});

test("안전존과 전투존의 실제 컬러 그림을 읽는다", () => {
    const scene = reader();

    for (const [name, expected] of [
        ["zone_safe", "SAFE"],
        ["zone_combat_c", "COMBAT"]
    ] as const) {
        const image = frame();
        const tpl = color_template(name);

        assert.ok(tpl.width <= 115);
        assert.ok(tpl.height <= 30);

        const left = 1210 + 2 * Math.floor((115 - tpl.width) / 2);
        const top = 796 + 2 * Math.floor((30 - tpl.height) / 2);

        paste_color(image, tpl, left, top, 2);

        const look = finish(scene.look(image, 1000, 1));

        assert.equal(look.zone, expected);
        assert.equal(look.zone_seen, true);

        if (expected === "COMBAT") {
            const raw = finish(scene.look(image, 1200, 2, {
                place: "OREN",
                other_place: false
            }));

            assert.equal(raw.zone, "COMBAT");
            assert.equal(raw.town_combat, false);

            const town = new ZoneMemory().finish(raw, {
                place: "OREN",
                zone: "COMBAT",
                score: 0.9
            });

            assert.equal(town.zone, "SAFE");
            assert.equal(town.town_combat, true);
            assert.equal(town.zone_seen, true);
        }
    }
});

test("흰 글자는 노멀존으로 읽고 장소 판독 결과를 보존한다", () => {
    const scene = reader();
    const image = frame();

    fill(image, 1280, 817, 120, 14, 240, 240, 240);

    const normal = finish(scene.look(image, 1000, 1));

    assert.equal(normal.zone, "NORMAL");
    assert.equal(normal.zone_seen, true);

    const raw = finish(scene.look(frame(), 1200, 2));

    assert.equal(raw.zone, "UNKNOWN");
    assert.equal(raw.zone_seen, false);

    const memory = new ZoneMemory();
    const saved = memory.finish(raw, {
        place: "WALL",
        zone: "NORMAL",
        score: 0.9
    });

    assert.equal(saved.zone, "NORMAL");
    assert.equal(saved.zone_seen, true);
    assert.equal(saved.place, "WALL");

    const held = memory.finish({ ...raw, at: 1400 }, undefined);

    assert.equal(held.zone, "NORMAL");
    assert.equal(held.zone_seen, false);
    assert.equal(held.place, "WALL");

    const unknown = finish(scene.look(frame(), 1400, 3, {
        place: null,
        other_place: true
    }));

    assert.equal(unknown.zone, "UNKNOWN");
    assert.equal(unknown.other_place, true);
});

test("검은 화면과 축소본을 읽는다", () => {
    const scene = reader();
    const image = frame(false);
    const look = finish(scene.look(image, 1000, 1));
    const thumb = finish(scene.thumb(image));

    assert.equal(look.black, 1);
    assert.equal(look.mp, null);
    assert.equal(thumb.length, 72 * 42);
    assert.ok(thumb.every((v) => v === 0));

    fill(image, 0, 0, 1440, 850, 100, 100, 100);

    assert.equal(finish(scene.look(image, 1200, 2)).black, 0);
    assert.ok(finish(scene.thumb(image)).every((v) => v === 100));
});

test("장비 아이콘 숫자를 비교한다", () => {
    const scene = reader();

    for (const [name, expected] of [
        ["equip1", 1],
        ["equip2", 2]
    ] as const) {
        const image = frame();
        paste_color(image, color_template(name), 1181, 901);
        assert.equal(finish(scene.equip(image)), expected);
    }

    assert.equal(finish(scene.equip(frame(false))), null);
});

test("대화창에서 노란 줄과 흰 줄을 구분한다", () => {
    const scene = reader();
    const image = frame();

    for (let x = 40; x < 220; x += 14) {
        fill(image, x, 120, 8, 16, 235, 213, 165);
        fill(image, x, 180, 8, 16, 230, 230, 230);
    }

    assert.deepEqual(finish(scene.lines(image)), [
        { y: 128, yellow: true },
        { y: 188, yellow: false }
    ]);
});

function raw_look(at: number, zone: Zone = "UNKNOWN"): Look {
    return {
        at,
        sequence: at,
        hp: null,
        mp: null,
        zone,
        zone_seen: zone !== "UNKNOWN",
        town_combat: false,
        place: null,
        other_place: false,
        ats: false,
        ats_time: false,
        black: 0
    };
}

test("기본 ATS 좌표에서 아이콘과 남은시간을 읽는다", () => {
    const scene = new SceneReader(ASSETS);
    const image = frame();

    fill(image, 678, 728, 24, 24, 220, 40, 35);
    fill(image, 630, 776, 120, 8, 205, 155, 135);

    const look = finish(scene.look(image, 1000, 1));

    assert.equal(look.ats, true);
    assert.equal(look.ats_time, true);
});

test("흰 제목과 연한 노란 세 줄만 읽고 금색 테두리를 무시한다", () => {
    const scene = reader();
    const image = frame();

    for (let row = 0; row < 4; row++) {
        const top = 459 + row * 26;

        for (let x = 40; x < 240; x += 14) {
            if (row === 0) {
                fill(image, x, top, 8, 16, 220, 220, 220);
            } else {
                fill(image, x, top, 8, 16, 190, 190, 155);
            }
        }
    }

    fill(image, 0, 632, 410, 16, 220, 190, 80);
    fill(image, 420, 300, 110, 16, 220, 190, 80);

    assert.deepEqual(finish(scene.lines(image)), [
        { y: 467, yellow: false },
        { y: 493, yellow: true },
        { y: 519, yellow: true },
        { y: 545, yellow: true }
    ]);
});

test("줄 안의 두 칸 공백과 노란 점 30% 경계를 확인한다", () => {
    const scene = reader();
    const image = frame();

    fill(image, 20, 100, 200, 16, 200, 200, 200);
    fill(image, 20, 100, 60, 16, 190, 190, 160);
    fill(image, 20, 107, 200, 2, 20, 20, 20);

    fill(image, 20, 150, 200, 16, 200, 200, 200);
    fill(image, 20, 150, 58, 16, 190, 190, 160);

    fill(image, 20, 200, 58, 16, 190, 190, 155);
    fill(image, 20, 250, 200, 7, 190, 190, 155);
    fill(image, 20, 300, 200, 35, 190, 190, 155);

    assert.deepEqual(finish(scene.lines(image)), [
        { y: 108, yellow: true },
        { y: 158, yellow: false }
    ]);
});

test("그림자 신전 심연의 그림과 가운데 좌표를 찾는다", () => {
    const scene = reader();
    const image = frame();
    const tpl = pgm(ASSETS.shadow_abyss);

    assert.equal(tpl.w, 180);
    assert.equal(tpl.h, 24);

    paste_gray(image, tpl, 73, 533);

    const hits = finish(scene.find(image, "shadow_abyss"));

    assert.equal(hits.length, 1);
    assert.equal(hits[0]!.left, 73);
    assert.equal(hits[0]!.top, 533);
    assert.equal(hits[0]!.x, 163);
    assert.equal(hits[0]!.y, 545);
    assert.ok(hits[0]!.score > 0.9999);

    assert.deepEqual(finish(scene.find(frame(), "shadow_abyss")), []);
});

test("존 글자가 없거나 노멀일 때 새 이름 색을 따른다", () => {
    const memory = new ZoneMemory();

    const safe = memory.finish(raw_look(1000), {
        place: "OREN", zone: "SAFE", score: 0.9
    });

    assert.equal(safe.zone, "SAFE");
    assert.equal(safe.zone_seen, true);

    const combat = memory.finish(raw_look(1200, "NORMAL"), {
        place: "LAND", zone: "COMBAT", score: 0.9
    });

    assert.equal(combat.zone, "COMBAT");
    assert.equal(combat.zone_seen, true);

    const direct = memory.finish(raw_look(1400, "SAFE"), {
        place: "LAND", zone: "COMBAT", score: 0.9
    });

    assert.equal(direct.zone, "SAFE");
    assert.equal(direct.town_combat, false);
});

test("존은 2초 미만만 이어 쓰고 이름은 다음 판독까지 유지한다", () => {
    const memory = new ZoneMemory();

    memory.finish(raw_look(1000), {
        place: "WALL", zone: "NORMAL", score: 0.95
    });

    const held = memory.finish(raw_look(2999), undefined);

    assert.equal(held.zone, "NORMAL");
    assert.equal(held.zone_seen, false);
    assert.equal(held.place, "WALL");

    const expired = memory.finish(raw_look(3000), undefined);

    assert.equal(expired.zone, "UNKNOWN");
    assert.equal(expired.zone_seen, false);
    assert.equal(expired.place, "WALL");

    const other = memory.finish(raw_look(6000), null, true);

    assert.equal(other.place, null);
    assert.equal(other.other_place, true);

    const continued = memory.finish(raw_look(9000), undefined);

    assert.equal(continued.other_place, true);
    assert.equal(continued.zone, "UNKNOWN");

    const cleared = memory.finish(raw_look(11000), null);

    assert.equal(cleared.other_place, false);
    assert.equal(cleared.place, null);
});

test("마을 전투존의 이름 색과 2초 경계를 구분한다", () => {
    const memory = new ZoneMemory();

    const safe_name = memory.finish(raw_look(1000, "COMBAT"), {
        place: "GIRAN", zone: "SAFE", score: 0.95
    });

    assert.equal(safe_name.zone, "SAFE");
    assert.equal(safe_name.town_combat, false);

    const combat = memory.finish(raw_look(1200, "COMBAT"), undefined);

    assert.equal(combat.zone, "SAFE");
    assert.equal(combat.town_combat, true);

    const held = memory.finish(raw_look(1500), undefined);

    assert.equal(held.zone, "SAFE");
    assert.equal(held.zone_seen, false);
    assert.equal(held.town_combat, true);

    const town = memory.finish(raw_look(2999, "COMBAT"), undefined);

    assert.equal(town.zone, "SAFE");
    assert.equal(town.town_combat, true);

    const expired = memory.finish(raw_look(3000, "COMBAT"), undefined);

    assert.equal(expired.zone, "COMBAT");
    assert.equal(expired.town_combat, false);
    assert.equal(expired.place, "GIRAN");
});

test("새 사냥터 이름은 직전 마을 판정을 바로 끝낸다", () => {
    const memory = new ZoneMemory();

    memory.finish(raw_look(1000), {
        place: "KENT", zone: "COMBAT", score: 0.95
    });

    const result = memory.finish(raw_look(1100, "COMBAT"), {
        place: "SHADOW", zone: "COMBAT", score: 0.95
    });

    assert.equal(result.zone, "COMBAT");
    assert.equal(result.town_combat, false);
    assert.equal(result.place, "SHADOW");
});

test("이름을 읽지 않은 화면에서는 이전 이름 색으로 존을 갱신하지 않는다", () => {
    const memory = new ZoneMemory();

    memory.finish(raw_look(1000), {
        place: "LAND", zone: "COMBAT", score: 0.9
    });

    const normal = memory.finish(raw_look(1200, "NORMAL"), undefined);

    assert.equal(normal.zone, "NORMAL");
    assert.equal(normal.zone_seen, true);
    assert.equal(normal.place, "LAND");

    const expired = memory.finish(raw_look(3200), undefined);

    assert.equal(expired.zone, "UNKNOWN");
    assert.equal(expired.zone_seen, false);
});

test("다른 이름의 밝은 획을 세고 다음 판독에서 초기화한다", () => {
    const sheet: Gray = {
        w: 212,
        h: 11 * 32 * 2,
        v: new Float32Array(212 * 11 * 32 * 2)
    };
    const places = new PlaceReader(sheet);
    const px = new Uint32Array(228 * 48);

    for (let y = 12; y < 36; y++) {
        for (let x = 12; x < 200; x += 8) {
            px[y * 228 + x] = 0xffffff;
            px[y * 228 + x + 1] = 0xffffff;
        }
    }

    assert.equal(places.read(px), null);
    assert.equal(places.other_name, true);

    assert.equal(places.read(new Uint32Array(228 * 48)), null);
    assert.equal(places.other_name, false);

    places.read(px);
    assert.equal(places.other_name, true);

    assert.equal(places.read(new Uint32Array(1)), null);
    assert.equal(places.other_name, false);
});

function portal_frame(night = false): Raster {
    const image = frame();
    const a = pgm(night ? ASSETS.lbl_a2 : ASSETS.lbl_a);
    const b = pgm(night ? ASSETS.lbl_b2 : ASSETS.lbl_b);

    fill(image, 683, 282, 196, 252, 145, 110, 180);
    paste_gray(image, a, 700, 220);
    paste_gray(image, b, 796, 220);

    return image;
}

test("낮과 밤 이름표를 찾고 가린 가운데를 피한다", () => {
    for (const night of [false, true]) {
        const scene = reader();
        const image = portal_frame(night);

        fill(image, 746, 363, 70, 90, 15, 15, 15);

        const view = finish(scene.portal(image, 1000, false));

        assert.ok(view);
        assert.equal(view.clear, true);
        assert.deepEqual(view.label, { x: 700, y: 220 });
        assert.ok(view.pick);
        assert.ok(view.pick.free >= 10);
        assert.ok(view.pick.visible > 0 && view.pick.visible < 1);
        assert.ok(view.pick.x < 734 || view.pick.x >= 828
            || view.pick.y < 351 || view.pick.y >= 465);
    }
});

test("앞 화면의 움직임과 실패한 자리를 피한다", () => {
    const scene = reader();
    const first = portal_frame();
    const initial = finish(scene.portal(first, 1000, false));

    assert.ok(initial?.pick);

    const avoid = {
        x: initial.pick.x - initial.label.x,
        y: initial.pick.y - initial.label.y
    };

    const next = portal_frame();

    fill(next, 735, 350, 80, 100, 210, 180, 225);

    const view = finish(scene.portal(next, 1200, true, [avoid]));

    assert.ok(view?.pick);
    assert.ok(Math.hypot(
        view.pick.x - initial.pick.x,
        view.pick.y - initial.pick.y
    ) > 24);
    assert.ok(view.pick.x < 723 || view.pick.x >= 827
        || view.pick.y < 338 || view.pick.y >= 462);
});

test("이름표 한 조각만 있으면 포탈로 읽지 않는다", () => {
    const image = frame(false);

    paste_gray(image, pgm(ASSETS.lbl_a), 700, 220);

    assert.equal(finish(reader().portal(image, 1000, false)), null);
});

test("홀수 좌표의 낮과 밤 이름표를 원본에서 복원한다", () => {
    const scene = reader();

    for (const night of [false, true]) {
        const a = pgm(night ? ASSETS.lbl_a2 : ASSETS.lbl_a);
        const b = pgm(night ? ASSETS.lbl_b2 : ASSETS.lbl_b);

        for (const [x, y] of [
            [701, 221], [700, 221], [701, 220], [700, 220]
        ] as const) {
            const image = frame();

            fill(image, x - 17, y + 62, 196, 252, 145, 110, 180);
            paste_gray(image, a, x, y);
            paste_gray(image, b, x + 96, y);

            const view = finish(scene.portal(image, 1000, false));

            assert.ok(view);
            assert.deepEqual(view.label, { x, y });
            assert.equal(view.clear, true);
            assert.ok(view.pick);
        }
    }
});

test("이름표가 없는 화면의 포탈 판독 시간을 확인한다", (t) => {
    const scene = reader();
    const image = frame();
    const times: number[] = [];

    assert.equal(finish(scene.portal(image, 1000, false)), null);

    for (let i = 0; i < 5; i++) {
        const start = performance.now();
        const view = finish(scene.portal(image, 2000 + i * 200, false));

        times.push(performance.now() - start);
        assert.equal(view, null);
    }

    times.sort((a, b) => a - b);

    const median = times[2]!;

    t.diagnostic(`이름표 없는 화면 중앙값 ${median.toFixed(1)}ms`);
    assert.ok(median < 400, `포탈 판독 중앙값 ${median.toFixed(1)}ms`);
});

test("600×720 찾기 시간을 확인한다", (t) => {
    const image = frame();
    const templates = [
        pgm(ASSETS.bookmark),
        pgm(ASSETS.opt_land),
        pgm(ASSETS.opt_abyss),
        pgm(ASSETS.opt_step)
    ];
    const tpl = templates.sort((a, b) => b.v.length - a.v.length)[0]!;

    paste_gray(image, tpl, 83, 301);

    const area = dialog(image);

    // 초기 실행 비용을 제외한다.
    finish(match(area, tpl, 0.85));

    const times: number[] = [];

    for (let i = 0; i < 5; i++) {
        const start = performance.now();
        const hits = finish(match(area, tpl, 0.85));

        times.push(performance.now() - start);
        assert.equal(hits[0]?.x, 83);
        assert.equal(hits[0]?.y, 301);
    }

    times.sort((a, b) => a - b);

    const median = times[2]!;

    t.diagnostic(`그림 ${tpl.w}×${tpl.h}, 중앙값 ${median.toFixed(1)}ms`);
    assert.ok(median < 150, `찾기 중앙값 ${median.toFixed(1)}ms`);
});

test("제너레이터와 동기 도우미가 같은 결과를 돌려준다", () => {
    const image = frame();
    const tpl = pgm(ASSETS.bookmark);

    paste_gray(image, tpl, 51, 143);

    const area = dialog(image);
    const expected = finish(match(area, tpl, 0.85));
    const work = match(area, tpl, 0.85);
    let step = work.next();

    while (!step.done) {
        step = work.next();
    }

    assert.deepEqual(step.value, expected);
});

test("글자 줄 높이가 홀수여도 짝수여도 사냥 화면 검사를 통과한다", async () => {
    for (const tall of [9, 10, 11, 12, 33, 34]) {
        for (const top of [0, 101, 544]) {
            const image = frame();

            for (let y = top; y < top + tall; y++) {
                for (let x = 100; x < 200; x++) {
                    const i = (y * image.width + x) * 4;
                    image.data[i] = 220;
                    image.data[i + 1] = 210;
                    image.data[i + 2] = 40;
                }
            }

            const rows = finish(reader().lines(image));
            assert.equal(rows.length, 1, `${tall}줄`);

            const sent: { id: number }[] = [];
            const eyes = new RemoteEyes((message) => sent.push(message as { id: number }));
            const result = eyes.lines();
            eyes.receive({ action: "answer", id: sent[0]!.id, value: rows });
            assert.deepEqual(await result, rows);
            assert.ok(Math.abs(rows[0]!.y - (top + tall / 2)) <= 0.5);
            eyes.disconnect();
        }
    }
});
