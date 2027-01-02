import test from "node:test";
import assert from "node:assert/strict";
import { add_attack, attack_summary } from "../src/core/attack_report.ts";
import type { Attack, DebuffHit } from "../src/core/attack_report.ts";
import { DebuffTrack, DebuffWatch, SoulCheck } from "../src/core/debuff.ts";
import type { DebuffId, Hit, ImageName, Look } from "../src/core/eyes.ts";
import type { Point } from "../src/core/ports.ts";
import type { ShopIo } from "../src/core/shop.ts";
import { earth_party, new_year } from "../src/core/town_trip.ts";
import type { TripIo } from "../src/core/town_trip.ts";
import { Warehouse, my_find } from "../src/core/warehouse.ts";
import type { WarePick } from "../src/core/warehouse.ts";
import { Weapon } from "../src/core/weapon.ts";

function hit(left: number, top: number, yellow = false): Hit {
    return { left, top, x: left + 20, y: top + 10, width: 40, height: 20, score: 1, yellow };
}

function bag(damage: number, options: { dead?: boolean; stuck?: boolean } = {}) {
    const s = {
        time: 0, open: false, shown: false, aiming: false, damage, scroll: 400,
        weapon: [] as number[], tabs: 0, whets: 0, logs: [] as string[]
    };
    const weapon = new Weapon({
        eyes: {
            find: async () => s.open ? [hit(1030, 10)] : [],
            damage: async () => s.open && s.shown && s.damage > 0
                ? { label: true, value: s.damage } : { label: false, value: null },
            meat: async () => ({ scroll: s.scroll }) as never
        },
        now: () => s.time,
        pause: async (ms) => { s.time += ms; },
        key: async (name) => {
            assert.equal(name, "Tab");
            s.tabs++;
            if (!options.dead) s.open = !s.open;
            s.shown = false;
        },
        click: async (point: Point) => {
            if (point.x === 1411) s.scroll = Math.min(s.scroll, 110);
            else if (point.x === 1412) s.scroll = Math.max(100, s.scroll - 5);
            else if (point.y === 72) {
                s.weapon.push(s.time);
                s.shown = true;
                if (s.aiming && !options.stuck) s.damage--;
                s.aiming = false;
            }
        },
        status: () => undefined,
        log: (message) => { s.logs.push(message); }
    });

    return { s, weapon, whet: async () => { s.whets++; s.aiming = true; } };
}

test("무기는 인벤토리를 맨 위로 올려 한 번만 누르고 창을 닫는다", async () => {
    const { s, weapon } = bag(3);
    assert.equal(await weapon.check(), 3);
    assert.equal(s.scroll, 100);
    assert.equal(s.weapon.length, 1);
    assert.equal(s.open, false);
    assert.equal(weapon.opened, false);
    assert.equal(await bag(0).weapon.check(), 0);

    const dead = bag(3, { dead: true });
    assert.equal(await dead.weapon.check(), null);
    assert.equal(dead.s.weapon.length, 0);
});

test("숫돌은 손상이 없어질 때까지 쓰고 무기를 짧게 두 번 누르지 않는다", async () => {
    const { s, weapon, whet } = bag(3);
    assert.equal(await weapon.repair(3, whet), 0);
    assert.equal(s.whets, 3);
    assert.ok(s.weapon.every((at, i) => i === 0 || at - s.weapon[i - 1]! >= 1500));
    assert.equal(s.open, false);

    const stuck = bag(2, { stuck: true });
    assert.equal(await stuck.weapon.repair(2, stuck.whet), 2);
    assert.equal(stuck.s.whets, 3);
});

// 창고 한 곳. 목록은 물건마다 세로 69칸을 쓴다.
function store(items: [ImageName, number][], options: {
    typing?: boolean; closes?: boolean; top?: number; yellow?: boolean;
} = {}) {
    const s = {
        time: 0, view: "none" as "none" | "talk" | "list", scroll: 0, selected: -1,
        qty: items.map(() => 0), taken: 0, ok: 0, clicks: [] as Point[], logs: [] as string[]
    };
    const top = (i: number) => 60 + i * 69 - s.scroll;
    const visible = (i: number) => top(i) >= 40 && top(i) < 590;
    const look = () => ({
        at: s.time, sequence: s.time + 1, hp: 100, mp: 100, zone: "SAFE", zone_seen: true,
        town_combat: false, place: "OREN", other_place: false, ats: false, ats_time: false, black: 0
    }) as Look;
    const find = async (name: ImageName): Promise<Hit[]> => {
        if (s.view === "talk") {
            return name === "wh_title" ? [hit(20, 20)]
                : name === "wh_mine" ? [hit(40, 200)] : name === "wh_clan" ? [hit(40, 300)]
                : name === "wh_find" ? [hit(40, 252), hit(40, 352)] : [];
        }
        if (s.view !== "list") return [];
        if (name === "wh_ok") return [hit(270, 590)];
        if (name === "wh_cancel") return [hit(370, 590)];
        return items.flatMap(([id], i) => id === name && visible(i)
            ? [hit(101, top(i), options.yellow !== false)] : []);
    };
    const io: ShopIo = {
        eyes: {
            find,
            unit_price: async () => null,
            buy_total: async () => null,
            shop_qty: async (point) => {
                const i = items.findIndex((_, n) => top(n) + 49 === point.y);
                return i < 0 ? null : s.qty[i]!;
            },
            shop_list: async () => ({
                signature: new Uint8Array(64).fill(s.scroll), thumb_top: 80 + s.scroll / 4
            }) as never
        },
        read: async () => look(),
        pause: async (ms) => { s.time += ms; return look(); },
        now: () => s.time,
        click: async (point) => {
            s.clicks.push(point);
            if (point.x === 723 && point.y === 727) { s.view = "talk"; return; }
            if (s.view === "talk") {
                assert.ok(point.y < 300, "혈맹 창고를 눌렀다");
                s.view = "list";
                s.qty = items.map(() => 0);
                return;
            }
            if (s.view !== "list") return;
            if (point.x === 425) {
                s.scroll = Math.round((point.y - 60) / 494 * Math.max(0, items.length * 69 - 500));
            } else if (point.y > 585 && point.x < 320) {
                s.ok++;
                if (options.closes !== false) {
                    s.taken = s.qty.reduce((a, b) => a + b, 0);
                    s.view = "none";
                }
            } else if (point.y > 585) {
                s.view = "none";
            } else {
                const i = items.findIndex((_, n) => point.y >= top(n) && point.y < top(n) + 69);
                if (i < 0) return;
                if (point.x === 388) s.qty[i] = Math.min(items[i]![1], s.qty[i]! + 1);
                else if (point.x === 338) s.qty[i] = Math.max(0, s.qty[i]! - 1);
                else s.selected = i;
            }
        },
        key: async (name) => {
            if (options.typing === false || s.selected < 0) return;
            const i = s.selected;
            s.qty[i] = Math.min(items[i]![1], Number(`${s.qty[i] || ""}${name}`));
        },
        talk: async () => undefined,
        status: () => undefined,
        log: (message) => { s.logs.push(message); }
    };
    const ware = new Warehouse(io, {
        close: async () => { s.view = "none"; return true; },
        to_oren: async () => true, at_oren: async () => true, leave: () => undefined
    } as never);
    const pick = (image: WarePick["image"], need: number): WarePick =>
        ({ image, label: image, need, have: 0, tab: "F1", key: "F5" });

    return { s, ware, pick };
}

const MANY: [ImageName, number][] = [
    ...Array.from({ length: 12 }, () => ["bius_title", 1] as [ImageName, number]),
    ["wh_green2", 50], ["wh_brave", 7]
];

test("창고에서 두 물건을 한 번에 꺼내고 확인은 한 번만 누른다", async () => {
    for (const typing of [true, false]) {
        const { s, ware, pick } = store(MANY, { typing });
        const result = await ware.take([pick("wh_green2", 15), pick("wh_brave", 20)]);
        assert.equal(result.ok, true, s.logs.join("\n"));
        // 창고에 7개뿐이면 있는 만큼만 꺼낸다.
        assert.deepEqual(result.items.map((item) => item.took), [15, 7]);
        assert.equal(s.taken, 22);
        assert.equal(s.ok, 1);
    }
});

test("창고에 없거나 축복받지 않은 주문서면 확인을 누르지 않는다", async () => {
    const empty = store([["bius_title", 1]]);
    const none = await empty.ware.take([empty.pick("wh_devil", 5)]);
    assert.equal(none.items[0]!.found, false);
    assert.equal(empty.s.ok, 0);
    assert.equal(empty.s.view, "none");

    const plain = store([["row_tp", 50]], { yellow: false });
    assert.equal((await plain.ware.take([plain.pick("row_tp", 5)])).items[0]!.found, false);
    assert.equal(plain.s.ok, 0);
});

test("창고 창이 안 닫히면 다시 꺼내지 않는다", async () => {
    const { s, ware, pick } = store([["wh_green", 50]], { closes: false });
    const result = await ware.take([pick("wh_green", 5)]);
    assert.equal(result.ok, false);
    assert.equal(result.unsure, true);
    assert.equal(s.ok, 1);
});

test("개인 창고의 물건 찾기만 고른다", () => {
    const mine = [hit(40, 200)];
    assert.equal(my_find(mine, [hit(40, 300)], [hit(40, 252), hit(40, 352)])!.top, 252);
    assert.equal(my_find(mine, [hit(40, 230)], [hit(40, 252)]), null);
    assert.equal(my_find([], [hit(40, 300)], [hit(40, 352)]), null);
    assert.equal(my_find(mine, [], [hit(80, 252)]), null);
});

function trip(options: { travel?: boolean; join_at?: number; kick?: boolean } = {}) {
    const s = { time: 0, invites: 0, clicks: [] as Point[], logs: [] as string[], places: [] as string[] };
    const joined = () => s.invites >= (options.join_at ?? 1);
    let joined_at = 0;
    const io: TripIo = {
        eyes: {
            find: async (name) => {
                if (!joined()) return name === "party_join" ? [hit(100, 960)] : [];
                joined_at ||= s.time;
                if (name === "party_join") return [hit(100, 930), hit(100, 980)];
                if (name === "party_earth" && s.time > joined_at + 3000) return [hit(100, 1000)];
                return name === "party_left" && options.kick !== false && s.time > joined_at + 6000
                    ? [hit(100, 1010)] : [];
            }
        },
        shop: {
            to_event: async (place: string) => { s.places.push(place); return options.travel !== false; },
            close: async () => true
        } as never,
        now: () => s.time,
        pause: async (ms) => { s.time += ms; },
        click: async (point) => { s.clicks.push(point); },
        invite: async () => { s.invites++; },
        status: () => undefined,
        log: (message) => { s.logs.push(message); }
    };
    return { s, io };
}

test("어스는 파티에 들어온 뒤 강퇴될 때까지 기다리고, 안 되면 건너뛴다", async () => {
    const good = trip({ join_at: 2 });
    assert.equal(await earth_party(good.io, 30), true);
    assert.equal(good.s.invites, 2);
    assert.deepEqual(good.s.places, ["KENT"]);
    assert.match(good.s.logs.at(-1)!, /어스 받음 · 강퇴됨/);
    assert.ok(good.s.time < 20_000);

    const never = trip({ join_at: 9 });
    assert.equal(await earth_party(never.io, 30), false);
    assert.equal(never.s.invites, 3);

    const stay = trip({ kick: false });
    assert.equal(await earth_party(stay.io, 10), true);
    assert.match(stay.s.logs.at(-1)!, /10초 동안 강퇴 안 됨/);

    const lost = trip({ travel: false });
    assert.equal(await earth_party(lost.io, 30), false);
    assert.equal(lost.s.invites + lost.s.clicks.length, 0);
});

test("새해 버프는 기란에 도착했을 때만 깃발을 한 번 누른다", async () => {
    const good = trip();
    assert.equal(await new_year(good.io), true);
    assert.deepEqual(good.s.clicks, [{ x: 720, y: 240 }]);
    assert.deepEqual(good.s.places, ["GIRAN"]);
    const lost = trip({ travel: false });
    assert.equal(await new_year(lost.io), false);
    assert.equal(lost.s.clicks.length, 0);
});

test("디버프는 겹치지 않게 커스는 1초, 전체는 2초마다 본다", async () => {
    const asked: (DebuffId | "all")[] = [];
    let answer: DebuffId[] = [];
    const watch = new DebuffWatch(async (only) => { asked.push(only ?? "all"); return answer; });
    const settle = () => new Promise((resolve) => setImmediate(resolve));

    for (const t of [0, 500, 1000, 1500, 2000]) {
        assert.deepEqual(watch.poll(t), []);
        await settle();
    }

    assert.deepEqual(asked, ["all", "curse", "all"]);
    answer = ["curse"];
    watch.poll(3000);
    await settle();
    assert.deepEqual(watch.poll(3050), ["curse"]);
    assert.deepEqual(watch.poll(3060), []);
});

test("디버프 한 건은 결과까지 한 줄로 기록한다", () => {
    let now = 1_000_000;
    let book: unknown;
    const write = (row: DebuffHit) => { book = add_attack(book, { kind: "debuff", row }, now); };
    const track = new DebuffTrack(() => now, write);
    track.seen(["사일런스"], "상아탑", false);
    track.mark("tele");
    track.mark("remove");
    track.still(["사일런스", "디케이 포션"]);
    track.mark("stuck");
    track.mark("home");
    now += 20_000;
    track.mark("gone");
    now += 1000;
    track.seen(["사일런스"], "상아탑", false);

    const sum = attack_summary(book, 0);
    assert.equal(sum.debuffs.length, 2);
    assert.deepEqual(sum.debuffs[1]!.did, ["tele", "remove", "home", "stuck", "gone"]);
    assert.deepEqual(sum.debuff_counts, [
        { name: "사일런스", count: 2 }, { name: "디케이 포션", count: 1 }
    ]);
});

test("공격 리포트는 이어진 공격을 한 번으로 세고 소울은 뺀다", () => {
    const start = new Date(2027, 0, 2, 10, 5).getTime();
    let book: unknown = { attacks: [{ broken: true }, 3], hours: { x: 1 } };
    const add = (after: number, more: Partial<Attack>) => {
        const row = { at: start + after, why: "HP 급감", before: 90, hp: 60, home: false,
            place: "상아탑", pc: false, soul: false, ...more };
        book = add_attack(book, { kind: "attack", row }, row.at);
    };
    add(0, {});
    add(30_000, { home: true, hp: 30 });
    add(200_000, { pc: true });
    add(300_000, { soul: true, hp: 10 });
    book = add_attack(book, { kind: "time", from: start, to: start + 3_600_000 }, start + 3_600_000);

    const sum = attack_summary(book, start - 1);
    assert.deepEqual(sum.total, { groups: 2, tele: 2, home: 1, low: 30 });
    assert.equal(sum.souls, 1);
    assert.deepEqual(sum.places.map((row) => row.place), ["상아탑", "상아탑 · PC방"]);
    assert.equal(sum.peak, 10);
    // 30일이 지나면 지운다.
    assert.equal(attack_summary(add_attack(book, { kind: "time", from: 1, to: 2 }, start + 31 * 86_400_000), 0).log.length, 0);
});

test("소울 뒤 3초 안에 더 깎이면 공격으로 본다", () => {
    const safe = new SoulCheck(70, 0);
    assert.equal(safe.sample(1000, 72), null);
    assert.equal(safe.sample(3000, 70), true);
    const hurt = new SoulCheck(70, 0);
    assert.equal(hurt.sample(1000, 64), false);
});
