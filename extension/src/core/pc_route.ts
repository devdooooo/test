import { CHAT_POINT } from "./geometry.ts";
import { try_clear_cursor } from "./cursor.ts";
import { PcOnly, pc_only_at_bottom } from "./pc_only.ts";
import type { Hit, ImageName, Look } from "./eyes.ts";
import type { Point } from "./ports.ts";

export const PC_NORMAL_START =
    "PC방 이동은 노멀존에서 시작할 수 없어요. 여관에서 시작해 주세요";

export const PC_NORMAL_ARRIVAL =
    "PC방 이동 후 노멀존에 도착했어요";

export const PC_BAD_PLACE = "사냥터를 확인해 주세요";

const PC_PLACES = [
    {
        image: "ora_land",
        label: "버림받은 자들의 땅",
        floor: 0
    },
    {
        image: "ora_abyss",
        label: "버림받은 자들의 땅:심연",
        floor: 0
    },
    {
        image: "ora_shadow",
        label: "그림자 신전 1층",
        floor: 1
    },
    {
        image: "ora_shadow",
        label: "그림자 신전 2층",
        floor: 2
    },
    {
        image: "ora_shadow_abyss",
        label: "그림자 신전 심연",
        floor: 0
    }
] as const;

type PcDestination = typeof PC_PLACES[number]["image"];
type PcFloor = 0 | 1 | 2;

// 층 선택 오류는 마을에서 창만 닫고 멈춘다.
export class PcFloorFailure extends Error {}

export const PC_NO_TALK =
    "PC방 이동에 사용할 말하는 두루마리 키를 정해 주세요";

export class PcRouteFailure extends Error {}

export function pc_only_message(name: string): string {
    return `'${name}'은 PC방 전용 콘텐츠라서 들어갈 수 없어 멈췄어요.`
        + " PC방 혜택을 확인하거나 사냥터를 '일반 · 축순'으로 바꿔 주세요";
}

// 일반 입장 실패와 구분해 이동 재시도와 문제 재개를 막는다.
export class PcOnlyFailure extends Error {
    constructor(name: string) {
        super(pc_only_message(name));
    }
}

export class PcNormalArrival extends Error {
    constructor() {
        super(PC_NORMAL_ARRIVAL);
    }
}

export interface TalkRouteOptions {
    stage?(name: string): void;
    now(): number;
    check(): void;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    find(name: ImageName): Promise<Hit[]>;
    click(point: Point, cursor?: boolean): Promise<void>;
    talk(): Promise<void>;
    close(): Promise<void>;
    status(message: string): void;
    log(message: string): void;
}

export interface PcRouteOptions extends TalkRouteOptions {
    place: number;
    arrived(): void;
    entry(base: number[]): Promise<void>;
}

export class TalkRoute<T extends TalkRouteOptions = TalkRouteOptions> {
    protected readonly options: T;

    constructor(options: T) {
        this.options = options;
    }

    protected async find(name: ImageName): Promise<Hit[]> {
        this.options.check();
        await this.options.read();

        const hits = await this.options.find(name);

        this.options.check();
        return hits;
    }

    protected async hit(name: ImageName, ms = 0): Promise<Hit | null> {
        const end = this.options.now() + ms;

        for (;;) {
            const hit = (await this.find(name))[0];

            if (hit) {
                return hit;
            }

            const left = end - this.options.now();

            if (left <= 0) {
                return null;
            }

            await this.options.pause(Math.min(150, left));
        }
    }

    protected async tap(hit: Hit, dx: number, dy: number): Promise<void> {
        const point = {
            x: hit.left + dx,
            y: hit.top + dy
        };

        if (point.x < 0 || point.x >= 1440
            || point.y < 0 || point.y >= 1080) {
            throw new PcRouteFailure("누를 위치가 화면 밖이에요");
        }

        this.options.check();
        await this.options.click(point);
        this.options.check();
    }

    private async arrival(from_talk: boolean): Promise<boolean> {
        const start = this.options.now();
        const end = start + 10000;
        let talk_since: number | null = null;
        let safe_since: number | null = null;

        while (this.options.now() < end) {
            const r = await this.options.read();
            const now = this.options.now();

            if (r.place === "TALK") {
                talk_since ??= now;

                if (now - talk_since >= 400) {
                    return true;
                }
            } else {
                talk_since = null;
            }

            if (r.zone === "SAFE" && r.place === null && !r.other_place) {
                safe_since ??= now;

                if (now - safe_since >= (from_talk ? 400 : 2500)) {
                    return true;
                }
            } else {
                safe_since = null;
            }

            // 오라클 앞은 전투존으로 표시될 수 있다.
            if (now - start >= 400
                && (await this.hit("ora_npc")
                    || await this.hit("innkeeper"))) {
                return true;
            }

            await this.options.pause(100);
        }

        return false;
    }

    private async open_talk(): Promise<Hit | null> {
        for (let attempt = 0; attempt < 3; attempt++) {
            this.options.check();

            if (attempt > 0) {
                await this.options.close();
            }

            await this.options.talk();

            const inn = await this.hit("talk_inn", 5000);

            if (inn) {
                return inn;
            }
        }

        return null;
    }

    protected async travel_to_inn(): Promise<boolean> {
        const from = await this.options.read();
        const inn = await this.open_talk();

        if (!inn) {
            this.options.log("말하는 섬 여관을 못 찾았어요");
            return false;
        }

        this.options.stage?.("목록");
        await this.tap(inn, 27, 66);

        if (!await this.arrival(from.place === "TALK")) {
            this.options.log("말하는 섬 도착을 확인하지 못했어요");
            return false;
        }

        return true;
    }
}

export class PcRoute extends TalkRoute<PcRouteOptions> {
    private readonly destination: PcDestination;
    private readonly label: string;
    private readonly floor: PcFloor;
    private floor_taps = 0;
    private pc_only: PcOnly | null = null;

    private async _pc_only_tops(): Promise<number[]> {
        return (await this.find("pc_only")).map((hit) => hit.top);
    }

    private async _check_pc_only(): Promise<void> {
        if (this.pc_only?.is_new(await this._pc_only_tops())) {
            throw new PcOnlyFailure(this.label);
        }
    }

    constructor(options: PcRouteOptions) {
        super(options);

        const place = PC_PLACES[options.place];

        if (!Number.isSafeInteger(options.place) || !place) {
            throw new PcRouteFailure(PC_BAD_PLACE);
        }

        this.destination = place.image;
        this.label = place.label;
        this.floor = place.floor;
    }

    private async clear_cursor(): Promise<void> {
        this.options.check();
        await try_clear_cursor(
            () => this.options.click(CHAT_POINT, true),
            message => this.options.log(message)
        );
        this.options.check();
    }

    private async reach_oracle(retry: boolean): Promise<boolean> {
        if (retry) await this.clear_cursor();
        if (await this.hit("ora_npc", retry ? 1000 : 0)) {
            return true;
        }

        this.options.status("PC방 · 말하는 두루마리 → 말하는 섬 여관");

        if (!await this.travel_to_inn()) {
            return false;
        }

        const oracle = await this.hit("ora_npc", 4000);

        if (!oracle) {
            this.options.log("말하는 섬 여관 앞에서 오라클을 못 찾았어요");
            return false;
        }

        return true;
    }

    private async open_oracle(): Promise<"list" | "floor" | null> {
        this.options.status("PC방 · 오라클 대화");
        let npc = await this.hit("ora_npc", 3000);

        for (let attempt = 1; attempt <= 3 && npc; attempt++) {
            await this.tap(npc, 103, 62);
            const title = await this.hit("ora_title", 2500);
            if (title) {
                this.options.log(`오라클 클릭 ${attempt}/3 · 이름표 ${npc.score.toFixed(2)} · 제목 ${title.score.toFixed(2)}`);
                return "list";
            }

            const row = await this.hit(this.destination);
            const floor = await this.hit("ora_floor_ask");
            npc = await this.hit("ora_npc");
            const look = await this.options.read();
            const score = (hit: Hit | null) => hit ? hit.score.toFixed(2) : "없음";
            this.options.log(`오라클 클릭 ${attempt}/3 · 제목 없음 · 이름표 ${score(npc)}`
                + ` · 목적지 줄 ${score(row)} · 층 창 ${score(floor)}`
                + ` · 지역 ${look.place ?? "미확인"} · 존 ${look.zone}`);
            if (floor) return "floor";
            if (row) return "list";
            if (!npc) {
                await this.clear_cursor();
                npc = await this.hit("ora_npc", 3000);
                if (await this.hit("ora_floor_ask")) return "floor";
                if (await this.hit("ora_title") || await this.hit(this.destination)) return "list";
                this.options.log(`커서 이동 후 오라클 이름표 ${score(npc)}`);
            }
        }

        return null;
    }

    private async choice(): Promise<Hit | null> {
        const end = this.options.now() + 2500;
        let white = false;

        while (this.options.now() < end) {
            const hits = await this.find(this.destination);
            const yellow = hits.find((hit) => hit.yellow);

            if (yellow) {
                return yellow;
            }

            if (hits.length > 0) {
                white = true;
            }

            const left = end - this.options.now();

            if (left > 0) {
                await this.options.pause(Math.min(150, left));
            }
        }

        if (white) {
            throw new PcRouteFailure(
                `${this.label}을 고를 수 없어요. 레벨이나 이용 시간을 확인해 주세요`
            );
        }

        return null;
    }

    private async floor_failure(message: string): Promise<never> {
        this.options.log(message);
        this.options.check();
        await this.options.close();
        this.options.check();
        throw new PcFloorFailure(message);
    }

    private async floor_row(floor: 1 | 2): Promise<Hit | null> {
        if (!await this.hit("ora_floor_ask")) {
            return null;
        }

        const rows = (await this.find("ora_floor_row"))
            .sort((a, b) => a.y - b.y);

        if (rows.length !== 2) {
            this.options.log(`층 선택 줄이 ${rows.length}개라서 다시 봐요`);
            return null;
        }

        const first = rows[0]!;
        const second = rows[1]!;

        // 같은 줄에서 중복 검출된 두 후보는 층 두 개로 세지 않는다.
        if (second.y - first.y < Math.min(first.height, second.height) / 2) {
            return null;
        }

        const row = rows[floor - 1]!;

        if (!row.yellow) {
            return this.floor_failure(
                `그림자 신전 ${floor}층을 고를 수 없어요. 레벨이나 이용 시간을 확인해 주세요`
            );
        }

        function best(hits: Hit[]): number {
            let score = 0;

            for (const item of hits) {
                if (Math.abs(item.y - row.y) < row.height / 2
                    && item.x > row.x && item.score >= 0.60) {
                    score = Math.max(score, item.score);
                }
            }

            return score;
        }

        const one = best(await this.find("ora_fl1"));
        const two = best(await this.find("ora_fl2"));
        const ok = floor === 1 ? one > two : two > one;

        this.options.log(
            `층 선택 ${floor}층 · 1층 ${one.toFixed(2)} / 2층 ${two.toFixed(2)}`
            + (ok ? " · 일치" : " · 다시 확인")
        );

        return ok ? row : null;
    }

    private async tap_floor(floor: 1 | 2, end: number): Promise<boolean> {
        const o = this.options;
        const first = await this.floor_row(floor);

        if (!first) {
            return false;
        }

        // 첫 판독이 끝난 뒤 들어온 새 화면에서 줄 순서와 숫자를 다시 본다.
        const sequence = (await o.read()).sequence;
        let latest = await o.read();

        while (latest.sequence <= sequence && o.now() < end) {
            latest = await o.pause(50);
        }

        if (latest.sequence <= sequence || o.now() >= end) {
            return false;
        }

        const fresh = await this.floor_row(floor);

        if (!fresh || Math.abs(first.x - fresh.x) > 5
            || Math.abs(first.y - fresh.y) > 5
            || o.now() >= end) {
            return false;
        }

        if (!await this.hit("ora_floor_ask") || o.now() >= end) {
            return false;
        }

        o.check();
        this.floor_taps++;
        o.log(`그림자 신전 ${floor}층 누름 ${this.floor_taps}/3`);
        o.check();

        await this._check_pc_only();

        if (o.now() >= end || !await this.hit("ora_floor_ask")) {
            return false;
        }

        await o.click(fresh);
        o.check();
        await this._check_pc_only();

        return true;
    }

    private async moved(after: number): Promise<boolean> {
        let end = this.options.now() + 10000;
        let last_sequence = after;
        let absent = 0;
        let last_step = -Infinity;
        let last_floor = -Infinity;
        let floor_selected = this.floor === 0;
        let floor_seen = false;

        while (this.options.now() < end) {
            const r = await this.options.read();

            if (r.sequence <= last_sequence) {
                await this.options.pause(50);
                continue;
            }

            last_sequence = r.sequence;
            await this._check_pc_only();

            // 층 창은 오라클 이름표와 대화창을 가릴 수 있다.
            if (await this.hit("ora_floor_ask")) {
                absent = 0;
                floor_seen = true;

                if (this.floor === 0) {
                    return this.floor_failure(
                        `PC방 ${this.label}에서 예상하지 못한 층 선택 창이 나와 멈췄어요`
                    );
                }

                if (this.options.now() - last_floor < 1200) {
                    await this.options.pause(100);
                    continue;
                }

                if (this.floor_taps >= 3) {
                    return this.floor_failure(
                        `그림자 신전 ${this.floor}층을 3번 눌렀지만 이동하지 못했어요`
                    );
                }

                this.options.status(`PC방 · ${this.label} 선택`);

                if (await this.tap_floor(this.floor, end)) {
                    this.options.stage?.("층 선택");
                    floor_selected = true;
                    last_floor = this.options.now();
                    end = last_floor + 10000;
                    last_sequence = (await this.options.read()).sequence;
                } else {
                    await this.options.pause(250);
                }

                continue;
            }

            // 1층과 2층은 반드시 층 선택을 거쳐야 한다.
            if (!floor_selected) {
                absent = 0;
                await this.options.pause(100);
                continue;
            }

            if (r.place === "LAND") {
                if (r.zone === "NORMAL") {
                    throw new PcNormalArrival();
                }

                return true;
            }

            const step = await this.hit("opt_step");

            if (step) {
                absent = 0;

                if (this.options.now() - last_step >= 700) {
                    await this.options.click(step);
                    last_step = this.options.now();
                }

                await this.options.pause(100);
                continue;
            }

            const npc = await this.hit("ora_npc");
            const title = await this.hit("ora_title");

            if (await this.hit("ora_floor_ask")) {
                absent = 0;
                await this.options.pause(50);
                continue;
            }

            const latest = await this.options.read();

            if (latest.place === "LAND") {
                if (latest.zone === "NORMAL") {
                    throw new PcNormalArrival();
                }

                return true;
            }

            if (npc || title || latest.zone === "SAFE" || latest.town_combat) {
                absent = 0;
            } else {
                absent++;

                if (absent >= 2) {
                    if (latest.zone === "NORMAL") {
                        throw new PcNormalArrival();
                    }

                    return true;
                }
            }

            last_sequence = Math.max(last_sequence, latest.sequence);

            await this.options.pause(100);
        }

        if (this.floor !== 0 && !floor_selected) {
            this.options.log(floor_seen
                ? `그림자 신전 ${this.floor}층의 두 줄과 숫자를 확인하지 못했어요`
                : "층 선택 창을 찾지 못했어요");
        }

        return false;
    }

    private async failed_attempt(attempt: number, why: string): Promise<void> {
        const look = await this.options.read();
        this.options.log(`시도 ${attempt}/3 실패 · ${why}`
            + ` · 지역 ${look.place ?? "미확인"} · 존 ${look.zone}`);
        await this.options.close();
    }

    async run(): Promise<void> {
        let why = "오라클을 찾지 못했어요";

        for (let attempt = 1; attempt <= 3; attempt++) {
            this.options.check();
            this.options.log(`PC방 이동 시도 ${attempt}/3`);

            if (!await this.reach_oracle(attempt > 1)) {
                why = "말하는 섬 여관 앞에서 오라클을 못 찾았어요";
                await this.failed_attempt(attempt, why);
                continue;
            }

            this.options.stage?.("도착");
            const dialog = await this.open_oracle();
            if (!dialog) {
                why = "오라클 대화창을 못 열었어요";
                await this.failed_attempt(attempt, why);
                continue;
            }

            this.options.status(`PC방 · ${this.label}`);

            this.options.stage?.("대화창");
            let base: number[];
            let before: Look;
            if (dialog === "floor") {
                base = (await this.find("time_over")).map((hit) => hit.y);
                this.pc_only = new PcOnly(await this._pc_only_tops());
                before = await this.options.read();
            } else {
                const pick = await this.choice();

                if (!pick) {
                    why = `오라클 목록에 ${this.label}이 안 보여요`;
                    await this.failed_attempt(attempt, why);
                    continue;
                }

                base = (await this.find("time_over")).map((hit) => hit.y);
                // 목록이 바뀌었으면 이전 좌표를 누르지 않는다.
                const fresh = (await this.find(this.destination)).find((hit) =>
                    hit.yellow && Math.abs(hit.y - pick.y) < 10
                );

                if (!fresh) {
                    why = "고른 줄이 바뀌었어요";
                    await this.failed_attempt(attempt, why);
                    continue;
                }

                this.pc_only = new PcOnly(await this._pc_only_tops());

                before = await this.options.read();

                if (!this.floor) this.options.stage?.("사냥터 선택");
                await this.options.click(fresh);
                await this._check_pc_only();
            }

            if (!await this.moved(before.sequence)) {
                // 채팅이 모두 같은 안내로 차 있으면 새 줄을 구별할 수 없다.
                if (!await this.hit("ora_floor_ask")
                    && !await this.hit("ora_title")
                    && pc_only_at_bottom(await this._pc_only_tops())) {
                    throw new PcOnlyFailure(this.label);
                }

                why = this.floor === 0
                    ? "오라클 앞에서 이동하지 못했어요"
                    : `층 선택 창에서 ${this.floor}층으로 이동하지 못했어요`;

                if (this.floor !== 0 && this.floor_taps >= 3) {
                    await this.floor_failure(why);
                }

                await this.failed_attempt(attempt, why);
                continue;
            }

            // ATS를 기다리는 동안에도 위험 귀환을 확인한다.
            this.options.arrived();

            const until = this.options.now() + 1200;
            let landed = await this.options.read();

            while (this.options.now() < until) {
                landed = await this.options.pause(
                    Math.min(150, until - this.options.now())
                );
                await this._check_pc_only();
            }

            if (landed.zone === "NORMAL") {
                throw new PcNormalArrival();
            }

            this.options.check();
            await this.options.entry(base);
            return;
        }

        throw new PcRouteFailure(
            `PC방 오라클 이동에 3번 실패했어요. ${why}. PC방 혜택을 확인해 주세요`
        );
    }
}
