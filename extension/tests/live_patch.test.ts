import test from "node:test";
import assert from "node:assert/strict";
import {
    ACTIONS,
    BOOLEAN_SETTINGS,
    DEFAULT_TURN_SETTINGS,
    LIMITS,
    NONE,
    is_ware
} from "../src/core/turn_settings.ts";
import type {
    NumberSetting,
    TurnSettings
} from "../src/core/turn_settings.ts";
import { place_blocked } from "../src/core/hunt_loop.ts";
import { range_message } from "../src/ext/hunt_settings.ts";
import {
    check_live_patch,
    setting_timing
} from "../src/ext/live_patch.ts";

function current(overrides: Partial<TurnSettings> = {}): TurnSettings {
    return { ...DEFAULT_TURN_SETTINGS, ...overrides };
}

function rejected(
    patch: unknown,
    hunting = false,
    now = current()
): void {
    const before = { ...now };
    const checked = check_live_patch(now, patch, hunting);

    assert.notEqual(checked.error, null);
    assert.deepEqual(checked.settings, before);
    assert.deepEqual(now, before);
}

test("변경한 값만 합치고 원본과 나머지 최신 설정은 보존한다", () => {
    const now = current({
        last_level: 67,
        stop_at: 123456,
        stop_on: true,
        other_place: 3,
        buff_gap_ms: 3400,
        talk_tab: "F3"
    });
    const before = { ...now };
    const patch = {
        hp_return: 80,
        hp_tele_on: false,
        tele_magic: true,
        stop_min: 120
    };
    const checked = check_live_patch(now, patch, false);

    assert.equal(checked.error, null);
    assert.notEqual(checked.settings, now);
    assert.deepEqual(checked.settings, { ...before, ...patch });
    assert.deepEqual(now, before);
});

test("이동 방법과 두 사냥터를 한 번에 저장한다", () => {
    const now = current({ place: 1, other_place: 3 });
    const checked = check_live_patch(now, {
        route: "PC",
        place: 3,
        other_place: 1
    }, true);

    assert.equal(checked.error, null);
    assert.equal(checked.settings.route, "PC");
    assert.equal(checked.settings.place, 3);
    assert.equal(checked.settings.other_place, 1);

    const route_only = check_live_patch(now, { route: "PC" }, false);

    assert.deepEqual(route_only.settings, { ...now, route: "PC" });
});

test("빈 값과 일반 객체가 아닌 변경 요청을 거부한다", () => {
    for (const patch of [
        undefined, null, true, 1, "hp_return", [], {}, new Date(),
        new Map(), Object.create({ hp_return: 60 }),
        { [Symbol("unknown")]: 1 },
        Object.defineProperty({}, "hp_return", { value: 40 }),
        Object.defineProperty({}, "hp_return", {
            enumerable: true,
            get: () => 40
        })
    ]) {
        rejected(patch);
    }
});

test("알 수 없는 키가 섞이면 변경 전체를 거부한다", () => {
    for (const key of [
        "unknown", "last_level", "stop_at", "keys_version",
        "constructor", "toString", "__proto__", "tab"
    ]) {
        rejected({ hp_return: 80, [key]: 1 });
    }
});

test("파란물약 외 모든 단축키와 탭 변경을 거부한다", () => {
    for (const action of ACTIONS) {
        // 창고 물약 칸은 창고 설정에서 바꾼다.
        if (action === "potion" || is_ware(action)) {
            continue;
        }

        rejected({ [action]: "F5" });
        rejected({ [`${action}_tab`]: "F3" });
        rejected({ hp_return: 60, [action]: "F5" }, true);
    }
});

test("파란물약 단축키와 탭은 허용된 값만 저장한다", () => {
    for (const potion of [NONE, "F5", "F9", "F12"]) {
        for (const potion_tab of ["F1", "F2", "F3"]) {
            const checked = check_live_patch(
                current(),
                { potion, potion_tab },
                false
            );

            assert.equal(checked.error, null);
            assert.equal(checked.settings.potion, potion);
            assert.equal(checked.settings.potion_tab, potion_tab);
        }
    }

    for (const potion of ["F4", "F13", "Alt+G", "f5", "", 5, null]) {
        rejected({ potion });
    }

    for (const potion_tab of ["F4", "f1", 1, null, undefined]) {
        rejected({ potion_tab });
    }
});

test("모든 참거짓 설정은 boolean만 허용한다", () => {
    for (const key of BOOLEAN_SETTINGS) {
        for (const value of [true, false]) {
            const checked = check_live_patch(current(), { [key]: value }, false);

            assert.equal(checked.error, null, key);
            assert.equal(checked.settings[key], value, key);
        }

        for (const value of [0, 1, "true", "false", null, undefined]) {
            rejected({ [key]: value });
        }
    }
});

test("숫자는 모든 허용 범위의 양 끝을 포함하고 잘못된 값은 거부한다", () => {
    for (const key of Object.keys(LIMITS) as NumberSetting[]) {
        if (key === "last_level" || key === "stop_at") {
            continue;
        }

        const [min, max] = LIMITS[key];
        const now = current({ mp_return: 0, mp_full: 100 });

        for (const value of [min, max]) {
            const checked = check_live_patch(now, { [key]: value }, false);

            assert.equal(checked.error, null, key);
            assert.equal(checked.settings[key], value, key);
        }

        for (const value of [
            min - 1, max + 1, min + 0.5, NaN, Infinity,
            -Infinity, String(min), null, undefined, true
        ]) {
            const checked = check_live_patch(now, { [key]: value }, false);

            assert.equal(checked.error, range_message(key), key);
            assert.deepEqual(checked.settings, now);
        }
    }
});

test("예약 종료는 10분 단위만 허용한다", () => {
    for (const stop_min of [11, 15, 61, 1439]) {
        const checked = check_live_patch(current(), { stop_min }, false);

        assert.equal(checked.error, "예약 종료는 10분 단위로 입력해 주세요.");
    }

    for (const stop_min of [10, 60, 1440]) {
        assert.equal(
            check_live_patch(current(), { stop_min }, false).error,
            null
        );
    }
});

test("이동 방법은 SCROLL과 PC만 허용한다", () => {
    for (const route of ["SCROLL", "PC"]) {
        const checked = check_live_patch(current(), { route }, false);

        assert.equal(checked.error, null);
        assert.equal(checked.settings.route, route);
    }

    for (const route of ["scroll", "", "OTHER", 0, null, undefined]) {
        rejected({ route });
    }
});

test("MP 귀환과 회복 목표는 합친 최종값으로 확인한다", () => {
    for (const hunting of [false, true]) {
        const now = current({ route: "PC", mp_return: 60, mp_full: 80 });

        rejected({ mp_return: 80 }, hunting, now);
        rejected({ mp_full: 60 }, hunting, now);
        rejected({ mp_return: 81, mp_full: 80 }, hunting, now);

        const checked = check_live_patch(
            now,
            { mp_return: 85, mp_full: 90 },
            hunting
        );

        assert.equal(checked.error, null);
        assert.equal(checked.settings.mp_return, 85);
        assert.equal(checked.settings.mp_full, 90);
    }
});

test("정지 중에는 기존 단축키 중복이 다른 설정 저장을 막지 않는다", () => {
    const now = current({ talk: "F6", talk_tab: "F2" });
    const checked = check_live_patch(now, { hp_return: 60 }, false);

    assert.equal(checked.error, null);
    assert.equal(checked.settings.hp_return, 60);
    assert.equal(checked.settings.talk, "F6");
    rejected({ hp_return: 60 }, true, now);
});

test("사냥 중에는 새로 활성화한 단축키 중복도 거부한다", () => {
    const now = current({
        route: "PC",
        potion_on: false,
        potion: "F8",
        potion_tab: "F2"
    });

    rejected({ potion_on: true }, true, now);

    const checked = check_live_patch(now, {
        potion_on: true,
        potion: "F5",
        potion_tab: "F3"
    }, true);

    assert.equal(checked.error, null);
});

test("사냥 중에만 PC 이동에 필요한 두루마리 설정을 확인한다", () => {
    const now = current({ talk: NONE });

    assert.equal(check_live_patch(now, { route: "PC" }, false).error, null);
    rejected({ route: "PC" }, true, now);
});

test("사냥 중 축순 이동은 최신 레벨로 사냥터 제한을 확인한다", () => {
    let blocked: { place: number; level: number } | null = null;

    for (let level = 0; level <= 200 && blocked === null; level++) {
        for (let place = 0; place <= 4; place++) {
            if (place_blocked(place, level)) {
                blocked = { place, level };
                break;
            }
        }
    }

    assert.ok(blocked);

    const now = current({
        route: "SCROLL",
        last_level: blocked.level
    });
    const patch = { place: blocked.place };
    const checked = check_live_patch(now, patch, true);

    assert.equal(checked.error, "선택할 수 없는 사냥터예요");
    assert.deepEqual(checked.settings, now);
    assert.equal(check_live_patch(now, patch, false).error, null);
    assert.equal(
        check_live_patch(now, { ...patch, route: "PC" }, true).error,
        null
    );

    const existing = current({ ...now, ...patch });

    assert.equal(check_live_patch(existing, { hp_return: 80 }, true).error, null);
});

test("모든 설정의 적용 시점이 약속과 일치한다", () => {
    const depart = new Set<keyof TurnSettings>([
        "route", "place", "other_place", "tele_magic",
        "eat_meat", "buy_scroll", "scroll_min", "scroll_keep",
        "buy_tele", "tele_min", "tele_keep",
        "buy_home", "home_min", "home_keep",
        "home_clan", "sell_nalppa", "sell_mamul",
        "potion_on", "mp_full", "rest_max_min",
        "refill_on", "refill_hp", "buy_arrow", "arrow_less", "arrow_keep",
        "party_on", "party_wait_sec", "new_year_on", "buy_red", "red_min", "red_keep",
        "ware1_on", "ware1_item", "ware1_less", "ware1_keep", "ware2_on", "ware2_item",
        "ware2_less", "ware2_keep", "scroll_ware", "debuff_wait_min"
    ]);
    const start = new Set<keyof TurnSettings>([
        "potion", "potion_tab", "ware1", "ware1_tab", "ware2", "ware2_tab"
    ]);
    const keys = Object.keys(DEFAULT_TURN_SETTINGS) as (keyof TurnSettings)[];

    for (const key of keys) {
        const expected = start.has(key)
            ? "start"
            : depart.has(key) ? "depart" : "now";

        assert.equal(setting_timing(key), expected, key);
    }
});

test("사냥 중 레벨이 올라 지금 사냥터가 막혀도 HP 기준은 바꾼다", () => {
    const now = { ...DEFAULT_TURN_SETTINGS, place: 0, last_level: 200 };

    assert.equal(check_live_patch(now, { hp_return: 50 }, true).error, null);
    assert.notEqual(check_live_patch(now, { place: 0 }, true).error, null);
    assert.equal(check_live_patch(now, { place: 1 }, true).error, null);
});
