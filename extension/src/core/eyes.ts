import type { Amount } from "./font.ts";
import type { Place } from "./place.ts";
import type { Point } from "./ports.ts";
import type { SlotValue } from "./slots.ts";

export interface SlotView {
    tab: 1 | 2 | 3 | null;
    slots: SlotValue[];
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
    "enter_room"
] as const;

export type ImageName = typeof IMAGE_NAMES[number];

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
    look(): Look | null;
    next(after: number, timeout: number): Promise<Look | null>;
    find(name: ImageName, timeout?: number): Promise<Hit[]>;
    portal(
        previous: boolean,
        avoid: readonly Point[],
        timeout?: number
    ): Promise<PortalView | null>;
    equip(timeout?: number): Promise<1 | 2 | null>;
    slots(timeout?: number): Promise<SlotView>;
    lines(timeout?: number): Promise<MenuLine[]>;
    thumb(timeout?: number): Promise<Uint8Array | null>;
}
