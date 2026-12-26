import { TalkRoute } from "./pc_route.ts";
import type { TalkRouteOptions } from "./pc_route.ts";
import type { Hit, Look } from "./eyes.ts";

export class InnFailure extends Error {}

export const RENT_LIMIT = "한 실행에서 방 대여는 2번까지만 할 수 있어요";

export class RentLimit {
    private count = 0;

    take(): number {
        if (this.count >= 2) {
            throw new InnFailure(RENT_LIMIT);
        }

        return ++this.count;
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

    private async dialog(name: "rent" | "enter_room"): Promise<Hit> {
        const o = this.options;

        for (let i = 0; i < 3; i++) {
            o.check();

            const keeper = await this.hit("innkeeper", i === 0 ? 9000 : 4000);

            if (!keeper) {
                throw new InnFailure("말하는 섬 여관 앞에서 셀레나를 찾지 못했어요");
            }

            await o.click(keeper);
            o.check();

            const option = await this.hit(name, 4000);

            if (option) {
                return option;
            }

            if (i < 2) {
                await o.close();
            }
        }

        throw new InnFailure(name === "rent"
            ? "셀레나 대화창에서 방을 대여한다를 찾지 못했어요"
            : "셀레나 대화창에서 방 또는 홀로 들어간다를 찾지 못했어요");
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

        const rent = await this.dialog("rent");

        // 이미 다른 수량 창이 떠 있으면 대여를 진행하지 않는다.
        const before = await o.read();

        if (before.hp === null || before.hp <= 3) {
            throw new InnFailure("HP를 확인하지 못해 방을 빌리지 않았어요");
        }

        const fresh = (await this.find("rent")).find((item) =>
            same_button(item, rent) && item.score >= 0.85
        );

        if (!fresh) {
            throw new InnFailure("방 대여 선택지가 바뀌어 누르지 않았어요");
        }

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

        await o.click(enter);
        o.check();

        if (!await this.wait_room(6000)) {
            throw new InnFailure("여관 방에 들어가지 못했어요. 마을에서 멈췄어요");
        }
    }
}
