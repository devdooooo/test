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

    // 요정은 처음에 장비 교체와 메디테이션을 사용하지 않는다.
    if (raw == null) return check_turn_settings({ medi: "없음", set: "없음", loop_on: true });
    return check_turn_settings(raw);
}

function range_message(name: keyof TurnSettings): string {
    const messages: Partial<Record<keyof TurnSettings, string>> = {
        mp_return: "MP 귀환은 0부터 90까지 입력해 주세요.",
        mp_full: "출발 MP는 50부터 100까지 입력해 주세요.",
        move_hp: "오렌 설벽 귀환 HP는 10부터 99까지 입력해 주세요.",
        tele_hp: "텔레포트 HP는 1부터 95까지 입력해 주세요.",
        tele_drop: "1초 HP 감소는 0부터 100까지 입력해 주세요.",
        tele_idle_sec: "MP 유지 시간은 1부터 60초까지 입력해 주세요.",
        tele_max_sec: "최대 간격은 0부터 600초까지 입력해 주세요.",
        rest_max_min: "회복 제한 시간은 1부터 120분까지 입력해 주세요.",
        turns: "최대 턴은 0부터 999까지 입력해 주세요. 0은 무제한이에요.",
        place: "사냥터를 확인해 주세요.",
        other_place: "사냥터를 확인해 주세요.",
        loop_min: "사냥 시간은 1부터 600분까지 입력해 주세요.",
        death_wait_min: "사망 후 대기는 0부터 120분까지 입력해 주세요.",
        scroll_min: "축순 구매 기준은 0부터 99999까지 입력해 주세요.",
        scroll_keep: "축순 유지 수량은 1부터 9999까지 입력해 주세요.",
        tele_min: "순간이동 구매 기준은 0부터 99999까지 입력해 주세요.",
        tele_keep: "순간이동 유지 수량은 1부터 999까지 입력해 주세요.",
        home_min: "귀환 주문서 구매 기준은 0부터 99999까지 입력해 주세요.",
        home_keep: "귀환 주문서 유지 수량은 1부터 999까지 입력해 주세요.",
        undead_gap_ms: "턴 언데드 간격은 500부터 10000ms까지 입력해 주세요.",
        buff_gap_ms: "세트·버프 간격은 300부터 10000ms까지 입력해 주세요.",
        talk_wait_ms: "두루마리 이동 대기는 1000부터 20000ms까지 입력해 주세요.",
        last_level: "레벨은 0부터 200까지 입력해 주세요."
    };

    return messages[name] ?? "ATS 사냥 설정을 확인해 주세요.";
}

export function validate_hunt_settings(raw: unknown): CheckedTurnSettings {
    const checked = check_turn_settings(raw);

    if (checked.error !== null) {
        return checked;
    }

    if (typeof raw !== "object" || raw === null || Array.isArray(raw)) {
        return {
            settings: checked.settings,
            error: "ATS 사냥 설정을 확인해 주세요."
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
                ? "HP 귀환은 0부터 95까지 입력해 주세요."
                : range_message(name);

            return { settings: checked.settings, error: message };
        }
    }

    return checked;
}
