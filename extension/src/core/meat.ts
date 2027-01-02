import { try_clear_cursor } from "./cursor.ts";
import { ShopCloseError } from "./shop.ts";
import type { Shop } from "./shop.ts";
import type { Point } from "./ports.ts";
import type { MeatView } from "./meat_reading.ts";
import { SlotFailure } from "./turn_slots.ts";
import { CHAT_POINT } from "./geometry.ts";

const GAP = 650;
const AMOUNT = 19;
export class MeatFailure extends Error {}

interface MeatIo {
    shop: Pick<Shop, "buy" | "close">;
    view(): Promise<MeatView>;
    pause(ms: number): Promise<unknown>;
    key(name: string): Promise<void>;
    click(point: Point, times?: 1 | 2, cursor?: boolean): Promise<void>;
    log(message: string): void;
}

function contains(view: MeatView, p: Point): boolean {
    return view.items.some(item => item.x === p.x && item.y === p.y);
}

export class Meat {
    private failures = 0;
    private disabled = false;

    async run(io: MeatIo): Promise<void> {
        if (this.disabled) return;
        let started = false;
        let before = 0;
        let reason = "";
        try {
            const a = await io.view();
            const b = await io.view();
            if (a.sequence >= b.sequence || a.pct === null || a.pct !== b.pct) {
                // 아직 아무것도 누르지 않았으므로 실패 횟수에 넣지 않고 다음 출발 때 다시 본다.
                io.log("고기 건너뜀 · 배고픔 판독 불명");
                return;
            }
            if (a.pct === 100) return;
            before = a.pct;
            started = true;
            io.log(`배고픔 ${before}% · 고기 구매 시작`);
            const result = await io.shop.buy("meat", AMOUNT);
            if (result.result === "RETRY") throw new MeatFailure("고기 19개 구매 확인 실패");
            io.log(result.result === "OK" ? `고기 ${result.actual}개 구매` : "고기 구매 불확실 · 가방만 확인");
            if ((await io.view()).row) await io.shop.close();
            if (!(await io.view()).bag) {
                await io.key("Tab");
                await io.pause(500);
            }
            const eaten = await this._eat(io);
            io.log(`고기 사용 ${eaten}회 · ${eaten === AMOUNT ? "19회 도달" : "남은 고기 없음"}`);
        } catch (error) {
            if (!(error instanceof MeatFailure || error instanceof ShopCloseError
                || error instanceof SlotFailure)) throw error;
            reason = error.message;
        }

        if (started) {
            try {
                const v = await io.view();
                if (v.bag) {
                    await io.key("Tab");
                    await io.pause(500);
                }
                if (v.row || (!v.bag && reason) || (await io.view()).bag) await io.shop.close();
                await try_clear_cursor(() => io.click(CHAT_POINT, 1, true), message => io.log(message));
                await io.pause(400);
                const after = (await io.view()).pct;
                io.log(`고기 종료 · 배고픔 ${after === null ? "판독 실패" : after+"%"}`);
                if (!reason && before === after) {
                    reason = "다 먹어도 배고픔이 그대로예요";
                    this.disabled = true;
                }
                if (after === null && !reason) reason = "종료 배고픔 판독 실패";
            } catch (error) {
                if (!(error instanceof MeatFailure || error instanceof ShopCloseError)) throw error;
                reason = error.message;
            }
        }
        if (reason) {
            if (++this.failures >= 2) this.disabled = true;
            io.log(`고기 중단 · ${reason}${this.disabled ? " · 이번 실행에서 더 시도하지 않아요" : ""}`);
        }
    }

    private async _bag(io: MeatIo): Promise<MeatView> {
        const v = await io.view();
        if (!v.bag) throw new MeatFailure("가방 확인 실패");
        return v;
    }

    private async _page(io: MeatIo, up: boolean): Promise<boolean> {
        const before = await this._bag(io);
        if (before.scroll === null) return false;
        await io.click({ x: 1411, y: up ? 86 : 543 });
        await io.pause(450);
        const after = await this._bag(io);
        if (after.scroll === null) throw new MeatFailure("가방 스크롤 판독 실패");
        return Math.abs(before.scroll - after.scroll) > 5;
    }

    private async _eat(io: MeatIo): Promise<number> {
        for (let i = 0; await this._page(io, true); i++) {
            if (i >= 24) throw new MeatFailure("가방 맨 위 확인 실패");
        }
        let eaten = 0, last = 0, stuck = 0;
        const key = (p: Point) => p.x + "," + p.y;
        for (let page = 0; page < 25; page++) {
            const skipped = new Set<string>();
            let previous = "";
            for (let scan = 0; eaten < AMOUNT && scan < 60; scan++) {
                let v = await this._bag(io);
                const p = v.items.find(item => !skipped.has(key(item)));
                if (!p) {
                    for (let i = 0; v.label && i < 8; i++) {
                        await io.pause(300);
                        v = await this._bag(io);
                    }
                    await io.pause(250);
                    const next = await this._bag(io);
                    if (next.sequence <= v.sequence) throw new MeatFailure("가방 새 화면 없음");
                    if (next.items.some(item => !skipped.has(key(item)))) continue;
                    if (last !== 1 && (next.label || v.label)) throw new MeatFailure("이름표가 남아 있어요");
                    break;
                }
                // 같은 칸에서 수량이 줄었거나, 이전 이름표가 사라진 뒤에만 다시 선택한다.
                const reduced = () => previous === key(p) && v.count > 0 && v.count < last;
                for (let i = 0; v.label && !reduced() && i < 8; i++) {
                    await io.pause(300);
                    v = await this._bag(io);
                }
                if (v.label && !reduced()) throw new MeatFailure("이전 이름표가 남아 있어요");
                if (!contains(v, p)) continue;
                await io.click(p);
                await io.pause(GAP);
                const chosen = await this._bag(io);
                if (chosen.sequence <= v.sequence || !contains(chosen, p)
                    || !chosen.label || !chosen.count || (v.label && chosen.count >= last)) {
                    skipped.add(key(p));
                    continue;
                }
                if (last && chosen.count >= last) stuck++;
                else stuck = 0;
                if (stuck >= 2) throw new MeatFailure("두 번 먹어도 수량이 줄지 않아요");
                previous = key(p);
                last = chosen.count;
                io.log(`고기 남은 수량 ${last}개 · ${eaten+1}번째 사용`);
                await io.click(p, 2);
                eaten++;
                await io.pause(GAP);
            }
            if (eaten === AMOUNT) {
                const a = await this._bag(io);
                await io.pause(250);
                const b = await this._bag(io);
                if (b.sequence <= a.sequence || (a.count >= last && b.count >= last)) {
                    throw new MeatFailure("19회 사용 후 수량 감소 확인 실패");
                }
                return eaten;
            }
            if (!await this._page(io, false)) {
                if (!eaten || last > 1) throw new MeatFailure("남은 고기를 확인하지 못했어요");
                return eaten;
            }
        }
        throw new MeatFailure("가방 끝 확인 실패");
    }
}
