import {
    check_turn_settings,
    DEFAULT_TURN_SETTINGS,
    upgrade_ats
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

    return check_turn_settings(typeof raw === "object" && raw !== null && !Array.isArray(raw)
        ? upgrade_ats(raw as Record<string, unknown>) : raw);
}

export function range_message(name: keyof TurnSettings): string {
    const messages: Partial<Record<keyof TurnSettings, string>> = {
        hp_return: "HP 귀환은 0부터 80까지 입력해 주세요.",
        stop_min: "예약 종료는 10부터 1440분까지 10분 단위로 입력해 주세요.",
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
        undead_ring: "턴 언데드 범위는 1범위부터 2범위까지 선택해 주세요.",
        undead_spin_ms: "턴 언데드 간격은 0.3초부터 1초까지 입력해 주세요.",
        buff_gap_ms: "장비교환·버프 간격은 300부터 10000ms까지 입력해 주세요.",
        talk_wait_ms: "두루마리 이동 대기는 1000부터 20000ms까지 입력해 주세요.",
        last_level: "레벨은 0부터 200까지 입력해 주세요.",
        soul_hp: "소울 사용 HP는 0부터 100까지 입력해 주세요.",
        soul_sec: "소울 간격은 5부터 600초까지 입력해 주세요.",
        soul_low: "소울 간격은 5부터 600초까지 입력해 주세요.",
        soul_high: "소울 간격은 5부터 600초까지 입력해 주세요.",
        soul_low_mp: "소울 MP 부족 기준은 0부터 100까지 입력해 주세요.",
        soul_high_mp: "소울 MP 여유 기준은 0부터 100까지 입력해 주세요.",
        gheal_delay: "소울 후 익힐 대기는 0부터 30초까지 입력해 주세요.",
        refill_hp: "출발 HP는 90부터 100까지 입력해 주세요.",
        arrow_less: "화살 구매 기준은 0부터 30000까지 입력해 주세요.",
        arrow_idle_sec: "화살 유지 시간은 0부터 120초까지 입력해 주세요.",
        combo_triple_sec: "트리플 간격은 0부터 600초까지 입력해 주세요.",
        combo_rate: "공속은 500부터 5000까지 입력해 주세요.",
        heal_delay: "소울 후 힐 대기는 0부터 30초까지 입력해 주세요.",
        heal_hp: "힐 HP는 0부터 100까지 입력해 주세요.",
        heal_mp: "힐 MP는 0부터 100까지 입력해 주세요.",
        heal_sec: "힐 간격은 1부터 600초까지 입력해 주세요.",
        arrow_keep: "화살 유지 수량은 5부터 30000까지 입력해 주세요.",
        arrow_min: "화살 귀환 기준은 0부터 9999까지 입력해 주세요.",
        debuff_wait_min: "디버프 대기는 1부터 60분까지 입력해 주세요.",
        dmg_sec: "무기 확인 간격은 30부터 600초까지 입력해 주세요.",
        dmg_min: "수리할 손상도는 1부터 99까지 입력해 주세요.",
        party_wait_sec: "어스 대기는 5부터 300초까지 입력해 주세요.",
        red_min: "체력 회복제 구매 기준은 0부터 99999까지 입력해 주세요.",
        red_keep: "체력 회복제 유지 수량은 1부터 999까지 입력해 주세요.",
        hunt_max_min: "사냥 최대 시간은 0부터 600분까지 입력해 주세요.",
        ware1_less: "창고 기준 개수는 1부터 9999까지 입력해 주세요.",
        ware1_keep: "창고에서 채울 개수는 1부터 9999까지 입력해 주세요.",
        ware2_less: "창고 기준 개수는 1부터 9999까지 입력해 주세요.",
        ware2_keep: "창고에서 채울 개수는 1부터 9999까지 입력해 주세요."
    };

    return messages[name] ?? "사냥 설정을 확인해 주세요.";
}

export function validate_hunt_settings(raw: unknown): CheckedTurnSettings {
    const checked = check_turn_settings(raw);

    if (checked.error !== null) {
        return checked;
    }

    if (typeof raw !== "object" || raw === null || Array.isArray(raw)) {
        return {
            settings: checked.settings,
            error: "사냥 설정을 확인해 주세요."
        };
    }

    const source = raw as Record<string, unknown>;
    const names = Object.keys(DEFAULT_TURN_SETTINGS) as (keyof TurnSettings)[];

    for (const name of names) {
        if (!Object.hasOwn(source, name)) {
            continue;
        }

        if (source[name] !== checked.settings[name]) {
            return { settings: checked.settings, error: range_message(name) };
        }
    }

    return checked;
}
