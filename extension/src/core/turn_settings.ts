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
    red: string;
    whet: string;
    party: string;
    gheal: string;
    remove: string;
    ware1: string;
    ware2: string;
    soul_tab: TurnTab;
    heal_tab: TurnTab;
    arrow_tab: TurnTab;
    red_tab: TurnTab;
    whet_tab: TurnTab;
    party_tab: TurnTab;
    gheal_tab: TurnTab;
    remove_tab: TurnTab;
    ware1_tab: TurnTab;
    ware2_tab: TurnTab;
    debuff_on: boolean;
    dmg_on: boolean;
    party_on: boolean;
    new_year_on: boolean;
    buy_red: boolean;
    ware1_on: boolean;
    ware2_on: boolean;
    scroll_ware: boolean;
    debuff_mode: number;
    debuff_wait_min: number;
    dmg_sec: number;
    dmg_min: number;
    party_wait_sec: number;
    red_min: number;
    red_keep: number;
    hunt_max_min: number;
    ware1_item: number;
    ware1_less: number;
    ware1_keep: number;
    ware2_item: number;
    ware2_less: number;
    ware2_keep: number;
    soul_on: boolean;
    soul_hp: number;
    soul_sec: number;
    soul_low: number;
    soul_high: number;
    soul_low_mp: number;
    soul_high_mp: number;
    heal_delay: number;
    gheal_delay: number;
    greater: boolean;
    heal_on: boolean;
    heal_hp: number;
    heal_mp: number;
    heal_sec: number;
    combo_on: boolean;
    combo_kind: number;
    combo_goal: number;
    combo_triple_sec: number;
    combo_poly: number;
    combo_rate: number;
    combo_max_hp: number;
    combo_max_mp: number;
    combo_soul_hp: number;
    combo_soul_mp: number;
    combo_heal_mp: number;
    combo_gheal_mp: number;
    combo_triple_mp: number;
    refill_on: boolean;
    refill_hp: number;
    buy_arrow: boolean;
    arrow_less: number;
    arrow_keep: number;
    arrow_idle_sec: number;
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
    red: NONE,
    whet: NONE,
    party: NONE,
    gheal: NONE,
    remove: NONE,
    ware1: NONE,
    ware2: NONE,
    soul_tab: "F1",
    heal_tab: "F1",
    arrow_tab: "F1",
    red_tab: "F1",
    whet_tab: "F2",
    party_tab: "F2",
    gheal_tab: "F1",
    remove_tab: "F1",
    ware1_tab: "F1",
    ware2_tab: "F1",
    debuff_on: false,
    dmg_on: false,
    party_on: false,
    new_year_on: false,
    buy_red: false,
    ware1_on: false,
    ware2_on: false,
    scroll_ware: false,
    debuff_mode: 0,
    debuff_wait_min: 5,
    dmg_sec: 30,
    dmg_min: 1,
    party_wait_sec: 30,
    red_min: 100,
    red_keep: 100,
    hunt_max_min: 0,
    ware1_item: 2,
    ware1_less: 5,
    ware1_keep: 20,
    ware2_item: 0,
    ware2_less: 5,
    ware2_keep: 20,
    soul_on: false,
    soul_hp: 60,
    soul_sec: 40,
    soul_low: 30,
    soul_high: 50,
    soul_low_mp: 50,
    soul_high_mp: 80,
    heal_delay: 1,
    gheal_delay: 1,
    greater: false,
    heal_on: false,
    heal_hp: 80,
    heal_mp: 80,
    heal_sec: 20,
    combo_on: false,
    combo_kind: 0,
    combo_goal: 1,
    combo_triple_sec: 0,
    combo_poly: 0,
    combo_rate: 1700,
    combo_max_hp: 576,
    combo_max_mp: 296,
    combo_soul_hp: 50,
    combo_soul_mp: 15,
    combo_heal_mp: 4,
    combo_gheal_mp: 11,
    combo_triple_mp: 15,
    refill_on: false,
    refill_hp: 100,
    buy_arrow: false,
    arrow_less: 5001,
    arrow_keep: 10000,
    arrow_idle_sec: 5,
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
    "buff1", "buff2", "buff3", "potion", "undead", "soul", "heal", "arrow",
    "red", "whet", "party", "gheal", "remove", "ware1", "ware2"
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
    heal: "힐",
    arrow: "화살",
    red: "체력 회복제",
    whet: "숫돌",
    party: "파티 초대",
    gheal: "익힐",
    remove: "리무브",
    ware1: "1단 가속",
    ware2: "2단 가속",
    undead: "턴 언데드"
};

// 폰 ATS 매니저의 단축키 순서와 같다. ATS는 폰에서 따로 정하므로 맨 뒤에 둔다.
export const ATS_ACTIONS: readonly TurnAction[] = [
    "scroll", "talk", "home", "tele", "arrow", "red", "heal",
    "whet", "party", "soul", "gheal", "remove", "ats"
];

export const ATS_HELP: Partial<Record<TurnAction, string>> = {
    scroll: "사냥터로 이동해요. 개수도 확인해요.",
    talk: "마을과 상점으로 이동해요.",
    home: "개수를 확인하고 자동으로 구매해요.",
    tele: "사냥 중 자리를 옮겨요. 개수도 확인해요.",
    arrow: "개수만 확인해요.",
    red: "개수를 확인하고 자동으로 구매해요. 누르지는 않아요.",
    heal: "HP가 줄면 써요.",
    whet: "손상된 무기를 수리해요.",
    party: "출발 전 어스를 받을 때 써요.",
    soul: "MP를 회복해요. 없으면 [안 씀]을 골라 주세요.",
    gheal: "소울과 함께 쓰는 힐이에요. 없으면 [안 씀]을 골라 주세요.",
    remove: "커스 같은 나쁜 마법을 풀어요. 없으면 [안 씀]을 골라 주세요."
};

// 창고에서 꺼낼 물약 칸. 폰처럼 단축키 화면이 아니라 창고 설정에서 정한다.
export const WARE_ACTIONS = ["ware1", "ware2"] as const;
export type WareAction = typeof WARE_ACTIONS[number];

export const WARE_ITEMS: Readonly<Record<WareAction, readonly string[]>> = {
    ware1: ["강력 속도향상 물약", "속도향상 물약", "강화 초록 물약", "초록 물약"],
    ware2: ["용기의 물약", "엘븐 와퍼", "악마의 피"]
};

export function is_ware(action: string): action is WareAction {
    return action === "ware1" || action === "ware2";
}

// 기능을 켰을 때만 쓰는 ATS 매니저 칸. 사냥 중 계속 쓰는 키가 아니라 개수나 그림으로 출발을 막지 않는다.
export function town_action(action: TurnAction): boolean {
    return action === "red" || action === "whet" || action === "party"
        || action === "remove" || is_ware(action);
}

export function action_label(product: Product, action: TurnAction): string {
    return product === "ats" && action === "home" ? "귀환 주문서" : LABELS[action];
}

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
    if (is_ware(action)) {
        return product === "ats";
    }

    return product === "ats" ? ATS_ACTIONS.includes(action)
        : action === "scroll" || action === "talk" || action === "ats"
            || action === "tele" || action === "home" || !ATS_ACTIONS.includes(action);
}

const TURN_ONLY = ["undead_on", "eat_meat", "potion_on", "set_swap"] as const;
const ATS_ONLY = [
    "soul_on", "greater", "heal_on", "arrow_on", "buy_arrow", "combo_on", "refill_on",
    "debuff_on", "dmg_on", "party_on", "new_year_on", "buy_red",
    "ware1_on", "ware2_on", "scroll_ware"
] as const;

// 다른 프로그램의 기능은 저장돼 있어도 켜지지 않는다.
export function drop_foreign(settings: TurnSettings): void {
    for (const name of settings.product === "ats" ? TURN_ONLY : ATS_ONLY) {
        settings[name] = false;
    }
}

// ATS 매니저의 처음 값은 폰 앱과 같다. 장비 교체, 메디테이션, 버프 칸은 없다.
export function product_defaults(product: Product): TurnSettings {
    return product === "ats"
        ? {
            ...DEFAULT_TURN_SETTINGS,
            product,
            medi: NONE,
            set: NONE,
            undead: NONE,
            scroll: "F11",
            talk: "F9",
            tele_tab: "F1",
            heal: "F6",
            arrow: "F7",
            red: "F5",
            whet: "F12",
            party: "F5",
            soul_on: true,
            heal_on: true,
            arrow_on: true,
            buy_arrow: true,
            refill_on: true,
            debuff_on: true,
            dmg_on: true,
            party_on: true,
            buy_red: true,
            scroll_min: 11,
            home_min: 20,
            sell_nalppa: true,
            death_resume: false,
            loop_on: true,
            mp_return: 0,
            mp_full: 90,
            rest_max_min: 3
        }
        : { ...DEFAULT_TURN_SETTINGS };
}

// 소울 뒤에 쓸 힐. 고른 힐의 키가 없으면 다른 일반 힐을 쓰고, 둘 다 없으면 소울만 쓴다.
export function soul_heal(s: TurnSettings): "gheal" | "heal" | null {
    return s.greater && s.gheal !== NONE ? "gheal" : s.heal !== NONE ? "heal" : null;
}

// 화살을 읽어야 하는 기능이 하나라도 켜져 있는지 본다.
export function reads_arrows(s: TurnSettings): boolean {
    return s.product === "ats" && (s.arrow_on || s.arrow_idle_sec > 0 || s.buy_arrow);
}

// 시험판의 예전 ATS 처음 값. 손대지 않은 값은 폰과 같은 새 처음 값으로 바꾼다.
const OLD_ATS: Partial<TurnSettings> = {
    scroll: "F6", scroll_tab: "F2", talk: "F8", talk_tab: "F2",
    tele: "F11", tele_tab: "F2", home: "F12", home_tab: "F1",
    soul: NONE, soul_tab: "F1", heal: NONE, heal_tab: "F1", arrow: NONE, arrow_tab: "F1",
    soul_on: false, heal_on: false, arrow_on: false, buy_arrow: false,
    scroll_min: 1, home_min: 5, sell_nalppa: false, death_resume: true
};

export function upgrade_ats(source: Record<string, unknown>): Record<string, unknown> {
    if (source.product !== "ats" || Object.hasOwn(source, "gheal")) {
        return source;
    }

    const next = { ...source };

    for (const name of Object.keys(OLD_ATS) as (keyof TurnSettings)[]) {
        if (name.endsWith("_tab")) continue;

        const tab = `${name}_tab` as keyof TurnSettings;
        const same = next[name] === OLD_ATS[name]
            && (!Object.hasOwn(OLD_ATS, tab) || next[tab] === OLD_ATS[tab]);

        if (same) {
            delete next[name];
            delete next[tab];
        }
    }

    // 예전에는 익힐을 쓸 때 힐 칸에 익힐을 넣었다.
    if (next.greater === true && next.heal !== undefined) {
        next.gheal = next.heal;
        next.gheal_tab = next.heal_tab;
        delete next.heal;
        delete next.heal_tab;
    }

    return next;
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

    if ((action === "red" && !settings.buy_red)
        || (action === "whet" && !settings.dmg_on)
        || (action === "party" && !settings.party_on)
        || (action === "remove" && !(settings.debuff_on && settings.debuff_mode === 1))
        || (is_ware(action) && !settings[`${action}_on`])) {
        return false;
    }

    if (settings.combo_on && (action === "soul" || action === "heal" || action === "gheal")) {
        const unused = settings.combo_kind % 2 === 1 ? "heal" : "gheal";
        return action !== unused && settings[action] !== NONE;
    }

    const set = settings.soul_on && settings.soul !== NONE ? soul_heal(settings) : null;

    if ((action === "soul" && !settings.soul_on)
        || (action === "heal" && !settings.heal_on && set !== "heal")
        || (action === "gheal" && set !== "gheal")
        || (action === "arrow" && !reads_arrows(settings))) {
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
            || action === "undead" || action === "soul" || action === "heal"
            || action === "gheal" || action === "red" || action === "whet"
            || action === "party" || action === "remove" || is_ware(action);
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
    "soul_on", "greater", "heal_on", "arrow_on", "buy_arrow", "potion_on", "set_swap",
    "combo_on", "refill_on",
    "debuff_on", "dmg_on", "party_on", "new_year_on", "buy_red",
    "ware1_on", "ware2_on", "scroll_ware"
] as const satisfies readonly BooleanSetting[];

export const LIMITS: Readonly<Record<
    NumberSetting,
    readonly [number, number]
>> = {
    debuff_mode: [0, 1],
    debuff_wait_min: [1, 60],
    dmg_sec: [30, 600],
    dmg_min: [1, 99],
    party_wait_sec: [5, 300],
    red_min: [0, 99999],
    red_keep: [1, 999],
    hunt_max_min: [0, 600],
    ware1_item: [0, 3],
    ware1_less: [1, 9999],
    ware1_keep: [1, 9999],
    ware2_item: [0, 2],
    ware2_less: [1, 9999],
    ware2_keep: [1, 9999],
    soul_low_mp: [0, 100],
    soul_high_mp: [0, 100],
    gheal_delay: [0, 30],
    combo_kind: [0, 3],
    combo_goal: [0, 2],
    combo_triple_sec: [0, 600],
    combo_poly: [0, 5],
    combo_rate: [500, 5000],
    combo_max_hp: [1, 99999],
    combo_max_mp: [1, 99999],
    combo_soul_hp: [1, 9999],
    combo_soul_mp: [1, 9999],
    combo_heal_mp: [1, 9999],
    combo_gheal_mp: [1, 9999],
    combo_triple_mp: [1, 9999],
    refill_hp: [90, 100],
    arrow_less: [0, 30000],
    arrow_idle_sec: [0, 120],
    soul_hp: [0, 100],
    soul_sec: [5, 600],
    soul_low: [5, 600],
    soul_high: [5, 600],
    heal_delay: [0, 30],
    heal_hp: [0, 100],
    heal_mp: [0, 100],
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
                : settings[field];

        // ATS 매니저는 마을에 갈 때 말하는 두루마리를 꼭 쓴다.
        if (product === "ats" && action === "talk" && (value === NONE || value === "안 씀")) {
            // 처음 값을 그대로 둔다.
        } else if (action === "talk" && value === "안 씀") {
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

    // 소진형은 트리플이 있는 조합에서만 쓴다.
    if (settings.combo_on && settings.combo_kind < 2 && settings.combo_goal === 2) {
        settings.combo_goal = 1;
    }

    // 소울과 힐은 폰처럼 키가 없으면 그 기능만 쉰다. 자동 조합은 키가 있어야 시작한다.
    if (settings.combo_on) {
        const missing = (["soul", settings.combo_kind % 2 === 1 ? "gheal" : "heal"] as const)
            .filter((action) => settings[action] === NONE).map((action) => LABELS[action]);

        if (missing.length > 0) {
            error = `자동 조합에 필요한 ${missing.join("·")} 키를 단축키 설정에서 정해 주세요.`;
        }
    }

    if (settings.arrow_on && settings.buy_arrow
        && settings.arrow_keep < settings.arrow_min + 5) {
        error = "화살은 귀환 기준보다 5발 이상 많게 채우도록 정해 주세요.";
    }

    return { settings, error };
}
