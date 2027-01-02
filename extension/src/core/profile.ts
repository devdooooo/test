import {
    ACTIONS,
    DEFAULT_TURN_SETTINGS,
    check_turn_settings,
    product_action,
    route_place,
    set_route_place
} from "./turn_settings.ts";
import type {
    BooleanSetting,
    NumberSetting,
    TurnSettings
} from "./turn_settings.ts";
import {
    PC_PLACES,
    PORTAL_PLACES,
    place_blocked
} from "./hunt_loop.ts";

export const PROFILE_STORAGE = "turn_profiles";
export const UNDO_STORAGE = "turn_profile_undo";
export const PROFILE_MAX = 3;
export const PROFILE_NAME_MAX = 20;

export type ProfileId = 1 | 2 | 3;

export interface Profile {
    id: ProfileId;
    name: string;
    saved_at: number;
    settings: TurnSettings;
}

export interface ProfileChange {
    label: string;
    from: string;
    to: string;
}

export interface ProfileItem {
    id: string;
    label: string;
    get(settings: TurnSettings): number;
    show(value: number): string;
    allowed(settings: TurnSettings, value: number): boolean;
}

function prof_switch(id: BooleanSetting, label: string): ProfileItem {
    return {
        id,
        label,
        get: (s) => s[id] ? 1 : 0,
        show: (value) => value === 1 ? "켜짐" : "꺼짐",
        allowed: () => true
    };
}

function prof_num(
    id: NumberSetting,
    label: string,
    unit: string = ""
): ProfileItem {
    return {
        id,
        label,
        get: (s) => s[id],
        show: (value) => `${value}${unit}`,
        allowed: () => true
    };
}

// 단축키와 장비 세트 번호 등은 함께 복원하되 폰처럼 비교 목록에서 뺀다.
export const PROFILE_ITEMS: readonly ProfileItem[] = [
    prof_switch("loop_on", "시간마다 귀환"),
    prof_num("loop_min", "귀환 간격", "분"),
    prof_num("hp_return", "귀환 HP", "%"),
    prof_switch("hp_tele_on", "HP 낮으면 텔레포트"),
    prof_num("tele_hp", "텔레포트 HP", "%"),
    prof_num("tele_drop", "HP 급감", "%"),
    prof_switch("death_resume", "사망 후 사냥 재개"),
    prof_num("death_wait_min", "사망 후 대기", "분"),
    prof_switch("urgent_resume", "비상 귀환 후 사냥 재개"),
    prof_switch("trouble_resume", "문제 생기면 귀환 후 재개"),
    prof_num("turns", "최대 반복", "회"),
    prof_switch("home_clan", "혈맹 귀환 주문서"),
    prof_num("talk_wait_ms", "두루마리 이동 대기", "ms"),
    {
        id: "route",
        label: "PC방 던전",
        get: (s) => s.route === "PC" ? 1 : 0,
        show: (value) => value === 1 ? "켜짐" : "꺼짐",
        allowed: () => true
    },
    {
        id: "pc_place",
        label: "PC방 사냥터",
        get: (s) => route_place(s, "PC"),
        show: (value) => PC_PLACES[value]?.name ?? "",
        allowed: () => true
    },
    {
        id: "portal_place",
        label: "일그러짐 사냥터",
        get: (s) => route_place(s, "SCROLL"),
        show: (value) => PORTAL_PLACES[value] ?? "",
        allowed: (s, value) => !place_blocked(value, s.last_level)
    },
    prof_num("mp_return", "귀환 MP", "%"),
    prof_num("move_hp", "긴급 귀환 HP", "%"),
    prof_num("mp_full", "출발 MP", "%"),
    prof_num("rest_max_min", "최대 회복 시간", "분"),
    prof_num("tele_idle_sec", "MP 안 줄면 텔레포트", "초"),
    prof_num("tele_max_sec", "텔레포트 최대 간격", "초"),
    prof_switch("undead_on", "턴 언데드"),
    prof_num("undead_ring", "턴 언데드 범위", "범위"),
    prof_num("undead_spin_ms", "턴 언데드 간격", "ms"),
    prof_switch("sell_nalppa", "날빠 판매"),
    prof_switch("sell_mamul", "마물의 기운 판매"),
    prof_num("buff_gap_ms", "장비교환·버프 간격", "ms"),
    prof_switch("potion_on", "파란물약"),
    prof_switch("buy_scroll", "축순 구매"),
    prof_num("scroll_min", "축순 구매 기준", "개 미만"),
    prof_num("scroll_keep", "축순 유지", "개"),
    prof_switch("eat_meat", "배고프면 고기 먹기"),
    prof_switch("buy_tele", "순간이동 주문서 구매"),
    prof_num("tele_min", "순간이동 주문서 구매 기준", "개 미만"),
    prof_num("tele_keep", "순간이동 주문서 유지", "개"),
    prof_switch("buy_home", "귀환 주문서 구매"),
    prof_num("home_min", "귀환 주문서 구매 기준", "개 미만"),
    prof_num("home_keep", "귀환 주문서 유지", "개")
];

export function profile_changes(
    now: TurnSettings,
    next: TurnSettings
): ProfileChange[] {
    const changes: ProfileChange[] = [];

    for (const item of PROFILE_ITEMS) {
        const from = item.get(now);
        const to = item.get(next);

        if (from !== to && item.allowed(now, to)) {
            changes.push({
                label: item.label,
                from: item.show(from),
                to: item.show(to)
            });
        }
    }

    return changes;
}

function is_record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function is_foreign(name: keyof TurnSettings): boolean {
    return ACTIONS.some((action) => !product_action("ats", action)
        && (name === action || name === `${action}_tab`))
        || name === "potion_on" || name === "set_swap";
}

function is_profile_id(value: unknown): value is ProfileId {
    return value === 1 || value === 2 || value === 3;
}

function profile_name(value: string): string {
    return Array.from(value.trim()).slice(0, PROFILE_NAME_MAX).join("");
}

// 나중에 생긴 항목은 옛 프로필에 없어도 된다.
const LATER_FIELDS: ReadonlySet<keyof TurnSettings> = new Set([
    "eat_meat", "stop_on", "stop_min", "stop_at", "product",
    "soul", "heal", "arrow", "soul_tab", "heal_tab", "arrow_tab",
    "soul_on", "soul_hp", "soul_sec", "soul_low", "soul_high", "heal_delay",
    "greater", "heal_on", "heal_hp", "heal_mp", "heal_sec",
    "arrow_on", "arrow_min", "buy_arrow", "arrow_keep",
    "red", "whet", "party", "gheal", "remove",
    "red_tab", "whet_tab", "party_tab", "gheal_tab", "remove_tab",
    "soul_low_mp", "soul_high_mp", "gheal_delay", "arrow_less", "arrow_idle_sec",
    "refill_on", "refill_hp", "combo_on", "combo_kind", "combo_goal", "combo_triple_sec",
    "combo_poly", "combo_rate", "combo_max_hp", "combo_max_mp", "combo_soul_hp",
    "combo_soul_mp", "combo_heal_mp", "combo_gheal_mp", "combo_triple_mp",
    "ware1", "ware2", "ware1_tab", "ware2_tab", "debuff_on", "dmg_on", "party_on",
    "new_year_on", "buy_red", "ware1_on", "ware2_on", "scroll_ware", "debuff_mode",
    "debuff_wait_min", "dmg_sec", "dmg_min", "party_wait_sec", "red_min", "red_keep",
    "hunt_max_min", "ware1_item", "ware1_less", "ware1_keep", "ware2_item",
    "ware2_less", "ware2_keep"
] as const);

// 손상된 프로필을 기본 설정으로 덮어씌우지 않도록 검사한다.
function profile_settings(raw: unknown): TurnSettings | null {
    if (!is_record(raw)) {
        return null;
    }

    const checked = check_turn_settings(raw);

    if (checked.error !== null) {
        return null;
    }

    const names = Object.keys(DEFAULT_TURN_SETTINGS) as (keyof TurnSettings)[];

    for (const name of names) {
        if (!Object.hasOwn(raw, name)) {
            if (LATER_FIELDS.has(name)) continue;
            return null;
        }

        // 예전 귀환 HP만 상한 변경을 허용하고 다른 손상 값은 계속 거른다.
        const value = raw[name];
        if (name === "hp_return" && typeof value === "number"
            && Number.isInteger(value) && value >= 81 && value <= 95) continue;
        // 없어진 ATS 매니저 칸은 버리고 나머지를 살린다.
        if (raw.product === "ats" && is_foreign(name)) continue;
        if (value !== checked.settings[name]) {
            return null;
        }
    }

    // 옛 프로필을 다시 저장해도 누락된 선택을 꺼짐으로 바꾸지 않는다.
    if (!Object.hasOwn(raw, "eat_meat")) Reflect.deleteProperty(checked.settings, "eat_meat");
    return checked.settings;
}

export function read_profiles(raw: unknown): Profile[] {
    if (!Array.isArray(raw)) {
        return [];
    }

    const slots = new Map<ProfileId, Profile>();

    for (const entry of raw) {
        if (!is_record(entry) || !is_profile_id(entry.id)
            || typeof entry.name !== "string"
            || typeof entry.saved_at !== "number"
            || !Number.isSafeInteger(entry.saved_at)
            || entry.saved_at < 0) {
            continue;
        }

        const name = profile_name(entry.name);
        const settings = profile_settings(entry.settings);

        if (!name || settings === null) {
            continue;
        }

        const previous = slots.get(entry.id);

        if (previous && previous.saved_at > entry.saved_at) {
            continue;
        }

        slots.set(entry.id, {
            id: entry.id,
            name,
            saved_at: entry.saved_at,
            settings
        });
    }

    return [...slots.values()].sort((a, b) => a.id - b.id);
}

export function save_profile(
    list: readonly Profile[],
    id: number,
    name: string,
    settings: TurnSettings,
    at: number
): Profile[] {
    const profiles = read_profiles(list);
    const title = profile_name(name);

    if (!title) {
        throw new RangeError("프로필 이름을 입력해 주세요.");
    }

    if (!Number.isSafeInteger(at) || at < 0) {
        throw new RangeError("저장 시각을 확인해 주세요.");
    }

    const slot = id === 0
        ? ([1, 2, 3] as const).find((n) => !profiles.some((p) => p.id === n))
        : id;

    if (slot === undefined) {
        throw new RangeError("프로필은 3개까지 저장할 수 있어요.");
    }

    if (!is_profile_id(slot)) {
        throw new RangeError("프로필 자리를 확인해 주세요.");
    }

    const snapshot = profile_settings(settings);

    if (snapshot === null) {
        throw new RangeError("턴사냥 설정을 확인해 주세요.");
    }

    const result = profiles.filter((p) => p.id !== slot);

    result.push({
        id: slot,
        name: title,
        saved_at: at,
        settings: snapshot
    });

    return result.sort((a, b) => a.id - b.id);
}

export function delete_profile(
    list: readonly Profile[],
    id: number
): Profile[] {
    return read_profiles(list).filter((profile) => profile.id !== id);
}

export function apply_profile(
    now: TurnSettings,
    profile: Profile | TurnSettings
): TurnSettings {
    const source = "settings" in profile ? profile.settings : profile;
    const next = profile_settings(source);

    if (next === null) {
        throw new RangeError("프로필 설정을 확인해 주세요.");
    }

    next.eat_meat ??= now.eat_meat;
    next.product = now.product;
    next.last_level = now.last_level;
    next.stop_on = now.stop_on;
    next.stop_min = now.stop_min;
    next.stop_at = now.stop_at;

    // 지금 레벨로 들어갈 수 없는 일반 사냥터는 기존 선택을 유지한다.
    if (place_blocked(route_place(next, "SCROLL"), now.last_level)) {
        set_route_place(next, "SCROLL", route_place(now, "SCROLL"));
    }

    return next;
}
