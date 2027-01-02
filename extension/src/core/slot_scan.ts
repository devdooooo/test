import {
    ACTIONS,
    NONE,
    action_enabled,
    product_action,
    town_action,
    TURN_TABS,
    uses_tab
} from "./turn_settings.ts";
import type {
    TurnAction,
    TurnSettings,
    TurnTab
} from "./turn_settings.ts";
import { descriptions, slot_pictures } from "./slot_check.ts";
import type { SlotValue } from "./slots.ts";

export interface SlotIcons {
    tab: 1 | 2 | 3 | null;
    slots: SlotValue[];
    icons: string[];
    ids?: (string | null)[];
}

export type SlotBook = Record<TurnTab, SlotIcons>;

export interface SlotScanPort {
    now(): number;
    current(): boolean;
    read(timeout: number): Promise<SlotIcons>;
    focus(): Promise<void>;
    press(tab: TurnTab): Promise<void>;
}

export interface SlotJudgment {
    level: "normal" | "warning" | "error";
    message: string;
    icon: string | null;
    count: number | null;
}

const TAB_TIMEOUT_MS = 1500;
const ICON_LIMIT = 20 * 1024;
const PNG_PREFIX = "data:image/png;base64,";

export class SlotScanError extends Error {
    constructor(message: string) {
        super(message);
        this.name = "SlotScanError";
    }
}

export function valid_slot_icon(value: unknown): value is string {
    if (typeof value !== "string"
        || value.length > ICON_LIMIT
        || !value.startsWith(PNG_PREFIX)) {
        return false;
    }

    const data = value.slice(PNG_PREFIX.length);

    return data.length >= 32
        && data.length % 4 === 0
        && data.startsWith("iVBORw0KGgo")
        && /^[A-Za-z0-9+/]+={0,2}$/.test(data);
}

export function valid_slot_icons(value: unknown): value is SlotIcons {
    if (typeof value !== "object" || value === null
        || Array.isArray(value)) {
        return false;
    }

    const item = value as Record<string, unknown>;

    if (Object.keys(item).length !== (Object.hasOwn(item, "ids") ? 4 : 3)
        || (Object.hasOwn(item, "ids") && (!Array.isArray(item.ids) || item.ids.length !== 8
            || !item.ids.every(id => id === null || typeof id === "string" && /^[A-Z]{2,16}$/.test(id))))
        || !Object.hasOwn(item, "tab")
        || !Object.hasOwn(item, "slots")
        || !Object.hasOwn(item, "icons")
        || !(item.tab === null || item.tab === 1
            || item.tab === 2 || item.tab === 3)
        || !Array.isArray(item.slots)
        || !Array.isArray(item.icons)
        || item.slots.length !== 8
        || item.icons.length !== 8) {
        return false;
    }

    for (let i = 0; i < 8; i++) {
        const slot: unknown = item.slots[i];

        if (item.tab === null && slot !== null) {
            return false;
        }

        if (slot !== null && slot !== "none" && slot !== "empty"
            && !(typeof slot === "number"
                && Number.isSafeInteger(slot)
                && slot >= 0 && slot <= 99999)) {
            return false;
        }

        if (!valid_slot_icon(item.icons[i])) {
            return false;
        }
    }

    return true;
}

export function valid_slot_book(value: unknown): value is SlotBook {
    if (typeof value !== "object" || value === null
        || Array.isArray(value) || Object.keys(value).length !== 3) {
        return false;
    }

    const book = value as Record<string, unknown>;

    return TURN_TABS.every((tab, index) => {
        const page = book[tab];

        return Object.hasOwn(book, tab)
            && valid_slot_icons(page)
            && page.tab === index + 1;
    });
}

export function judge_slot(
    settings: TurnSettings,
    action: TurnAction,
    book: SlotBook | null
): SlotJudgment {
    const key = settings[action];

    if (!uses_tab(settings, action)) {
        return {
            level: "normal",
            message: key === NONE ? "안 씀" : "탭 없음",
            icon: null,
            count: null
        };
    }

    const tab = settings[`${action}_tab`];
    const index = Number(key.slice(1)) - 5;
    const page = book?.[tab];
    const value = page?.slots[index];
    const icon = page?.icons[index] ?? null;
    const id = page?.ids?.[index];
    const pictures = slot_pictures(settings, action);
    const single = value === "none" && ((action === "home" && id === "RET")
        || (action === "tele" && !settings.tele_magic && id === "TP")
        || (action === "scroll" && id === "TELE"));
    const count = single ? 1 : typeof value === "number" ? value : null;

    const pc = settings.route === "PC";

    if (action === "scroll" && pc) {
        return { level: "normal", message: "PC방에서는 안 씀", icon, count };
    }

    // 기능을 꺼 둔 칸은 잘못돼 있어도 시작을 막지 않는다.
    if (town_action(action) && !action_enabled(settings, action)) {
        const other = Boolean(page && pictures && id && !pictures.includes(id));
        return {
            level: other ? "warning" : "normal",
            message: other ? "다른 그림 · 기능 꺼짐" : "기능 꺼짐",
            icon,
            count
        };
    }

    const duplicate = ACTIONS.some((other) =>
        other !== action
        && !(town_action(other) && !action_enabled(settings, other))
        && product_action(settings.product, other)
        && !(pc && other === "scroll")
        && uses_tab(settings, other)
        && settings[other] === key
        && settings[`${other}_tab`] === tab
    );

    if (duplicate) {
        return { level: "error", message: "같은 칸", icon, count };
    }

    if (!page) {
        return {
            level: "normal",
            message: "아직 안 읽음",
            icon: null,
            count: null
        };
    }

    // 열쇠가 없으면 방을 빌리고, 일반 이동에서는 말하는 두루마리 없이도 출발한다.
    if (value === "empty" && (action === "inn" || (action === "talk" && !pc))) {
        return {
            level: "warning",
            message: action === "inn" ? "빈 칸 · 방을 빌려서 가요"
                : "빈 칸 · 열쇠가 안 되면 멈춰요",
            icon,
            count
        };
    }

    if (value === "empty" && (action === "red" || action === "whet")) {
        return { level: "warning", message: "빈 칸 · 마을에서 사요", icon, count };
    }

    if (value === "empty") {
        return { level: "error", message: "빈 칸", icon, count };
    }

    if (value === null || value === undefined) {
        return {
            level: "warning",
            message: "못 읽음 · 눈으로 확인",
            icon,
            count
        };
    }

    if (pictures && id && !pictures.includes(id)) {
        return {
            level: "error",
            message: descriptions[id] ? `${descriptions[id]} 그림이에요` : "다른 그림",
            icon,
            count
        };
    }

    if (!single && value === "none" && (action === "scroll" || action === "home" || action === "arrow")) {
        return {
            level: "warning",
            message: "개수가 안 보여요",
            icon,
            count
        };
    }

    return { level: "normal", message: "아이콘 확인", icon, count };
}

export interface SlotFix {
    action: TurnAction;
    tab: TurnTab;
    key: string;
}

/** 지정한 칸의 그림이 확실히 다른 물건이면, 맞는 그림이 있는 빈자리를 찾아 준다. */
export function slot_fixes(
    settings: TurnSettings,
    book: SlotBook | null,
    allowed: (action: TurnAction, key: string) => boolean
): SlotFix[] {
    if (!book) {
        return [];
    }

    const actions = ACTIONS.filter((action) =>
        product_action(settings.product, action) && uses_tab(settings, action));
    const wrong = (action: TurnAction): boolean => {
        const pictures = slot_pictures(settings, action);
        const id = book[settings[`${action}_tab`]].ids?.[Number(settings[action].slice(1)) - 5];

        return Boolean(pictures && id && !pictures.includes(id));
    };
    const place = (tab: TurnTab, key: string): string => `${tab}/${key}`;
    const moving = actions.filter(wrong);
    const taken = new Set(actions.filter((action) => !moving.includes(action))
        .map((action) => place(settings[`${action}_tab`], settings[action])));
    const fixes: SlotFix[] = [];

    for (const action of moving) {
        const pictures = slot_pictures(settings, action)!;

        find: for (const tab of TURN_TABS) {
            for (let i = 0; i < 8; i++) {
                const key = `F${i + 5}`;
                const id = book[tab].ids?.[i];

                if (id && pictures.includes(id) && allowed(action, key)
                    && !taken.has(place(tab, key))) {
                    fixes.push({ action, tab, key });
                    taken.add(place(tab, key));
                    break find;
                }
            }
        }
    }

    // 한 칸이 막히면 그 칸을 기다리는 이동도 차례로 제외한다.
    let available = fixes;
    while (available.length > 0) {
        const next = available.filter((fix) => !moving.some((action) =>
            !available.some((item) => item.action === action)
            && place(settings[`${action}_tab`], settings[action]) === place(fix.tab, fix.key)));

        if (next.length === available.length) break;
        available = next;
    }

    return available;
}

export async function scan_slots(port: SlotScanPort): Promise<SlotBook> {
    function check(): void {
        if (!port.current()) {
            throw new SlotScanError("칸 읽기를 중지했습니다.");
        }
    }

    async function read(timeout: number): Promise<SlotIcons> {
        check();

        const page = await port.read(timeout);

        check();

        if (!valid_slot_icons(page)) {
            throw new SlotScanError("칸 그림 응답이 올바르지 않습니다.");
        }

        return page;
    }

    async function change(tab: TurnTab): Promise<SlotIcons> {
        const expected = Number(tab.slice(1));

        for (let attempt = 0; attempt < 2; attempt++) {
            check();
            await port.press(tab);
            check();

            const deadline = port.now() + TAB_TIMEOUT_MS;
            let matching = 0;

            while (port.now() < deadline) {
                const remaining = deadline - port.now();

                if (remaining <= 0) {
                    break;
                }

                let page: SlotIcons;

                try {
                    page = await read(remaining);
                } catch (error) {
                    check();

                    if (error instanceof SlotScanError
                        && error.message === "새 화면 대기 시간 초과") {
                        break;
                    }

                    throw error;
                }

                if (port.now() > deadline) {
                    break;
                }

                matching = page.tab === expected ? matching + 1 : 0;

                if (matching >= 2) {
                    return page;
                }
            }
        }

        throw new SlotScanError(
            `${tab} 탭 전환을 두 번 시도했지만 확인하지 못했습니다.`
        );
    }

    const initial = await read(TAB_TIMEOUT_MS);

    if (initial.tab === null) {
        throw new SlotScanError(
            "처음 탭을 읽지 못해 아무 키도 누르지 않았습니다."
        );
    }

    const original = TURN_TABS[initial.tab - 1]!;

    check();
    await port.focus();
    check();

    const book: Partial<SlotBook> = {};
    let moved = false;
    let restoring = false;

    try {
        // 다른 두 탭을 먼저 읽고 처음 탭도 새 화면으로 확인한다.
        const order = [
            ...TURN_TABS.filter((tab) => tab !== original),
            original
        ];

        for (const tab of order) {
            check();
            restoring = tab === original;
            moved = true;
            book[tab] = await change(tab);
        }

        check();

        if (!valid_slot_book(book)) {
            throw new SlotScanError("세 탭의 그림을 모두 읽지 못했습니다.");
        }

        return book;
    } catch (error) {
        if (moved && !restoring && port.current()) {
            try {
                await change(original);
            } catch {
                if (port.current()) {
                    throw new SlotScanError(
                        "칸 읽기에 실패했고 처음 탭 복귀도 확인하지 못했습니다."
                    );
                }
            }
        }

        throw error;
    }
}
