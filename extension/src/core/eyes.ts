import type { Place } from "./place.ts";
import type { SlotValue } from "./slots.ts";

export interface SlotView {
    tab: 1 | 2 | 3 | null;
    slots: SlotValue[];
}
import type { Point } from "./ports.ts";

export type Zone = "SAFE" | "NORMAL" | "COMBAT" | "UNKNOWN";

// 좌표는 모두 게임 화면 1440x1080 기준이다.
export interface Look {
    at: number;                 // 이 화면을 받은 시각 (Date.now)
    sequence: number;           // 새 화면마다 커진다
    hp: number | null;          // 막대 %. 못 읽으면 null
    mp: number | null;
    zone: Zone;
    zone_seen: boolean;         // 이번 화면에서 존 글자를 실제로 읽음
    town_combat: boolean;       // 마을 안 전투존. zone은 SAFE로 둔다
    place: Place | null;
    other_place: boolean;       // 아는 곳과 다른 또렷한 이름
    ats: boolean;               // ATS 아이콘 켜짐
    ats_time: boolean;          // ATS 남은시간 글자
    black: number;              // 게임 화면 가운데에서 새까만 점의 비율 0..1
}

export type ImageName =
    | "bookmark"
    | "opt_land"
    | "opt_abyss"
    | "opt_step"
    | "portal_title"
    | "shadow_hdr"
    | "shadow_abyss"
    | "menu_restart"
    | "menu_cancel"
    | "time_over";

export interface Hit extends Point {    // x, y는 누를 자리(가운데)
    left: number;
    top: number;
    width: number;
    height: number;
    score: number;
    yellow: boolean;            // 고를 수 있는 노란 줄
}

export interface PortalView {
    at: number;
    label: Point;               // 이름표 왼쪽 위
    clear: boolean;             // 이름표가 또렷함
    pick: (Point & { free: number; visible: number }) | null;
}

export interface MenuLine {
    y: number;
    yellow: boolean;
}

export interface Eyes {
    look(): Look | null;                                    // 가장 새 판독
    next(after: number, timeout: number): Promise<Look | null>;  // sequence > after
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
