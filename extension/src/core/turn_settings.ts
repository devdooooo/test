import { find_key } from "./keys.ts";
import { PC_BAD_PLACE, PC_NO_TALK } from "./pc_route.ts";

export type TurnRoute = "SCROLL" | "PC";
export type TurnTab = "F1" | "F2" | "F3";

export interface TurnSettings {
    route: TurnRoute;
    scroll: string;
    talk: string;
    ats: string;
    tele: string;
    home: string;
    inn: string;
    set: string;
    medi: string;
    scroll_tab: TurnTab;
    talk_tab: TurnTab;
    ats_tab: TurnTab;
    tele_tab: TurnTab;
    home_tab: TurnTab;
    inn_tab: TurnTab;
    set_tab: TurnTab;
    medi_tab: TurnTab;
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

export const TURN_TABS: readonly TurnTab[] = ["F1", "F2", "F3"];

export function is_turn_tab(value: unknown): value is TurnTab {
    return value === "F1" || value === "F2" || value === "F3";
}

export const DEFAULT_TURN_SETTINGS: Readonly<TurnSettings> = Object.freeze({
    route: "SCROLL",
    scroll: "F6",
    talk: "F8",
    ats: "Alt+G",
    tele: "F11",
    home: "F12",
    inn: "F10",
    set: "F9",
    medi: "F7",
    scroll_tab: "F2",
    talk_tab: "F2",
    ats_tab: "F1",
    tele_tab: "F2",
    home_tab: "F1",
    inn_tab: "F2",
    set_tab: "F1",
    medi_tab: "F1",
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

export const ACTIONS = [
    "scroll", "talk", "ats", "tele", "home", "inn", "set", "medi"
] as const;

export type TurnAction = typeof ACTIONS[number];
export type TabSetting = `${TurnAction}_tab`;

export const LABELS: Record<TurnAction, string> = {
    scroll: "축순",
    talk: "말하는 두루마리",
    ats: "ATS",
    tele: "순간이동",
    home: "귀환",
    inn: "여관열쇠",
    set: "장비 세트",
    medi: "메디테이션"
};

export function action_tab(
    settings: TurnSettings,
    action: TurnAction
): TurnTab {
    return settings[`${action}_tab`];
}

export function uses_tab(settings: TurnSettings, action: TurnAction): boolean {
    return settings[action] !== NONE
        && !(action === "ats" && settings.ats === "Alt+G");
}

export function allowed_turn_key(action: TurnAction, key: string): boolean {
    if (key === NONE) {
        return action === "talk" || action === "tele"
            || action === "set" || action === "medi";
    }

    if (key === "Alt+G") {
        return action === "ats";
    }

    return /^F(?:[5-9]|1[0-2])$/.test(key) && Boolean(find_key(key));
}

type NumberSetting = Exclude<
    keyof TurnSettings,
    TurnAction | TabSetting | "route"
>;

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

    settings.route = source.route === "PC" ? "PC" : "SCROLL";

    if (source.route !== undefined && source.route !== "PC"
        && source.route !== "SCROLL") {
        error = "이동 방법을 확인해 주세요";
    }

    const legacy = is_turn_tab(source.tab) ? source.tab : null;

    for (const action of ACTIONS) {
        const value = source[action];
        const field: TabSetting = `${action}_tab`;
        const tab = source[field];

        settings[field] = is_turn_tab(tab)
            ? tab
            : tab === undefined && legacy !== null
                ? legacy
                : DEFAULT_TURN_SETTINGS[field];

        if (action === "talk" && value === "안 씀") {
            settings.talk = NONE;
        } else if (typeof value === "string" && allowed_turn_key(action, value)) {
            settings[action] = value;
        }

        if (action === "scroll" && settings.route === "PC") {
            continue;
        }

        if (!uses_tab(settings, action)) {
            continue;
        }

        const key = settings[action];
        const position = `${settings[field]}/${key}`;
        const previous = used.get(position);

        if (previous !== undefined && error === null) {
            error = `${LABELS[previous]}와 ${LABELS[action]}에 같은 키(${key})를 쓸 수 없어요`;
        }

        used.set(position, action);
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

    if (source.place !== undefined
        && (typeof source.place !== "number"
            || !Number.isSafeInteger(source.place)
            || source.place < 0 || source.place > 4)) {
        error = PC_BAD_PLACE;
    }

    if (settings.route === "PC") {
        if (settings.talk === NONE) {
            error = PC_NO_TALK;
        } else if (source.talk !== undefined
            && (typeof source.talk !== "string"
                || !allowed_turn_key("talk", source.talk))) {
            error = PC_NO_TALK;
        }
    }

    return { settings, error };
}
