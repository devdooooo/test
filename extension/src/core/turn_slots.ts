import { try_clear_cursor } from "./cursor.ts";
import { descriptions, ELF_ICONS, slot_cell, slot_pictures, target, type ElfAction } from "./slot_check.ts";
import type { Eyes, Look, SlotRange, SlotView } from "./eyes.ts";
import type { Clock } from "./ports.ts";
import type { SlotValue } from "./slots.ts";
import { TeleSupply, TELE_SPELL_LOG } from "./tele_supply.ts";

import {
    ACTIONS,
    LABELS,
    NONE,
    action_enabled,
    action_tab,
    town_action,
    uses_tab
} from "./turn_settings.ts";

import type {
    TurnAction,
    TurnSettings,
    TurnTab
} from "./turn_settings.ts";

export const NO_TELE = "순간이동 주문서를 다 썼어요";

const CONFIRM_MS = 1000;
const COUNT_MS = 3000;
const RECENT_MS = 1000;
const SLOT_READ_MS = 250;
const CLEAR_MS = 400;

export class SlotFailure extends Error {
    /** 다른 물건이나 빈 칸이 아니라 칸을 읽지 못한 실패 */
    readonly unread: boolean;

    constructor(message: string, unread = false) {
        super(message);
        this.unread = unread;
    }
}

export interface TurnSlotsOptions {
    eyes: Eyes;
    clock: Clock;
    settings: TurnSettings;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    key(name: string): Promise<void>;
    check(): void;
    log(message: string): void;
    /** 채팅창을 눌러 마우스 커서를 퀵슬롯에서 치운다 */
    clear?(): Promise<void>;
}

function tab_number(tab: TurnTab): 1 | 2 | 3 {
    return tab === "F1" ? 1 : tab === "F2" ? 2 : 3;
}

function count_required(action: TurnAction): boolean {
    return action === "scroll" || action === "tele" || action === "home";
}

function slot_text(value: SlotValue): string {
    if (value === null) {
        return "못 읽음";
    }

    if (value === "none") {
        return "숫자 없음";
    }

    if (value === "empty") {
        return "빈 칸";
    }

    return `${value}개`;
}

export function slot_exhausted(value: SlotValue): boolean {
    return value === 0 || value === "none" || value === "empty";
}

export function slot_value(
    view: SlotView,
    settings: TurnSettings,
    action: TurnAction
): SlotValue {
    const tab = action_tab(settings, action);

    if (!uses_tab(settings, action) || view.tab !== tab_number(tab)) {
        return null;
    }

    const index = Number(settings[action].slice(1)) - 5;

    return view.slots[index] ?? null;
}

/** 사냥터에서 시작했는데 귀환 칸이 비어 있음 */
export class HomeEmpty extends SlotFailure {}

export class TurnSlots {
    private readonly options: TurnSlotsOptions;
    private readonly settings: TurnSettings;

    private confirmed: TurnTab | null = null;
    private confirmed_at = -Infinity;
    private generation = 0;
    private watch_after = -1;
    private watch_sequence = -1;
    private watch_started = -Infinity;
    private watch_busy = false;
    private watch_enabled = false;
    private supply = new TeleSupply();
    private exhausted = false;

    /** 이번 사냥에서 귀환 주문서를 지정한 칸에서 확인했는지 */
    home_checked = false;
    /** 마지막으로 본 여관열쇠 칸이 비어 있었는지 */
    inn_empty = false;
    /** 화살 숫자를 일부만 읽었을 때의 범위 */
    arrow_range: SlotRange | null = null;

    constructor(options: TurnSlotsOptions) {
        this.options = options;
        this.settings = options.settings;
        if (this.settings.tele_magic) this.supply.confirm("none");
    }

    private now(): number {
        return this.options.clock.now();
    }

    private remember(tab: TurnTab): void {
        this.confirmed = tab;
        this.confirmed_at = this.now();
    }

    /** 탭 키를 이 클래스 밖에서 눌렀으면 아는 탭을 지운다 */
    forget(): void {
        this.confirmed = null;
        this.confirmed_at = -Infinity;
    }

    private recent(tab: TurnTab): boolean {
        const age = this.now() - this.confirmed_at;

        return this.confirmed === tab && age >= 0 && age <= RECENT_MS;
    }

    read_view(timeout?: number, iconCell?: number): Promise<SlotView> {
        const s = this.settings;
        // 각 탭의 F5~F12 중 마법으로 지정한 한 칸만 수량 판독에서 제외한다.
        const cell = s.tele_magic && uses_tab(s, "tele")
            ? (tab_number(s.tele_tab) - 1) * 8 + Number(s.tele.slice(1)) - 5
            : undefined;
        return this.options.eyes.slots(timeout, cell, iconCell);
    }

    // 판독 요청 하나를 유지하고 위험 판단에서 발생한 예외는 그대로 전파한다.
    private async sample(timeout: number, cell?: number, watch = false): Promise<SlotView | null> {
        this.options.check();
        if (timeout <= 0) return null;
        const supply = this.supply;
        const end = this.now() + timeout;
        const request = this.read_view(timeout, cell).catch(() => null);
        let view: SlotView | null | undefined;
        if (watch) {
            void request.then(value => { view = value; });
            await this.options.read();
            while (view === undefined) {
                const left = end - this.now();
                if (left <= 0) return null;
                await Promise.race([request, this.options.clock.wait(Math.min(50, left))]);
                await this.options.read();
            }
        } else {
            view = await request;
        }
        this.options.check();
        if (!view || supply !== this.supply) return null;

        if (!this.settings.tele_magic && uses_tab(this.settings, "tele")) {
            supply.observe_number(slot_value(view, this.settings, "tele"));
        }
        return view;
    }

    /** 커서가 퀵슬롯 위에 있으면 물건 설명이 칸을 가린다. 커서를 치우고 다시 확인해도 되면 true */
    private async clear_cursor(error: unknown, safe: boolean): Promise<boolean> {
        if (!(error instanceof SlotFailure) || !error.unread || !this.options.clear) {
            return false;
        }

        if (safe) {
            const look = await this.options.read();

            if (look.zone !== "SAFE" || look.town_combat) {
                return false;
            }
        }

        return this.move_cursor();
    }

    private async move_cursor(): Promise<boolean> {
        if (!this.options.clear) return false;

        this.options.log("퀵슬롯을 못 읽음 → 채팅창을 눌러 커서를 치우고 다시 확인");
        await try_clear_cursor(() => this.options.clear!(), message => this.options.log(message));
        await this.options.pause(CLEAR_MS);
        return true;
    }

    private async select(tab: TurnTab, urgent: boolean): Promise<void> {
        try {
            await this.select_once(tab, urgent);
        } catch (error) {
            if (urgent || !await this.clear_cursor(error, false)) {
                throw error;
            }

            await this.select_once(tab, false);
        }
    }

    private async select_once(tab: TurnTab, urgent: boolean): Promise<void> {
        if (urgent && this.recent(tab)) {
            return;
        }

        for (let attempt = 0; attempt < 2; attempt++) {
            this.confirmed = null;
            this.confirmed_at = -Infinity;

            const initial = await this.options.read();
            const field = !urgent && !initial.town_combat
                && (initial.zone === "COMBAT" || (initial.zone === "UNKNOWN" && initial.ats));
            await this.options.key(tab);
            await this.options.pause(120);

            const started = this.now();
            let end = started + CONFIRM_MS;
            let retry = false;
            let reason = "새 화면 없음";
            let elapsed = 0;
            let sequence = initial.sequence;
            let last_frame = started;

            for (;;) {
                const look = await this.options.read();
                if (look.sequence > sequence && this.now() < end) {
                    sequence = look.sequence;
                    const at = this.now();
                    last_frame = at;
                    const limit = retry ? Math.min(3000, end - at) : 3000;
                    const view = await this.sample(urgent ? 60 : limit, undefined, field);
                    elapsed = this.now() - at;
                    reason = view ? "탭 안 보임" : elapsed >= limit ? "늦음" : "새 화면 없음";

                    if (view && view.tab !== null) {
                        if (view.tab === tab_number(tab)) {
                            this.remember(tab);
                            return;
                        }
                        reason = "다른 탭 표시";
                        if (!field || (attempt === 0 && !retry && elapsed < SLOT_READ_MS)) {
                            this.options.log(tab + " 탭 판독 " + elapsed + "ms · " + reason);
                            break;
                        }
                    }
                }
                if (urgent) return;
                if (this.now() >= end) {
                    if (this.now() - last_frame - elapsed >= CONFIRM_MS) reason = "새 화면 없음";
                    const details = " · 판독 " + elapsed + "ms · " + reason
                        + " · 전체 " + (this.now() - started) + "ms";
                    if (!field || retry) {
                        const message = tab + " 탭을 확인하지 못했어요" + details;
                        this.options.log(message);
                        throw new SlotFailure(message, !field && reason === "탭 안 보임");
                    }
                    if (reason === "탭 안 보임") {
                        await this.move_cursor();
                    }
                    retry = true;
                    end = this.now() + 5000;
                    this.options.log(tab + details + " → 5초 재확인");
                }
                const left = end - this.now();
                if (left > 0) await this.options.pause(Math.min(50, left));
            }
        }

        throw new SlotFailure(`${tab} 탭으로 바뀌지 않았어요`);
    }

    async prepare(action: TurnAction, urgent = false): Promise<void> {
        if (uses_tab(this.settings, action)) {
            const tab = action_tab(this.settings, action);
            // 매번 현재 탭을 판독하고, 일치할 때만 재선택과 120ms 대기를 생략한다.
            if (action === "undead" && (await this.sample(60))?.tab === tab_number(tab)) {
                this.remember(tab);
                return;
            }
            await this.select(tab, urgent);
        }
    }

    private position(action: TurnAction): string {
        return `${action_tab(this.settings, action)} 탭 ${this.settings[action]}`;
    }

    private validate(
        action: TurnAction,
        value: SlotValue,
        departure = false
    ): void {
        const position = this.position(action);
        const label = LABELS[action];

        if (action === "soul" || action === "heal" || action === "gheal") {
            if (value !== "none") {
                throw new SlotFailure(`${position} ${label} 마법 칸을 확인해 주세요`, value === null);
            }

            this.options.log(`${position} ${label} · 마법 칸 확인`);
            return;
        }

        if (action === "arrow") {
            const min = this.settings.arrow_on ? this.settings.arrow_min : 0;

            if (typeof value !== "number" || value <= min) {
                throw new SlotFailure(
                    `${position} 화살 수량을 확인하고 ${min}발보다 많이 준비해 주세요`,
                    value === null
                );
            }

            this.options.log(`${position} 화살 · ${value}발`);
            return;
        }

        if (action === "tele") {
            const kind = this.supply.confirm(value);

            if (value === "none" && kind === "spell") {
                this.options.log(TELE_SPELL_LOG);
                return;
            }

            this.options.log(`${position} ${label} · ${slot_text(value)}`);

            if (value === null) {
                throw new SlotFailure(
                    `${position}에서 순간이동 칸을 읽지 못했어요. 키 자리를 확인해 주세요`,
                    true
                );
            }

            if (value === "empty") {
                throw new SlotFailure(
                    `${position}이 비어 있어요. 순간이동 키 자리를 확인해 주세요`
                );
            }

            if (value === 0 || value === "none") {
                throw new SlotFailure(NO_TELE, value === "none");
            }

            return;
        }

        this.options.log(`${position} ${label} · ${slot_text(value)}`);

        if (action === "inn") {
            this.inn_empty = value === "empty";
        }

        if (departure && action === "inn" && value === "empty") {
            this.options.log("여관열쇠 칸이 비어 있어요. 귀환 때 방 대여를 시도해요");
            return;
        }

        if (action === "talk") {
            if (departure && this.settings.route !== "PC") {
                if (value === "empty" || value === 0 || value === null) {
                    this.options.log(
                        "말하는 두루마리를 확인해 주세요. 여관열쇠가 없으면 멈출 수 있어요"
                    );
                }

                return;
            }

            if (value === null) {
                throw new SlotFailure(
                    `${position}에서 말하는 두루마리 칸을 읽지 못했어요`,
                    true
                );
            }

            if (value === "empty" || value === 0) {
                throw new SlotFailure(
                    `${position}에 말하는 두루마리가 없어요. 키 자리를 확인해 주세요`
                );
            }

            return;
        }

        if (count_required(action)) {
            if (typeof value !== "number" || value < 1) {
                throw new SlotFailure(
                    `${position}에서 ${label} 개수를 못 찾았어요. 키 자리를 확인해 주세요`,
                    value === null || value === "none"
                );
            }

            return;
        }

        if (value === "empty") {
            throw new SlotFailure(
                `${position}이 비어 있어요. ${label} 키 자리를 확인해 주세요`
            );
        }
    }

    private async stable(
        tab: TurnTab,
        actions: readonly TurnAction[],
        departure = false
    ): Promise<void> {
        try {
            await this.stable_once(tab, actions, departure);
        } catch (error) {
            if (!await this.clear_cursor(error, departure)) {
                throw error;
            }

            await this.select_once(tab, false);
            await this.stable_once(tab, actions, departure);
        }
    }

    private async stable_once(
        tab: TurnTab,
        actions: readonly TurnAction[],
        departure: boolean
    ): Promise<void> {
        // 그림 판독은 한 화면에 한 칸만 요청한다.
        const alone = (a: TurnAction) => count_required(a) || a === "arrow";
        if (actions.length > 1 && actions.some(alone)) {
            const rest = actions.filter(a => !alone(a));
            if (rest.length) await this.stable_once(tab, rest, departure);
            for (const a of actions.filter(alone)) await this.stable_once(tab, [a], departure);
            return;
        }
        const a = actions[0];
        const item = a === "home" || a === "scroll" || a === "tele"
            ? target(this.settings, a) : null;
        const cell = item?.cell ?? (a === "arrow" ? slot_cell(this.settings, a) : undefined);
        const end = this.now() + COUNT_MS;
        let sequence = -1;
        let previous: SlotView | null = null;

        const values = new Map<TurnAction, SlotValue>();
        const icons = new Map<TurnAction, "home" | "scroll" | "spell" | "blessed">();
        let home_retry = false;
        let spellConfirmed = false;

        while (this.now() < end) {
            const look = await this.options.read();
            const left = end - this.now();

            if (left <= 0) {
                break;
            }

            if (look.sequence === sequence) {
                await this.options.pause(Math.min(50, left));
                continue;
            }

            sequence = look.sequence;

            const view = await this.sample(Math.min(SLOT_READ_MS, left), cell);
            icons.clear();

            if (!view || view.tab === null) {
                previous = null;
                values.clear();
            } else if (view.tab !== tab_number(tab)) {
                this.confirmed = null;
                throw new SlotFailure(`${tab} 탭이 다른 탭으로 바뀌었어요`);
            } else {
                this.remember(tab);
                values.clear();

                for (const action of actions) {
                    if (action === "tele" && this.settings.tele_magic) {
                        const index = Number(this.settings.tele.slice(1)) - 5;
                        const current = view.travel?.[index];
                        const magic = view.icon?.id === "TELEPORT" && previous?.icon?.id === "TELEPORT"
                            && view.icon.sequence !== previous.icon.sequence;
                        if (magic || (current === "spell" && previous?.travel?.[index] === "spell")) {
                            spellConfirmed = true;
                        } else if (current === "home" || current === "scroll"
                            || view.slots[index] === "empty") {
                            spellConfirmed = false;
                        }
                        if (spellConfirmed) icons.set(action, "spell");
                        continue;
                    }
                    const value = slot_value(view, this.settings, action);

                    if (item && view.icon?.cell === item.cell) {
                        const icon = view.icon;
                        const old = previous?.icon;
                        const prior = previous && slot_value(previous, this.settings, action);
                        if (!old || old.cell !== item.cell || old.sequence === icon.sequence) continue;
                        const present = (v: SlotView, n: SlotValue) => n === "none"
                            || (typeof n === "number" ? n > 0 : n === null && (v.ranges?.[item.cell % 8]?.lo ?? 0) > 0);
                        if (icon.id && icon.id === old.id && icon.id !== item.expected) {
                            // 어두워진 마법은 수량 판독에서 빈 칸처럼 보인다. 숫자나 주문서 이력이 있으면 제외한다.
                            if (action === "tele" && icon.id === "TELEPORT" && this.supply.kind !== "scroll"
                                && typeof value !== "number" && typeof prior !== "number") {
                                icons.set(action, "spell");
                                continue;
                            }
                            // 구매 전 확인(slot_check.judge)처럼 자동 구매를 끄면 축순을 넣은 칸도 쓴다.
                            if (action === "tele" && icon.id === "TELE" && !this.settings.buy_tele
                                && previous && present(view, value) && present(previous, prior)) {
                                icons.set(action, "scroll");
                                continue;
                            }
                            throw new SlotFailure(this.position(action) + "에 다른 물건이 있어요");
                        }
                        if (previous && icon.id === item.expected && old.id === icon.id
                            && present(view, value) && present(previous, prior)
                            && !(typeof value === "number" && value === prior)) {
                            if (value === "none" && prior === value) values.set(action, 1);
                            else icons.set(action, action === "tele" ? "scroll" : action === "home" ? "home" : "blessed");
                            continue;
                        }
                        if ((icon.id || old.id) && (value === "none" || value === null)) continue;
                    }
                    if ((action === "home" || action === "tele") && view.travel
                        && (value === null || value === "none")) {
                        const i = Number(this.settings[action].slice(1)) - 5;
                        const icon = view.travel[i];
                        const prior = previous && slot_value(previous, this.settings, action);
                        if (icon && icon === previous?.travel?.[i]
                            && (prior === null || prior === "none")
                            && (action === "home" ? icon === "home" : icon !== "home")
                            && !(icon === "spell" && this.supply.kind === "scroll")) {
                            icons.set(action, icon);
                            continue;
                        }
                        if (action === "tele") continue;
                    }
                    if (action === "tele" && value === "none" && view.icon) continue;
                    if (value !== null && previous !== null
                        && slot_value(previous, this.settings, action) === value) {
                        values.set(action, value);
                    }
                }

                previous = view;

                if (departure && !home_retry && values.get("home") === "none") {
                    if (look.zone !== "SAFE" || look.town_combat) {
                        throw new SlotFailure("귀환 개수 재확인 전에 안전존을 확인하지 못했어요");
                    }
                    home_retry = true;
                    this.options.log(`${tab} 귀환 숫자 없음 · 탭 재선택 후 새 화면에서 다시 확인`);
                    previous = null;
                    values.clear();
                    await this.select(tab, false);
                    await this.options.pause(350);
                    continue;
                }
                if (departure && home_retry && values.get("home") === "none") {
                    values.delete("home");
                }
                if (values.size + icons.size === actions.length) {
                    break;
                }

                for (const [action, value] of values) {
                    if (action === "tele" && value === "none"
                        && this.supply.kind !== "scroll") {
                        continue;
                    }

                    if ((count_required(action) && slot_exhausted(value))
                        || (!count_required(action) && value === "empty")
                        || (action === "talk" && value === 0)) {
                        this.validate(action, value, departure);
                    }
                }
            }

            const remaining = end - this.now();

            if (remaining > 0) {
                await this.options.pause(Math.min(50, remaining));
            }
        }

        for (const action of actions) {
            const icon = icons.get(action);
            if (action === "home") this.home_checked = false;
            if (action === "tele" && this.settings.tele_magic) {
                if (icon !== "spell") {
                    throw new SlotFailure(`${this.position(action)}에서 순간이동 마법 아이콘을 확인하지 못했어요. 단축키와 마법 설정을 확인해 주세요`, true);
                }
                this.supply.confirm("none");
                this.options.log(TELE_SPELL_LOG);
                continue;
            }
            if (icon) {
                if (icon === "scroll") this.supply.confirm_scroll_icon();
                if (icon === "spell") this.supply.confirm("none");
                this.options.log(icon === "spell"
                    ? `${this.position(action)} 순간이동 마법이라 개수가 없어요 · 아이콘 2회 확인`
                    : `${this.position(action)} ${LABELS[action]} · 수량 미확인, 아이콘 2회 확인`);
                if (action === "home") this.home_checked = true;
                continue;
            }
            this.validate(action, values.get(action) ?? null, departure);
            if (action === "home") this.home_checked = true;
        }
    }

    // 요정 단축키를 잘못 등록한 채로 출발하지 않도록 시작할 때 한 번 그림을 본다.
    async check_icons(): Promise<void> {
        for (const action of ["soul", "heal", "gheal", "arrow"] as const) {
            if (action_enabled(this.settings, action) && uses_tab(this.settings, action)) {
                await this.check_icon(action);
            }
        }
    }

    // 턴사냥의 장비교환·메디테이션·턴 언데드가 서로 뒤바뀌면 엉뚱한 마법이 나간다.
    async check_turn_icons(): Promise<void> {
        for (const action of ["set", "medi", "undead"] as const) {
            if (action_enabled(this.settings, action) && uses_tab(this.settings, action)) {
                await this.prepare(action);
                await this.check_other(action);
            }
        }
    }

    // 말하는 두루마리 칸에 다른 물건이 확실히 보이면 누르기 전에 멈춘다. 애매하면 예전처럼 쓴다.
    async check_talk(): Promise<void> {
        await this.check_other("talk");
    }

    private async check_other(action: "talk" | "set" | "medi" | "undead"): Promise<void> {
        const pictures = slot_pictures(this.settings, action)!;
        const cell = slot_cell(this.settings, action);
        const end = this.now() + COUNT_MS;
        let sequence = -1;
        let previous: string | null = null;

        for (let seen = 0; seen < 4 && this.now() < end;) {
            const r = await this.options.pause(100);

            if (r.sequence === sequence) {
                continue;
            }

            sequence = r.sequence;
            seen++;

            const view = await this.sample(SLOT_READ_MS, cell);

            if (!view || view.tab !== Math.floor(cell / 8) + 1 || view.icon?.cell !== cell) {
                previous = null;
                continue;
            }

            const id = view.icon.id;

            if (id && pictures.includes(id)) {
                return;
            }

            if (id && id === previous) {
                throw new SlotFailure(action === "talk"
                    ? `${this.position(action)} 그림이 말하는 두루마리가 아니에요 (${descriptions[id] ?? "다른 것"}). 단축키에서 키 자리를 확인해 주세요`
                    : `${this.position(action)} 칸은 ${descriptions[id] ?? "다른"} 그림이에요. ${LABELS[action]} 키 자리를 확인해 주세요`);
            }

            previous = id;
        }
    }

    private async check_icon(action: ElfAction): Promise<void> {
        const expected = ELF_ICONS[action]!;
        const cell = slot_cell(this.settings, action);
        const end = this.now() + COUNT_MS;
        let sequence = -1;
        let previous: string | null = null;
        let empty = 0;
        let counted: number | null = null;

        await this.prepare(action);

        while (this.now() < end) {
            const r = await this.options.pause(100);

            if (r.sequence === sequence) {
                continue;
            }

            sequence = r.sequence;

            const view = await this.sample(SLOT_READ_MS, cell);

            if (!view || view.tab !== Math.floor(cell / 8) + 1 || view.icon?.cell !== cell) {
                previous = null;
                empty = 0;
                continue;
            }

            const id = view.icon.id;
            const value = view.slots[cell % 8];
            if (typeof value === "number" && value > 1) counted = value;
            empty = !id && view.slots[cell % 8] === "empty" ? empty + 1 : 0;

            // 다 쓴 화살 칸은 출발 전에 사서 채운다.
            if (empty >= 2) {
                if (action === "arrow" && this.settings.buy_arrow) {
                    return;
                }

                throw new SlotFailure(`${this.position(action)}이 비어 있어요. ${LABELS[action]} 키 자리를 확인해 주세요`);
            }

            if (id && id === previous) {
                if (expected.includes(id)) {
                    this.options.log(`${this.position(action)} ${LABELS[action]} · 그림 확인`);
                    return;
                }

                throw new SlotFailure(`${this.position(action)} 그림이 ${descriptions[id] ?? "다른 것"}이에요. ${LABELS[action]} 키 자리를 확인해 주세요`);
            }

            previous = id;
        }

        // 그림이 흐려도 개수가 읽히고 다른 물건으로 보이지 않으면 폰 앱처럼 그대로 쓴다.
        if (action === "arrow" && counted !== null) {
            this.options.log(`${this.position(action)} 화살 그림이 흐려 확인하지 못했어요. ${counted}개로 보고 시작해요`);
            return;
        }

        throw new SlotFailure(`${this.position(action)} ${LABELS[action]} 그림을 확인하지 못했어요`, true);
    }

    // 사냥 중에는 화살 칸을 누르지 않고 개수만 읽는다.
    async arrow_count(): Promise<SlotValue> {
        const cell = slot_cell(this.settings, "arrow");
        const view = await this.sample(3000, cell, true);
        this.arrow_range = null;

        if (!view || view.tab !== Math.floor(cell / 8) + 1) {
            return null;
        }

        const value = view.slots[cell % 8] ?? null;
        const id = view.icon?.cell === cell ? view.icon.id : null;

        if (id === "ARROW") this.arrow_range = view.ranges?.[cell % 8] ?? null;

        return value === "empty" && !id || id === "ARROW" || (!id && typeof value === "number") ? value : null;
    }

    async departure(): Promise<void> {
        const groups = new Map<TurnTab, TurnAction[]>();
        const pc = this.settings.route === "PC";

        if (pc && this.settings.talk === NONE) {
            throw new SlotFailure("말하는 두루마리 키를 정해 주세요");
        }

        for (const action of ACTIONS) {
            if ((pc && action === "scroll")
                || town_action(action)
                || !action_enabled(this.settings, action)
                || !uses_tab(this.settings, action)) {
                continue;
            }

            if (action === "home" && !this.settings.buy_home) {
                this.options.log("귀환 자동 구매 꺼짐 · 귀환 수량 점검 생략");
                continue;
            }
            const tab = action_tab(this.settings, action);
            const group = groups.get(tab) ?? [];

            if (action !== "ats") {
                group.push(action);
            }

            groups.set(tab, group);
        }

        const last = pc ? this.settings.talk_tab : this.settings.scroll_tab;
        const tabs = [...groups.keys()].filter((tab) => tab !== last);

        tabs.push(last);

        for (const tab of tabs) {
            const look = await this.options.read();

            if (look.zone !== "SAFE" || look.town_combat) {
                throw new SlotFailure("출발 전에 안전존을 확인하지 못했어요");
            }

            await this.select(tab, false);

            const actions = groups.get(tab) ?? [];

            if (actions.length > 0) {
                await this.stable(tab, actions, true);
            }
        }
    }

    async scroll(): Promise<void> {
        if (this.settings.route === "PC") {
            throw new SlotFailure("PC방 이동에서는 축순을 쓰지 않아요");
        }

        await this.prepare("scroll");
        await this.stable(this.settings.scroll_tab, ["scroll"]);

        const look = await this.options.read();

        if (look.zone !== "SAFE" || look.town_combat) {
            throw new SlotFailure("안전존이 아니어서 축순을 누르지 않았어요");
        }
    }

    async talk(): Promise<void> {
        if (this.settings.talk === NONE) {
            throw new SlotFailure("말하는 두루마리 키를 정해 주세요");
        }

        await this.prepare("talk");
        await this.stable(this.settings.talk_tab, ["talk"]);
    }

    async field_start(): Promise<void> {
        const actions: TurnAction[] = ["tele", "home"];
        const seen = new Set<TurnTab>();

        for (const action of actions) {
            if (!uses_tab(this.settings, action)) {
                continue;
            }

            const tab = action_tab(this.settings, action);

            if (seen.has(tab)) {
                continue;
            }

            seen.add(tab);
            await this.select(tab, false);

            const group = actions.filter((item) =>
                uses_tab(this.settings, item)
                && action_tab(this.settings, item) === tab
            );

            if (group.includes("tele")) {
                await this.stable(tab, ["tele"]);
            }

            if (group.includes("home")) {
                const look = async (): Promise<SlotValue> => {
                    const view = await this.sample(SLOT_READ_MS);
                    return view ? slot_value(view, this.settings, "home") : null;
                };
                const value = await look();
                const missing = (v: SlotValue): boolean => v === "empty" || v === 0;

                // 살지, 그대로 사냥할지는 부른 쪽이 정한다.
                if (missing(value) && missing(await look())) {
                    throw new HomeEmpty(
                        `${this.position("home")}에 귀환 주문서가 없어요`
                    );
                }

                // 사냥터에서는 귀환 칸을 못 읽어도 사냥을 막지 않는다. 다음 마을 준비에서 다시 확인한다.
                this.options.log(
                    `${this.position("home")} 귀환 · ${slot_text(value)}`
                );
            }
        }
    }

    reset_tele_supply(): void {
        // 이전 방식으로 시작한 수량 감시를 취소한다.
        this.generation++;
        this.watch_enabled = false;
        this.watch_busy = false;
        this.watch_after = -1;
        this.watch_sequence = -1;
        this.watch_started = -Infinity;
        this.exhausted = false;
        this.supply = new TeleSupply();

        if (this.settings.tele_magic) {
            this.supply.confirm("none");
        }
    }

    after_tele(sequence: number, at: number): void {
        this.generation++;
        this.supply.cast(at);
        this.watch_enabled = !this.settings.tele_magic && !this.supply.spell;
        this.watch_busy = false;
        this.watch_after = sequence;
        this.watch_sequence = sequence;
        this.watch_started = this.now();
        this.exhausted = false;
    }

    combat_drop(
        previous: number | null,
        current: number,
        at: number
    ): boolean {
        return this.supply.combat_drop(previous, current, at);
    }

    observe(look: Look): void {
        if (!this.watch_enabled || this.watch_busy
            || this.exhausted || look.sequence <= this.watch_after
            || look.sequence <= this.watch_sequence
            || this.now() - this.watch_started < 120) {
            return;
        }

        const generation = this.generation;

        this.watch_sequence = look.sequence;
        this.watch_busy = true;

        const cell = target(this.settings, "tele").cell;
        void this.read_view(SLOT_READ_MS, cell).then((view) => {
            if (generation !== this.generation || !this.watch_enabled) {
                return;
            }

            const raw = slot_value(view, this.settings, "tele");
            const value = raw === "none" && view.icon?.cell === cell && view.icon.id === "TP" ? 1 : raw;

            // 그사이 다른 탭을 눌렀으면 늦게 온 결과로 탭을 되살리지 않는다.
            if (this.confirmed === this.settings.tele_tab
                && view.tab === tab_number(this.settings.tele_tab)) {
                this.remember(this.settings.tele_tab);
            }

            if (this.supply.after_cast(value)) {
                this.exhausted = true;
                this.watch_enabled = false;
                this.options.log(NO_TELE);
                return;
            }

            if (typeof value === "number" && value > 0) {
                this.options.log(
                    `${this.position("tele")} 순간이동 · ${value}개`
                );

                this.watch_enabled = false;
            }
        }).catch(() => {
            if (generation === this.generation) {
                this.supply.after_cast(null);
            }
        }).finally(() => {
            if (generation === this.generation) {
                this.watch_busy = false;
            }
        });
    }

    depleted(): boolean {
        return this.exhausted;
    }

    reset(): void {
        this.generation++;
        this.watch_enabled = false;
        this.watch_busy = false;
        this.supply.reset_turn();
        this.exhausted = false;
        this.confirmed = null;
        this.confirmed_at = -Infinity;
    }
}
