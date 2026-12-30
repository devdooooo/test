import test from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { gunzipSync } from "node:zlib";
import { CORNER_X, CORNER_Y, portal_corner } from "../src/core/portal_corner.ts";
import { finish } from "../src/core/match.ts";
import { pgm } from "../src/core/pixels.ts";
import type { Raster } from "../src/core/pixels.ts";
import type { Point } from "../src/core/ports.ts";
import { SceneReader } from "../src/core/scene.ts";
import type { SceneAssets } from "../src/core/scene.ts";

const W = 196;
const H = 252;
const CLEAN = pgm(readFileSync(new URL(
    "../static/reader/tpl/portal_clean.pgm", import.meta.url
)));
const BL = { x: -CORNER_X, y: CORNER_Y };
const BR = { x: CORNER_X, y: CORNER_Y };
const TL = { x: -CORNER_X, y: -CORNER_Y };
const TR = { x: CORNER_X, y: -CORNER_Y };
const ALL = [BL, BR, TL, TR];

function corner(v: Uint8Array, tried: Point[] = [], shut: Point[] = [], clean: typeof CLEAN | null = CLEAN) {
    return portal_corner({ w: W, h: H, v }, clean, tried, (x, y) =>
        !shut.some((point) => point.x === x - W / 2 && point.y === y - H / 2));
}

function scene(dark: number, spots: Point[] = []): Uint8Array {
    const v = Uint8Array.from(CLEAN.v, (value) => Math.max(0, value - dark));

    for (const spot of spots) {
        for (let y = -40; y <= 40; y++) {
            for (let x = -20; x <= 20; x++) {
                const px = W / 2 + spot.x + x;
                const py = H / 2 + spot.y + y;

                if (px >= 0 && px < W && py >= 0 && py < H) {
                    v[py * W + px] = 240 - dark;
                }
            }
        }
    }

    return v;
}

test("하얀 몬스터가 있는 모서리는 낮과 밤 모두 고르지 않는다", () => {
    assert.equal(CLEAN.v.length, W * H);

    for (const dark of [0, 70]) {
        for (const free of ALL) {
            assert.deepEqual(corner(scene(dark, ALL.filter((point) => point !== free))), free);
        }
    }
});

test("안 열리면 대각선 반대쪽, 다 막혔으면 예전 방식으로 넘긴다", () => {
    const v = scene(0);
    assert.deepEqual(corner(v, [BL]), TR);
    assert.deepEqual(corner(v, [BR]), TL);
    assert.deepEqual(corner(v, [BL, TR], [TL]), BR);
    assert.equal(corner(v, [BL, TR, BR], [TL]), null);
    assert.equal(corner(v, [], ALL), null);
    assert.deepEqual(corner(v, [], [BL], null), BR);
});

test("폰 앱과 같은 시험 장면에서 같은 모서리를 고른다", () => {
    const bytes = gunzipSync(readFileSync(new URL("data/portal_corner.gz", import.meta.url)));
    const size = 2 + W * H;
    assert.ok(bytes.length >= size * 4 && bytes.length % size === 0);

    for (let p = 0; p < bytes.length; p += size) {
        const shut = ALL.filter((_, i) => (bytes[p]! >> i & 1) === 0);
        assert.deepEqual(corner(bytes.subarray(p + 2, p + size), [], shut), ALL[bytes[p + 1]!]);
    }
});

test("화면 판독이 모서리를 먼저 누르고 막히면 다른 곳을 누른다", () => {
    const names = readFileSync(new URL("./scene.test.ts", import.meta.url), "utf8")
        .match(/const NAMES = \[([\s\S]*?)\]/)![1]!.match(/[a-z_0-9]+/g)!;
    const color = ["shadow_hdr", "equip1", "equip2", "zone_safe", "zone_combat_c"];
    const assets = Object.fromEntries([...names, "portal_clean"].map((name) => [
        name, readFileSync(new URL(`../static/reader/tpl/${name}.${color.includes(name) ? "ppm" : "pgm"}`, import.meta.url))
    ])) as SceneAssets;
    const label = { x: 700, y: 220 };
    const middle = { x: label.x + 81, y: label.y + 188 };

    function look(blocked: Point[], avoid: Point[] = []) {
        const image = { width: 1440, height: 1080, channels: 4 as const, data: new Uint8Array(1440 * 1080 * 4).fill(90) } satisfies Raster;
        const put = (x: number, y: number, value: number) => image.data.fill(value, (y * 1440 + x) * 4, (y * 1440 + x) * 4 + 3);

        for (const [name, dx, dy] of [["lbl_a", 0, 0], ["lbl_b", 96, 0]] as const) {
            const tpl = pgm(assets[name]);
            tpl.v.forEach((value, i) => put(label.x + dx + i % tpl.w, label.y + dy + Math.floor(i / tpl.w), value));
        }

        CLEAN.v.forEach((value, i) => put(middle.x - 98 + i % W, middle.y - 126 + Math.floor(i / W), value));

        for (const spot of blocked) {
            for (let y = -15; y <= 15; y++) {
                for (let x = -15; x <= 15; x++) put(middle.x + spot.x + x, middle.y + spot.y + y, 10);
            }
        }

        const view = finish(new SceneReader(assets).portal(image, 1000, false, avoid));
        assert.ok(view?.pick && view.clear);
        assert.ok(view.pick.free >= 10);
        return { x: view.pick.x - view.label.x - 81, y: view.pick.y - view.label.y - 188 };
    }

    const first = look([]);
    assert.ok(ALL.some((point) => point.x === first.x && point.y === first.y));
    assert.deepEqual(look([BL, TL, TR]), BR);
    assert.deepEqual(look([], [{ x: BR.x + 81, y: BR.y + 188 }]), TL);
    const inside = look(ALL);
    assert.ok(!ALL.some((point) => point.x === inside.x && point.y === inside.y));
});
