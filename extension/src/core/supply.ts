import { BLOCK, InputBlocked } from "./guard.ts";
import { descriptions, judge, slot_cell, target, type Sample } from "./slot_check.ts";
import type { Look, SlotRange, SlotView } from "./eyes.ts";
import type { TurnSettings } from "./turn_settings.ts";
import { LABELS, NONE, WARE_ACTIONS, WARE_ITEMS, action_enabled, action_tab, is_ware } from "./turn_settings.ts";
import type { WareAction } from "./turn_settings.ts";
import { WARE_IMAGES } from "./warehouse.ts";
import type { WarePick, Warehouse } from "./warehouse.ts";
import { combo_drain, combo_need_arrows } from "./combo.ts";
import { BiusFailures, buy_need } from "./hunt_loop.ts";
import type { Goods, Shop } from "./shop.ts";

export type StockAction = "tele" | "home" | "red" | "scroll";

// 개수를 읽기만 하고 그림으로 물건을 가리는 칸
type CountAction = "arrow" | "whet" | WareAction;

export interface SupplyIo {
    icons?: boolean;
    warn?(message: string): void;
    memory?: {
        get(action: StockAction): Promise<string | null>;
        set(action: StockAction, key: string | null): Promise<void>;
    };
    settings(): TurnSettings;
    prepare(action: StockAction | CountAction): Promise<void>;
    slots(cell?: number): Promise<SlotView>;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    status(message: string): void;
    log(message: string): void;
    /** 채팅창을 눌러 마우스 커서를 퀵슬롯에서 치운다 */
    clear?(): Promise<void>;
    shop: Pick<Shop, "buy" | "refuge"> & { trouble?: string | null };
    ware?: Pick<Warehouse, "take">;
}

export function stock_goods(
    settings: TurnSettings,
    action: StockAction
): Goods {
    if (action === "scroll") {
        return "shop_row";
    }

    if (action === "tele") {
        return "row_tp";
    }

    if (action === "red") {
        return "row_red";
    }

    return settings.home_clan ? "row_cret" : "row_ret";
}

function stock_name(action: StockAction): string {
    return action === "red" ? LABELS.red : `${LABELS[action]} 주문서`;
}

export function stock_enabled(
    settings: TurnSettings,
    action: StockAction
): boolean {
    return settings[action] !== NONE && settings.talk !== NONE
        && settings[`buy_${action}`]
        && !(action === "tele" && settings.tele_magic)
        && !(action === "scroll" && settings.route === "PC");
}

export function stock_need(
    settings: TurnSettings,
    action: StockAction,
    range: SlotRange | null
): number | null {
    return buy_need(
        range === null ? null : { ...range, known: true },
        settings[`${action}_min`],
        settings[`${action}_keep`],
        stock_enabled(settings, action),
        false,
        action === "scroll" ? 9999 : 999
    );
}

export function stock_range(
    view: SlotView,
    settings: TurnSettings,
    action: StockAction
): SlotRange | null {
    const tab = Number(action_tab(settings, action).slice(1));
    const index = Number(settings[action].slice(1)) - 5;

    if (view.tab !== tab || index < 0 || index > 7) {
        return null;
    }

    const t = target(settings, action);
    const id = view.icon?.cell === t.cell ? view.icon.id : null;
    if (action === "tele" && settings.tele_magic) return null;
    if (id && id !== t.expected) return null;
    if (view.slots[index] === "none" && (id === t.expected
        || (!id && action === "home" && view.travel?.[index] === "home"))) return { lo: 1, hi: 1 };
    const range = view.ranges?.[index];
    if (action === "tele") {
        const icon = view.travel?.[index];
        if (!id && (icon === "spell" || icon === "home")) return null;
        const slot = view.slots[index];
        if (!range) {
            if (slot === "empty" && !icon) return { lo: 0, hi: 0 };
            if (slot === 0 || slot === 1) return { lo: slot, hi: slot };
            // 주문서 그림이 확실하고 수량 글자가 없는 경우만 한 장으로 본다.
            // 판독 실패(null)는 구매하지 않는다. _stock에서 두 화면을 확인한다.
            if (slot === "none" && icon === "scroll") return { lo: 1, hi: 1 };
        }
    }

    if (!range || !Number.isSafeInteger(range.lo)
        || !Number.isSafeInteger(range.hi)
        || range.lo < 0 || range.hi < range.lo) {
        return null;
    }

    return { lo: range.lo, hi: range.hi };
}

// 화살은 그림이 확실할 때만 개수를 믿는다. 다 쓴 칸은 0발로 본다.
export function arrow_range(view: SlotView, settings: TurnSettings): SlotRange | null {
    const cell = slot_cell(settings, "arrow");

    if (view.tab !== Math.floor(cell / 8) + 1) {
        return null;
    }

    const value = view.slots[cell % 8];
    const id = view.icon?.cell === cell ? view.icon.id : null;

    if (value === "empty" && !id) {
        return { lo: 0, hi: 0 };
    }

    return id === "ARROW" && typeof value === "number"
        ? { lo: value, hi: value } : null;
}

// 숫돌은 그림이 맞아야 하고, 그림을 모르는 물약은 다른 물건으로 확인되지만 않으면 된다.
export function item_range(
    view: SlotView, settings: TurnSettings, action: CountAction
): SlotRange | null {
    if (action === "arrow") {
        return arrow_range(view, settings);
    }

    const cell = slot_cell(settings, action);

    if (view.tab !== Math.floor(cell / 8) + 1) {
        return null;
    }

    const value = view.slots[cell % 8];
    const id = view.icon?.cell === cell ? view.icon.id : null;
    const known = action === "whet" ? id === "WHET"
        : id === null || id === "GREEN" || id === "WAFER" || id === "BRAVE";

    if (value === "empty" && !id) {
        return { lo: 0, hi: 0 };
    }

    if (!known) {
        return null;
    }

    // 한 개면 숫자가 안 나온다.
    return value === "none" ? { lo: 1, hi: 1 }
        : typeof value === "number" ? { lo: value, hi: value } : null;
}

// 이보다 적으면 산다. 다음 사냥이 끝날 때까지 귀환 기준 위로 남을 만큼은 늘 있어야 한다.
export function arrow_threshold(s: TurnSettings): number {
    const combo = combo_need_arrows(s);
    const less = combo ?? s.arrow_less;
    const keep = arrow_goal(s);
    const reserve = s.arrow_on ? s.arrow_min : 0;
    const minutes = s.loop_on || combo_drain(s) ? s.loop_min : 0;
    const floor = Math.max(less, reserve + 1);
    const expected = Math.ceil(1950 * minutes * 105 / 1900);

    return minutes > 0 ? Math.max(floor, Math.min(keep, reserve + expected)) : floor;
}

// 채울 화살 수. 자동 조합에서 계산할 수 있으면 그만큼만 산다.
export function arrow_goal(s: TurnSettings): number {
    const combo = combo_need_arrows(s);
    return combo === null ? s.arrow_keep : combo + 5;
}

const ORDER: readonly StockAction[] = ["tele", "home", "red", "scroll"];
const WHET_MAX = 14;

export class Supply {
    private readonly io: SupplyIo;
    private readonly empty_after_buy = new Set<Goods>();
    private readonly unsure = new Set<Goods>();
    private readonly failures = new BiusFailures();

    constructor(io: SupplyIo) {
        this.io = io;
    }

    private first = true;
    private readonly warned = new Set<Goods>();
    private readonly skipped = new Set<StockAction>();

    private async _clear_cursor(): Promise<boolean> {
        if (!this.io.clear) return false;
        try {
            await this.io.clear();
            return true;
        } catch (error) {
            if (!(error instanceof InputBlocked) || error.message !== BLOCK.covered) throw error;
            this.io.log("채팅창 자리를 다른 화면이 가려 커서를 치우지 못했어요 · 그대로 계속해요");
            return false;
        }
    }

    private async _inspect(action: StockAction, s: TurnSettings, after?: SlotRange) {
        const t = target(s, action);
        const buying = stock_enabled(s, action) && s[`${action}_min`] !== 0;
        const frames: Sample[] = [];
        let cleared = false;
        let covered = false;
        let range: SlotRange | null = null;
        let count = 0;
        const started = Date.now();
        await this.io.prepare(action);
        for (let i = 0; i < (after ? 12 : 6); i++) {
            if (after && Date.now() - started >= 5700) break;
            if (i === 3 && this.io.clear) {
                cleared = await this._clear_cursor();
                covered = !cleared;
            }
            await this.io.pause(i ? 500 : 300);
            const view = await this.io.slots(t.cell);
            await this.io.read();
            if (view.tab !== Math.floor(t.cell / 8) + 1) continue;
            const icon = view.icon;
            if (!icon && !this.io.icons && !frames.length) return undefined;
            if (!icon || icon.cell !== t.cell || frames.some(f => f.sequence === icon.sequence)) continue;
            const value = view.slots[t.cell % 8] ?? null;
            frames.push({ ...icon, value, cleared });
            const result = judge(frames, t.expected, buying);
            const next = stock_range(view, s, action);
            if (after) {
                range = next ?? range;
                if (icon.id === t.expected && next && next.lo > after.hi && next.lo === next.hi) break;
            } else {
                if (next) {
                    range = range ? { lo: Math.min(range.lo, next.lo), hi: Math.max(range.hi, next.hi) } : next;
                    count++;
                }
                if (result.kind === "EMPTY" || (result.kind === "OK"
                    && (!result.id || (count >= 2 && range?.lo === range?.hi)))) break;
                if (result.kind === "WRONG" && result.id && frames.length >= 3) break;
                // 앞자리가 가려져 범위로만 읽히는 칸은 더 봐도 같다.
                if (result.kind === "OK" && count >= 2 && frames.length >= 4) break;
            }
        }

        let result = judge(frames, t.expected, buying);
        // 산 직후 한두 장을 못 읽었어도 끝에 이어서 비어 있으면 빈 칸이다.
        if (after && result.kind === "UNSURE") {
            result = judge(frames.slice(-4), t.expected, buying);
        }
        const score = frames.length ? Math.max(...frames.map(v => t.expected === "RET" ? v.ret
            : t.expected === "RED" ? v.score : v.tp)).toFixed(2) : "?";
        const spell = action === "tele" && result.kind === "OK" && !result.id
            && frames.some(frame => frame.id === "TELEPORT");
        this.io.log(spell
            ? `순간이동 마법이라 개수가 없어요 · ${t.place} · OK · 주문서 점수 ${score}`
            : `${t.name} · ${t.place} · ${result.kind} · 점수 ${score}`);
        // 결제 뒤 커서를 치우지 못했다면 남은 수량으로 추가 구매하지 않는다.
        if (after) {
            // 0개 또는 증가 없음이 확인되면 기존 재구매 차단을 유지한다.
            if (covered && range && range.lo > after.hi) range = null;
            return { result, range, spell };
        }
        const saved = await this.io.memory?.get(action);
        if (saved && (saved !== t.key || result.kind === "OK" || result.kind === "WRONG")) {
            await this.io.memory?.set(action, null);
        }
        if (result.kind === "WRONG") {
            const other = result.id ? ` '${descriptions[result.id] ?? result.id}' 칸이에요.` : "";
            throw new Error(`${t.place}에 ${t.name}${action === "scroll" ? "이" : "가"} 없어요.${other} 단축키 설정을 확인해 주세요`);
        }
        if (result.kind === "EMPTY") {
            if (buying && saved === t.key) {
                throw new Error(`지난번에 산 ${t.name}${action === "scroll" ? "이" : "가"} ${t.place}에 아직 없어요. 물건을 칸에 넣거나 단축키 설정에서 칸을 바꿔 주세요`);
            }
            return { result, range: { lo: 0, hi: 0 }, spell };
        }
        if (result.kind === "UNSURE") {
            const goods = stock_goods(s, action);
            if (!this.warned.has(goods)) {
                this.warned.add(goods);
                this.io.warn?.(buying
                    ? `${t.place}의 ${t.name} 그림을 확인하지 못해 이번에는 사지 않아요. 칸을 확인해 주세요`
                    : `${t.place}이 ${t.name} 칸인지 확인하지 못했어요. 칸을 확인해 주세요`);
            }
        }
        if (!result.id || count < 2) range = null;
        return { result, range, spell };
    }

    private async _stock(
        action: StockAction | CountAction,
        settings: TurnSettings
    ): Promise<SlotRange | null> {
        const range = await this._read_stock(action, settings);

        if (range || !this.io.clear) {
            return range;
        }

        // 커서가 퀵슬롯 위에 있으면 물건 설명이 개수를 가린다.
        this.io.log(`${LABELS[action]} 개수를 못 읽음 → 채팅창을 눌러 커서를 치우고 다시 확인`);
        if (!await this._clear_cursor()) return null;
        return this._read_stock(action, settings);
    }

    private async _read_stock(
        action: StockAction | CountAction,
        settings: TurnSettings
    ): Promise<SlotRange | null> {
        await this.io.prepare(action);

        let previous: SlotRange | null = null;
        let sequence = -1;
        let low = Infinity;
        let high = -Infinity;
        let valid = 0;

        for (let n = 0; n < 4; n++) {
            const r = await this.io.pause(n === 0 ? 300 : 500);

            if (r.sequence === sequence) {
                continue;
            }

            sequence = r.sequence;
            const count = action === "arrow" || action === "whet" || is_ware(action);
            const view = await this.io.slots(count ? slot_cell(settings, action)
                : this.io.icons ? target(settings, action).cell : undefined);
            await this.io.read();

            if (view.tab !== Number(action_tab(settings, action).slice(1))) {
                return null;
            }

            const value = count
                ? item_range(view, settings, action) : stock_range(view, settings, action);

            if (!value) {
                previous = null;
                continue;
            }

            valid++;
            low = Math.min(low, value.lo);
            high = Math.max(high, value.hi);

            if (previous && previous.lo === value.lo
                && previous.hi === value.hi && value.lo === value.hi
                && low === high) {
                return value;
            }

            previous = value;
        }

        return valid >= 2 ? { lo: low, hi: high } : null;
    }

    private async _after(
        action: StockAction,
        settings: TurnSettings,
        before: SlotRange,
        paid: boolean
    ): Promise<number | null> {
        const goods = stock_goods(settings, action);

        const check = await this._inspect(action, settings, before);
        if (check) {
            const { result, range } = check;
            const t = target(settings, action);
            if (result.kind === "EMPTY" || result.kind === "WRONG") {
                if (paid && result.kind === "EMPTY") await this.io.memory?.set(action, t.key);
                const wrong = result.kind === "WRONG" && result.id
                    ? ` '${descriptions[result.id] ?? result.id}' 칸이에요.` : "";
                let message = `${t.name}${action === "scroll" ? "을" : "를"} `
                    + `${paid ? "샀는데" : "사려고 했는데"} ${t.place}에 안 보여요.${wrong}`
                    + " 단축키 설정을 확인해 주세요";
                if (action === "scroll") {
                    this.io.status("축순 확인 실패 → 말하는 섬 여관으로 이동");
                    message += await this.io.shop.refuge() ? ". 말하는 섬 여관으로 이동했어요"
                        : ". 여관 이동도 확인하지 못했어요";
                }
                throw new Error(message);
            }
            // 개수를 못 읽었으면 다음 턴에 다시 확인한다.
            if (!range || range.lo !== range.hi) return null;
            if (range.lo === 0) {
                this.empty_after_buy.add(goods);
                return null;
            }
            this.empty_after_buy.delete(goods);
            if (result.kind === "UNSURE") {
                this.io.log(`${t.name} 개수는 늘었지만 그림이 흐려요. 그대로 계속해요`);
            }
            return range.lo;
        }

        await this.io.pause(before.lo === before.hi ? 300 : 800);

        let range = await this._stock(action, settings);

        if (range && range.hi <= before.hi) {
            await this.io.pause(1500);
            range = await this._stock(action, settings);
        }

        if (!range || range.lo !== range.hi) {
            return null;
        }

        if (range.hi === 0) {
            this.empty_after_buy.add(goods);
            this.io.log(`${LABELS[action]} 구매 뒤에도 칸이 비어 있어요. 추가 구매를 하지 않아요`);
            return null;
        }

        this.empty_after_buy.delete(goods);
        return range.lo;
    }

    private async _failed_scroll(): Promise<never> {
        this.io.status("축순 구매 실패 → 말하는 섬 여관으로 이동");
        const arrived = await this.io.shop.refuge();

        throw new Error(arrived
            ? "축순 구매에 실패해서 말하는 섬 여관으로 이동하고 멈췄어요. 아데나와 시장 화면을 확인해 주세요"
            : "축순 구매에 실패하고 여관 이동도 확인하지 못했어요. 캐릭터 위치를 확인해 주세요");
    }

    /** 0개에서 샀는데 개수가 늘지 않았다. 없는 채로 사냥하지 않도록 알리고 멈춘다. */
    private async _still_empty(action: StockAction, paid = true): Promise<never> {
        if (action === "scroll") {
            return this._failed_scroll();
        }

        throw new Error(
            (paid ? `${stock_name(action)}를 샀는데 개수가 늘지 않아 마을에서 멈췄어요.`
                : `${stock_name(action)}가 0개인데 사지 못해 마을에서 멈췄어요.`)
            + (paid ? " 아데나와 단축키 칸을 확인해 주세요"
                : this.io.shop.trouble
                    ? ` 구매 창 확인 실패: ${this.io.shop.trouble}`
                    : " 아데나를 확인해 주세요")
        );
    }

    private async _buy(action: StockAction): Promise<void> {
        // 한 물건을 사는 동안에는 그 물건의 기준과 목표를 고정한다.
        const settings = { ...this.io.settings() };

        if (!stock_enabled(settings, action)
            || settings[`${action}_min`] === 0) {
            return;
        }

        const goods = stock_goods(settings, action);
        const check = await this._inspect(action, settings);
        const range = check ? check.range : await this._stock(action, settings);
        const need = stock_need(settings, action, range);

        if (range && range.lo > 0) {
            this.empty_after_buy.delete(goods);
        }

        if (!range || need === null) {
            if (!check?.spell) this.io.log(`${LABELS[action]} 개수를 확실히 읽지 못해 구매를 건너뛰어요`);
            return;
        }

        if (need === 0) {
            return;
        }

        if (this.uncertain_or_empty(goods, range)) {
            if (range.hi === 0) {
                await this._still_empty(action);
            }

            return;
        }

        this.io.status(`${LABELS[action]} ${need}개 구매`);
        let result = await this.io.shop.buy(goods, need);

        // 하나도 없을 때는 결제하지 못했으면 한 번 더 해 본다. 축순은 바로 여관으로 피한다.
        if (result.result === "RETRY" && range.hi === 0 && action !== "scroll") {
            this.io.log(`${LABELS[action]} 구매를 못 해 한 번 더 해요`);
            if (check && (await this._inspect(action, settings))?.range?.hi !== 0) return;
            result = await this.io.shop.buy(goods, need);

            if (result.result === "RETRY") {
                await this._still_empty(action, false);
            }
        }

        if (result.result === "RETRY") {
            if (action === "scroll") {
                if (range.hi === 0) {
                    await this._failed_scroll();
                }
            } else {
                const message = this.failures.failed(
                    action === "home" && settings.home_clan
                        ? "혈맹 귀환 주문서"
                        : stock_name(action)
                );

                if (message) {
                    throw new Error(message);
                }
            }

            this.io.log(`${LABELS[action]} 구매 실패 · 이번 구매를 건너뛰어요`);
            return;
        }

        if (result.result === "UNSURE") {
            this.unsure.add(goods);
        }

        const current = await this._after(action, settings, range, result.result === "OK");

        if (result.result === "UNSURE") {
            this.io.log(`${LABELS[action]} 구매 결과를 몰라 다시 사지 않아요`);

            if (range.hi === 0 && this.empty_after_buy.has(goods)) {
                await this._still_empty(action);
            }

            return;
        }

        if (action !== "scroll") {
            this.failures.success(
                action === "home" && settings.home_clan
                    ? "혈맹 귀환 주문서"
                    : stock_name(action)
            );
        }

        if (current === null || current <= range.hi) {
            if (current !== null) {
                // 결제는 됐는데 개수가 늘지 않았다. 다음 턴에 또 사지 않는다.
                this.unsure.add(goods);
                this.io.log(`${LABELS[action]} 구매 뒤 개수가 늘지 않아 다시 사지 않아요`);
            }

            if (range.hi === 0 && this.empty_after_buy.has(goods)) {
                await this._still_empty(action);
            }

            return;
        }

        const latest = { ...this.io.settings() };

        if (!stock_enabled(latest, action)
            || stock_goods(latest, action) !== goods) {
            return;
        }

        // 사는 도중 목표를 바꿔도 이번 구매는 처음 목표까지만 채운다.
        const missing = settings[`${action}_keep`] - current;

        if (missing < 1 || (result.mode === 2 && missing < 10)) {
            return;
        }

        // 결제 결과와 증가한 재고를 모두 확인한 경우에만 한 번 더 산다.
        if (check) {
            if (target(settings, action).key !== target(latest, action).key) return;
            const verified = await this._inspect(action, latest);
            if (verified?.range?.lo !== current || verified.range.hi !== current) return;
        }
        const extra = await this.io.shop.buy(
            goods,
            Math.min(missing, action === "scroll" ? 9999 : 999),
            1
        );

        if (extra.result === "UNSURE") {
            this.unsure.add(goods);
        }

        if (extra.result !== "RETRY") {
            await this._after(action, latest, { lo: current, hi: current }, extra.result === "OK");
        }
    }

    private uncertain_or_empty(goods: Goods, range: SlotRange): boolean {
        return this.unsure.has(goods)
            || (range.hi === 0 && this.empty_after_buy.has(goods));
    }

    private async _silver(): Promise<void> {
        const s = { ...this.io.settings() };

        if (s.product !== "ats" || !s.buy_arrow
            || s.arrow === NONE || s.talk === NONE) {
            return;
        }

        const start = await this._stock("arrow", s);

        if (!start || start.lo !== start.hi) {
            throw new Error("화살 수량이 불확실해 구매하지 않았어요. 화살 칸과 잔량을 확인해 주세요.");
        }

        if (start.lo >= arrow_threshold(s)) {
            return;
        }

        let have = start.lo;
        const keep = arrow_goal(s);

        // 5발 단위. 결제 결과와 재고 증가가 일치해야 다음 묶음을 산다.
        for (let n = 0; n < 7 && have + 5 <= keep; n++) {
            const units = Math.min(999, Math.floor((keep - have) / 5));
            const r = await this.io.read();

            if (r.zone !== "SAFE" || r.town_combat) {
                throw new Error("화살 구매 전 안전존을 확인해 주세요.");
            }

            const result = await this.io.shop.buy("row_silver", units);

            if (result.result !== "OK" || result.actual < 1 || result.actual > units) {
                throw new Error(result.result === "RETRY" && this.io.shop.trouble
                    ? `은 화살 ${units}개를 사지 못해 멈췄어요. 구매 창 확인 실패: ${this.io.shop.trouble}`
                    : "은 화살 결제를 확인하지 못해 추가 구매를 멈췄어요.");
            }

            await this.io.pause(600);

            const after = await this._stock("arrow", s);

            if (!after || after.lo !== after.hi || after.lo !== have + result.actual * 5) {
                throw new Error("은 화살 구매 후 잔량이 맞지 않아 추가 구매를 멈췄어요.");
            }

            have = after.lo;
            this.io.log(`은 화살 ${result.actual * 5}발 구매 · 잔량 ${have}발`);

            if (result.actual !== units) {
                break;
            }
        }
    }

    private readonly blocked = new Map<string, number>();

    private async _pick(action: WareAction | "scroll", s: TurnSettings): Promise<WarePick | null> {
        const ware = is_ware(action);
        const label = ware ? WARE_ITEMS[action][s[`${action}_item`]]! : LABELS.scroll;
        const less = ware ? s[`${action}_less`] : s.scroll_min;
        const keep = ware ? s[`${action}_keep`] : s.scroll_keep;
        const range = await this._stock(action, s);

        if (!range || range.lo !== range.hi) {
            this.io.log(`${label} 개수를 못 읽어 이번 꺼내기를 건너뛰어요`);
            return null;
        }

        const key = `${label}/${action_tab(s, action)}/${s[action]}`;
        const old = this.blocked.get(key);

        if (old !== undefined && range.lo > old) {
            this.blocked.delete(key);
        }

        if (range.lo >= less || keep <= range.lo) {
            return null;
        }

        if (this.blocked.has(key)) {
            if (!ware && range.lo === 0) this._no_scroll();
            this.io.log(`${label} 개수가 늘지 않아 창고 꺼내기를 건너뛰어요`);
            return null;
        }

        return { image: ware ? WARE_IMAGES[action][s[`${action}_item`]]! : "row_tp",
            label, need: keep - range.lo, have: range.lo, tab: action_tab(s, action), key: s[action] };
    }

    private _no_scroll(): never {
        throw new Error("창고에서 축순을 못 꺼냈어요. 창고와 축순 칸을 확인해 주세요");
    }

    private _warn(message: string): void {
        this.io.log(message);
        this.io.warn?.(message);
    }

    /** 오렌 창고에서 가속 물약과 축순을 꺼낸다 */
    private async _ware(): Promise<void> {
        const s = { ...this.io.settings() };

        if (!this.io.ware || s.product !== "ats" || s.talk === NONE) {
            return;
        }

        const actions: (WareAction | "scroll")[] = WARE_ACTIONS.filter((a) => action_enabled(s, a));
        if (s.scroll_ware && stock_enabled(s, "scroll") && s.scroll_min > 0) actions.push("scroll");

        const picks: { action: WareAction | "scroll"; pick: WarePick }[] = [];

        for (const action of actions) {
            const pick = await this._pick(action, s);
            if (pick) picks.push({ action, pick });
        }

        if (!picks.length) {
            return;
        }

        const result = await this.io.ware.take(picks.map((item) => item.pick));

        if (result.unsure) {
            this._warn("창고 목록이 닫히지 않아 꺼내기를 확인하지 못했어요");
        } else if (!result.ok && result.items.some((item) => item.found)) {
            this._warn("창고에서 꺼내지 못했어요. 창고 화면을 확인해 주세요");
        }

        for (const [i, { action, pick }] of picks.entries()) {
            const item = result.items[i];
            const place = `${pick.tab} 탭 ${pick.key}`;
            let more = false;

            if (!item?.found) {
                this._warn(`창고에서 ${pick.label} 꺼내기 실패 · 못 찾았거나 개수를 확인하지 못했어요`);
            } else {
                let range = await this._stock(action, s);

                if (range && range.hi <= pick.have) {
                    await this.io.pause(1500);
                    range = await this._stock(action, s);
                }

                if (!range || range.lo !== range.hi) {
                    this.io.log(`${pick.label} 꺼낸 뒤 ${place} 개수를 못 읽었어요`);
                } else if (range.lo > pick.have) {
                    more = true;
                    this.io.log(`${pick.label} ${item.took}개 꺼냄 (${pick.have}개 → ${range.lo}개)`);
                } else {
                    this.blocked.set(`${pick.label}/${pick.tab}/${pick.key}`, range.lo);
                    this._warn(`${pick.label} 꺼냈는데 ${place} 개수가 그대로예요. 칸에 등록해 주세요`);
                }
            }

            if (action === "scroll" && pick.have === 0 && !more) {
                this._no_scroll();
            }
        }
    }

    /** 손상도만큼 숫돌을 채운다. 개수를 못 읽으면 사지 않고 있는 것으로 고친다 */
    async whet(damage: number): Promise<void> {
        const s = { ...this.io.settings() };

        if (s.whet === NONE || s.talk === NONE) {
            return;
        }

        const have = await this._stock("whet", s);

        if (!have || have.lo !== have.hi) {
            this.io.log("숫돌 개수를 못 읽어 이번 구매를 건너뛰어요");
            return;
        }

        const need = Math.min(Math.max(damage, 1), WHET_MAX) - have.lo;
        this.io.log(`숫돌 · 손상도 ${damage} · 가진 것 ${have.lo}개 · ${need > 0 ? `${need}개 구매` : "구매 안 함"}`);

        if (need > 0) {
            const result = await this.io.shop.buy("row_whet", need);
            if (result.result !== "OK") this.io.log("숫돌 구매를 확인하지 못했어요");
        }
    }

    async run(): Promise<void> {
        await this._ware();
        await this._silver();
        this.skipped.clear();
        if (this.first) {
            const s = { ...this.io.settings() };
            for (const action of ORDER) {
                if (s[action] === NONE || (action === "red" && !stock_enabled(s, action))
                    || (action === "tele" && s.tele_magic)
                    || (action === "scroll" && s.route === "PC")) continue;
                const check = await this._inspect(action, s);
                if (check && !check.result.id && check.result.kind !== "EMPTY") this.skipped.add(action);
            }
            this.first = false;
        }
        for (const action of ORDER) {
            if (action === "scroll" && this.io.settings().scroll_ware) continue;
            if (!this.skipped.has(action)) await this._buy(action);
        }
    }

    /** 한 물건만 사고 남은 개수를 돌려준다. 개수를 못 읽으면 null */
    async restock(action: StockAction): Promise<number | null> {
        await this._buy(action);
        return (await this._stock(action, { ...this.io.settings() }))?.hi ?? null;
    }

    async check_resume(): Promise<void> {
        for (let n = 0; n < 2; n++) {
            const missing: string[] = [];

            for (const action of ORDER) {
                const settings = { ...this.io.settings() };

                if (this.skipped.has(action) || !stock_enabled(settings, action)) {
                    continue;
                }

                const range = await this._stock(action, settings);
                const need = stock_need(settings, action, range);

                if (need !== null && need > 0) {
                    missing.push(LABELS[action]);
                }
            }

            if (missing.length === 0) {
                return;
            }

            if (n === 1) {
                throw new Error(`물품이 모자라요. ${missing.join(", ")}`);
            }

            await this.io.pause(1500);
        }
    }
}
