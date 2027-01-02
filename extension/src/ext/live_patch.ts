import {
    allowed_turn_key,
    BOOLEAN_SETTINGS,
    is_turn_tab,
    LIMITS,
    WARE_ACTIONS
} from "../core/turn_settings.ts";
import type {
    BooleanSetting,
    CheckedTurnSettings,
    NumberSetting,
    TurnSettings
} from "../core/turn_settings.ts";
import { place_blocked } from "../core/hunt_loop.ts";
import {
    range_message,
    validate_hunt_settings
} from "./hunt_settings.ts";

export type SettingTiming = "now" | "depart" | "start";

const DEPART_SETTINGS = new Set<keyof TurnSettings>([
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

// 사냥을 시작할 때 정해지는 창고 물약 칸
const START_KEYS = new Set<string>(WARE_ACTIONS.flatMap((action) => [action, `${action}_tab`]));

const BOOLEAN_KEYS = new Set<string>(BOOLEAN_SETTINGS);

export function setting_timing(key: keyof TurnSettings): SettingTiming {
    if (key === "potion" || key === "potion_tab" || START_KEYS.has(key)) {
        return "start";
    }

    return DEPART_SETTINGS.has(key) ? "depart" : "now";
}

export function check_live_patch(
    now: TurnSettings,
    patch: unknown,
    hunting: boolean
): CheckedTurnSettings {
    function reject(error: string): CheckedTurnSettings {
        return { settings: { ...now }, error };
    }

    const invalid = "변경할 설정을 확인해 주세요.";

    if (typeof patch !== "object" || patch === null || Array.isArray(patch)) {
        return reject(invalid);
    }

    const prototype: unknown = Object.getPrototypeOf(patch);

    if (prototype !== Object.prototype && prototype !== null) {
        return reject(invalid);
    }

    const keys = Reflect.ownKeys(patch);

    if (keys.length === 0) {
        return reject(invalid);
    }

    const next = { ...now };

    for (const key of keys) {
        if (typeof key !== "string") {
            return reject(invalid);
        }

        const descriptor = Object.getOwnPropertyDescriptor(patch, key);

        if (!descriptor || !descriptor.enumerable || !("value" in descriptor)) {
            return reject(invalid);
        }

        const value: unknown = descriptor.value;

        if (key === "route") {
            if (value !== "SCROLL" && value !== "PC") {
                return reject("이동 방법을 확인해 주세요.");
            }

            next.route = value;
            continue;
        }

        const ware = WARE_ACTIONS.find((action) => key === action || key === `${action}_tab`);

        if (ware) {
            if (key === ware && typeof value === "string" && allowed_turn_key(ware, value)) {
                next[ware] = value;
            } else if (key !== ware && is_turn_tab(value)) {
                next[`${ware}_tab`] = value;
            } else {
                return reject("창고 물약 칸을 확인해 주세요.");
            }

            continue;
        }

        if (key === "potion") {
            if (typeof value !== "string"
                || !allowed_turn_key("potion", value)) {
                return reject("파란물약 단축키를 확인해 주세요.");
            }

            next.potion = value;
            continue;
        }

        if (key === "potion_tab") {
            if (!is_turn_tab(value)) {
                return reject("파란물약 탭을 확인해 주세요.");
            }

            next.potion_tab = value;
            continue;
        }

        if (BOOLEAN_KEYS.has(key)) {
            if (typeof value !== "boolean") {
                return reject("켜기와 끄기 설정을 확인해 주세요.");
            }

            next[key as BooleanSetting] = value;
            continue;
        }

        if (key === "last_level" || key === "stop_at"
            || !Object.hasOwn(LIMITS, key)) {
            return reject("변경할 수 없는 설정이에요.");
        }

        const name = key as NumberSetting;
        const [min, max] = LIMITS[name];

        if (typeof value !== "number" || !Number.isSafeInteger(value)
            || value < min || value > max) {
            return reject(range_message(name));
        }

        if (name === "stop_min" && value % 10 !== 0) {
            return reject("예약 종료는 10분 단위로 입력해 주세요.");
        }

        next[name] = value;
    }

    if (next.mp_return >= next.mp_full) {
        return reject("MP 귀환은 MP 회복 목표보다 낮게 입력해 주세요.");
    }

    if (hunting) {
        const checked = validate_hunt_settings(next);

        if (checked.error !== null) {
            return reject(checked.error);
        }

        // 사냥 중 레벨이 올라도 다른 설정은 바꿀 수 있어야 한다.
        if ((keys.includes("route") || keys.includes("place"))
            && next.route === "SCROLL"
            && place_blocked(next.place, next.last_level)) {
            return reject("선택할 수 없는 사냥터예요");
        }
    }

    return { settings: next, error: null };
}
