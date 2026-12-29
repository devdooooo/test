import type { Look, SlotRange, SlotView } from "./eyes.ts";
import type { TurnSettings } from "./turn_settings.ts";
import { LABELS, NONE, action_tab } from "./turn_settings.ts";
import { BiusFailures, buy_need } from "./hunt_loop.ts";
import type { Goods, Shop } from "./shop.ts";

export type StockAction = "tele" | "home" | "scroll";

export interface SupplyIo {
    settings(): TurnSettings;
    prepare(action: StockAction): Promise<void>;
    slots(): Promise<SlotView>;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    status(message: string): void;
    log(message: string): void;
    /** 채팅창을 눌러 마우스 커서를 퀵슬롯에서 치운다 */
    clear?(): Promise<void>;
    shop: Pick<Shop, "buy" | "refuge">;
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

    return settings.home_clan ? "row_cret" : "row_ret";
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

    const range = view.ranges?.[index];
    if (action === "tele") {
        const icon = view.travel?.[index];
        if (settings.tele_magic || icon === "spell" || icon === "home") return null;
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

const ORDER: readonly StockAction[] = ["tele", "home", "scroll"];

export class Supply {
    private readonly io: SupplyIo;
    private readonly empty_after_buy = new Set<Goods>();
    private readonly unsure = new Set<Goods>();
    private readonly failures = new BiusFailures();

    constructor(io: SupplyIo) {
        this.io = io;
    }

    private async _stock(
        action: StockAction,
        settings: TurnSettings
    ): Promise<SlotRange | null> {
        const range = await this._read_stock(action, settings);

        if (range || !this.io.clear) {
            return range;
        }

        // 커서가 퀵슬롯 위에 있으면 물건 설명이 개수를 가린다.
        this.io.log(`${LABELS[action]} 개수를 못 읽음 → 채팅창을 눌러 커서를 치우고 다시 확인`);
        await this.io.clear();
        return this._read_stock(action, settings);
    }

    private async _read_stock(
        action: StockAction,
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
            const view = await this.io.slots();
            await this.io.read();

            if (view.tab !== Number(action_tab(settings, action).slice(1))) {
                return null;
            }

            const value = stock_range(view, settings, action);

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
        before: SlotRange
    ): Promise<number | null> {
        const goods = stock_goods(settings, action);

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
            (paid ? `${LABELS[action]} 주문서를 샀는데 개수가 늘지 않아 마을에서 멈췄어요.`
                : `${LABELS[action]} 주문서가 0개인데 사지 못해 마을에서 멈췄어요.`)
            + (paid ? " 아데나와 단축키 칸을 확인해 주세요" : " 아데나를 확인해 주세요")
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
        const range = await this._stock(action, settings);
        const need = stock_need(settings, action, range);

        if (range && range.lo > 0) {
            this.empty_after_buy.delete(goods);
        }

        if (!range || need === null) {
            this.io.log(`${LABELS[action]} 개수를 확실히 읽지 못해 구매를 건너뛰어요`);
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
                        : `${LABELS[action]} 주문서`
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

        const current = await this._after(action, settings, range);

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
                    : `${LABELS[action]} 주문서`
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
        const extra = await this.io.shop.buy(
            goods,
            Math.min(missing, action === "scroll" ? 9999 : 999),
            1
        );

        if (extra.result === "UNSURE") {
            this.unsure.add(goods);
        }

        if (extra.result !== "RETRY") {
            await this._after(action, latest, { lo: current, hi: current });
        }
    }

    private uncertain_or_empty(goods: Goods, range: SlotRange): boolean {
        return this.unsure.has(goods)
            || (range.hi === 0 && this.empty_after_buy.has(goods));
    }

    async run(): Promise<void> {
        for (const action of ORDER) {
            await this._buy(action);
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

                if (!stock_enabled(settings, action)) {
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
