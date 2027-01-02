import { find_key } from "./keys.ts";
import { PC_BAD_PLACE, PC_NO_TALK } from "./pc_route.ts";

export type TurnRoute = "SCROLL" | "PC";
export type TurnTab = "F1" | "F2" | "F3";

// 화면마다 고르는 프로그램. turn은 턴사냥, ats는 요정용 ATS 매니저다.
export type Product = "turn" | "ats";

export const PRODUCT_NAMES: Readonly<Record<Product, string>> = {
    turn: "턴사냥",
    ats: "ATS 매니저"
};

export function is_product(value: unknown): value is Product {
    return value === "turn" || value === "ats";
}

export interface TurnSettings {
    product: Product;
    route: TurnRoute;
    scroll: string;
    talk: string;
    ats: string;
    tele: string;
    home: string;
    inn: string;
    set: string;
    medi: string;
    buff1: string;
    buff2: string;
    buff3: string;
    potion: string;
    soul: string;
    heal: string;
    arrow: string;
    soul_tab: TurnTab;
    heal_tab: TurnTab;
    arrow_tab: TurnTab;
    soul_on: boolean;
    soul_hp: number;
    soul_sec: number;
    soul_low: number;
    soul_high: number;
    heal_delay: number;
    greater: boolean;
    heal_on: boolean;
    heal_hp: number;
    heal_mp: number;
    heal_sec: number;
    buy_arrow: boolean;
    arrow_keep: number;
    arrow_on: boolean;
    arrow_min: number;
    undead: string;
    scroll_tab: TurnTab;
    talk_tab: TurnTab;
    ats_tab: TurnTab;
    tele_tab: TurnTab;
    home_tab: TurnTab;
    inn_tab: TurnTab;
    set_tab: TurnTab;
    medi_tab: TurnTab;
    buff1_tab: TurnTab;
    buff2_tab: TurnTab;
    buff3_tab: TurnTab;
    potion_tab: TurnTab;
    undead_tab: TurnTab;
    place: number;
    other_place: number;
    loop_on: boolean;
    loop_min: number;
    stop_on: boolean;
    stop_min: number;
    stop_at: number;
    death_resume: boolean;
    death_wait_min: number;
    urgent_resume: boolean;
    trouble_resume: boolean;
    hp_tele_on: boolean;
    tele_magic: boolean;
    buy_scroll: boolean;
    scroll_min: number;
    scroll_keep: number;
    eat_meat: boolean;
    buy_tele: boolean;
    tele_min: number;
    tele_keep: number;
    buy_home: boolean;
    home_min: number;
    home_keep: number;
    home_clan: boolean;
    sell_nalppa: boolean;
    sell_mamul: boolean;
    undead_on: boolean;
    undead_spin_ms: number;
    undead_ring: number;
    potion_on: boolean;
    set_swap: boolean;
    buff_gap_ms: number;
    talk_wait_ms: number;
    last_level: number;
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
    product: "turn",
    route: "SCROLL",
    scroll: "F6",
    talk: "F8",
    ats: "Alt+G",
    tele: "F11",
    home: "F12",
    inn: "F10",
    set: "F9",
    medi: "F7",
    buff1: NONE,
    buff2: NONE,
    buff3: NONE,
    potion: NONE,
    soul: NONE,
    heal: NONE,
    arrow: NONE,
    soul_tab: "F1",
    heal_tab: "F1",
    arrow_tab: "F1",
    soul_on: false,
    soul_hp: 60,
    soul_sec: 40,
    soul_low: 30,
    soul_high: 50,
    heal_delay: 1,
    greater: false,
    heal_on: false,
    heal_hp: 80,
    heal_mp: 80,
    heal_sec: 20,
    buy_arrow: false,
    arrow_keep: 10000,
    arrow_on: false,
    arrow_min: 300,
    undead: "F5",
    scroll_tab: "F2",
    talk_tab: "F2",
    ats_tab: "F1",
    tele_tab: "F2",
    home_tab: "F1",
    inn_tab: "F2",
    set_tab: "F1",
    medi_tab: "F1",
    buff1_tab: "F1",
    buff2_tab: "F1",
    buff3_tab: "F1",
    potion_tab: "F3",
    undead_tab: "F2",
    place: 0,
    other_place: 0,
    loop_on: false,
    loop_min: 20,
    stop_on: false,
    stop_min: 60,
    stop_at: 0,
    death_resume: true,
    death_wait_min: 10,
    urgent_resume: true,
    trouble_resume: false,
    hp_tele_on: true,
    tele_magic: false,
    buy_scroll: true,
    scroll_min: 1,
    scroll_keep: 100,
    eat_meat: false,
    buy_tele: true,
    tele_min: 20,
    tele_keep: 100,
    buy_home: true,
    home_min: 5,
    home_keep: 20,
    home_clan: false,
    sell_nalppa: false,
    sell_mamul: true,
    undead_on: false,
    undead_spin_ms: 500,
    undead_ring: 1,
    potion_on: false,
    set_swap: false,
    buff_gap_ms: 1500,
    talk_wait_ms: 3000,
    last_level: 0,
    hp_return: 35,
    mp_return: 5,
    mp_full: 97,
    move_hp: 80,
    tele_hp: 65,
    tele_drop: 10,
    tele_idle_sec: 5,
    tele_max_sec: 0,
    rest_max_min: 10,
    turns: 0
});

export const ACTIONS = [
    "scroll", "talk", "ats", "tele", "home", "inn", "set", "medi",
    "buff1", "buff2", "buff3", "potion", "undead", "soul", "heal", "arrow"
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
    medi: "메디테이션",
    buff1: "버프 1",
    buff2: "버프 2",
    buff3: "버프 3",
    potion: "파란물약",
    soul: "소울",
    heal: "힐 / 익힐",
    arrow: "화살 (수량만 확인)",
    undead: "턴 언데드"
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

// 그 프로그램에 있는 단축키인지 본다.
export function product_action(product: Product, action: TurnAction): boolean {
    return product === "ats"
        ? action !== "undead" && action !== "inn"
        : action !== "soul" && action !== "heal" && action !== "arrow";
}

const TURN_ONLY = ["undead_on", "eat_meat"] as const;
const ATS_ONLY = ["soul_on", "greater", "heal_on", "arrow_on", "buy_arrow"] as const;

// 다른 프로그램의 기능은 저장돼 있어도 켜지지 않는다.
export function drop_foreign(settings: TurnSettings): void {
    for (const name of settings.product === "ats" ? TURN_ONLY : ATS_ONLY) {
        settings[name] = false;
    }
}

// ATS 매니저는 처음에 장비 교체와 메디테이션을 쓰지 않고 시간마다 귀환한다.
// 회복은 폰 앱처럼 MP 90%까지 3분만 기다리고 MP로는 귀환하지 않는다.
export function product_defaults(product: Product): TurnSettings {
    return product === "ats"
        ? {
            ...DEFAULT_TURN_SETTINGS,
            product,
            medi: NONE,
            set: NONE,
            undead: NONE,
            loop_on: true,
            mp_return: 0,
            mp_full: 90,
            rest_max_min: 3
        }
        : { ...DEFAULT_TURN_SETTINGS };
}

// 단축키 편집 여부와 실제 사용 여부를 구분한다.
export function action_enabled(
    settings: TurnSettings,
    action: TurnAction
): boolean {
    if (action === "scroll" && settings.route === "PC") {
        return false;
    }

    if (!product_action(settings.product, action)) {
        return false;
    }

    if (action === "soul" && !settings.soul_on) {
        return false;
    }

    if (action === "heal" && !settings.heal_on && !settings.soul_on) {
        return false;
    }

    if (action === "arrow" && !settings.arrow_on) {
        return false;
    }

    if (action === "potion" && !settings.potion_on) {
        return false;
    }

    if (action === "undead" && !settings.undead_on) {
        return false;
    }

    return settings[action] !== NONE;
}

// place는 현재 이동 방법의 사냥터, other_place는 다른 방법의 사냥터다.
export function route_place(
    settings: TurnSettings,
    route: TurnRoute
): number {
    return settings.route === route ? settings.place : settings.other_place;
}

export function set_route_place(
    settings: TurnSettings,
    route: TurnRoute,
    place: number
): void {
    if (!Number.isInteger(place) || place < 0 || place > 4) {
        return;
    }

    if (settings.route === route) {
        settings.place = place;
    } else {
        settings.other_place = place;
    }
}

export function set_turn_route(
    settings: TurnSettings,
    route: TurnRoute
): void {
    if (settings.route === route) {
        return;
    }

    const previous = settings.place;
    settings.place = settings.other_place;
    settings.other_place = previous;
    settings.route = route;
}

export function allowed_turn_key(action: TurnAction, key: string): boolean {
    if (key === NONE) {
        return action === "talk" || action === "tele"
            || action === "set" || action === "medi"
            || action === "buff1" || action === "buff2"
            || action === "buff3" || action === "potion"
            || action === "undead" || action === "soul" || action === "heal" || action === "arrow";
    }

    if (key === "Alt+G") {
        return action === "ats";
    }

    return /^F(?:[5-9]|1[0-2])$/.test(key) && Boolean(find_key(key));
}

export type NumberSetting = {
    [K in keyof TurnSettings]: TurnSettings[K] extends number ? K : never
}[keyof TurnSettings];

export type BooleanSetting = {
    [K in keyof TurnSettings]: TurnSettings[K] extends boolean ? K : never
}[keyof TurnSettings];

export const BOOLEAN_SETTINGS = [
    "loop_on", "stop_on", "death_resume", "urgent_resume", "trouble_resume",
    "hp_tele_on", "tele_magic", "buy_scroll", "eat_meat", "buy_tele", "buy_home",
    "home_clan", "sell_nalppa", "sell_mamul", "undead_on",
    "soul_on", "greater", "heal_on", "arrow_on", "buy_arrow", "potion_on", "set_swap"
] as const satisfies readonly BooleanSetting[];

export const LIMITS: Readonly<Record<
    NumberSetting,
    readonly [number, number]
>> = {
    soul_hp: [10, 100],
    soul_sec: [5, 600],
    soul_low: [5, 600],
    soul_high: [5, 600],
    heal_delay: [0, 30],
    heal_hp: [1, 100],
    heal_mp: [1, 100],
    heal_sec: [1, 600],
    arrow_keep: [5, 30000],
    arrow_min: [0, 9999],
    place: [0, 4],
    other_place: [0, 4],
    hp_return: [0, 80],
    mp_return: [0, 90],
    mp_full: [50, 100],
    move_hp: [10, 99],
    tele_hp: [1, 95],
    tele_drop: [0, 100],
    tele_idle_sec: [1, 60],
    tele_max_sec: [0, 600],
    rest_max_min: [1, 120],
    turns: [0, 999],
    loop_min: [1, 600],
    stop_min: [10, 1440],
    stop_at: [0, 8640000000000000],
    death_wait_min: [0, 120],
    scroll_min: [0, 99999],
    scroll_keep: [1, 9999],
    tele_min: [0, 99999],
    tele_keep: [1, 999],
    home_min: [0, 99999],
    home_keep: [1, 999],
    undead_spin_ms: [300, 1000],
    undead_ring: [1, 2],
    buff_gap_ms: [300, 10000],
    talk_wait_ms: [1000, 20000],
    last_level: [0, 200]
};

const LEGACY_ACTIONS = new Set<TurnAction>([
    "scroll", "talk", "ats", "tele", "home", "inn", "set", "medi"
]);

export interface CheckedTurnSettings {
    settings: TurnSettings;
    error: string | null;
}

export function check_turn_settings(raw: unknown): CheckedTurnSettings {
    const source: Record<string, unknown> =
        typeof raw === "object" && raw !== null && !Array.isArray(raw)
            ? raw as Record<string, unknown>
            : {};

    const product = is_product(source.product) ? source.product : "turn";
    const settings = product_defaults(product);
    const used = new Map<string, TurnAction>();
    let error: string | null = null;

    settings.route = source.route === "PC" ? "PC" : "SCROLL";

    if (source.route !== undefined && source.route !== "PC"
        && source.route !== "SCROLL") {
        error = "이동 방법을 확인해 주세요";
    }

    const legacy = is_turn_tab(source.tab) ? source.tab : null;

    // 중복 키를 검사하기 전에 기능별 사용 여부를 읽는다.
    for (const name of BOOLEAN_SETTINGS) {
        const value = source[name];

        if (typeof value === "boolean") {
            settings[name] = value;
        }
    }

    drop_foreign(settings);

    for (const action of ACTIONS) {
        if (!product_action(product, action)) {
            continue;
        }

        const value = source[action];
        const field: TabSetting = `${action}_tab`;
        const tab = source[field];

        settings[field] = is_turn_tab(tab)
            ? tab
            : tab === undefined && legacy !== null && LEGACY_ACTIONS.has(action)
                ? legacy
                : DEFAULT_TURN_SETTINGS[field];

        if (action === "talk" && value === "안 씀") {
            settings.talk = NONE;
        } else if (typeof value === "string" && allowed_turn_key(action, value)) {
            settings[action] = value;
        }

        if (!action_enabled(settings, action) || !uses_tab(settings, action)) {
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

        if (typeof value !== "number" || !Number.isSafeInteger(value)) {
            continue;
        }

        if (name === "turns" && value > max) {
            settings.turns = 0;
            continue;
        }

        if (name === "place" || name === "other_place" || name === "undead_ring") {
            if (value >= min && value <= max) {
                settings[name] = value;
            }
            continue;
        }

        settings[name] = Math.min(max, Math.max(min, value));
    }

    if (settings.stop_min % 10 !== 0) {
        error = "예약 종료는 10분 단위로 입력해 주세요.";
    }

    // 예전 설정에는 이동 방법별 사냥터가 따로 없었다.
    if (source.other_place === undefined) {
        settings.other_place = settings.place;
    }

    // 저장한 두 값을 임의로 초기화하지 않고 실행 전에 알려 준다.
    if (settings.mp_return >= settings.mp_full && error === null) {
        error = "MP 귀환은 MP 회복 목표보다 낮게 입력해 주세요.";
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

    if (settings.soul_on && settings.soul === NONE) {
        error = "소울 단축키를 지정해 주세요.";
    }

    if ((settings.soul_on || settings.heal_on) && settings.heal === NONE) {
        error = "힐 또는 익힐 단축키를 지정해 주세요.";
    }

    if (settings.arrow_on && settings.arrow === NONE) {
        error = "화살 수량을 확인할 칸을 지정해 주세요.";
    }

    if (settings.buy_arrow && (!settings.arrow_on || settings.talk === NONE
        || settings.arrow_keep < settings.arrow_min + 5)) {
        error = "자동 구매에는 화살 확인, 말하는 두루마리, 귀환 잔량보다 5발 이상 큰 목표가 필요해요.";
    }

    return { settings, error };
}
