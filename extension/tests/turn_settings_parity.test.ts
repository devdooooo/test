import test from "node:test";
import assert from "node:assert/strict";

import {
    ACTIONS,
    BOOLEAN_SETTINGS,
    DEFAULT_TURN_SETTINGS,
    LABELS,
    LIMITS,
    NONE,
    action_enabled,
    allowed_turn_key,
    check_turn_settings,
    route_place,
    set_route_place,
    set_turn_route
} from "../src/core/turn_settings.ts";
import type {
    NumberSetting,
    TurnSettings
} from "../src/core/turn_settings.ts";
import {
    read_hunt_settings,
    validate_hunt_settings
} from "../src/ext/hunt_settings.ts";

test("새 단축키 기본값과 이름표가 맞는다", () => {
    const s = DEFAULT_TURN_SETTINGS;

    const actions = ACTIONS.slice(-15, -10);

    assert.deepEqual(ACTIONS.slice(-10), [
        "soul", "heal", "arrow", "red", "whet", "party", "gheal", "remove", "ware1", "ware2"
    ]);
    assert.deepEqual(actions, [
        "buff1", "buff2", "buff3", "potion", "undead"
    ]);

    assert.deepEqual(actions.map((id) => LABELS[id]), [
        "버프 1", "버프 2", "버프 3", "파란물약", "턴 언데드"
    ]);

    assert.deepEqual(
        [s.buff1, s.buff2, s.buff3, s.potion, s.undead],
        [NONE, NONE, NONE, NONE, "F5"]
    );

    assert.equal(s.potion_tab, "F3");
    assert.equal(s.undead_tab, "F2");

    for (const action of ACTIONS.slice(-10)) {
        // 화살 칸은 폰처럼 늘 정해 둔다.
        assert.equal(allowed_turn_key(action, NONE), action !== "arrow");
        assert.equal(allowed_turn_key(action, "F5"), true);
        assert.equal(allowed_turn_key(action, "F4"), false);
        assert.equal(allowed_turn_key(action, "Alt+G"), false);
    }
});

test("새 기능 기본값이 맞는다", () => {
    const s = DEFAULT_TURN_SETTINGS;
    assert.equal(s.tele_max_sec, 0);
    assert.equal(read_hunt_settings({}).settings.tele_max_sec, 0);
    assert.equal(read_hunt_settings({ tele_max_sec: 15 }).settings.tele_max_sec, 15);

    assert.deepEqual(BOOLEAN_SETTINGS.map((name) => s[name]), [
        false, false, true, true, false, true,
        false, true, false, true, true, false,
        false, true, false,
        false, false, false, false, false, false, false,
        false, false,
        false, false, false, false, false, false, false, false
    ]);

    assert.deepEqual([
        s.loop_min, s.stop_min, s.stop_at, s.death_wait_min,
        s.scroll_min, s.scroll_keep,
        s.tele_min, s.tele_keep,
        s.home_min, s.home_keep,
        s.undead_spin_ms, s.buff_gap_ms,
        s.talk_wait_ms, s.last_level, s.turns
    ], [
        20, 60, 0, 10, 1, 100, 20, 100, 5, 20,
        500, 1500, 3000, 0, 0
    ]);
});

test("꺼진 파란물약과 턴 언데드는 중복을 막지 않는다", () => {
    const raw = {
        ...DEFAULT_TURN_SETTINGS,
        potion: "F6",
        potion_tab: "F2",
        undead: "F6",
        undead_tab: "F2"
    };

    const result = check_turn_settings(raw);

    assert.equal(result.error, null);
    assert.equal(action_enabled(result.settings, "potion"), false);
    assert.equal(action_enabled(result.settings, "undead"), false);

    assert.match(
        check_turn_settings({ ...raw, potion_on: true }).error ?? "",
        /파란물약/
    );

    assert.match(
        check_turn_settings({ ...raw, undead_on: true }).error ?? "",
        /턴 언데드/
    );
});

test("버프 키는 같은 탭에서 중복을 검사한다", () => {
    const raw = {
        buff1: "F5",
        buff2: "F5",
        buff1_tab: "F1",
        buff2_tab: "F1"
    };

    assert.match(check_turn_settings(raw).error ?? "", /버프 1/);

    assert.equal(
        check_turn_settings({ ...raw, buff2_tab: "F3" }).error,
        null
    );
});

test("예전 공통 탭이 새 기능의 기본 탭을 바꾸지 않는다", () => {
    const { settings } = read_hunt_settings({ tab: "F1" });

    assert.equal(settings.scroll_tab, "F1");
    assert.equal(settings.potion_tab, "F3");
    assert.equal(settings.undead_tab, "F2");
});

test("예전 큰 턴 수는 무제한으로 읽고 새 입력은 거절한다", () => {
    for (const turns of [1000, 99999, Number.MAX_SAFE_INTEGER]) {
        assert.equal(read_hunt_settings({ turns }).settings.turns, 0);
        assert.notEqual(validate_hunt_settings({ turns }).error, null);
    }

    for (const turns of [0, 1, 999]) {
        assert.equal(validate_hunt_settings({ turns }).error, null);
        assert.equal(read_hunt_settings({ turns }).settings.turns, turns);
    }
});

test("저장한 예전 범위는 가까운 끝으로 맞춘다", () => {
    const { settings } = read_hunt_settings({
        hp_return: 100,
        mp_return: 100,
        mp_full: 110,
        move_hp: 0,
        tele_hp: 0,
        rest_max_min: 1440
    });

    assert.equal(settings.hp_return, 80);
    assert.equal(settings.mp_return, 90);
    assert.equal(settings.mp_full, 100);
    assert.equal(settings.move_hp, 10);
    assert.equal(settings.tele_hp, 1);
    assert.equal(settings.rest_max_min, 120);

    assert.equal(read_hunt_settings({ mp_full: 1 }).settings.mp_full, 50);
    assert.equal(read_hunt_settings({ move_hp: 100 }).settings.move_hp, 99);
    assert.equal(read_hunt_settings({ tele_hp: 100 }).settings.tele_hp, 95);
});

test("모든 숫자 설정의 위아래 경계를 검사한다", () => {
    for (const name of Object.keys(LIMITS) as NumberSetting[]) {
        const [min, max] = LIMITS[name];

        for (const value of [min, max]) {
            const result = validate_hunt_settings({
                ...DEFAULT_TURN_SETTINGS,
                [name]: value
            });

            assert.equal(result.error, null, `${name} ${value}`);
            assert.equal(result.settings[name], value);
        }

        for (const value of [min - 1, max + 1]) {
            const result = validate_hunt_settings({
                ...DEFAULT_TURN_SETTINGS,
                [name]: value
            });

            assert.notEqual(result.error, null, `${name} ${value}`);
        }
    }
});

test("숫자와 문자열을 섞은 저장값은 해당 항목만 기본값으로 읽는다", () => {
    const raw = {
        hp_return: 42,
        mp_return: "12",
        loop_min: "30분",
        scroll_keep: 250,
        buy_tele: "false",
        death_resume: 0,
        undead_spin_ms: 500.5,
        last_level: NaN,
        buff1: 5,
        potion_tab: 3,
        turns: Infinity
    };

    const { settings } = read_hunt_settings(raw);

    assert.equal(settings.hp_return, 42);
    assert.equal(settings.mp_return, 5);
    assert.equal(settings.loop_min, 20);
    assert.equal(settings.scroll_keep, 250);
    assert.equal(settings.buy_tele, true);
    assert.equal(settings.death_resume, true);
    assert.equal(settings.undead_spin_ms, 500);
    assert.equal(settings.last_level, 0);
    assert.equal(settings.buff1, NONE);
    assert.equal(settings.potion_tab, "F3");
    assert.equal(settings.turns, 0);
});

test("MP 귀환과 출발 목표가 겹치면 값을 보존하고 오류를 알린다", () => {
    const result = check_turn_settings({
        mp_return: 80,
        mp_full: 70
    });

    assert.match(result.error ?? "", /MP 회복 목표/);
    assert.equal(result.settings.mp_return, 80);
    assert.equal(result.settings.mp_full, 70);
});

test("일반과 PC방 사냥터를 각각 기억한다", () => {
    const settings: TurnSettings = { ...DEFAULT_TURN_SETTINGS };

    set_route_place(settings, "SCROLL", 2);
    set_route_place(settings, "PC", 4);

    assert.equal(settings.place, 2);
    assert.equal(route_place(settings, "PC"), 4);

    set_turn_route(settings, "PC");

    assert.equal(settings.place, 4);
    assert.equal(route_place(settings, "SCROLL"), 2);

    set_turn_route(settings, "SCROLL");

    assert.equal(settings.place, 2);
    assert.equal(settings.other_place, 4);
});

test("예전 사냥터 한 개는 양쪽 이동 방법에 이어 쓴다", () => {
    const { settings } = read_hunt_settings({
        route: "PC",
        place: 3
    });

    assert.equal(route_place(settings, "PC"), 3);
    assert.equal(route_place(settings, "SCROLL"), 3);
});
