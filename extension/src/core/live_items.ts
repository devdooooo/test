import { schedule_label } from "./scheduled_stop.ts";
import {
    LIMITS,
    NONE,
    route_place,
    set_route_place,
    set_turn_route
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

export const LIVE_GROUPS = {
    ASSIST: { title: "요정 ATS", timing: "바로" },
    PLACE: { title: "사냥터", timing: "다음 이동부터" },
    HUNT: { title: "사냥 시간", timing: "바로" },
    BUY: { title: "구매", timing: "다음 구매부터" },
    DANGER: { title: "위험", timing: "바로" },
    HEAL: { title: "회복", timing: "바로" },
    ETC: { title: "기타", timing: "바로" }
} as const;

export type LiveGroup = keyof typeof LIVE_GROUPS;
export type LiveKind = "toggle" | "num" | "pick";

export interface LiveItem {
    id: string;
    name: string;
    group: LiveGroup;
    kind: LiveKind;
    min: number;
    max: number;
    step: number;
    unit: string;
    zero_off: boolean;
    names: readonly string[];
    timing: string;
    visible(settings: TurnSettings): boolean;
    hint(settings: TurnSettings): string | null;
    get(settings: TurnSettings): number;
    set(settings: TurnSettings, value: number): void;
    blocked(settings: TurnSettings, index: number): boolean;
}

type LiveOptions = Partial<Pick<
    LiveItem,
    "step" | "unit" | "zero_off" | "timing" | "visible" | "hint" | "blocked"
>>;

function live_base(
    id: string,
    name: string,
    group: LiveGroup,
    kind: LiveKind
): LiveItem {
    return {
        id,
        name,
        group,
        kind,
        min: 0,
        max: 1,
        step: 1,
        unit: "",
        zero_off: false,
        names: [],
        timing: "",
        visible: () => true,
        hint: () => null,
        get: () => 0,
        set: () => {},
        blocked: () => false
    };
}

function live_toggle(
    id: BooleanSetting,
    name: string,
    group: LiveGroup,
    options: LiveOptions = {}
): LiveItem {
    return {
        ...live_base(id, name, group, "toggle"),
        ...options,
        get: (settings) => settings[id] ? 1 : 0,
        set: (settings, value) => {
            if (Number.isSafeInteger(value)) {
                settings[id] = value > 0;
            }
        }
    };
}

function live_num(
    id: NumberSetting,
    name: string,
    group: LiveGroup,
    options: LiveOptions = {}
): LiveItem {
    const [min, max] = LIMITS[id];

    return {
        ...live_base(id, name, group, "num"),
        min,
        max,
        ...options,
        get: (settings) => settings[id],
        set: (settings, value) => {
            if (Number.isSafeInteger(value)) {
                settings[id] = Math.min(max, Math.max(min, value));
            }
        }
    };
}

function live_pick(
    id: string,
    name: string,
    names: readonly string[],
    get: LiveItem["get"],
    write: LiveItem["set"],
    options: LiveOptions = {}
): LiveItem {
    const max = names.length - 1;
    const blocked = options.blocked ?? (() => false);

    return {
        ...live_base(id, name, "PLACE", "pick"),
        ...options,
        names,
        max,
        get,
        blocked,
        set: (settings, value) => {
            if (!Number.isSafeInteger(value)) {
                return;
            }

            const index = Math.min(max, Math.max(0, value));

            if (!blocked(settings, index)) {
                write(settings, index);
            }
        }
    };
}

export function live_buy_hint(
    less: number,
    keep: number,
    floor: number = 0
): string | null {
    const limit = Math.max(less, floor);

    if (limit <= 0) {
        return "구매 기준이 0이면 구매하지 않아요.";
    }

    if (keep < limit) {
        return `${limit}개 이상 채우도록 정해 주세요.`;
    }

    return null;
}

function live_buy(
    name: string,
    on: "buy_scroll" | "buy_tele" | "buy_home",
    less: "scroll_min" | "tele_min" | "home_min",
    keep: "scroll_keep" | "tele_keep" | "home_keep",
    magic: boolean = false
): LiveItem[] {
    const visible = (settings: TurnSettings): boolean =>
        settings[on] && !(on === "buy_tele" && settings.tele_magic);

    const title = magic ? `${name} (마법)` : name;

    return [
        live_toggle(on, `${title} 자동 구매`, "BUY"),
        live_num(less, `${name} 미만`, "BUY", {
            step: 5,
            visible
        }),
        live_num(keep, `${name} 까지`, "BUY", {
            step: 5,
            visible,
            hint: (settings) => visible(settings)
                ? live_buy_hint(settings[less], settings[keep])
                : null
        })
    ];
}

export function live_timing(item: LiveItem): string {
    return item.timing || LIVE_GROUPS[item.group].timing;
}

export function live_display_name(item: LiveItem): string {
    return item.timing ? `${item.name} (${item.timing})` : item.name;
}

export function live_items(
    settings?: Pick<TurnSettings, "tele_magic">
): LiveItem[] {
    return [
        live_num("hp_return", "귀환 HP", "DANGER", {
            unit: "%"
        }),
        live_toggle("hp_tele_on", "HP 낮으면 텔레포트", "DANGER"),
        live_num("tele_hp", "텔레포트 HP", "DANGER", {
            unit: "%"
        }),
        live_num("tele_drop", "1초 HP 감소 텔레포트", "DANGER", {
            unit: "%",
            zero_off: true
        }),
        live_toggle("loop_on", "시간마다 귀환", "HUNT"),
        live_num("loop_min", "사냥 시간", "HUNT", {
            unit: "분",
            visible: (s) => s.loop_on
        }),
        live_toggle("stop_on", "예약 종료", "HUNT"),
        live_num("stop_min", "종료까지", "HUNT", {
            unit: "분", step: 10, visible: (s) => s.stop_on, hint: schedule_label
        }),
        live_num("mp_return", "귀환 MP", "DANGER", {
            unit: "%"
        }),
        live_num("tele_idle_sec", "화살 안 줄면 텔레포트", "DANGER", {
            unit: "초"
        }),
        live_num("tele_max_sec", "텔레포트 최대 간격", "DANGER", {
            unit: "초",
            zero_off: true
        }),
        live_num("soul_hp", "소울 최소 HP", "ASSIST", { unit: "%" }),
        live_num("heal_hp", "힐 사용 HP", "ASSIST", { unit: "%" }),
        live_num("arrow_min", "화살 귀환 기준", "ASSIST", { unit: "발" }),
        live_pick(
            "route",
            "던전",
            ["일반 · 축순", "PC방 · 오라클"],
            (s) => s.route === "PC" ? 1 : 0,
            (s, index) => set_turn_route(s, index === 1 ? "PC" : "SCROLL")
        ),
        live_pick(
            "pc_place",
            "사냥터",
            PC_PLACES.map((place) => place.name),
            (s) => route_place(s, "PC"),
            (s, index) => set_route_place(s, "PC", index),
            {
                visible: (s) => s.route === "PC"
            }
        ),
        live_pick(
            "portal_place",
            "사냥터",
            PORTAL_PLACES,
            (s) => route_place(s, "SCROLL"),
            (s, index) => set_route_place(s, "SCROLL", index),
            {
                visible: (s) => s.route === "SCROLL",
                blocked: (s, index) => place_blocked(index, s.last_level)
            }
        ),
        live_num("mp_full", "출발 MP", "HEAL", {
            unit: "%",
            timing: "다음 출발"
        }),
        live_toggle("potion_on", "파란물약", "HEAL", {
            timing: "다음 출발",
            hint: (s) => s.potion === NONE
                ? "단축키에서 파란물약 칸을 정해 주세요"
                : null
        }),
        live_toggle("sell_nalppa", "날빠 판매", "ETC", {
            timing: "다음 판매"
        }),
        ...live_buy("축순", "buy_scroll", "scroll_min", "scroll_keep"),
        ...live_buy(
            "순간이동",
            "buy_tele",
            "tele_min",
            "tele_keep",
            settings?.tele_magic ?? true
        ),
        ...live_buy("귀환 주문서", "buy_home", "home_min", "home_keep")
    ];
}

// 이동 방법만 바꿔서 새로 보이게 된 사냥터도 저장 전에 검사한다.
export function live_blocked_item(
    original: TurnSettings,
    draft: TurnSettings
): LiveItem | null {
    for (const item of live_items(draft)) {
        if (item.kind !== "pick" || !item.visible(draft)) {
            continue;
        }

        const value = item.get(draft);
        const changed = value !== item.get(original);
        const activated = !item.visible(original);

        if ((changed || activated) && item.blocked(draft, value)) {
            return item;
        }
    }

    return null;
}
