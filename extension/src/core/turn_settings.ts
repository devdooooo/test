import { find_key } from "./keys.ts";

export interface TurnSettings {
    scroll: string;
    ats: string;
    tele: string;
    home: string;
    inn: string;
    set: string;
    medi: string;
    tab: string;
    place: number;
    hp_return: number;
    mp_return: number;
    mp_full: number;
    move_hp: number;
    tele_hp: number;
    tele_drop: number;
    tele_idle_sec: number;
    tele_max_sec: number;
    rest_max_min: number;
    turns: number;
}

export const NONE = "없음";

export const DEFAULT_TURN_SETTINGS: Readonly<TurnSettings> = Object.freeze({
    scroll: "F6",
    ats: "Alt+G",
    tele: "F11",
    home: "F12",
    inn: "F10",
    set: "F9",
    medi: "F7",
    tab: "F1",
    place: 0,
    hp_return: 35,
    mp_return: 5,
    mp_full: 97,
    move_hp: 80,
    tele_hp: 65,
    tele_drop: 10,
    tele_idle_sec: 5,
    tele_max_sec: 15,
    rest_max_min: 15,
    turns: 1
});

const ACTIONS = [
    "scroll", "ats", "tele", "home", "inn", "set", "medi", "tab"
] as const;

export type TurnAction = typeof ACTIONS[number];

const LABELS: Record<TurnAction, string> = {
    scroll: "축순",
    ats: "ATS",
    tele: "순간이동",
    home: "귀환",
    inn: "여관열쇠",
    set: "장비 세트",
    medi: "메디테이션",
    tab: "퀵슬롯 탭"
};

type NumberSetting = Exclude<keyof TurnSettings, TurnAction>;

const LIMITS: Record<NumberSetting, readonly [number, number]> = {
    place: [0, 4],
    hp_return: [1, 100],
    mp_return: [0, 100],
    mp_full: [1, 100],
    move_hp: [0, 100],
    tele_hp: [0, 100],
    tele_drop: [0, 100],
    tele_idle_sec: [1, 60],
    tele_max_sec: [0, 600],
    rest_max_min: [1, 1440],
    turns: [1, Number.MAX_SAFE_INTEGER]
};

export interface CheckedTurnSettings {
    settings: TurnSettings;
    error: string | null;
}

export function check_turn_settings(raw: unknown): CheckedTurnSettings {
    const source: Record<string, unknown> =
        typeof raw === "object" && raw !== null && !Array.isArray(raw)
            ? raw as Record<string, unknown>
            : {};

    const settings: TurnSettings = { ...DEFAULT_TURN_SETTINGS };
    const used = new Map<string, TurnAction>();
    let error: string | null = null;

    for (const action of ACTIONS) {
        const value = source[action];
        const optional = action === "tele" || action === "medi" || action === "set";

        if (optional && value === NONE) {
            settings[action] = NONE;
            continue;
        }

        if (typeof value === "string" && value !== "Escape" && find_key(value)) {
            settings[action] = value;
        }

        const key = settings[action];
        const previous = used.get(key);

        if (previous !== undefined && error === null) {
            error = `${LABELS[previous]}와 ${LABELS[action]}에 같은 키(${key})를 쓸 수 없어요`;
        }

        used.set(key, action);
    }

    for (const name of Object.keys(LIMITS) as NumberSetting[]) {
        const value = source[name];
        const [min, max] = LIMITS[name];

        if (typeof value === "number" && Number.isSafeInteger(value)
            && value >= min && value <= max) {
            settings[name] = value;
        }
    }

    if (settings.mp_return >= settings.mp_full) {
        settings.mp_return = DEFAULT_TURN_SETTINGS.mp_return;
        settings.mp_full = DEFAULT_TURN_SETTINGS.mp_full;
    }

    return { settings, error };
}
