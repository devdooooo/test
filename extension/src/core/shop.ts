import type { Eyes, Hit, ImageName, Look } from "./eyes.ts";
import type { Point } from "./ports.ts";
import { qty_accepted, qty_order, qty_target, qty_tenfold } from "./hunt_loop.ts";
import { list_moved } from "./shop_reading.ts";

export class ShopCloseError extends Error {}

export type Goods = "meat" | "row_red" | "row_whet" | "row_silver" | "row_tp" | "row_ret" | "row_cret" | "shop_row";
export type Bought = "OK" | "RETRY" | "UNSURE";

export interface ShopIo {
    finish_purchase?(): Promise<void>;
    eyes: Pick<Eyes,
        "meat" | "find" | "unit_price" | "shop_qty" | "buy_total" | "shop_list"
    >;
    now(): number;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    key(name: string, still_open?: () => Promise<boolean>): Promise<void>;
    click(point: Point, times?: 1 | 2): Promise<void>;
    talk(): Promise<boolean>;
    status(message: string): void;
    log(message: string): void;
    talk_wait(): number;
    bius_point(): Point | null;
}

export interface BuyResult {
    result: Bought;
    actual: number;
    mode: number | null;
}

const ROWS: Record<Goods, {
    dx: number;
    dy: number;
    label: string;
}> = {
    meat: { dx: 253, dy: 49, label: "고기" },
    row_red: { dx: 334, dy: 52, label: "체력 회복제" },
    row_whet: { dx: 278, dy: 51, label: "숫돌" },
    row_silver: { dx: 262, dy: 49, label: "은 화살 (5발)" },
    row_tp: { dx: 263, dy: 50, label: "순간이동 주문서" },
    row_ret: { dx: 278, dy: 51, label: "귀환 주문서" },
    row_cret: { dx: 278, dy: 51, label: "혈맹 귀환 주문서" },
    shop_row: { dx: 334, dy: 58, label: "축순" }
};

const RETRY: BuyResult = {
    result: "RETRY",
    actual: 0,
    mode: null
};

export function qty_box(goods: Goods, row: Hit): Point {
    return {
        x: row.left + ROWS[goods].dx,
        y: row.top + ROWS[goods].dy
    };
}

export function bius_row(
    goods: Exclude<Goods, "shop_row">,
    hits: readonly Hit[]
): Hit | null {
    return hits.filter((hit) => {
        const box = qty_box(goods, hit);

        return Math.abs(box.x - 362) <= 15
            && box.y >= 75 && box.y <= 590
            && (goods !== "row_ret" || hit.score >= 0.88);
    }).sort((a, b) => b.score - a.score)[0] ?? null;
}

export function same_row(a: Hit, b: Hit): boolean {
    return Math.abs(a.left - b.left) < 4
        && Math.abs(a.top - b.top) < 4;
}

export function entered_qty(
    total: number | null,
    price: number | null,
    cell: number | null,
    want: number | null = null
): number | null {
    if (total === null || price === null || price <= 0) {
        return cell;
    }

    if (!Number.isSafeInteger(total) || total < 0
        || total % price !== 0) {
        return null;
    }

    const value = total / price;

    // 합계가 목표와 꼭 맞으면 칸 숫자를 잘못 읽은 것이다. 칸이 0이면 다른 줄에 들어간 것이라 사지 않는다.
    if (cell !== null && cell !== value && (value !== want || cell === 0)) {
        return null;
    }

    return value;
}

export function sell_next_y(
    y: number,
    attempts: number,
    top: number | null,
    moved: boolean,
    pressed: number
): number | null {
    if (attempts >= 8 || y <= 60 || (!moved && attempts >= 2)) {
        return null;
    }

    const at_top = top !== null && top >= 75 && top < 170;

    if (!at_top && pressed === 0) {
        return null;
    }

    return Math.max(60, y - (moved ? 40 : 60));
}

interface SellRow {
    name: "sell_row" | "sell_row2";
    hit: Hit;
}

// 창을 찾고 누르는 공통 동작. 상점과 창고가 함께 쓴다.
export class ShopTools {
    protected readonly io: ShopIo;

    constructor(io: ShopIo) {
        this.io = io;
    }

    protected async _find(name: ImageName): Promise<Hit[]> {
        await this.io.read();
        const hits = await this.io.eyes.find(name);
        await this.io.read();
        return hits;
    }

    protected async _hit(name: ImageName, ms = 0): Promise<Hit | null> {
        const end = this.io.now() + ms;

        for (;;) {
            const hit = (await this._find(name))[0];

            if (hit) {
                return hit;
            }

            const left = end - this.io.now();

            if (left <= 0) {
                return null;
            }

            await this.io.pause(Math.min(150, left));
        }
    }

    protected async _gone(name: ImageName, ms: number): Promise<boolean> {
        const end = this.io.now() + ms;

        do {
            if (!await this._hit(name)) {
                return true;
            }

            await this.io.pause(150);
        } while (this.io.now() < end);

        return false;
    }

    protected async _tap(
        name: ImageName,
        ms = 3000,
        times: 1 | 2 = 1
    ): Promise<boolean> {
        const hit = await this._hit(name, ms);

        if (!hit) {
            return false;
        }

        await this.io.click(hit, times);
        return true;
    }

    protected async _twice(
        read: () => Promise<number | null>,
        attempts: number,
        gap: number
    ): Promise<number | null> {
        let previous: number | null = null;
        let sequence = -1;

        for (let n = 0; n < attempts; n++) {
            const r = n === 0
                ? await this.io.read()
                : await this.io.pause(gap);

            if (sequence === r.sequence) {
                continue;
            }

            sequence = r.sequence;
            const value = await read();
            await this.io.read();

            if (value !== null && Number.isSafeInteger(value)
                && value >= 0 && value === previous) {
                return value;
            }

            previous = value;
        }

        return null;
    }
}

export class Shop extends ShopTools {
    private saved_mode = 0;
    private near_bius = false;
    private readonly uncertain = new Set<Goods>();

    /** 마지막 구매가 안 된 이유. 멈춤 글과 기록에 쓴다. */
    trouble: string | null = null;

    async close(): Promise<void> {
        for (let n = 0; n < 3; n++) {
            await this.io.key("Escape");
            await this.io.pause(400);

            if (!await this._hit("arrow_buy_ok")
                && !await this._hit("buy_btn")
                && !await this._hit("sell_ok")
                && !await this._hit("shop_search")
                && !await this._hit("bius_title")
                && !await this._hit("arrow_title")
                && !await this._hit("filt_opt")
                && !await this._hit("res_row")
                && !await this._hit("yes_no")
                && !await this._hit("wh_ok")
                && !await this._hit("wh_title")) {
                return;
            }
        }

        throw new ShopCloseError("상점 창이 닫히지 않아 멈췄어요");
    }

    private async _travel(
        name: "talk_town" | "talk_tria" | "talk_inn" | "talk_kent" | "talk_giran",
        place: "OREN" | "TRIA" | "TALK" | "KENT" | "GIRAN",
        tries = 3
    ): Promise<boolean> {
        const from = (await this.io.read()).place;

        for (let attempt = 0; attempt < tries; attempt++) {
            if (!await this.io.talk()) {
                return false;
            }

            const target = await this._hit(name, 5000);

            if (!target) {
                await this.close();
                continue;
            }

            await this.io.click(target);

            const end = this.io.now() + 10000;
            let safe_since: number | null = null;

            while (this.io.now() < end) {
                const r = await this.io.pause(150);

                if (r.place === place && !r.town_combat
                    && (r.zone === "SAFE" || place === "TALK")) {
                    await this.io.pause(from === place
                        ? this.io.talk_wait()
                        : Math.min(700, this.io.talk_wait()));

                    const latest = await this.io.read();

                    if (latest.place !== null && latest.place !== place) {
                        return false;
                    }

                    return !await this._hit(name);
                }

                if (r.zone === "SAFE" && !r.town_combat
                    && r.place === null && !r.other_place) {
                    safe_since ??= this.io.now();

                    if (this.io.now() - safe_since >= this.io.talk_wait()
                        && !await this._hit(name)) {
                        return true;
                    }
                } else {
                    safe_since = null;
                }
            }

            await this.close();
        }

        return false;
    }

    /** 방금 말하는 두루마리로 와서 오렌 텔레포터 앞에 있는지 */
    async at_oren(): Promise<boolean> {
        const r = await this.io.read();

        return this.near_bius && r.place === "OREN" && r.zone === "SAFE" && !r.town_combat;
    }

    /** 마을을 떠난다. 다음에 같은 마을로 돌아와도 텔레포터 앞으로 여기지 않는다. */
    leave(): void {
        this.near_bius = false;
    }

    async refuge(): Promise<boolean> {
        this.near_bius = false;
        return this._travel("talk_inn", "TALK");
    }

    /** 말하는 두루마리로 오렌 텔레포터 앞까지 간다. 도착을 확인했을 때만 true */
    async to_oren(): Promise<boolean> {
        this.near_bius = false;
        this.io.status("말하는 두루마리 → 오렌 텔레포터");
        this.near_bius = await this._travel("talk_town", "OREN");
        return this.near_bius;
    }

    /** 어스 요정이 있는 켄트나 새해 깃발이 있는 기란으로 간다 */
    async to_event(place: "KENT" | "GIRAN"): Promise<boolean> {
        this.near_bius = false;
        return this._travel(place === "KENT" ? "talk_kent" : "talk_giran", place, 2);
    }

    private async _open_bius(): Promise<boolean> {
        if (await this._hit("bius_title")) {
            this.near_bius = (await this.io.read()).place === "OREN";
            return true;
        }

        const point = this.io.bius_point();

        if (!point || point.x < 0 || point.x >= 1440
            || point.y < 0 || point.y >= 1080) {
            this.io.log("비우스 위치를 확인하지 못해 거래를 건너뛰어요");
            return false;
        }

        if (!this.near_bius || (await this.io.read()).place !== "OREN") {
            this.io.status("말하는 두루마리 → 오렌 텔레포터");

            if (!await this._travel("talk_town", "OREN")) {
                return false;
            }
        }

        for (let n = 0; n < 3; n++) {
            const r = await this.io.read();

            if (r.zone !== "SAFE" || r.town_combat
                || (r.place !== null && r.place !== "OREN")) {
                return false;
            }

            await this.io.click(point);

            if (await this._hit("bius_title", 3000)) {
                this.near_bius = true;
                return true;
            }

            await this.close();
        }

        this.near_bius = false;
        return false;
    }

    private async _row(goods: Goods): Promise<Hit | null> {
        if (goods === "meat") {
            const p = (await this.io.eyes.meat?.())?.row;
            if (!p || p.x !== 362 || p.y < 75 || p.y > 145) return null;
            return { ...p, left: p.x - ROWS.meat.dx, top: p.y - ROWS.meat.dy,
                width: 45, height: 24, score: 1, yellow: false };
        }
        const hits = await this._find(goods);

        if (goods !== "shop_row") {
            return bius_row(goods, hits);
        }

        const icons = await this._find("scroll_icon");

        return hits.filter((row) => {
            const box = qty_box(goods, row);

            return box.y >= 75 && box.y <= 590
                && Math.abs(box.x - 362) <= 15
                && icons.some((icon) =>
                    Math.abs(icon.y - (row.top + row.height / 2)) < row.height
                    && icon.x >= row.left
                    && icon.x < row.left + row.width / 3
                );
        }).sort((a, b) => b.score - a.score)[0] ?? null;
    }

    private async _stable_row(goods: Goods, ms: number): Promise<Hit | null> {
        const end = this.io.now() + ms;
        let previous: Hit | null = null;
        let sequence = -1;

        do {
            const r = await this.io.pause(200);

            if (r.sequence === sequence) {
                continue;
            }

            sequence = r.sequence;
            const row = await this._row(goods);

            if (row && previous && same_row(row, previous)) {
                return row;
            }

            previous = row;
        } while (this.io.now() < end);

        return null;
    }

    // 하이네 무기 방어구 상인에게 가서 은 화살 줄을 찾는다.
    private async _silver_row(): Promise<Hit | null> {
        this.near_bius = false;

        if (!await this._hit("arrow_title")) {
            if (!await this.io.talk() || !await this._tap("talk_arrow", 4500)) {
                return null;
            }

            await this.io.pause(this.io.talk_wait());

            const npc = await this._hit("arrow_npc", 4000);
            const r = await this.io.read();

            if (!npc || r.zone !== "SAFE" || r.town_combat
                || await this._hit("talk_arrow")) {
                return null;
            }

            await this.io.click({ x: npc.left + 30, y: npc.top + 80 });
        }

        if (!await this._hit("arrow_title", 3000)
            || !await this._tap("arrow_buy_btn")
            || !await this._hit("arrow_buy_ok", 3000)) {
            return null;
        }

        return this._stable_row("row_silver", 2400);
    }

    private async _open_bius_row(
        goods: Exclude<Goods, "shop_row">
    ): Promise<Hit | null> {
        if (!await this._open_bius()) {
            return null;
        }

        for (let n = 0; n < 3; n++) {
            if (await this._hit("arrow_buy_ok")) {
                break;
            }

            if (!await this._tap("bius_buy", 3000)) {
                return null;
            }

            if (await this._hit("arrow_buy_ok", 4000)) {
                break;
            }
        }

        if (!await this._hit("arrow_buy_ok")) {
            return null;
        }

        if (await this._row(goods)) {
            const current = await this._stable_row(goods, 600);

            if (current) {
                return current;
            }
        }

        if (!await this._hit("arrow_buy_ok")) {
            return null;
        }

        if (goods === "meat") return null;
        // 물약과 숫돌은 목록 가운데에 있다.
        const y = goods === "row_red" || goods === "row_whet" ? 262 : 554;
        await this.io.click({ x: 425, y });
        return this._stable_row(goods, 2500);
    }

    private async _type(
        keys: readonly string[],
        window: "shop_search" | "arrow_buy_ok" | "buy_btn"
    ): Promise<boolean> {
        for (const key of keys) {
            if (!await this._hit(window)) {
                return false;
            }

            await this.io.key(key, async () => Boolean(await this._hit(window)));
            await this.io.pause(150);
        }

        return true;
    }

    private async _search(): Promise<boolean> {
        if (!await this._tap("shop_search")) {
            return false;
        }

        await this.io.pause(200);

        if (!await this._hit("ime_ko")) {
            if (!await this._type(["HangulMode"], "shop_search")) {
                return false;
            }

            if (!await this._hit("ime_ko", 1500)) {
                this.io.log("한글 입력 상태를 확인하지 못했어요");
                return false;
            }
        }

        const letters = [..."tnsrksdlehd"];

        for (let n = 0; n < 2; n++) {
            if (!await this._hit("ime_ko")
                || !await this._type(letters, "shop_search")) {
                return false;
            }

            if (await this._tap("sug_scroll", 5000)) {
                return true;
            }

            if (n === 0 && !await this._type(
                letters.map(() => "Backspace"),
                "shop_search"
            )) {
                return false;
            }
        }

        return false;
    }

    private async _market_row(): Promise<Hit | null> {
        for (let n = 0; n < 8; n++) {
            if (!await this._hit("buy_btn")) {
                return null;
            }

            const row = await this._stable_row("shop_row", 650);

            if (row) {
                return row;
            }

            if (n === 7) {
                break;
            }

            const before = await this.io.eyes.shop_list();

            if (!before || !await this._hit("buy_btn")) {
                return null;
            }

            const y = Math.min(554, 140 + n * 69);
            await this.io.click({ x: 425, y });
            await this.io.pause(450);

            const after = await this.io.eyes.shop_list();

            if (!after) {
                return null;
            }

            if (!list_moved(before, after) && y === 554) {
                return this._stable_row("shop_row", 650);
            }
        }

        return null;
    }

    private async _open_market(): Promise<Hit | null> {
        this.near_bius = false;
        this.io.status("축순 구매 · 트리아 중앙 시장");

        if (!await this._travel("talk_tria", "TRIA")) {
            return null;
        }

        for (let n = 0; n < 3; n++) {
            const r = await this.io.read();

            if (r.zone !== "SAFE" || r.town_combat
                || (r.place !== null && r.place !== "TRIA")) {
                return null;
            }

            await this.io.click({ x: 116, y: 147 });

            if (await this._hit("shop_search", 3000)) {
                break;
            }
        }

        if (!await this._search()) {
            return null;
        }

        let opened = false;

        for (let n = 0; n < 3; n++) {
            if (!await this._tap("filt_bless", 5000)) {
                return null;
            }

            if (await this._hit("filt_opt", 2500)) {
                opened = true;
                break;
            }
        }

        if (!opened || !await this._tap("filt_opt")
            || !await this._gone("filt_opt", 3000)) {
            return null;
        }

        await this.io.pause(1200);

        for (let n = 0; n < 2; n++) {
            if (await this._hit("yes_no")) {
                break;
            }

            if (await this._hit("filt_opt")
                || !await this._hit("res_row", 3000)) {
                return null;
            }

            const row = (await this._find("res_row"))
                .sort((a, b) => a.top - b.top)[0];

            if (!row) {
                return null;
            }

            await this.io.click(row, 2);

            if (await this._hit("yes_no", n === 0 ? 1200 : 4000)) {
                break;
            }
        }

        if (!await this._tap("yes_no")
            || !await this._hit("buy_btn", 12000)) {
            return null;
        }

        await this._hit("shop_row", 3000);
        return this._market_row();
    }

    private async _price(box: Point): Promise<number | null> {
        const price = await this._twice(
            () => this.io.eyes.unit_price(box), 4, 200
        );

        return price !== null && price > 0 ? price : null;
    }

    private async _count(
        box: Point,
        price: number,
        moved: boolean,
        want: number
    ): Promise<number | null> {
        await this.io.pause(500);

        let seen_total = false;
        this.trouble = "개수를 읽지 못함";

        const total = await this._twice(async () => {
            const value = await this.io.eyes.buy_total();

            if (value !== null) {
                seen_total = true;
            }

            return value;
        }, 8, 250);

        if (total === null && (moved || seen_total)) {
            return null;
        }

        const cell = await this._twice(
            () => this.io.eyes.shop_qty(box), 5, 260
        );

        this.trouble = `합계 ${total ?? "모름"} · 단가 ${price} · 칸 ${cell ?? "모름"}`;
        return entered_qty(total, price, cell, want);
    }

    private async _fill(
        goods: Goods,
        row: Hit,
        target: number,
        mode: number
    ): Promise<number | null> {
        const window = goods === "shop_row" ? "buy_btn" : "arrow_buy_ok";
        let box = qty_box(goods, row);
        const price = await this._price(box);

        if (price === null || (goods === "meat" && price !== 1) || !await this._hit(window)) {
            this.trouble = "단가를 읽지 못함";
            return null;
        }

        const fresh = await this._row(goods);

        if (!fresh || !same_row(row, fresh)) {
            this.trouble = "누르기 전에 물건 줄이 움직임";
            return null;
        }

        const initial = await this.io.eyes.buy_total();

        if (initial !== null && initial !== 0) {
            this.trouble = "넣기 전부터 합계가 0이 아님";
            return null;
        }

        await this.io.click({ x: box.x - 302, y: box.y - 21 });
        await this.io.pause(220);

        // 물약과 숫돌은 줄 그림에 아이콘이 들어 있어, 누르면 바탕색이 바뀌고 커서에 가려 못 찾을 수 있다.
        // 방금 확인한 줄을 눌렀으니 폰처럼 그대로 넣고, 합계가 맞을 때만 산다.
        const by_total = goods === "row_red" || goods === "row_whet";
        const selected = await this._row(goods) ?? (by_total ? row : null);

        if (!selected) {
            this.trouble = "누른 뒤 물건 줄을 찾지 못함";
            return null;
        }

        const moved = !same_row(row, selected);

        if (moved) {
            const stable = await this._stable_row(goods, 1000);

            if (!stable || !same_row(selected, stable)) {
                this.trouble = "누른 뒤 물건 줄이 계속 움직임";
                return null;
            }

            box = qty_box(goods, stable);

            if (await this._price(box) !== price) {
                this.trouble = "움직인 줄의 단가가 다름";
                return null;
            }
        }

        const digits = String(target);
        const keys = mode === 0
            ? ["Backspace", "Backspace", "Backspace", ...digits]
            : mode === 2 ? [...digits.slice(0, -1)] : [...digits];

        if (!await this._type(keys, window)) {
            this.trouble = "개수를 넣는 중 구매 창이 안 보임";
            return null;
        }

        const got = await this._count(box, price, moved || by_total, target);
        const final = await this._row(goods) ?? (by_total ? selected : null);

        if (!final || !same_row(selected, final)
            || !await this._hit(window)) {
            this.trouble = "개수를 넣은 뒤 물건 줄을 찾지 못함";
            return null;
        }

        return got;
    }

    /**
     * 구매를 눌렀는데 창이 그대로면 안 눌린 것이다. 다시 누를 단추를 돌려준다.
     * 합계가 바뀌었으면 이미 샀을 수 있어 누르지 않는다.
     * 시장 창은 산 뒤에도 남을 수 있어 합계가 그대로인 것을 읽었을 때만 누른다.
     */
    private async _not_pressed(
        button: "buy_btn" | "arrow_buy_ok",
        market: boolean,
        before: number | null
    ): Promise<Hit | null> {
        const now = await this._twice(
            () => this.io.eyes.buy_total(), 4, 200
        );

        if (now === null || before === null) {
            if (market) {
                return null;
            }
        } else if (now !== before) {
            return null;
        }

        if (market && await this._hit("buy_ok")) {
            return null;
        }

        return this._hit(button);
    }

    async buy(goods: Goods, want: number, attempts = 3): Promise<BuyResult> {
        if (goods === "meat" && want !== 19) return RETRY;
        const market = goods === "shop_row";
        const max = market ? 9999 : 999;

        if (!Number.isSafeInteger(want) || want < 1 || want > max
            || this.uncertain.has(goods)) {
            return this.uncertain.has(goods)
                ? { result: "UNSURE", actual: 0, mode: null }
                : RETRY;
        }

        try {
            return await this._purchase(goods, want, attempts);
        } finally {
            await this.io.finish_purchase?.();
        }
    }

    private async _purchase(goods: Goods, want: number, attempts: number): Promise<BuyResult> {
        const market = goods === "shop_row";
        const max = market ? 9999 : 999;
        this.trouble = null;
        const tried = new Set<number>();
        let tenfold = false;
        let last: number | null = null;

        for (let n = 0; n < Math.min(3, attempts); n++) {
            const mode = qty_order(
                this.saved_mode, want, max, market, tenfold, tried
            ).find((item) => item <= 2
                && qty_target(want, item, max, market) === want);

            if (mode === undefined) {
                break;
            }

            this.io.status(`${ROWS[goods].label} ${want}개 구매 시도 ${n + 1}`);

            const row = goods === "shop_row"
                ? await this._open_market()
                : goods === "row_silver"
                    ? await this._silver_row()
                    : await this._open_bius_row(goods);

            if (!row) {
                this.trouble = "구매 목록에서 물건을 찾지 못함";
                await this.close();
                continue;
            }

            const got = await this._fill(goods, row, want, mode);

            // 판매자 재고가 모자라 같은 개수로 두 번 줄면 있는 만큼만 산다.
            if (got === null || !qty_accepted(want, got, last, market)) {
                this.io.log(
                    `${ROWS[goods].label} 개수 불일치 · 목표 ${want}개 · 확인 ${got ?? "모름"}`
                    + (this.trouble ? ` (${this.trouble})` : "")
                );

                // 못 읽은 값은 입력 방식이 틀렸다는 근거가 아니다.
                if (got !== null) {
                    last = got;
                    tried.add(mode);
                    tenfold ||= qty_tenfold(mode, want, got);
                }

                await this.close();
                continue;
            }

            this.trouble = null;
            const button = market ? "buy_btn" : "arrow_buy_ok";

            if (market && await this._hit("buy_ok")) {
                await this.close();
                continue;
            }

            const buy = await this._hit(button);

            if (!buy) {
                await this.close();
                continue;
            }

            this.saved_mode = mode;

            // 응답을 잃어도 같은 물건을 다시 결제하지 않는다.
            const total = await this._twice(
                () => this.io.eyes.buy_total(), 3, 150
            );
            if (goods === "meat" && (total !== 19 || got !== 19 || !await this._row(goods))) {
                await this.close();
                return RETRY;
            }
            this.uncertain.add(goods);
            const paid = async () => market
                ? Boolean(await this._hit("buy_ok", 6000))
                : await this._gone("arrow_buy_ok", 3000);

            await this.io.click(buy);
            let ok = await paid();

            if (!ok && goods !== "meat") {
                const again = await this._not_pressed(button, market, total);

                if (again) {
                    this.io.log(`${ROWS[goods].label} 구매 창이 그대로예요 → 구매를 한 번 더 눌러요`);
                    await this.io.click(again);
                    ok = await paid();
                }
            }

            if (!ok) {
                await this.close();
                return { result: "UNSURE", actual: got, mode };
            }

            this.uncertain.delete(goods);

            if (market) {
                await this._gone("buy_ok", 2500);
            }

            if (goods === "row_silver" || await this._hit(button)
                || await this._hit("bius_title")) {
                await this.close();
            }

            return { result: "OK", actual: got, mode };
        }

        return RETRY;
    }

    private async _sell_rows(mamul: boolean): Promise<SellRow[]> {
        const names: SellRow["name"][] = mamul
            ? ["sell_row", "sell_row2"]
            : ["sell_row"];

        let previous: SellRow[] | null = null;
        let sequence = -1;

        for (let n = 0; n < 8; n++) {
            const look = await this.io.pause(250);

            if (look.sequence === sequence) {
                continue;
            }

            sequence = look.sequence;
            const rows: SellRow[] = [];

            for (const name of names) {
                for (const hit of await this._find(name)) {
                    const x = hit.left + 265;

                    if (Math.abs(x - 362) > 15
                        || hit.top < 75 || hit.top + 50 > 590) {
                        continue;
                    }

                    if (!rows.some((row) =>
                        Math.abs(row.hit.top - hit.top) < 4)) {
                        rows.push({ name, hit });
                    }
                }
            }

            rows.sort((a, b) => a.hit.top - b.hit.top);

            if (previous && previous.length === rows.length
                && previous.every((row, i) =>
                    row.name === rows[i]!.name
                    && same_row(row.hit, rows[i]!.hit)
                )) {
                return rows;
            }

            previous = rows;
        }

        return [];
    }

    async sell(mamul: boolean): Promise<boolean> {
        this.near_bius = false;
        this.io.status("날빠 판매 · 비우스");

        if (!await this._open_bius()) {
            await this.close();
            return false;
        }

        for (let n = 0; n < 3; n++) {
            if (await this._hit("sell_ok")) {
                break;
            }

            if (await this._tap("sell_btn", 4000)
                && await this._hit("sell_ok", 5000)) {
                break;
            }
        }

        if (!await this._hit("sell_ok")) {
            await this.close();
            return false;
        }

        // 판매 창의 합계는 '/' 없이 나와 못 읽을 수 있다. 읽혔을 때만 확인한다.
        const initial = await this.io.eyes.buy_total();

        if (initial !== null && initial !== 0) {
            await this.close();
            return false;
        }

        let y = 554;
        let count = 0;

        for (let attempt = 0; attempt <= 8; attempt++) {
            const bottom = attempt === 0;
            const before = await this.io.eyes.shop_list();

            if (!before || !await this._hit("sell_ok")) {
                break;
            }

            await this.io.click({ x: 425, y });
            await this.io.pause(300);

            let rows = await this._sell_rows(mamul);
            const after = await this.io.eyes.shop_list();

            if (!after) {
                break;
            }

            let moved = list_moved(before, after);

            if (bottom) {
                if (!moved && rows.length === 0
                    && await this._hit("sell_ok")) {
                    await this.io.click({ x: 425, y });
                    await this.io.pause(300);
                    rows = await this._sell_rows(mamul);
                }

                moved = true;
            }

            let pressed = 0;

            if (moved) {
                for (const row of rows) {
                    const box = {
                        x: row.hit.left + 265,
                        y: row.hit.top + 50
                    };

                    let qty = await this.io.eyes.shop_qty(box);

                    if (qty === null && !bottom) {
                        await this.io.pause(250);
                        qty = await this.io.eyes.shop_qty(box);
                    }

                    if (qty !== 0 && !(bottom && qty === null)) {
                        continue;
                    }

                    const fresh = (await this._find(row.name))
                        .find((hit) => same_row(hit, row.hit));

                    if (!fresh || !await this._hit("sell_ok")) {
                        continue;
                    }

                    // 이름이 회색이어도 판매 대상이면 개수 화살표를 누른다.
                    await this.io.click({
                        x: fresh.left + 287,
                        y: fresh.top + 50
                    });

                    await this.io.pause(350);
                    pressed++;
                    count++;
                }
            }

            const next = sell_next_y(
                y, attempt, rows[0]?.hit.top ?? null, moved, pressed
            );

            if (next === null) {
                break;
            }

            y = next;
            await this.io.pause(150);
        }

        const total = await this._twice(
            () => this.io.eyes.buy_total(), 4, 200
        );

        if (count === 0 || total === 0) {
            await this.close();
            return false;
        }

        const ok = await this._hit("sell_ok");

        if (!ok) {
            await this.close();
            return false;
        }

        await this.io.click(ok);

        const sold = await this._gone("sell_ok", 5000);

        if (!sold) {
            await this.close();
        }

        return sold;
    }
}
