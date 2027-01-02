import {
    ACTIONS,
    LABELS,
    allowed_turn_key,
    check_turn_settings,
    drop_foreign,
    is_turn_tab,
    product_action,
    route_place,
    set_route_place,
    set_turn_route
} from "./turn_settings.ts";

import type {
    TurnSettings,
    TabSetting,
    TurnRoute
} from "./turn_settings.ts";

import { place_blocked } from "./hunt_loop.ts";

export type ProfileValue = number | string | boolean;
export type ProfileJson = Record<string, ProfileValue>;
export type SharedSettings = Record<string, number | boolean>;

export interface SharedProfile {
    shared: SharedSettings;
    buttons: ProfileJson;
}

export interface ImportedProfile {
    settings: TurnSettings;
    skipped: string[];
    error: string | null;
}

function is_record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function valid_integer(value: unknown, min: number, max: number): value is number {
    return typeof value === "number" && Number.isSafeInteger(value)
        && value >= min && value <= max;
}

type FieldsOf<T> = {
    [K in keyof TurnSettings]: TurnSettings[K] extends T ? K : never
}[keyof TurnSettings];

type SwitchField = FieldsOf<boolean>;
type NumberField = FieldsOf<number>;

interface SwitchRule {
    id: string;
    label: string;
    field: SwitchField;
}

interface NumberRule {
    id: string;
    label: string;
    field: NumberField;
    min: number;
    max: number;
}

const SWITCHES: readonly SwitchRule[] = [
    { id: "huntLoopOn", label: "시간마다 귀환", field: "loop_on" },
    { id: "hpTele", label: "HP 낮으면 텔레포트", field: "hp_tele_on" },
    { id: "deathResume", label: "사망 후 사냥 재개", field: "death_resume" },
    { id: "urgentResume", label: "비상 귀환 후 사냥 재개", field: "urgent_resume" },
    { id: "troubleResume", label: "문제 생기면 귀환 후 재개", field: "trouble_resume" },
    { id: "retClan", label: "혈맹 귀환 주문서", field: "home_clan" },
    { id: "turnUndead", label: "턴 언데드", field: "undead_on" },
    { id: "sellNalppa", label: "날빠 판매", field: "sell_nalppa" },
    { id: "sellMamul", label: "마물의 기운 판매", field: "sell_mamul" },
    { id: "potionOn", label: "파란물약", field: "potion_on" },
    { id: "autoBuy", label: "축순 구매", field: "buy_scroll" },
    { id: "tpOn", label: "순간이동 주문서 구매", field: "buy_tele" },
    { id: "retOn", label: "귀환 주문서 구매", field: "buy_home" }
];

const NUMBERS: readonly NumberRule[] = [
    { id: "huntLoopMin", label: "귀환 간격", field: "loop_min", min: 1, max: 600 },
    { id: "hpReturn", label: "귀환 HP", field: "hp_return", min: 0, max: 95 },
    { id: "hpTelePct", label: "텔레포트 HP", field: "tele_hp", min: 1, max: 95 },
    { id: "teleHpDrop", label: "HP 급감", field: "tele_drop", min: 0, max: 100 },
    { id: "deathWaitMin", label: "사망 후 대기", field: "death_wait_min", min: 0, max: 120 },
    { id: "maxTurns", label: "최대 반복", field: "turns", min: 0, max: 999 },
    { id: "talkWait", label: "두루마리 이동 대기", field: "talk_wait_ms", min: 1000, max: 20000 },
    { id: "mpReturn", label: "귀환 MP", field: "mp_return", min: 0, max: 90 },
    { id: "berHp", label: "긴급 귀환 HP", field: "move_hp", min: 10, max: 99 },
    { id: "mpFull", label: "출발 MP", field: "mp_full", min: 50, max: 100 },
    { id: "restMaxMin", label: "최대 회복 시간", field: "rest_max_min", min: 1, max: 120 },
    { id: "teleIdleSec", label: "MP 안 줄면 텔레포트", field: "tele_idle_sec", min: 1, max: 60 },
    { id: "teleMaxSec", label: "텔레포트 최대 간격", field: "tele_max_sec", min: 0, max: 600 },
    { id: "undeadSpinMs", label: "턴 언데드 간격", field: "undead_spin_ms", min: 300, max: 1000 },
    { id: "undeadRing", label: "턴 언데드 범위", field: "undead_ring", min: 1, max: 2 },
    { id: "buffGap", label: "장비교환·버프 간격", field: "buff_gap_ms", min: 300, max: 10000 },
    { id: "scrollMin", label: "축순 구매 기준", field: "scroll_min", min: 0, max: 99999 },
    { id: "buyCount", label: "축순 유지", field: "scroll_keep", min: 1, max: 9999 },
    { id: "tpMin", label: "순간이동 주문서 구매 기준", field: "tele_min", min: 0, max: 99999 },
    { id: "tpKeep", label: "순간이동 주문서 유지", field: "tele_keep", min: 1, max: 999 },
    { id: "retMin", label: "귀환 주문서 구매 기준", field: "home_min", min: 0, max: 99999 },
    { id: "retKeep", label: "귀환 주문서 유지", field: "home_keep", min: 1, max: 999 }
];

const PHONE_ONLY = new Map<string, string>([
    ["attackTele", "공격 알림 텔레포트"],
    ["attackQuietSec", "공격 알림 대기"],
    ["rejoinOn", "다른 기기 접속 후 재접속"],
    ["buyGap", "방 대여 후 터치 간격"]
]);

// 폰 번호와 PC 번호를 따로 둬서 목록 순서가 바뀌어도 대응할 수 있다.
export const SHARED_PLACES = [
    { phone: 0, pc: 0, label: "버림받은 자들의 땅" },
    { phone: 1, pc: 1, label: "버림받은 자들의 땅:심연" },
    { phone: 2, pc: 2, label: "그림자 신전 1층" },
    { phone: 3, pc: 3, label: "그림자 신전 2층" },
    { phone: 4, pc: 4, label: "그림자 신전:심연" }
] as const;

const ROUTES: readonly { route: TurnRoute; id: string; label: string }[] = [
    { route: "PC", id: "pcDungeon", label: "PC방 사냥터" },
    { route: "SCROLL", id: "portalDungeon", label: "일그러짐 사냥터" }
];

function blocked(route: TurnRoute, place: number, level: number): boolean {
    return route === "SCROLL" && place_blocked(place, level);
}

export function is_profile_json(value: unknown): value is ProfileJson {
    if (!is_record(value)) {
        return false;
    }

    const entries = Object.entries(value);

    if (entries.length > 300) {
        return false;
    }

    for (const [key, item] of entries) {
        if (!/^[A-Za-z0-9_]{1,40}$/.test(key)) {
            return false;
        }

        if (typeof item === "boolean" || Number.isFinite(item)) {
            continue;
        }

        if (typeof item === "string" && Array.from(item).length <= 100) {
            continue;
        }

        return false;
    }

    try {
        return JSON.stringify(value).length <= 20000;
    } catch {
        return false;
    }
}

export function to_shared(settings: TurnSettings): SharedSettings {
    const shared: SharedSettings = {};

    for (const rule of SWITCHES) {
        const value = settings[rule.field];

        if (typeof value === "boolean") {
            shared[rule.id] = value ? 1 : 0;
        }
    }

    for (const rule of NUMBERS) {
        const value = settings[rule.field];

        if (valid_integer(value, rule.min, rule.max)) {
            shared[rule.id] = rule.field === "hp_return" ? Math.min(value, 80) : value;
        }
    }

    shared.pcRoom = settings.route === "PC" ? 1 : 0;

    for (const { route, id } of ROUTES) {
        const place = SHARED_PLACES.find(
            (item) => item.pc === route_place(settings, route)
        );

        if (place && !blocked(route, place.pc, settings.last_level)) {
            shared[id] = place.phone;
        }
    }

    return shared;
}

export function to_buttons(settings: TurnSettings): ProfileJson {
    const buttons: ProfileJson = {};

    for (const action of ACTIONS) {
        if (!product_action(settings.product, action)) {
            continue;
        }

        const field: TabSetting = `${action}_tab`;
        const key = settings[action];
        const tab = settings[field];

        if (typeof key === "string" && allowed_turn_key(action, key)) {
            buttons[`pc_key_${action}`] = key;
        }

        if (is_turn_tab(tab)) {
            buttons[`pc_tab_${action}`] = tab;
        }
    }

    // 폰도 버튼 설정에 저장하는 두 항목이다.
    if (typeof settings.set_swap === "boolean") {
        buttons.intSetIs2 = settings.set_swap;
    }

    if (typeof settings.tele_magic === "boolean") {
        buttons.tpMagic = settings.tele_magic;
    }

    if (!is_profile_json(buttons)) {
        throw new Error("설정이나 버튼 형식을 확인해 주세요");
    }

    return buttons;
}

export function to_profile(settings: TurnSettings): SharedProfile {
    return {
        shared: { ...to_shared(settings), eatMeat: settings.eat_meat },
        buttons: to_buttons(settings)
    };
}

function has(data: Record<string, unknown>, id: string): boolean {
    return Object.prototype.hasOwnProperty.call(data, id);
}

function read_buttons(
    settings: TurnSettings,
    buttons: Record<string, unknown>,
    skipped: Set<string>
): void {
    for (const action of ACTIONS) {
        if (!product_action(settings.product, action)) {
            continue;
        }

        const key_name = `pc_key_${action}`;
        const tab_name = `pc_tab_${action}`;
        const field: TabSetting = `${action}_tab`;

        if (has(buttons, key_name)) {
            const key = buttons[key_name];

            if (typeof key === "string" && allowed_turn_key(action, key)) {
                settings[action] = key;
            } else {
                skipped.add(`${LABELS[action]} 단축키`);
            }
        }

        if (has(buttons, tab_name)) {
            const tab = buttons[tab_name];

            if (is_turn_tab(tab)) {
                settings[field] = tab;
            } else {
                skipped.add(`${LABELS[action]} 탭`);
            }
        }
    }

    if (has(buttons, "intSetIs2")) {
        if (typeof buttons.intSetIs2 === "boolean") {
            settings.set_swap = buttons.intSetIs2;
        } else {
            skipped.add("지능 세트 번호");
        }
    }

    if (has(buttons, "tpMagic")) {
        if (typeof buttons.tpMagic === "boolean") {
            settings.tele_magic = buttons.tpMagic;
        } else {
            skipped.add("순간이동 마법");
        }
    }
}

export function from_shared(
    now: TurnSettings,
    data: unknown,
    buttons?: unknown
): ImportedProfile {
    const settings = { ...now };
    const skipped = new Set<string>();

    if (!is_record(data)) {
        return {
            settings,
            skipped: [],
            error: "설정이나 버튼 형식을 확인해 주세요"
        };
    }

    if (typeof data.eatMeat === "boolean") settings.eat_meat = data.eatMeat;

    for (const [id, label] of PHONE_ONLY) {
        if (has(data, id)) {
            skipped.add(label);
        }
    }

    for (const rule of SWITCHES) {
        if (!has(data, rule.id)) {
            continue;
        }

        const value = data[rule.id];

        if (valid_integer(value, 0, 1)) {
            settings[rule.field] = value === 1;
        } else {
            skipped.add(rule.label);
        }
    }

    for (const rule of NUMBERS) {
        if (!has(data, rule.id)) {
            continue;
        }

        const value = data[rule.id];

        if (valid_integer(value, rule.min, rule.max)) {
            settings[rule.field] = rule.field === "hp_return" ? Math.min(value, 80) : value;
        } else {
            skipped.add(rule.label);
        }
    }

    if (settings.mp_return >= settings.mp_full) {
        settings.mp_return = now.mp_return;
        settings.mp_full = now.mp_full;
        skipped.add("귀환 MP");
        skipped.add("출발 MP");
    }

    if (has(data, "pcRoom")) {
        if (valid_integer(data.pcRoom, 0, 1)) {
            set_turn_route(settings, data.pcRoom === 1 ? "PC" : "SCROLL");
        } else {
            skipped.add("PC방 던전");
        }
    }

    for (const { route, id, label } of ROUTES) {
        if (!has(data, id)) {
            continue;
        }

        const place = SHARED_PLACES.find((item) => item.phone === data[id]);

        if (place && !blocked(route, place.pc, now.last_level)) {
            set_route_place(settings, route, place.pc);
        } else {
            skipped.add(label);
        }
    }

    if (buttons !== undefined && buttons !== null) {
        if (is_profile_json(buttons)) {
            read_buttons(settings, buttons, skipped);
        } else {
            skipped.add("버튼 설정");
        }
    }

    drop_foreign(settings);
    const checked = check_turn_settings(settings);

    // 단축키 충돌 등은 화면에서 확인하기 전까지 적용하지 않는다.
    if (checked.error) {
        return {
            settings: { ...now },
            skipped: [...skipped],
            error: checked.error
        };
    }

    // PC 검사기가 기본값으로 바꾼 항목은 기존 값을 보존한다.
    for (const rule of NUMBERS) {
        if (checked.settings[rule.field] !== settings[rule.field]) {
            settings[rule.field] = now[rule.field];
            skipped.add(rule.label);
        }
    }

    if (settings.mp_return >= settings.mp_full) {
        settings.mp_return = now.mp_return;
        settings.mp_full = now.mp_full;
        skipped.add("귀환 MP");
        skipped.add("출발 MP");
    }

    return {
        settings,
        skipped: [...skipped],
        error: null
    };
}
