import { TalkRoute } from "./pc_route.ts";
import type { TalkRouteOptions } from "./pc_route.ts";
import type { Hit, Look } from "./eyes.ts";

export class InnFailure extends Error {}

export const RENT_LIMIT = "방을 2번 빌린 뒤 또 빌려야 해요";

export class RentLimitExceeded extends InnFailure {
    count_turn = false;
}

export class RentLimit {
    private count = 0;

    take(): number {
        if (this.count >= 2) {
            throw new RentLimitExceeded(RENT_LIMIT);
        }

        return ++this.count;
    }

    reset(): void {
        this.count = 0;
    }

    used(): number {
        return this.count;
    }
}

export interface InnRouteOptions extends TalkRouteOptions {
    limit: RentLimit;
    inn(): Promise<void>;
    room(look: Look): boolean;
}

function same_button(a: Hit, b: Hit): boolean {
    return Math.abs(a.left - b.left) <= 3
        && Math.abs(a.top - b.top) <= 3
        && a.width === b.width
        && a.height === b.height;
}

export class InnRoute extends TalkRoute<InnRouteOptions> {
    private confirmed = false;
    private started = false;

    private async keeper(ms: number): Promise<Hit | null> {
        const o = this.options;
        const end = o.now() + ms;
        let previous: Hit | undefined;
        let sequence = -1;
        while (o.now() < end) {
            const r = await o.read();
            if (r.sequence !== sequence) {
                sequence = r.sequence;
                // 탐색 결과는 화면 위쪽부터 정렬된다. 가장 닮은 후보가 같은 위치에 남았는지 확인한다.
                const candidates = (await this.find("innkeeper")).sort((a, b) => b.score - a.score);
                const best = candidates[0];
                if (best && previous && same_button(previous, best)
                    && (!candidates[1] || best.score > candidates[1].score)) {
                    return best;
                }
                previous = best;
            }
            await o.pause(100);
        }
        return null;
    }

    private async dialog(name: "rent" | "enter_room"): Promise<{ name: "rent" | "enter_room"; hit: Hit }> {
        const o = this.options;

        for (let i = 0; i < 3; i++) {
            o.check();

            const keeper = await this.keeper(i === 0 ? 9000 : 4000);

            if (!keeper) {
                throw new InnFailure("말하는 섬 여관 앞에서 셀레나를 찾지 못했어요");
            }

            o.log(`셀레나 ${i + 1}/3 · 일치도 ${keeper.score.toFixed(2)} · 위치 ${keeper.x},${keeper.y}`);
            await o.click(keeper);
            o.check();
            const end = o.now() + 4000;
            let previous: Hit | undefined;
            let sequence = -1;
            let saw_entry = false;
            while (o.now() < end) {
                await o.pause(150);
                const r = await o.read();
                if (r.sequence <= sequence) continue;
                sequence = r.sequence;
                const rents = name === "rent" ? await this.find("rent") : [];
                if (rents.length > 1) throw new InnFailure("방 대여 선택지가 여러 개라 누르지 않았어요");
                if (rents[0]) return { name: "rent", hit: rents[0] };
                const entries = await this.find("enter_room");
                const entry = entries.length === 1 ? entries[0] : undefined;
                saw_entry ||= entries.length > 0;
                // 방이 없어도 입장 메뉴는 표시된다.
                if (name === "enter_room" && entry && previous && same_button(previous, entry)) {
                    return { name: "enter_room", hit: entry };
                }
                previous = entry;
            }
            o.log(!saw_entry ? "셀레나 · 대화 선택지 미검출" : name === "rent"
                ? "셀레나 · 대여 미검출로 입장 차단" : "셀레나 · 입장 선택지 위치가 불확실함");

            if (i < 2) {
                await o.close();
            }
        }

        throw new InnFailure(name === "rent"
            ? "셀레나 클릭 후 방 대여 선택지를 확인하지 못했어요. 이미지 설정과 대화창을 확인해 주세요"
            : "셀레나 대화창에서 방 또는 홀로 들어간다를 찾지 못했어요");
    }

    private async enter(hit: Hit): Promise<void> {
        const o = this.options;
        const current = await this.find("enter_room");
        const look = await o.read();
        if (current.length !== 1 || !same_button(hit, current[0]!)
            || look.hp === null || look.hp <= 3 || look.zone !== "SAFE" || look.town_combat) {
            throw new InnFailure("방 입장 직전에 위치가 바뀌었거나 안전을 확인하지 못했어요");
        }
        o.check();
        await o.click(current[0]!);
        o.check();
        if (!await this.wait_room(6000)) {
            throw new InnFailure("여관 방에 들어가지 못했어요. 마을에서 멈췄어요");
        }
    }

    private async confirmation(after: number): Promise<void> {
        const o = this.options;
        const end = o.now() + 5000;

        let previous: Hit | null = null;
        let sequence = after;

        while (o.now() < end) {
            const r = await o.read();

            if (r.sequence <= sequence) {
                await o.pause(50);
                continue;
            }

            sequence = r.sequence;

            if (await this.hit("already")) {
                o.status("이미 빌린 방이 있어요");
                return;
            }

            const hits = (await this.find("qty_ok")).filter((item) =>
                item.score >= 0.80
                    && item.width === 260 && item.height === 32
            );

            const latest = await o.read();

            if (o.now() >= end) {
                break;
            }

            sequence = Math.max(sequence, latest.sequence);

            if (hits.length !== 1) {
                previous = null;
                await o.pause(80);
                continue;
            }

            const current = hits[0]!;

            if (!previous || !same_button(previous, current)) {
                previous = current;
                await o.pause(80);
                continue;
            }

            // 대여 이후 다른 대화창으로 바뀌었으면 이전 좌표를 쓰지 않는다.
            if (await this.hit("already")) {
                o.status("이미 빌린 방이 있어요");
                return;
            }

            const fresh = await this.find("qty_ok");

            if (fresh.length !== 1 || fresh[0]!.score < 0.80
                || !same_button(current, fresh[0]!)) {
                previous = null;
                await o.pause(80);
                continue;
            }

            const look = await o.read();

            if (look.hp === null || look.hp <= 3 || o.now() >= end) {
                throw new InnFailure("대여 확인 직전에 화면을 확인하지 못했어요");
            }

            if (this.confirmed) {
                throw new InnFailure("이번 귀환에서 이미 대여 확인을 눌렀어요");
            }

            o.check();

            // 입력 응답이 끊겨도 다시 결제하지 않도록 보내기 전에 차감한다.
            const count = o.limit.take();
            this.confirmed = true;
            o.log(`방 대여(아데나 사용) ${count}번째`);
            o.check();

            await this.tap(fresh[0]!, 30, 16);

            if (!await this.hit("rented", 4000)) {
                throw new InnFailure(
                    "대여 확인을 눌렀지만 완료 글을 못 봤어요. 다시 누르지 않았어요"
                );
            }

            return;
        }

        throw new InnFailure(
            "방 대여 확인 단추를 두 화면에서 확인하지 못했어요. 아데나를 쓰지 않았어요"
        );
    }

    private async wait_room(ms: number): Promise<boolean> {
        const o = this.options;
        const end = o.now() + ms;
        let since: number | null = null;
        let sequence = -1;

        while (o.now() < end) {
            const r = await o.read();

            if (r.sequence !== sequence) {
                sequence = r.sequence;

                if (o.room(r)) {
                    since ??= o.now();

                    if (o.now() - since >= 300) {
                        return true;
                    }
                } else {
                    since = null;
                }
            }

            await o.pause(100);
        }

        return false;
    }

    async run(): Promise<void> {
        const o = this.options;

        if (this.started) {
            throw new InnFailure("이미 실행한 여관 이동이에요");
        }

        this.started = true;
        o.check();

        o.status("여관열쇠 실패 → 말하는 두루마리 → 말하는 섬 여관");

        if (!await this.travel_to_inn()) {
            throw new InnFailure("말하는 섬 여관으로 이동하지 못했어요");
        }

        o.status("셀레나 대화 → 방 대여 확인");

        const choice = await this.dialog("rent");
        const rent = choice.hit;

        // 이미 다른 수량 창이 떠 있으면 대여를 진행하지 않는다.
        const before = await o.read();

        if (before.hp === null || before.hp <= 3) {
            throw new InnFailure("HP를 확인하지 못해 방을 빌리지 않았어요");
        }

        const candidates = await this.find("rent");
        const fresh = candidates.length === 1 && same_button(candidates[0]!, rent)
            && candidates[0]!.score >= 0.90 ? candidates[0] : null;

        if (!fresh) {
            throw new InnFailure("방 대여 선택지가 바뀌어 누르지 않았어요");
        }

        o.log(`방 대여 · 일치도 ${fresh.score.toFixed(3)} · 위치 ${fresh.x},${fresh.y}`);
        await o.click(fresh);
        o.check();

        const after = await o.read();

        await this.confirmation(after.sequence);

        await o.close();

        o.status("여관열쇠 사용 → 방으로");
        await o.inn();

        if (await this.wait_room(5000)) {
            return;
        }

        o.status("셀레나 대화 → 방 또는 홀로 들어간다");

        const enter = await this.dialog("enter_room");

        await this.enter(enter.hit);
    }
}
