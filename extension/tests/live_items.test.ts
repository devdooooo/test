import test from "node:test";
import assert from "node:assert/strict";

import {
    DEFAULT_TURN_SETTINGS,
    NONE
} from "../src/core/turn_settings.ts";
import type { TurnSettings } from "../src/core/turn_settings.ts";
import {
    LIVE_GROUPS,
    live_blocked_item,
    live_buy_hint,
    live_display_name,
    live_items,
    live_timing
} from "../src/core/live_items.ts";
import type { LiveItem } from "../src/core/live_items.ts";

function item(id: string): LiveItem {
    const found = live_items().find((value) => value.id === id);

    assert.ok(found, id);

    return found;
}

test("폰 퀵 설정의 순서와 묶음을 따른다", () => {
    assert.deepEqual(Object.values(LIVE_GROUPS).map((group) => group.title), [
        "요정 ATS", "사냥터", "사냥 시간", "구매", "위험", "회복", "기타"
    ]);

    const items = live_items();

    assert.deepEqual(items.map((value) => value.id), [
        "hp_return", "hp_tele_on", "tele_hp", "tele_drop",
        "loop_on", "loop_min", "stop_on", "stop_min", "mp_return",
        "tele_idle_sec", "tele_max_sec", "soul_hp", "heal_hp", "arrow_min",
        "route", "pc_place", "portal_place",
        "mp_full", "potion_on", "sell_nalppa",
        "buy_scroll", "scroll_min", "scroll_keep",
        "buy_tele", "tele_min", "tele_keep",
        "buy_home", "home_min", "home_keep"
    ]);

    assert.equal(new Set(items.map((value) => value.id)).size, items.length);
    assert.equal(items.some((value) => value.name.includes("공격 알림")), false);
});

test("적용 때와 0일 때 표시가 맞는다", () => {
    assert.equal(live_timing(item("hp_return")), "바로");
    assert.equal(live_timing(item("route")), "다음 이동부터");
    assert.equal(live_timing(item("buy_scroll")), "다음 구매부터");
    assert.equal(live_timing(item("potion_on")), "다음 출발");
    assert.equal(live_timing(item("sell_nalppa")), "다음 판매");
    assert.equal(live_display_name(item("mp_full")), "출발 MP (다음 출발)");
    assert.equal(item("tele_drop").zero_off, true);
    assert.equal(item("tele_max_sec").zero_off, true);
    assert.equal(item("hp_return").zero_off, false);
});

test("시간마다 귀환을 켜면 사냥 시간이 보인다", () => {
    const s = { ...DEFAULT_TURN_SETTINGS };

    assert.equal(item("loop_min").visible(s), false);

    item("loop_on").set(s, 1);

    assert.equal(s.loop_on, true);
    assert.equal(item("loop_min").visible(s), true);

    item("loop_min").set(s, 700);
    assert.equal(s.loop_min, 600);

    item("loop_min").set(s, -1);
    assert.equal(s.loop_min, 1);

    item("loop_min").set(s, NaN);
    assert.equal(s.loop_min, 1);
});

test("사냥터는 이동 방법별로 보이고 일반 땅만 레벨을 검사한다", () => {
    const s: TurnSettings = {
        ...DEFAULT_TURN_SETTINGS,
        place: 1,
        other_place: 3,
        last_level: 50
    };

    const portal = item("portal_place");
    const pc = item("pc_place");

    assert.equal(portal.visible(s), true);
    assert.equal(pc.visible(s), false);
    assert.equal(portal.blocked(s, 0), true);
    assert.equal(pc.blocked(s, 0), false);

    portal.set(s, 0);
    assert.equal(s.place, 1);

    item("route").set(s, 1);

    assert.equal(s.route, "PC");
    assert.equal(s.place, 3);
    assert.equal(pc.visible(s), true);
    assert.equal(portal.visible(s), false);

    pc.set(s, 0);
    assert.equal(s.place, 0);

    item("route").set(s, 0);
    assert.equal(s.place, 1);
});

test("이동 방법만 바꿔도 새로 보이는 사냥터를 검사한다", () => {
    const original: TurnSettings = {
        ...DEFAULT_TURN_SETTINGS,
        route: "PC",
        last_level: 50,
        place: 2,
        other_place: 0
    };

    const draft = { ...original };

    item("route").set(draft, 0);

    assert.equal(
        live_blocked_item(original, draft)?.id,
        "portal_place"
    );

    item("portal_place").set(draft, 1);

    assert.equal(live_blocked_item(original, draft), null);
});

test("파란물약 단축키를 지정하면 안내가 사라진다", () => {
    const s = { ...DEFAULT_TURN_SETTINGS, potion: NONE };
    const potion = item("potion_on");

    assert.equal(potion.hint(s), "단축키에서 파란물약 칸을 정해 주세요");

    s.potion = "F10";

    assert.equal(potion.hint(s), null);
});

test("구매 기준은 자동으로 고치지 않고 안내만 한다", () => {
    const s = { ...DEFAULT_TURN_SETTINGS };
    const keep = item("scroll_keep");

    assert.equal(keep.step, 5);
    assert.equal(keep.max, 9999);
    assert.equal(item("tele_keep").max, 999);
    assert.equal(item("home_keep").max, 999);

    s.scroll_min = 0;

    assert.equal(keep.hint(s), "구매 기준이 0이면 구매하지 않아요.");

    s.scroll_min = 120;

    assert.equal(keep.hint(s), "120개 이상 채우도록 정해 주세요.");
    assert.equal(s.scroll_keep, 100);

    s.buy_scroll = false;

    assert.equal(keep.visible(s), false);
    assert.equal(keep.hint(s), null);
    assert.equal(live_buy_hint(10, 10), null);
    assert.equal(live_buy_hint(0, 10, 20), "20개 이상 채우도록 정해 주세요.");
});

test("순간이동 마법이면 주문서 수량을 숨긴다", () => {
    const s = { ...DEFAULT_TURN_SETTINGS };

    assert.equal(item("tele_min").visible(s), false);
    assert.equal(item("tele_keep").visible(s), false);

    assert.equal(
        live_items(s).find((value) => value.id === "buy_tele")?.name,
        "순간이동 (마법) 자동 구매"
    );

    s.tele_magic = false;

    assert.equal(item("tele_min").visible(s), true);
    assert.equal(item("tele_keep").visible(s), true);

    assert.equal(
        live_items(s).find((value) => value.id === "buy_tele")?.name,
        "순간이동 자동 구매"
    );

    s.buy_tele = false;

    assert.equal(item("tele_min").visible(s), false);
});
