import type { Amount } from "./font.ts";
import type { Place } from "./place.ts";
import type { Point } from "./ports.ts";
import type { SlotValue } from "./slots.ts";

export interface SlotRange {
    lo: number;
    hi: number;
}

export interface SlotView {
    icon?: import("./slot_check.ts").Icon;
    travel?: import("./travel_icon.ts").TravelIcon[];
    tab: 1 | 2 | 3 | null;
    slots: SlotValue[];
    // 이전 판독기와 시험 자료에는 범위가 없다.
    ranges?: (SlotRange | null)[];
}

export interface ExpView {
    level: number | null;
    pct: number;
}

// 인벤토리 첫 칸 설명. label이 없으면 손상이 없다.
export interface DamageView {
    label: boolean;
    value: number | null;
}

export const DEBUFF_IDS = ["silence", "curse", "decay"] as const;
export type DebuffId = typeof DEBUFF_IDS[number];

export type PotionState = "ON" | "OFF" | "UNKNOWN";

export const USER_TEMPLATE_NAMES = [
    "bookmark", "opt_land", "opt_abyss", "opt_step", "talk_inn", "innkeeper",
    "rent", "enter_room", "talk_tria", "talk_town", "portal"
] as const;

export type UserTemplateName = typeof USER_TEMPLATE_NAMES[number];

export interface UserTemplate {
    w: number;
    h: number;
    v: number[];
}

export type UserTemplates = Partial<Record<UserTemplateName, UserTemplate>>;

export function is_user_template_name(
    value: unknown
): value is UserTemplateName {
    return typeof value === "string"
        && USER_TEMPLATE_NAMES.some((name) => name === value);
}

export type Zone = "SAFE" | "NORMAL" | "COMBAT" | "UNKNOWN";

export interface Look {
    at: number;
    sequence: number;
    hp: number | null;
    mp: number | null;
    /** 막대 위에 적힌 MP 숫자. 못 읽으면 null */
    mp_count?: Amount | null;
    zone: Zone;
    zone_seen: boolean;
    town_combat: boolean;
    place: Place | null;
    other_place: boolean;
    ats: boolean;
    ats_time: boolean;
    black: number;
}

export const IMAGE_NAMES = [
    "bookmark",
    "opt_land",
    "opt_abyss",
    "opt_step",
    "portal_title",
    "shadow_hdr",
    "shadow_abyss",
    "menu_restart",
    "menu_cancel",
    "time_over",
    "talk_inn",
    "ora_npc",
    "ora_title",
    "ora_land",
    "ora_abyss",
    "ora_shadow",
    "ora_shadow_abyss",
    "ora_floor_ask",
    "ora_floor_row",
    "ora_fl1",
    "ora_fl2",
    "innkeeper",
    "rent",
    "already",
    "qty_ok",
    "rented",
    "enter_room",
    "talk_tria",
    "shop_search",
    "sug_scroll",
    "filt_bless",
    "filt_opt",
    "res_row",
    "yes_no",
    "shop_row",
    "scroll_icon",
    "buy_btn",
    "buy_ok",
    "talk_town",
    "bius_title",
    "bius_buy",
    "talk_arrow",
    "arrow_npc",
    "arrow_title",
    "arrow_buy_btn",
    "row_silver",
    "row_tp",
    "row_cret",
    "row_ret",
    "arrow_buy_ok",
    "sell_btn",
    "sell_row",
    "sell_row2",
    "sell_ok",
    "pc_only",
    "ime_ko",
    "inv_close", "dmg_lbl", "row_red", "row_whet", "party_earth", "party_elf",
    "party_end", "party_join", "party_left", "talk_giran", "talk_kent", "wh_brave",
    "wh_cancel", "wh_clan", "wh_devil", "wh_find", "wh_green", "wh_green2",
    "wh_mine", "wh_ok", "wh_speed", "wh_strong", "wh_title", "wh_wafer",
    "portal"
] as const;

export type ImageName = typeof IMAGE_NAMES[number];

// 그림 왼쪽 위에서 누르는 자리까지의 거리다.
export const TAP_OFFSETS: Partial<Record<ImageName, Point>> = {
    talk_inn: { x: 27, y: 66 },
    talk_giran: { x: 60, y: 35 },
    filt_bless: { x: 97, y: 16 },
    yes_no: { x: 36, y: 12 },
    shop_row: { x: 67, y: 28 },
    buy_btn: { x: 38, y: 15 },
    qty_ok: { x: 30, y: 16 },
    ora_npc: { x: 103, y: 62 }
};

export function is_image_name(value: unknown): value is ImageName {
    return typeof value === "string"
        && IMAGE_NAMES.some((name) => name === value);
}

export interface Hit extends Point {
    left: number;
    top: number;
    width: number;
    height: number;
    score: number;
    yellow: boolean;
}

export interface PortalView {
    at: number;
    label: Point;
    clear: boolean;
    pick: (Point & { free: number; visible: number }) | null;
}

export interface MenuLine {
    y: number;
    yellow: boolean;
}

export interface Eyes {
    pickup?(fresh: boolean): Promise<import("./pickup.ts").Picked>;
    /** 걸려 있는 디버프 이름. 못 봤으면 빈 목록. only를 주면 그것만 본다 */
    debuffs?(only?: DebuffId, timeout?: number): Promise<DebuffId[]>;
    /** 가방 속 무기 설명의 손상도 */
    damage?(timeout?: number): Promise<DamageView>;
    meat?(timeout?: number): Promise<import("./meat_reading.ts").MeatView>;
    entry_scan?(enabled: boolean): Promise<void>;
    bookmark_top?(timeout?: number): Promise<Point | null>;
    ats_sample?(timeout?: number): Promise<import("./ats_rate.ts").AtsSample | null>;
    look(): Look | null;
    next(after: number, timeout: number): Promise<Look | null>;
    find(name: ImageName, timeout?: number): Promise<Hit[]>;
    portal(
        previous: boolean,
        avoid: readonly Point[],
        timeout?: number
    ): Promise<PortalView | null>;
    equip(timeout?: number): Promise<1 | 2 | null>;
    slots(timeout?: number, spellCell?: number, iconCell?: number): Promise<SlotView>;
    lines(timeout?: number): Promise<MenuLine[]>;
    thumb(timeout?: number): Promise<Uint8Array | null>;
    shop_qty(point: Point, timeout?: number): Promise<number | null>;
    unit_price(point: Point, timeout?: number): Promise<number | null>;
    buy_total(timeout?: number): Promise<number | null>;
    exp(timeout?: number): Promise<ExpView | null>;
    weight(timeout?: number): Promise<number | null>;
    shop_list(timeout?: number): Promise<Uint8Array | null>;
    blue_potion(timeout?: number): Promise<PotionState>;
    exp_recover(timeout?: number): Promise<boolean | null>;
    undead_sample?(point: Point, timeout?: number): Promise<import("./undead_rate.ts").UndeadSample | null>;
    crop_template(
        name: UserTemplateName,
        point: Point,
        timeout?: number
    ): Promise<UserTemplate | null>;
}
