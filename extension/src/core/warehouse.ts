import type { Hit, ImageName } from "./eyes.ts";
import type { Point } from "./ports.ts";
import { same_row, ShopTools, type Shop, type ShopIo } from "./shop.ts";
import { list_moved } from "./shop_reading.ts";
import type { TurnTab } from "./turn_settings.ts";

// 오렌 텔레포터 도착 자리에서 창고지기 히림
const HIRIM: Point = { x: 723, y: 727 };
// 물건 이름이 시작하는 자리. 긴 이름 안에 든 짧은 이름을 거른다.
const NAME_X = 101;
const TOP = 60;
const BOTTOM = 554;
const STEP = 30;

type WareImage = Extract<ImageName, "wh_strong" | "wh_speed" | "wh_green2" | "wh_green"
    | "wh_brave" | "wh_wafer" | "wh_devil" | "row_tp">;

// 설정의 물건 번호 순서와 같다.
export const WARE_IMAGES = {
    ware1: ["wh_strong", "wh_speed", "wh_green2", "wh_green"],
    ware2: ["wh_brave", "wh_wafer", "wh_devil"]
} as const satisfies Record<string, readonly WareImage[]>;

export interface WarePick {
    image: WareImage;
    label: string;
    need: number;
    have: number;
    tab: TurnTab;
    key: string;
}

export interface Taken {
    pick: WarePick;
    found: boolean;
    took: number;
}

export interface WareResult {
    /** 목록이 닫힌 것까지 확인했는지 */
    ok: boolean;
    unsure: boolean;
    items: Taken[];
}

/** 대화창에서 누를 '물건을 찾는다'. 개인 창고 줄 바로 아래 것만 고르고 혈맹 창고 것은 누르지 않는다 */
export function my_find(
    mine: readonly Hit[], clan: readonly Hit[], finds: readonly Hit[]
): Hit | null {
    const own = mine[0];

    if (!own || mine.length !== 1) {
        return null;
    }

    const ok = finds.filter((hit) => Math.abs(hit.left - own.left) <= 10
        && hit.top - own.top >= 44 && hit.top - own.top <= 60
        && !clan.some((row) => row.top > own.top - 10 && row.top < hit.top));

    return ok.length === 1 ? ok[0]! : null;
}

export function next_y(y: number | null, moved: boolean, still: number): number | null {
    if (y === null || y < TOP) return TOP;
    if (y >= BOTTOM) return null;
    return !moved && still >= 3 ? BOTTOM : Math.min(y + STEP, BOTTOM);
}

export class Warehouse extends ShopTools {
    private readonly shop: Pick<Shop, "close" | "to_oren" | "at_oren" | "leave">;

    constructor(io: ShopIo, shop: Pick<Shop, "close" | "to_oren" | "at_oren" | "leave">) {
        super(io);
        this.shop = shop;
    }

    private async _open(): Promise<boolean> {
        if (!await this.shop.at_oren() && !await this.shop.to_oren()) {
            return false;
        }

        for (let n = 0; n < 3; n++) {
            const r = await this.io.read();

            if (r.zone !== "SAFE" || r.town_combat
                || (r.place !== null && r.place !== "OREN")) {
                return false;
            }

            this.io.status(`창고지기 히림 대화 (${n + 1}/3)`);
            await this.io.click(HIRIM);

            if (await this._hit("wh_title", 3000)) {
                return true;
            }

            await this.shop.close();

            if (n === 0 && !await this.shop.to_oren()) {
                return false;
            }
        }

        return false;
    }

    private async _open_mine(): Promise<boolean> {
        const end = this.io.now() + 1500;

        do {
            const row = my_find(await this._find("wh_mine"),
                await this._find("wh_clan"), await this._find("wh_find"));

            if (row) {
                await this.io.click(row);
                return Boolean(await this._hit("wh_ok", 4000));
            }

            await this.io.pause(150);
        } while (this.io.now() < end);

        this.io.log("개인 창고의 '물건을 찾는다' 줄을 못 찾아 누르지 않았어요");
        return false;
    }

    private async _cancel(): Promise<boolean> {
        if (await this._hit("wh_ok")) {
            await this._tap("wh_cancel", 1000);
            await this.io.pause(300);
        }

        if (await this._hit("wh_ok") || await this._hit("wh_title")) {
            await this.shop.close();
        }

        return !await this._hit("wh_ok");
    }

    private async _row(image: WareImage): Promise<Hit | null> {
        return (await this._find(image)).filter((hit) =>
            Math.abs(hit.left - NAME_X) <= 12
            && hit.top >= 40 && hit.top + 49 <= 590
            // 노란 이름만 축복받은 순간이동 주문서다.
            && (image !== "row_tp" || hit.yellow)
        ).sort((a, b) => b.score - a.score)[0] ?? null;
    }

    private async _stable(image: WareImage): Promise<Hit | null> {
        let previous: Hit | null = null;

        for (let n = 0; n < 8; n++) {
            await this.io.pause(200);
            const row = await this._row(image);

            if (row && previous && same_row(row, previous)) {
                return row;
            }

            previous = row;
        }

        return null;
    }

    private _qty(row: Hit): Promise<number | null> {
        const box = { x: row.left + 262, y: row.top + 49 };
        return this._twice(() => this.io.eyes.shop_qty(box), 5, 260);
    }

    /** 처음에는 숫자로 넣고 모자라면 화살표로 맞춘다. 화살표만 쓸 때는 줄이지 않는다 */
    private async _fill(pick: WarePick, first: Hit, arrows: boolean): Promise<number | null> {
        this.io.status(`창고 · ${pick.label} ${pick.need}개`);

        if (!arrows) {
            await this.io.click({ x: first.left - 40, y: first.top + 28 });
            await this.io.pause(220);

            for (const key of String(pick.need)) {
                if (!await this._hit("wh_ok")) return null;
                await this.io.key(key);
                await this.io.pause(150);
            }
        }

        let row = await this._stable(pick.image);
        let now = row ? await this._qty(row) : null;
        let same = 0;

        for (let n = 0; row && now !== null; n++) {
            if (now === pick.need) return now;

            const diff = pick.need - now;

            if (n === 3 || Math.abs(diff) > 200 || (arrows && diff < 0)
                || !await this._hit("wh_ok")) {
                return null;
            }

            const point = { x: row.left + (diff > 0 ? 287 : 237), y: row.top + 50 };

            for (let i = 0; i < Math.abs(diff); i++) {
                await this.io.click(point);
                await this.io.pause(120);
            }

            row = await this._stable(pick.image);
            const next: number | null = row ? await this._qty(row) : null;

            // 더 눌러도 그대로면 창고에 있는 만큼이다.
            if (next !== null && diff > 0 && next === now && next > 0 && next < pick.need) {
                if (++same >= 2) return next;
            } else {
                same = 0;
            }

            now = next;
        }

        return null;
    }

    private async _mark(items: Taken[], arrows: boolean): Promise<boolean> {
        let y: number | null = null;
        let moved = true;
        let still = 0;

        while (items.some((item) => !item.found)) {
            const next = next_y(y, moved, still);

            if (next === null) break;
            if (!await this._hit("wh_ok")) return false;

            const before = await this.io.eyes.shop_list();
            await this.io.click({ x: 425, y: next });
            await this.io.pause(300);
            const after = await this.io.eyes.shop_list();

            moved = y === null || !before || !after || list_moved(before, after);
            still = moved ? 0 : still + 1;
            y = next;

            for (const item of items) {
                if (item.found || !await this._row(item.pick.image)) continue;

                const row = await this._stable(item.pick.image);
                if (!row) continue;

                const took = await this._fill(item.pick, row, arrows);

                if (took === null) {
                    this.io.log(`${item.pick.label} 창고 개수 확인 실패`);
                    return false;
                }

                item.found = true;
                item.took = took;
            }
        }

        return true;
    }

    /** 확인 단추는 한 번만 누른다. 결과가 불분명하면 다시 꺼내지 않는다 */
    async take(picks: readonly WarePick[]): Promise<WareResult> {
        const result: WareResult = { ok: false, unsure: false, items: [] };

        for (let n = 0; n < 2; n++) {
            result.items = picks.map((pick) => ({ pick, found: false, took: 0 }));

            if (!await this._open()) {
                this.io.log("창고지기 히림 대화창이 안 열려요");
                continue;
            }

            if (!await this._open_mine() || !await this._mark(result.items, n > 0)) {
                result.items.forEach((item) => { item.found = false; });
                if (!await this._cancel()) break;
                continue;
            }

            if (!result.items.some((item) => item.found)) {
                await this._cancel();
                break;
            }

            if (!await this._tap("wh_ok", 1500)) {
                result.items.forEach((item) => { item.found = false; });
                await this._cancel();
                break;
            }

            if (await this._gone("wh_ok", 3000)) {
                result.ok = true;
            } else {
                result.unsure = true;
                await this._cancel();
            }

            break;
        }

        if (await this._hit("wh_title")) await this.shop.close();
        return result;
    }
}
