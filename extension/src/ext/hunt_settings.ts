import {
    check_turn_settings,
    DEFAULT_TURN_SETTINGS
} from "../core/turn_settings.ts";
import type {
    CheckedTurnSettings,
    TurnSettings
} from "../core/turn_settings.ts";

export const HUNT_STORAGE = "turn_settings";
export const KEYS_VERSION = 1;

export interface StoredHuntSettings extends TurnSettings {
    keys_version: number;
}

export function stored_hunt_settings(
    settings: TurnSettings
): StoredHuntSettings {
    return {
        ...settings,
        keys_version: KEYS_VERSION
    };
}

export function needs_keys_upgrade(raw: unknown): boolean {
    if (typeof raw !== "object" || raw === null || Array.isArray(raw)) {
        return false;
    }

    const source = raw as Record<string, unknown>;

    return typeof source.keys_version !== "number"
        || !Number.isSafeInteger(source.keys_version)
        || source.keys_version < KEYS_VERSION;
}

export function read_hunt_settings(raw: unknown): CheckedTurnSettings {
    if (needs_keys_upgrade(raw)) {
        const source = raw as Record<string, unknown>;

        if (source.inn === "F10" && source.inn_tab === "F1") {
            return check_turn_settings({
                ...source,
                inn_tab: "F2"
            });
        }
    }

    return check_turn_settings(raw);
}

export function validate_hunt_settings(raw: unknown): CheckedTurnSettings {
    const checked = check_turn_settings(raw);

    if (checked.error !== null) {
        return checked;
    }

    if (typeof raw !== "object" || raw === null || Array.isArray(raw)) {
        return {
            settings: checked.settings,
            error: "턴사냥 설정을 확인해 주세요."
        };
    }

    const source = raw as Record<string, unknown>;
    const names = Object.keys(DEFAULT_TURN_SETTINGS) as (keyof TurnSettings)[];

    for (const name of names) {
        if (!Object.hasOwn(source, name)) {
            continue;
        }

        if (source[name] !== checked.settings[name]) {
            const message = name === "hp_return"
                ? "HP 귀환은 1부터 100까지 입력해 주세요."
                : name === "mp_return"
                    ? "MP 귀환은 MP 회복 목표보다 낮게 입력해 주세요."
                    : name === "turns"
                        ? "바퀴 수는 1 이상의 정수로 입력해 주세요."
                        : name === "place"
                            ? "사냥터를 확인해 주세요."
                            : "턴사냥 설정을 확인해 주세요.";

            return { settings: checked.settings, error: message };
        }
    }

    return checked;
}
