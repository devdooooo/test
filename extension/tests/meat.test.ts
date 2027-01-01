import test from "node:test";
import assert from "node:assert/strict";
import { meat_icon, tooltip } from "../src/core/meat_reading.ts";
import { PixelFont } from "../src/core/font.ts";
import { readFileSync } from "node:fs";
import { Meat } from "../src/core/meat.ts";
import type { MeatView } from "../src/core/meat_reading.ts";
import { to_profile, from_shared } from "../src/core/profile_share.ts";
import { read_profiles, apply_profile } from "../src/core/profile.ts";
import { DEFAULT_TURN_SETTINGS } from "../src/core/turn_settings.ts";

function fixture() {
    const p = { x: 1270, y: 422 };
    const s = {
        pct: 99 as number | null, sequence: 0, buys: 0, bag: false, left: 19,
        chosen: false, doubles: 0, stale: false, stuck: false, other: false,
        changed: false, unsure: false, stop: false, time: 0, last: -1000,
        logs: [] as string[]
    };
    const meat = new Meat();
    const io = {
        shop: {
            buy: async (goods: string, n: number) => {
                assert.equal(goods, "meat");
                assert.equal(n, 19);
                s.buys++;
                return { result: s.unsure ? "UNSURE" as const : "OK" as const, actual: 19, mode: 0 };
            },
            close: async () => {}
        },
        view: async (): Promise<MeatView> => ({
            sequence: ++s.sequence, pct: s.pct, row: null, bag: s.bag, scroll: null,
            items: s.left && !s.changed ? [p] : [],
            label: s.chosen || s.stale,
            count: s.stale ? 19 : s.chosen && !s.other ? s.left : 0
        }),
        pause: async (ms: number) => {
            if (s.stop) throw new Error("정지");
            s.time += ms;
        },
        key: async (key: string) => { assert.equal(key, "Tab"); s.bag = !s.bag; },
        click: async (point: typeof p, times?: number) => {
            if (point.x !== p.x) return;
            assert.ok(s.time - s.last >= 600);
            s.last = s.time;
            if (times !== 2) { s.chosen = true; return; }
            assert.ok(s.chosen && !s.other && !s.changed);
            s.doubles++;
            s.chosen = false;
            if (!s.stuck) s.left--;
            if (!s.left) s.pct = 100;
        },
        log: (m: string) => s.logs.push(m)
    };
    return { s, io, run: () => meat.run(io) };
}

for (const pct of [100, 99, null]) {
    test("배고픔 " + pct + " · 99%만 19개 구매하고 19회 사용", async () => {
        const { s, run } = fixture();
        s.pct = pct;
        await run();
        assert.equal(s.buys, pct === 99 ? 1 : 0);
        assert.equal(s.doubles, pct === 99 ? 19 : 0);
        assert.equal(s.bag, false);
    });
}

for (const [name, expected] of [["other",0], ["stale",0], ["stuck",2], ["unsure",19]] as const) {
    test("후보와 재확인 " + name, async () => {
        const { s, run } = fixture();
        s[name] = true;
        await run();
        assert.equal(s.buys, 1);
        assert.equal(s.doubles, expected);
    });
}

test("첫 사용 후 밀려온 물건을 더블클릭하지 않는다", async () => {
    const { s, io, run } = fixture();
    const view = io.view;
    io.view = async () => {
        s.changed = s.doubles === 1;
        return view();
    };
    await run();
    assert.equal(s.doubles, 1);
});

test("실패 두 번 뒤에는 구매하지 않는다", async () => {
    const { s, run } = fixture();
    s.other = true;
    for (let i = 0; i < 3; i++) await run();
    assert.equal(s.buys, 2);
});

test("정지 예외를 전달하고 더블클릭하지 않는다", async () => {
    const { s, run } = fixture();
    s.stop = true;
    await assert.rejects(run(), /정지/);
    assert.equal(s.doubles, 0);
});

test("공유 코드는 boolean, 옛 공유와 로컬 프로필은 현재 값 유지", () => {
    const now = { ...DEFAULT_TURN_SETTINGS, eat_meat: true };
    assert.equal(to_profile(now).shared.eatMeat, true);
    assert.equal(to_profile(DEFAULT_TURN_SETTINGS).shared.eatMeat, false);
    assert.equal(from_shared(now, {}).settings.eat_meat, true);
    assert.equal(from_shared(now, { eatMeat: false }).settings.eat_meat, false);
    const { eat_meat, ...old } = DEFAULT_TURN_SETTINGS;
    const [profile] = read_profiles([{ id: 1, name: "이전", saved_at: 1, settings: old }]);
    assert.equal(apply_profile(now, profile!).eat_meat, true);
});

const font = PixelFont.load(readFileSync(new URL("../static/reader/pixelfont.pgm", import.meta.url)));

test("이름표 양 끝에 다른 글자가 붙으면 거른다", () => {
    const px = new Uint32Array(330 * 595);
    const glyph = (left: number) => {
        for (const [ax,ay,bx,by] of [
            [7,4,19,4], [19,4,19,14], [11,12,11,20], [3,20,20,20],
            [27,5,35,5], [35,5,34,12], [34,12,26,18], [41,2,41,21]
        ]) {
            for (let i = 0; i <= 24; i++) {
                const x = Math.round(ax+(bx-ax)*i/24);
                const y = Math.round(ay+(by-ay)*i/24);
                px[(100+y)*330+left+x] = 0xffe697;
            }
        }
    };
    glyph(132);
    assert.equal(tooltip(() => px, font), 1);
    glyph(82);
    assert.equal(tooltip(() => px, font), 0);
    px.fill(0);
    glyph(104);
    glyph(161);
    assert.equal(tooltip(() => px, font), 0);
});

test("갈색만 비슷하고 뼈가 없는 그림은 거른다", () => {
    assert.equal(meat_icon(() => new Uint32Array(60*54).fill(0xa16530), { x: 50, y: 50 }), false);
});

test("두 장의 %가 다르거나 같은 화면이면 시작하지 않는다", async () => {
    for (const same of [false,true]) {
        const { s, io, run } = fixture();
        const view = io.view;
        io.view = async () => ({ ...await view(), sequence: same ? 1 : s.sequence, pct: same ? 99 : 98+s.sequence });
        await run();
        assert.equal(s.buys, 0);
    }
});

test("다 먹고도 수치가 그대로면 다음 판에 사지 않는다", async () => {
    const { s, io, run } = fixture();
    const view = io.view;
    io.view = async () => ({ ...await view(), pct: 99 });
    await run();
    await run();
    assert.equal(s.buys, 1);
});

test("가방 맨 위로 이동하고 아래 페이지의 고기를 찾는다", async () => {
    const { s, io, run } = fixture();
    const pages: number[] = [];
    let page = 1;
    const view = io.view, click = io.click;
    io.view = async () => ({
        ...await view(), scroll: 100 + page * 40,
        items: page === 2 && s.left ? [{ x: 1270, y: 422 }] : []
    });
    io.click = async (p, times) => {
        if (p.x !== 1411) return click(p, times);
        page = Math.min(2, Math.max(0, page+(p.y<300 ? -1 : 1)));
        pages.push(page);
    };
    await run();
    assert.deepEqual(pages, [0,0,1,2]);
    assert.equal(s.doubles, 19);
});

test("배고픔을 못 읽은 판은 실패로 세지 않고 다음 판에 다시 본다", async () => {
    const { s, run } = fixture();
    s.pct = null;
    for (let i = 0; i < 3; i++) await run();
    assert.equal(s.buys, 0);
    s.pct = 99;
    await run();
    assert.equal(s.buys, 1);
    assert.equal(s.doubles, 19);
});
