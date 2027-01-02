import { names } from "./slot_identity.ts";
import type { SlotValue } from "./slots.ts";
import type { StockAction } from "./supply.ts";
import { action_tab, type TurnAction, type TurnSettings } from "./turn_settings.ts";

export interface Icon {
    id: string | null;
    score: number;
    tp: number;
    ret: number;
    sequence: number;
    at: number;
    cell: number;
}

export function valid_icon(value: unknown, tab: unknown): value is Icon {
    if (!value || typeof value !== "object" || Object.keys(value).length !== 7) return false;
    const v = value as Icon;
    return (v.id === null || v.id === "TELE" || names.includes(v.id))
        && [v.score, v.tp, v.ret].every(n => Number.isFinite(n) && Math.abs(n) <= 1.00001)
        && [v.sequence, v.at, v.cell].every(n => Number.isSafeInteger(n) && n >= 0)
        && v.cell < 24 && Math.floor(v.cell / 8) + 1 === tab;
}

export interface Sample extends Icon {
    value: SlotValue;
    cleared: boolean;
}

// 기능을 등록한 칸 번호. 세 탭을 이어 0부터 23까지다.
export function slot_cell(s: TurnSettings, action: TurnAction): number {
    return (Number(action_tab(s, action).slice(1)) - 1) * 8 + Number(s[action].slice(1)) - 5;
}

// 출발 전에 그림을 확인하는 요정 기능
export type ElfAction = "soul" | "heal" | "gheal" | "arrow";

// ATS 매니저 단축키마다 들어 있어야 할 그림. 폰 앱과 같다.
export const ELF_ICONS: Partial<Record<TurnAction, readonly string[]>> = {
    soul: ["SOUL"],
    heal: ["HEAL", "EXTRA", "GREATER"],
    gheal: ["EXTRA", "GREATER"],
    arrow: ["ARROW"],
    red: ["RED"],
    whet: ["WHET"],
    party: ["PARTY"],
    remove: ["REMOVE"]
};

// 그 기능의 칸에 보여야 하는 그림. 정해진 그림이 없는 기능은 null이다.
export function slot_pictures(s: TurnSettings, action: TurnAction): readonly string[] | null {
    const ids: Partial<Record<TurnAction, readonly string[]>> = {
        ...ELF_ICONS,
        scroll: ["TELE"],
        talk: ["TALK"],
        tele: s.tele_magic ? ["TELEPORT"] : ["TP", "TELE", "TELEPORT"],
        home: ["RET"],
        inn: ["KEY"],
        set: ["EQUIP"],
        medi: ["MEDI"],
        undead: ["TURN"]
    };

    return ids[action] ?? null;
}

export function target(s: TurnSettings, action: StockAction) {
    const tab = action_tab(s, action);
    const key = s[action];
    const cell = slot_cell(s, action);
    const name = action === "red" ? "체력 회복제" : action === "home" ? (s.home_clan ? "혈맹 귀환 주문서" : "귀환 주문서")
        : action === "tele" ? "순간이동 주문서" : "축순";
    const expected = action === "red" ? "RED" : action === "home" ? "RET" : action === "tele" ? "TP" : "TELE";
    return { cell, name, expected, place: `${tab} 탭 ${key} 칸`, key: `${name}/${tab}/${key}` };
}

export function judge(samples: readonly Sample[], expected: string, buyTele: boolean) {
    const frames = [...new Map(samples.map(v => [v.sequence, v])).values()];
    const other = new Set<string>();
    let wrong: string | null = null;
    let exception = false;
    for (const { id } of frames) {
        if (id === expected) return { kind: "OK", id } as const;
        if (!id) continue;
        if (expected === "TP" && (id === "TELEPORT" || (!buyTele && id === "TELE"))) {
            exception = true;
        }
        if (other.has(id)) wrong = id;
        other.add(id);
    }
    if (exception) return { kind: "OK", id: null } as const;
    if (wrong) return { kind: "WRONG", id: wrong } as const;
    if (frames.length >= 2 && frames.every(v => !v.id && v.value === "empty")
        && frames.at(-1)!.at - frames[0]!.at >= 1000) {
        return { kind: "EMPTY", id: null } as const;
    }
    const clean = frames.filter(v => v.cleared);
    if (expected !== "RED" && clean.length >= 3 && clean.every(v => v.value === "none"
        && (expected === "RET" ? v.ret : v.tp) <= 0.60)) {
        return { kind: "WRONG", id: null } as const;
    }
    return { kind: "UNSURE", id: null } as const;
}

export const descriptions: Record<string, string> = {
    TP: "순간이동 주문서", RET: "귀환 주문서", TELE: "축순", TELEPORT: "순간이동 마법",
    TALK: "말하는 두루마리", KEY: "여관열쇠", HEAL: "힐", EXTRA: "엑스트라 힐",
    GREATER: "그레이터 힐", SOUL: "소울", MEDI: "메디테이션", TURN: "턴 언데드",
    MIGHT: "마이트", HASTE: "헤이스트", DEX: "덱스", TORNADO: "토네이도",
    REMOVE: "리무브 커스", BLESSW: "블레스 웨폰", ARROW: "화살", WHET: "숫돌",
    RED: "빨간 물약", WAFER: "와퍼", PARTY: "파티", ORANGE: "주황 물약",
    GREEN: "초록 물약", FEATHER: "깃털", PET: "펫", EQUIP: "장비교환", HOLYWALK: "홀리 워크"
};
