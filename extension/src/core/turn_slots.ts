import { expected } from "./slot_identity.ts";
import type { Eyes, Look, SlotView } from "./eyes.ts";
import type { Clock } from "./ports.ts";
import type { SlotValue } from "./slots.ts";
import { TeleSupply, TELE_SPELL_LOG } from "./tele_supply.ts";

import {
    ACTIONS,
    LABELS,
    NONE,
    action_enabled,
    action_tab,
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

export class SlotFailure extends Error {}

export interface TurnSlotsOptions {
    eyes: Eyes;
    clock: Clock;
    settings: TurnSettings;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    key(name: string): Promise<void>;
    check(): void;
    log(message: string): void;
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

    const want = expected(settings, action);
    if (want && view.identities && view.slots[index] !== "empty"
        && !want.includes(view.identities[index] ?? "")) return null;
    return view.slots[index] ?? null;
}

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
    private readonly supply = new TeleSupply();
    private exhausted = false;

    /** 마지막으로 본 여관열쇠 칸이 비어 있었는지 */
    inn_empty = false;

    constructor(options: TurnSlotsOptions) {
        this.options = options;
        this.settings = options.settings;
    }

    private now(): number {
        return this.options.clock.now();
    }

    private remember(tab: TurnTab): void {
        this.confirmed = tab;
        this.confirmed_at = this.now();
    }

    private recent(tab: TurnTab): boolean {
        const age = this.now() - this.confirmed_at;

        return this.confirmed === tab && age >= 0 && age <= RECENT_MS;
    }

    private async sample(timeout: number): Promise<SlotView | null> {
        this.options.check();

        if (timeout <= 0) {
            return null;
        }

        try {
            const view = await this.options.eyes.slots(timeout);
            this.options.check();

            if (!this.settings.tele_magic && uses_tab(this.settings, "tele")) {
                this.supply.observe_number(
                    slot_value(view, this.settings, "tele")
                );
            }

            return view;
        } catch {
            this.options.check();
            return null;
        }
    }

    private async select(tab: TurnTab, urgent: boolean): Promise<void> {
        if (urgent && this.recent(tab)) {
            return;
        }

        for (let attempt = 0; attempt < 2; attempt++) {
            this.confirmed = null;
            this.confirmed_at = -Infinity;

            const before = (await this.options.read()).sequence;

            await this.options.key(tab);
            await this.options.pause(120);

            const end = this.now() + CONFIRM_MS;
            let wrong = false;
            let sequence = before;

            do {
                const look = await this.options.read();

                if (look.sequence > sequence) {
                    sequence = look.sequence;

                    const view = await this.sample(
                        urgent ? 60 : Math.min(SLOT_READ_MS, end - this.now())
                    );

                    if (view && view.tab !== null) {
                        if (view.tab === tab_number(tab)) {
                            this.remember(tab);
                            return;
                        }

                        wrong = true;
                        break;
                    }
                }

                if (urgent) {
                    return;
                }

                const left = end - this.now();

                if (left <= 0) {
                    break;
                }

                await this.options.pause(Math.min(50, left));
            } while (this.now() <= end);

            if (!wrong) {
                throw new SlotFailure(`${tab} 탭을 확인하지 못했어요`);
            }
        }

        throw new SlotFailure(`${tab} 탭으로 바뀌지 않았어요`);
    }

    async prepare(action: TurnAction, urgent = false): Promise<void> {
        if (uses_tab(this.settings, action)) {
            await this.select(action_tab(this.settings, action), urgent);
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

        if ((action === "soul" || action === "heal") && value !== "none") {
            throw new SlotFailure(`${position} ${label} 마법 칸을 확인해 주세요`);
        }
        if (action === "arrow") {
            if (typeof value !== "number" || value <= this.settings.arrow_min) {
                throw new SlotFailure(`${position} 화살 수량을 확인하고 ${this.settings.arrow_min}발보다 많이 준비해 주세요`);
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
                    `${position}에서 순간이동 칸을 읽지 못했어요. 키 자리를 확인해 주세요`
                );
            }

            if (value === "empty") {
                throw new SlotFailure(
                    `${position}이 비어 있어요. 순간이동 키 자리를 확인해 주세요`
                );
            }

            if (value === 0 || value === "none") {
                throw new SlotFailure(NO_TELE);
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
                    `${position}에서 말하는 두루마리 칸을 읽지 못했어요`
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
                    `${position}에서 ${label} 개수를 못 찾았어요. 키 자리를 확인해 주세요`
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
        const end = this.now() + COUNT_MS;
        let sequence = -1;
        let previous: SlotView | null = null;

        const values = new Map<TurnAction, SlotValue>();
        const icons = new Map<TurnAction, "home" | "scroll" | "spell">();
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

            const view = await this.sample(Math.min(SLOT_READ_MS, left));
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
                    if (action === "tele" && this.settings.tele_magic && view.travel) {
                        const i = Number(this.settings.tele.slice(1)) - 5;
                        const icon = view.travel[i];
                        if (icon === "spell" && previous?.travel?.[i] === "spell") spellConfirmed = true;
                        else if (icon === "home" || icon === "scroll" || view.slots[i] === "empty") spellConfirmed = false;
                        if (spellConfirmed) icons.set(action, "spell");
                        continue;
                    }
                    const value = slot_value(view, this.settings, action);
                    const want = expected(this.settings, action);
                    if (want && view.identities && value !== "empty") {
                        const pos = Number(this.settings[action].slice(1)) - 5;
                        const id = view.identities[pos];
                        if (!id || !want.includes(id) || previous?.identities?.[pos] !== id) continue;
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
            if (icon) {
                if (icon === "scroll") this.supply.confirm_scroll_icon();
                if (icon === "spell") this.supply.confirm("none");
                this.options.log(`${this.position(action)} ${LABELS[action]} · 수량 미확인, 아이콘 2회 확인`);
                continue;
            }
            this.validate(action, values.get(action) ?? null, departure);
        }
    }

    async check_icons(): Promise<void> {
        if (!this.options.eyes.checks_icons) return;
        for (const tab of ["F1", "F2", "F3"] as const) {
            const actions = ACTIONS.filter(a => action_enabled(this.settings, a)
                && uses_tab(this.settings, a) && action_tab(this.settings, a) === tab
                && expected(this.settings, a));
            if (!actions.length) continue;
            await this.select(tab, false);
            let last = -1;
            let previous: SlotView | null = null;
            let problem = "단축키 그림을 확인하지 못했어요";
            const end = this.now() + COUNT_MS;
            while (this.now() < end) {
                const r = await this.options.pause(100);
                if (last === r.sequence) continue;
                last = r.sequence;
                const view = await this.sample(SLOT_READ_MS);
                if (!view?.identities || view.tab !== tab_number(tab)) {
                    previous = null;
                    continue;
                }
                if (previous?.identities) {
                    const bad = actions.find(a => {
                        const i = Number(this.settings[a].slice(1)) - 5;
                        if ((a === "inn" || (a === "tele" && !this.settings.tele_magic && this.settings.buy_tele
                            && this.settings.tele_min > 0 && this.settings.talk !== NONE) || (a === "talk" && this.settings.route !== "PC"))
                            && view.slots[i] === "empty" && previous?.slots[i] === "empty") return false;
                        const id = view.identities?.[i];
                        return !id || id !== previous?.identities?.[i] || !expected(this.settings, a)!.includes(id);
                    });
                    if (!bad) {
                        problem = "";
                        break;
                    }
                    problem = `${this.position(bad)} ${LABELS[bad]} 그림을 확인해 주세요`;
                }
                previous = view;
            }
            if (problem) throw new SlotFailure(problem);
            this.options.log(`${tab} 그림 확인 · ${actions.map(a => LABELS[a]).join(", ")}`);
        }
    }

    async departure(): Promise<void> {
        const groups = new Map<TurnTab, TurnAction[]>();
        const pc = this.settings.route === "PC";

        if (pc && this.settings.talk === NONE) {
            throw new SlotFailure("말하는 두루마리 키를 정해 주세요");
        }

        for (const action of ACTIONS) {
            if ((pc && action === "scroll")
                || !action_enabled(this.settings, action)
                || !uses_tab(this.settings, action)) {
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

    async arrow_count(): Promise<SlotValue> {
        const view = await this.sample(SLOT_READ_MS);
        return view ? slot_value(view, this.settings, "arrow") : null;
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
                const view = await this.sample(SLOT_READ_MS);
                const value = view
                    ? slot_value(view, this.settings, "home") : null;

                this.options.log(
                    `${this.position("home")} 귀환 · ${slot_text(value)}`
                );
            }
        }
    }

    after_tele(sequence: number, at: number): void {
        this.generation++;
        this.supply.cast(at);
        this.watch_enabled = !this.supply.spell;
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

        void this.options.eyes.slots(SLOT_READ_MS).then((view) => {
            if (generation !== this.generation || !this.watch_enabled) {
                return;
            }

            const value = slot_value(view, this.settings, "tele");

            if (view.tab === tab_number(this.settings.tele_tab)) {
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
