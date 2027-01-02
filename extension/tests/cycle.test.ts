import { test } from "node:test";
import assert from "node:assert/strict";
import { AtsWarning } from "../src/core/ats_off.ts";
import { SlotFailure } from "../src/core/turn_slots.ts";
import { TurnCycle } from "../src/core/cycle.ts";
import type { Hands } from "../src/core/cycle.ts";
import { extra_eyes } from "./extra_eyes.ts";
import type {
    Eyes, Hit, ImageName, Look, MenuLine, PortalView
} from "../src/core/eyes.ts";
import type { Clock, Point } from "../src/core/ports.ts";
import type { SlotView } from "../src/core/eyes.ts";
import type { SlotValue } from "../src/core/slots.ts";
import { InputBlocked } from "../src/core/guard.ts";
import {
    DEFAULT_TURN_SETTINGS, NONE, check_turn_settings
} from "../src/core/turn_settings.ts";
import type { TurnSettings } from "../src/core/turn_settings.ts";

interface InputRecord {
    at: number;
    name: string;
    zone: Look["zone"];
}

class FakeClock implements Clock {
    time = 0;
    limit = 180_000;
    tick: (time: number) => void = () => {};

    now(): number {
        return this.time;
    }

    async wait(ms: number): Promise<void> {
        assert.ok(ms > 0 && ms <= 50, `확인 간격 ${ms}ms`);

        this.time += ms;

        if (this.time > this.limit) {
            throw new Error("가짜 시계 제한 시간을 넘겼어요");
        }

        this.tick(this.time);
    }
}

function hit(x: number, y: number, yellow = true): Hit {
    return {
        x,
        y,
        left: x - 30,
        top: y - 10,
        width: 60,
        height: 20,
        score: 1,
        yellow
    };
}

class FakeGame implements Eyes, Hands {
    /** 채팅창을 눌러 커서를 치운 횟수 */
    cursor_clears = 0;
    on_clear?: (game: FakeGame) => void;
    readonly shop_qty = extra_eyes.shop_qty;
    readonly unit_price = extra_eyes.unit_price;
    readonly buy_total = extra_eyes.buy_total;
    exp: typeof extra_eyes.exp = extra_eyes.exp;
    readonly weight = extra_eyes.weight;
    readonly shop_list = extra_eyes.shop_list;
    readonly blue_potion = extra_eyes.blue_potion;
    exp_recover = extra_eyes.exp_recover;
    readonly crop_template = extra_eyes.crop_template;
    readonly clock = new FakeClock();
    readonly inputs: InputRecord[] = [];
    readonly reports: string[] = [];

    r: Look = {
        at: 0,
        sequence: 1,
        hp: 100,
        mp: 100,
        zone: "SAFE",
        zone_seen: true,
        town_combat: false,
        place: "INN",
        other_place: false,
        ats: false,
        ats_time: false,
        black: 0.5
    };

    equipment: 1 | 2 = 1;
    tab: 1 | 2 | 3 = 1;
    lock_tab = false;
    unread_until = -1;
    slot_reads = 0;
    readonly inventory: Record<1 | 2 | 3, SlotValue[]> = {
        1: ["none", 28, "none", "none", "none", "none", 14, 7],
        2: ["none", 28, "none", "none", "none", "none", 14, 7],
        3: ["none", 28, "none", "none", "none", "none", 14, 7]
    };

    async slots(_timeout?: number): Promise<SlotView> {
        this.slot_reads++;

        if (this.clock.now() < this.unread_until) {
            return {
                tab: null,
                slots: Array<SlotValue>(8).fill(null)
            };
        }

        return {
            tab: this.tab,
            slots: [...this.inventory[this.tab]]
        };
    }
    dialog: "none" | "bookmark" | "portal" | "step" = "none";
    scroll_available = true;
    portal_available = true;
    inn_available = true;
    home_available = true;
    ats_available = true;
    expired = false;
    death = false;
    frozen = false;
    disconnected = false;
    stale = false;
    drain = true;
    recover = true;
    scene = 10;
    entered_at: number | null = null;
    normal_at: number | null = null;
    first_tele: number | null = null;
    on_tick: (game: FakeGame) => void = () => {};
    on_input: (game: FakeGame, name: string) => void = () => {};

    constructor() {
        this.clock.tick = () => {
            if (!this.stale && !this.disconnected) {
                this.advance();
            }

            if (!this.frozen && this.drain && this.first_tele !== null
                && this.r.zone === "COMBAT"
                && this.clock.now() - this.first_tele >= 600) {
                this.r.mp = 5;
            }

            this.on_tick(this);
        };
    }

    advance(): void {
        if (this.stale || this.disconnected) {
            return;
        }

        this.r.at = this.clock.now();
        this.r.sequence++;
    }

    field(): void {
        this.r.zone = "COMBAT";
        this.r.place = null;
        this.r.black = 0;
        this.r.ats = true;
        this.r.ats_time = true;
        this.entered_at = this.clock.now();
        this.advance();
    }

    normal(): void {
        this.r.zone = "NORMAL";
        this.r.place = null;
        this.r.black = 0;
        this.r.ats = false;
        this.r.ats_time = false;
        this.normal_at = this.clock.now();
        this.advance();
    }

    safe(room: boolean): void {
        this.r.zone = "SAFE";
        this.r.place = room ? "INN" : null;
        this.r.black = room ? 0.5 : 0.1;
        this.r.other_place = false;
        this.r.ats = false;
        this.r.ats_time = false;
        this.r.town_combat = false;
        this.r.hp = 100;
        this.dialog = "none";
        this.first_tele = null;
        this.entered_at = null;
        this.normal_at = null;
        this.scene += 40;
        this.advance();
    }

    names(): string[] {
        return this.inputs.map((input) => input.name);
    }

    count(name: string): number {
        return this.inputs.filter((input) => input.name === name).length;
    }

    look(): Look | null {
        return this.disconnected ? null : { ...this.r };
    }

    async next(after: number, timeout: number): Promise<Look | null> {
        const end = this.clock.now() + timeout;

        while (this.clock.now() < end) {
            const r = this.look();

            if (r && r.sequence > after) {
                return r;
            }

            await this.clock.wait(Math.min(50, end - this.clock.now()));
        }

        return null;
    }

    async bookmark_top(): Promise<Point | null> {
        return this.dialog === "bookmark" ? { x: 443, y: 84 } : null;
    }

    async find(name: ImageName): Promise<Hit[]> {
        if (name === "menu_restart" && this.death) {
            return [hit(300, 200)];
        }

        if (name === "menu_cancel" && this.death) {
            return [hit(300, 280)];
        }

        if (name === "bookmark" && this.dialog === "bookmark") {
            return [hit(100, 100)];
        }

        if (name === "portal_title" && this.dialog === "portal") {
            return [hit(200, 100)];
        }

        if (name === "opt_land" && this.dialog === "portal") {
            return [hit(300, 200), hit(300, 226)];
        }

        if (name === "opt_abyss" && this.dialog === "portal") {
            return [hit(300, 226)];
        }

        if (name === "shadow_hdr" && this.dialog === "portal") {
            return [467, 493, 519, 545].map((y) => hit(350, y, y !== 467));
        }

        if (name === "opt_step" && this.dialog === "step") {
            return [hit(400, 300)];
        }

        if (name === "time_over" && this.expired && this.entered_at !== null) {
            return [hit(500, 700)];
        }

        return [];
    }

    async portal(_previous: boolean, _avoid: readonly Point[]): Promise<PortalView | null> {
        if (!this.portal_available || this.r.zone !== "NORMAL") {
            return null;
        }

        return {
            at: this.clock.now(),
            clear: true,
            label: { x: 180, y: 100 },
            pick: { x: 200, y: 150, free: 40, visible: 0.9 }
        };
    }

    async equip(): Promise<1 | 2 | null> {
        return this.equipment;
    }

    async lines(): Promise<MenuLine[]> {
        if (this.dialog !== "portal") {
            return [];
        }

        return [467, 493, 519, 545].map((y) => ({ y, yellow: y !== 467 }));
    }

    async thumb(): Promise<Uint8Array> {
        return new Uint8Array(72 * 42).fill(this.scene % 256);
    }

    private _record(name: string): void {
        assert.equal(this.disconnected, false, "화면 끊김 중 입력");
        assert.ok(this.clock.now() - this.r.at <= 1000, "오래된 화면에서 입력");

        this.inputs.push({
            at: this.clock.now(),
            name,
            zone: this.r.zone
        });

        this.on_input(this, name);
    }

    async press(key: string): Promise<void> {
        this._record(key);

        if (this.frozen) {
            return;
        }

        switch (key) {
            case "F1":
            case "F2":
            case "F3":
                if (!this.lock_tab) {
                    this.tab = key === "F1" ? 1 : key === "F2" ? 2 : 3;
                }

                break;

            case "Escape":
                this.dialog = "none";
                break;

            case "F6":
                if (this.scroll_available) {
                    this.dialog = "bookmark";
                }
                break;

            case "F9":
                this.equipment = this.equipment === 1 ? 2 : 1;
                break;

            case "F7":
                if (this.recover) {
                    this.r.mp = 100;
                }
                break;

            case "Alt+G":
                if (this.ats_available) {
                    this.r.ats = !this.r.ats;
                    this.r.ats_time = this.r.ats && this.r.zone === "COMBAT";
                }
                break;

            case "F11":
                assert.notEqual(this.r.zone, "SAFE", "안전존 순간이동");
                this.scene += 20;
                this.first_tele ??= this.clock.now();
                break;

            case "F10":
                if (this.inn_available) {
                    this.safe(true);
                }
                break;

            case "F12":
                if (this.home_available) {
                    this.safe(false);
                }
                break;
        }

        this.advance();
    }

    async click(point: Point, times: 1 | 2 = 1): Promise<void> {
        if (point.x === 943 && point.y === 1005) {
            this.cursor_clears++;
            this.on_clear?.(this);
            this.advance();
            return;
        }

        const name = `클릭(${point.x},${point.y})×${times}`;

        this._record(name);

        if (this.frozen) {
            return;
        }

        if (point.x === 100 && this.dialog === "bookmark") {
            assert.equal(times, 2);
            this.dialog = "none";
            this.normal();
        } else if (point.x === 200 && this.r.zone === "NORMAL") {
            this.dialog = "portal";
        } else if ((point.x === 300 || point.x === 350) && this.dialog === "portal") {
            this.dialog = "step";
        } else if (point.x === 400 && this.dialog === "step") {
            this.dialog = "none";
            this.r.zone = "COMBAT";
            this.r.place = null;
            this.r.ats = false;
            this.r.ats_time = false;
            this.entered_at = this.clock.now();
            this.scene += 30;
        }

        this.advance();
    }

    cycle(settings: Partial<TurnSettings> = {}): TurnCycle {
        return new TurnCycle({
            eyes: this,
            hands: this,
            clock: this.clock,
            settings: { turns: 1, death_resume: false, tele_magic: false, ...settings },
            report: (status, kind) => {
                this.reports.push(`${kind} ${status}`);
            }
        });
    }
}

test("정상 한 바퀴는 마지막 MP 회복과 지능 세트 복귀까지 마친다", async () => {
    const game = new FakeGame();
    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);
    assert.equal(game.r.mp, 100);
    assert.equal(game.equipment, 1);

    assert.deepEqual(game.names().filter((name) =>
        !["F1", "F2", "F3"].includes(name)
    ), [
        "Escape",
        "Escape",
        "F6",
        "클릭(443,84)×1",
        "클릭(100,100)×2",
        "클릭(200,150)×1",
        "클릭(300,200)×1",
        "클릭(400,300)×1",
        "Alt+G",
        "F11",
        "F10",
        "F9",
        "F7",
        "F9"
    ]);

    assert.ok(game.slot_reads >= 2);

    assert.equal(game.inputs[1]?.at, 400);

    for (let i = 0; i < game.inputs.length; i++) {
        const entry = game.inputs[i];

        if (entry && ["F6", "F7", "F9", "F10", "F11", "F12"].includes(entry.name)) {
            const previous = game.inputs[i - 1];

            const tab = entry.name === "F6" || entry.name === "F11"
                || entry.name === "F10"
                ? "F2" : "F1";

            assert.equal(previous?.name, tab);
            assert.ok(entry.at - (previous?.at ?? 0) >= 120);
        }
    }
});

test("축순과 순간이동이 서로 다른 탭에 있어도 한 바퀴를 마친다", async () => {
    const game = new FakeGame();
    game.inventory[1][1] = "none";

    const result = await game.cycle({
        scroll_tab: "F2",
        tele_tab: "F1",
        home_tab: "F3",
        inn_tab: "F2",
        set_tab: "F1",
        medi_tab: "F3"
    }).run();

    assert.equal(result.ok, true, result.message);

    let current = "";

    for (const input of game.inputs) {
        if (["F1", "F2", "F3"].includes(input.name)) {
            current = input.name;
        }

        if (input.name === "F6" || input.name === "F10") {
            assert.equal(current, "F2");
        }

        if (input.name === "F11" || input.name === "F9") {
            assert.equal(current, "F1");
        }

        if (input.name === "F7") {
            assert.equal(current, "F3");
        }
    }
});

test("탭이 두 번 바뀌지 않으면 슬롯 키를 누르지 않는다", async () => {
    const game = new FakeGame();
    game.lock_tab = true;

    const result = await game.cycle({ scroll_tab: "F2" }).run();

    assert.equal(result.ok, false);
    assert.match(result.message, /F2 탭/);
    assert.equal(game.count("F2"), 2);
    assert.equal(game.count("F6"), 0);
});

test("축순 숫자가 없으면 F6을 한 번도 누르지 않는다", async () => {
    const game = new FakeGame();
    game.inventory[2][1] = "none";

    const result = await game.cycle({ scroll_tab: "F2" }).run();

    assert.equal(result.ok, false);
    assert.match(result.message, /F2 탭 F6.*축순/);
    assert.equal(game.count("F6"), 0);
    assert.equal(game.count("F11"), 0);
    assert.equal(game.count("F12"), 0);
});

test("귀환 주문서가 0장이면 출발하지 않는다", async () => {
    const game = new FakeGame();
    game.inventory[1][7] = 0;

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /귀환/);
    assert.equal(game.count("F6"), 0);
});

test("여관열쇠 칸이 비어도 출발한다", async () => {
    const game = new FakeGame();
    game.inventory[2][5] = "empty";

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F6"), 1);
});

test("축순 이동 재시도 전에 남은 개수를 다시 확인한다", async () => {
    const game = new FakeGame();
    game.scroll_available = false;

    game.on_input = (current, name) => {
        if (name === "F6") {
            current.inventory[2][1] = 0;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /축순/);
    assert.equal(game.count("F6"), 1);
});

test("순간이동 주문서가 떨어지면 여관열쇠로 귀환하고 멈춘다", async () => {
    const game = new FakeGame();
    game.drain = false;
    game.inventory[2][6] = 2;

    game.on_input = (current, name) => {
        if (name === "F11") {
            const value = current.inventory[2][6];

            if (typeof value === "number") {
                current.inventory[2][6] = Math.max(0, value - 1);
            }
        }
    };

    const result = await game.cycle({
        tele_idle_sec: 1,
        tele_max_sec: 2,
        buy_tele: false
    }).run();

    assert.equal(result.ok, false, result.message);
    assert.match(result.message, /순간이동 주문서를 다 썼어요/);
    assert.equal(game.count("F11"), 2);
    assert.equal(game.count("F10"), 1);
    assert.equal(game.r.zone, "SAFE");
});

test("자동 구매가 켜져 있으면 주문서 소진 후 귀환하고 구매 단계로 이어간다", async () => {
    const game = new FakeGame();
    game.drain = false;
    game.inventory[2][6] = 1;
    game.on_input = (g, key) => {
        if (key === "F11") g.inventory[2][6] = 0;
    };
    const cycle = game.cycle({ turns: 2, buy_tele: true });
    let runs = 0;
    const supply = Reflect.get(cycle, "supply");
    supply.run = async () => {
        if (++runs === 2) {
            assert.equal(game.r.zone, "SAFE");
            assert.equal(game.inventory[2][6], 0);
            game.inventory[2][6] = 100;
            game.drain = true;
        }
    };
    const result = await cycle.run();
    assert.equal(runs, 2, result.message);
    assert.ok(game.reports.some(line => line.includes("귀환 후 자동 구매 확인")));
});

test("순간이동 개수를 잠깐 못 읽어도 소진으로 판단하지 않는다", async () => {
    const game = new FakeGame();

    game.on_input = (current, name) => {
        if (name === "F11") {
            current.unread_until = current.clock.now() + 1000;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F10"), 1);
});

test("순간이동 개수 판독이 늦어도 위험 귀환을 막지 않는다", async () => {
    const game = new FakeGame();
    game.drain = false;

    const original = game.slots.bind(game);
    let danger_at = -1;

    // 실제 화면 요청처럼 정한 시간까지 답이 없으면 실패한다.
    game.slots = async (timeout = 3000) => {
        if (game.first_tele !== null && game.r.zone === "COMBAT") {
            const end = game.clock.now() + timeout;

            while (game.clock.now() < end) {
                await game.clock.wait(Math.min(50, end - game.clock.now()));
            }

            throw new Error("판독 시간이 지났습니다.");
        }

        return original();
    };

    game.on_tick = (current) => {
        if (current.first_tele !== null
            && current.r.zone === "COMBAT"
            && current.clock.now() - current.first_tele >= 250) {
            if (danger_at < 0) {
                danger_at = current.clock.now();
            }

            current.r.hp = 20;
        }
    };

    const result = await game.cycle().run();

    assert.ok(danger_at >= 0, result.message);

    const inn = game.inputs.find((item) =>
        item.name === "F10" && item.at >= danger_at
    );

    assert.ok(inn);
    assert.ok(inn.at - danger_at <= 1000);
});

test("F2 F11 마법은 수량 없이 아이콘만 확인하고 잘못된 아이콘은 차단한다", async () => {
    for (const icon of ["spell", "scroll", "home", null] as const) {
        const game = new FakeGame();
        const slots = game.slots.bind(game);
        const cells: (number | undefined)[] = [];
        game.slots = async (timeout?: number, cell?: number) => {
            cells.push(cell);
            const view = await slots(timeout);
            view.travel = Array(8).fill(null);
            if (view.tab === 2) {
                view.travel[6] = icon;
                view.slots[6] = 0;
            }
            return view;
        };
        const result = await game.cycle({ tele_magic: true }).run();
        assert.equal(result.ok, icon === "spell", result.message);
        assert.ok(cells.length > 0 && cells.every(cell => cell === 14));
        assert.ok(!game.reports.some(line => line.includes("순간이동 · 수량")));
        if (icon === "spell") assert.ok(game.reports.includes("log 순간이동: 마법(개수 없음)"));
        else assert.match(result.message, /마법 아이콘/);
    }
});

test("순간이동 마법으로 한 바퀴를 완료한다", async () => {
    const game = new FakeGame();

    game.inventory[2][6] = "none";

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);
    assert.ok(game.count("F11") >= 1);
    assert.equal(game.count("F10"), 1);
    assert.equal(game.count("F8"), 0);
    assert.ok(game.reports.includes("log 순간이동: 마법(개수 없음)"));
    assert.equal(game.r.zone, "SAFE");
});

test("순간이동 주문서 숫자가 사라지면 마법으로 바꾸지 않는다", async () => {
    const game = new FakeGame();

    game.drain = false;
    game.inventory[2][6] = 2;

    game.on_input = (current, name) => {
        if (name === "F11") {
            current.inventory[2][6] = current.inventory[2][6] === 2 ? "none" : "empty";
        }
    };

    const result = await game.cycle({ buy_tele: false }).run();

    assert.equal(result.ok, false);
    assert.match(result.message, /순간이동 주문서를 다 썼어요/);
    assert.equal(game.count("F11"), 2);
    assert.equal(game.count("F10"), 1);
    assert.equal(game.r.zone, "SAFE");
    assert.equal(game.reports.some((line) =>
        line.includes("마법(개수 없음)")
    ), false);
});

test("다음 턴에 주문서 숫자가 사라져도 마법으로 바꾸지 않는다", async () => {
    const game = new FakeGame();

    game.inventory[2][6] = 14;

    game.on_input = (current, name) => {
        if (name === "F10") {
            current.inventory[2][6] = "none";
        }
    };

    const result = await game.cycle({ turns: 2 }).run();

    assert.equal(result.ok, false);
    assert.match(result.message, /순간이동 주문서를 다 썼어요/);
    assert.equal(result.turns, 1);
    assert.equal(game.count("F6"), 1);
    assert.equal(game.count("F10"), 1);
    assert.equal(game.reports.some((line) =>
        line.includes("마법(개수 없음)")
    ), false);
});

test("순간이동 칸을 3초 동안 못 읽으면 출발하지 않는다", async () => {
    const game = new FakeGame();

    game.inventory[2][6] = null;

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /F2 탭 F11.*순간이동.*읽지 못했어요/);
    assert.ok(game.clock.now() >= 3000);
    assert.equal(game.count("F6"), 0);
    assert.equal(game.count("F11"), 0);
    assert.equal(game.reports.some((line) =>
        line.includes("마법(개수 없음)")
    ), false);
});

test("물건 설명이 칸을 가리면 채팅창을 눌러 치운 뒤 다시 읽고 출발한다", async () => {
    for (const [tab, index] of [[2, 6], [2, 1], [1, 7]] as const) {
        const game = new FakeGame();
        const count = game.inventory[tab][index]!;

        game.inventory[tab][index] = null;
        game.on_clear = (g) => {
            g.inventory[tab][index] = count;
        };

        const result = await game.cycle().run();

        assert.equal(result.ok, true, result.message);
        assert.ok(game.cursor_clears > 0);
    }
});

test("채팅창을 눌러도 칸을 못 읽으면 반복하지 않고 멈춘다", async () => {
    const game = new FakeGame();

    game.inventory[2][6] = null;
    const result = await game.cycle({ buy_tele: false, buy_home: false, buy_scroll: false }).run();

    assert.equal(result.ok, false);
    assert.equal(game.cursor_clears, 1);
    assert.equal(game.count("F6"), 0);
});

test("순간이동 칸이 비어 있으면 누르지 않는다", async () => {
    // 자동 구매가 켜져 있으면 사 보고, 못 사면 출발하지 않는다.
    for (const [buy_tele, reason] of [
        [false, /F2 탭 F11.*비어 있어요/],
        [true, /순간이동 주문서가 0개인데 사지 못해/]
    ] as const) {
        const game = new FakeGame();

        game.inventory[2][6] = "empty";

        const result = await game.cycle({ buy_tele }).run();

        assert.equal(result.ok, false);
        assert.match(result.message, reason);
        assert.equal(game.count("F6"), 0);
        assert.equal(game.count("F11"), 0);
    }
});

test("수량 미판독 시 두 화면의 귀환과 순간이동 그림을 확인하고 빈 칸과 오등록을 차단한다", async () => {
    for (const value of [null, "none", "empty", 0, "wrong"] as const) {
        const game = new FakeGame();
        game.inventory[1][7] = value === "wrong" ? null : value;
        game.inventory[2][6] = null;
        const slots = game.slots.bind(game);
        game.slots = async () => {
            const view = await slots();
            view.travel = Array(8).fill(null);
            if (view.tab === 1) view.travel[7] = value === "wrong" ? "spell" : "home";
            if (view.tab === 2) view.travel[6] = "spell";
            return view;
        };
        const result = await game.cycle().run();
        assert.equal(result.ok, value === null || value === "none", result.message);
    }
});

test("귀환 숫자가 일시적으로 사라지면 탭을 다시 선택한 뒤 두 화면에서 확인한다", async () => {
    const game = new FakeGame();
    game.inventory[1][7] = "none";
    let selected = 0;
    game.on_input = (g, key) => {
        if (key === "F1" && ++selected === 2) g.inventory[1][7] = 8;
    };
    const result = await game.cycle().run();
    assert.equal(result.ok, true, result.message);
    assert.ok(selected >= 2);
});

test("축순과 귀환의 숫자 없음은 마법으로 보지 않는다", async () => {
    for (const action of ["scroll", "home"] as const) {
        const game = new FakeGame();

        if (action === "scroll") {
            game.inventory[2][1] = "none";
        } else {
            game.inventory[1][7] = "none";
        }

        const result = await game.cycle().run();

        assert.equal(result.ok, false);
        assert.match(result.message, /개수를 못 찾았어요/);
        assert.equal(game.count("F6"), 0);
        assert.equal(game.count("F12"), 0);
    }
});

test("일반 이동은 말하는 두루마리가 빈 칸이어도 누르지 않고 출발한다", async () => {
    const game = new FakeGame();

    game.inventory[2][3] = "empty";

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F8"), 0);
});

test("마법 직후 MP 감소도 귀환 기준은 그대로 적용한다", async () => {
    const game = new FakeGame();

    game.inventory[2][6] = "none";
    game.drain = false;

    game.on_input = (current, name) => {
        if (name === "F11") {
            current.r.mp = 3;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F10"), 1);

    const tele = game.inputs.find((input) => input.name === "F11");
    const inn = game.inputs.find((input) => input.name === "F10");

    assert.ok(tele);
    assert.ok(inn);
    assert.ok(inn.at - tele.at >= 1000);
});

test("MP 부족을 확인하는 동안에는 순간이동을 더 쓰지 않는다", async () => {
    const game = new FakeGame();
    const result = await game.cycle({ tele_max_sec: 1 }).run();
    const teles = game.inputs.filter((input) => input.name === "F11");

    assert.equal(result.ok, true, result.message);
    assert.equal(teles.length, 1);
    assert.equal(game.count("F10"), 1);
});

test("MP가 9보다 적게 도착하면 차기를 기다려 메디테이션을 쓴다", async () => {
    const game = new FakeGame();
    let arrived: number | null = null;

    game.recover = false;
    game.drain = false;
    game.on_input = (g, name) => {
        if (name === "F11") {
            g.r.mp = 1;
            g.r.mp_count = { current: 6, maximum: 381 };
        } else if (name === "F10") {
            arrived = g.clock.now();
        } else if (name === "F7") {
            assert.equal(g.r.mp_count?.current, 28);
            g.r.mp = 100;
            g.r.mp_count = { current: 381, maximum: 381 };
        }
    };
    game.on_tick = (g) => {
        if (arrived !== null && g.r.mp === 1
            && g.clock.now() - arrived > 20_000) {
            g.r.mp = 7;
            g.r.mp_count = { current: 28, maximum: 381 };
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F7"), 1);
    assert.ok(game.reports.some((line) => line.includes("MP가 9보다 적어요")));
});

test("두 바퀴 모두 MP를 회복한 뒤 센다", async () => {
    const game = new FakeGame();
    const result = await game.cycle({ turns: 2 }).run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 2);
    assert.equal(game.count("F6"), 2);
    assert.equal(game.count("F10"), 2);
    assert.equal(game.count("F7"), 2);
    assert.equal(game.r.mp, 100);
});

test("사냥 중 HP 급락은 다음 500ms 판독 전에 귀환한다", async () => {
    const game = new FakeGame();
    game.drain = false;
    let dropped_at = -1;

    game.on_tick = (g) => {
        if (g.first_tele !== null && dropped_at < 0) {
            dropped_at = g.clock.now();
            g.r.hp = 30;
        }
    };

    const result = await game.cycle().run();
    const inn = game.inputs.find((entry) => entry.name === "F10");

    assert.equal(result.ok, true, result.message);
    assert.ok(dropped_at >= 0);
    assert.ok(inn);
    assert.ok(inn.at - dropped_at >= 240);
    assert.ok(inn.at - dropped_at <= 320);
    assert.equal(game.count("F11"), 1);
});

test("순간이동 탭 대기 중 HP가 위험해지면 순간이동을 취소한다", async () => {
    const game = new FakeGame();
    game.drain = false;
    let dropped = false;

    game.on_input = (g, name) => {
        if (name === "F2" && g.r.zone === "COMBAT" && !dropped) {
            dropped = true;
            g.r.hp = 25;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F11"), 0);
    assert.equal(game.count("F10"), 1);
});

test("이동 중 피격은 귀환 키 다음에 여관열쇠를 누른다", async () => {
    const game = new FakeGame();
    let hit_once = false;

    game.on_tick = (g) => {
        if (!hit_once && g.normal_at !== null && g.clock.now() - g.normal_at >= 50) {
            hit_once = true;
            g.r.hp = 75;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);

    const home = game.names().indexOf("F12");

    assert.ok(home >= 0);
    assert.deepEqual(game.names().slice(home, home + 3), ["F12", "F2", "F10"]);
    assert.equal(game.count("F6"), 2);
});

test("입장을 누르고 2.5초 뒤에도 노멀존에서 맞으면 이용 시간 끝으로 본다", async () => {
    const game = new FakeGame();
    let hit_once = false;

    game.on_tick = (g) => {
        if (g.entered_at === null || hit_once) {
            return;
        }

        // 눌렀지만 사냥터로 들어가지 못했다.
        g.r.zone = "NORMAL";
        g.r.ats = false;
        g.r.ats_time = false;

        if (g.clock.now() - g.entered_at >= 2650) {
            hit_once = true;
            g.r.hp = 75;
        }
    };

    const result = await game.cycle().run();

    assert.equal(hit_once, true);
    assert.equal(result.ok, false);
    assert.match(result.message, /이용 시간/);
    assert.equal(game.count("F6"), 1);
});

test("축순 기억 목록이 두 번 안 열리면 멈춘다", async () => {
    const game = new FakeGame();
    game.scroll_available = false;

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /축순/);
    assert.equal(game.count("F6"), 2);
    assert.equal(game.count("F12"), 0);
    assert.equal(result.turns, 0);
});

test("포탈이 세 번 안 열리면 5분 쉬고, 또 세 번 안 열리면 멈춘다", async () => {
    const game = new FakeGame();
    game.portal_available = false;
    game.clock.limit = 900_000;

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /또 3번 실패/);
    assert.equal(game.count("F6"), 6);
    assert.equal(game.count("F12"), 6);
    assert.equal(game.r.zone, "SAFE");

    const home = game.inputs.filter((entry) => entry.name === "F12").map((entry) => entry.at);
    const go = game.inputs.filter((entry) => entry.name === "F6").map((entry) => entry.at);

    for (const [i, gap] of [[0, 5000], [1, 5000], [2, 300_000], [3, 5000], [4, 5000]] as const) {
        assert.ok(go[i + 1]! - home[i]! >= gap, `${i + 1}번째 대기 ${go[i + 1]! - home[i]!}ms`);
    }
});

test("5분 쉰 뒤 입장되면 정상 사냥한다", async () => {
    const game = new FakeGame();
    game.portal_available = false;
    game.clock.limit = 900_000;
    game.on_input = (g, name) => {
        if (name === "F6" && g.count("F6") >= 4) g.portal_available = true;
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);
    assert.equal(game.count("F6"), 4);
});

test("귀환한 뒤 경험치가 줄어 있으면 마을에서 멈춘다", async () => {
    for (const loss of [true, false]) {
        const game = new FakeGame();
        game.clock.limit = 400_000;
        game.exp = async () => {
            const back = game.r.zone === "SAFE" && game.count("F11") >= 2;
            return { level: 45, pct: back && loss ? 40 : 50 };
        };

        const result = await game.cycle({ turns: 2 }).run();

        assert.equal(result.ok, !loss, result.message);
        if (loss) assert.match(result.message, /경험치가 줄었어요.*마을에서 멈췄어요/);
        assert.equal(game.r.zone, "SAFE");
    }
});

/** 상점 화면 대신 이동과 구매 결과만 흉내 낸다. */
function field_shop(game: FakeGame, settings: Partial<TurnSettings>, oren: boolean, bought: number) {
    game.field();
    game.inventory[1][7] = "empty";
    const slots = game.slots.bind(game);
    game.slots = async () => {
        const view = await slots();
        return {
            ...view,
            ranges: view.slots.map((n) => n === "empty" ? { lo: 0, hi: 0 }
                : typeof n === "number" ? { lo: n, hi: n } : null)
        };
    };

    const cycle = game.cycle({ buy_scroll: false, buy_tele: false, ...settings });
    const wants: number[] = [];
    const shop = (cycle as unknown as { shop: {
        to_oren(): Promise<boolean>;
        buy(goods: string, want: number): Promise<object>;
    } }).shop;

    shop.to_oren = async () => {
        game.inputs.push({ name: "OREN", at: game.clock.now() } as InputRecord);
        if (oren) game.safe(false);
        return oren;
    };
    shop.buy = async (_goods, want) => {
        assert.equal(game.r.zone, "SAFE");
        wants.push(want);
        if (bought > 0) game.inventory[1][7] = bought;
        return { result: "OK", actual: want, mode: 0 };
    };

    return { cycle, wants };
}

test("사냥터에서 시작했는데 귀환 주문서가 없으면 오렌에서 사고 이어서 사냥한다", async () => {
    const game = new FakeGame();
    const { cycle, wants } = field_shop(game, {}, true, 20);
    const result = await cycle.run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);
    assert.deepEqual(wants, [20]);

    const names = game.names();
    assert.equal(names.slice(0, names.indexOf("OREN")).includes("Alt+G"), false, "ATS는 끄지 않는다");
    assert.ok(names.indexOf("OREN") < names.indexOf("F10"));
    assert.equal(names.slice(0, names.indexOf("OREN")).includes("F12"), false);
});

test("귀환 주문서를 샀는데도 칸이 비어 있으면 더 사지 않고 마을에서 알린다", async () => {
    const game = new FakeGame();
    const { cycle, wants } = field_shop(game, {}, true, 0);
    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.match(result.message, /귀환 주문서를 샀는데 개수가 늘지 않아 마을에서 멈췄어요.*단축키/);
    assert.equal(wants.length, 1);
    assert.equal(game.r.zone, "SAFE");
});

test("오렌에 가지 못하면 여관열쇠로 피한 뒤 알린다", async () => {
    const game = new FakeGame();
    const { cycle, wants } = field_shop(game, {}, false, 20);
    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.match(result.message, /오렌에 가지 못했어요\. 귀환하고 멈췄어요/);
    assert.deepEqual(wants, []);
    assert.equal(game.count("F10"), 1);
    assert.equal(game.r.zone, "SAFE");
});

test("귀환 주문서 자동 구매가 꺼져 있으면 사러 가지 않고 그대로 사냥한다", async () => {
    const game = new FakeGame();
    game.r.zone = "COMBAT";
    game.r.place = null;
    game.inventory[1][7] = "empty";

    const result = await game.cycle({ buy_home: false }).run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);
    assert.ok(game.count("Alt+G") > 0, "사냥을 시작한다");
    assert.equal(game.r.zone, "SAFE");
});

test("귀환 자동 구매를 끄면 마을과 사냥터에서 빈 귀환 칸으로 두 턴 출발한다", async () => {
    for (const zone of ["SAFE", "COMBAT"] as const) {
        const game = new FakeGame();
        game.r.zone = zone;
        if (zone === "COMBAT") game.r.place = null;
        game.inventory[1][7] = "empty";
        const result = await game.cycle({ buy_home: false, turns: 2 }).run();
        assert.equal(result.ok, true, result.message);
        assert.equal(result.turns, 2);
    }
});

test("새 이용 시간 초과 문구가 뜨면 귀환한다", async () => {
    const game = new FakeGame();
    game.expired = true;

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /이용 시간/);
    assert.equal(game.count("F12"), 1);
    assert.equal(game.count("F11"), 0);
    assert.equal(game.r.zone, "SAFE");
});

test("ATS가 켜지지 않으면 귀환하고 멈춘다", async () => {
    const game = new FakeGame();
    game.ats_available = false;

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /ATS/);
    assert.equal(game.count("F12"), 1);
    assert.equal(game.count("F11"), 0);
    assert.equal(game.count("Alt+G"), 5);
});

test("사냥 중 노멀존에 3초 머물면 귀환한다", async () => {
    const game = new FakeGame();
    game.drain = false;
    let changed_at = -1;

    game.on_tick = (g) => {
        if (g.first_tele !== null && changed_at < 0) {
            changed_at = g.clock.now();
            g.normal();
        }
    };

    const result = await game.cycle().run();
    const home = game.inputs.find((entry) => entry.name === "F12");

    assert.equal(result.ok, true, result.message);
    assert.ok(home);
    assert.ok(home.at - changed_at >= 3000);
    assert.ok(home.at - changed_at <= 3300);
    assert.equal(game.count("F10"), 1);
});

test("설벽 밖 노멀존은 귀환 후 종료한다", async () => {
    const game = new FakeGame();
    game.drain = false;
    let changed = false;

    game.on_tick = (g) => {
        if (g.first_tele !== null && !changed) {
            changed = true;
            g.normal();
            g.r.other_place = true;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /설벽/);
    assert.equal(game.count("F12"), 1);
    assert.equal(game.r.zone, "SAFE");
});

test("안전존으로 바뀌면 순간이동 키를 누르지 않는다", async () => {
    const game = new FakeGame();
    let changed = false;

    game.on_input = (g, name) => {
        if (!changed && name === "F2" && g.r.zone === "COMBAT") {
            changed = true;
            g.safe(true);
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.equal(game.count("F11"), 0);
    assert.equal(game.r.zone, "SAFE");
});

test("사망 재개 설정과 무관하게 복구 표시 한 번으로 마을에서 정지한다", async () => {
    for (const death_resume of [true, false]) {
        const game = new FakeGame();
        let calls = 0;
        game.exp_recover = async () => ++calls === 1;
        const result = await game.cycle({ death_resume }).run();
        assert.equal(result.ok, false);
        assert.match(result.message, /경험치 복구/);
        assert.equal(game.count("F6"), 0);
        assert.equal(calls, 1);
    }
});

test("축순 직전 표시가 생기거나 판독이 불가능하면 반복 출발도 차단한다", async () => {
    for (const late of [true, null]) {
        const game = new FakeGame();
        let calls = 0;
        game.exp_recover = async () => ++calls >= 3 ? late : false;
        const result = await game.cycle({ death_resume: true, trouble_resume: true }).run();
        assert.equal(result.ok, false);
        assert.match(result.message, /경험치 복구/);
        assert.equal(game.count("F6"), 0);
        assert.ok(game.reports.some(s => s.includes("복구 표시 · 축순 사용 직전")));
    }
});

test("축순 재시도 전 복구 표시가 나타나면 두 번째 사용을 막는다", async () => {
    const game = new FakeGame();
    game.scroll_available = false;
    game.exp_recover = async () => game.count("F6") > 0;
    const result = await game.cycle({ death_resume: true }).run();
    assert.match(result.message, /경험치 복구/);
    assert.equal(game.count("F6"), 1);
});

test("리스타트 직후 경험치 복구 표시가 있으면 재개 대기 전에 정지한다", async () => {
    const game = new FakeGame();
    game.r.hp = 0;
    game.death = true;
    game.click = async () => {
        game.death = false;
        game.r.hp = 50;
    };
    game.exp_recover = async () => true;
    const result = await game.cycle({ death_resume: true }).run();
    assert.match(result.message, /경험치 복구/);
    assert.equal(game.count("F6"), 0);
    assert.ok(game.reports.some(s => s.includes("복구 표시 · 리스타트 후 · 감지")));
});

test("복구 판독 시간이 지나면 검사 위치를 알리고 축순 입력을 차단한다", async () => {
    const game = new FakeGame();
    let calls = 0;
    game.exp_recover = async () => {
        if (++calls === 3) throw new Error("사냥 화면 판독 시간이 지났습니다.");
        return false;
    };
    const result = await game.cycle().run();
    assert.match(result.message, /복구 표시 확인 실패.*축순 사용 직전/);
    assert.equal(game.count("F6"), 0);
});

test("처음부터 사망이면 리스타트 뒤 마을을 확인한다", async () => {
    const game = new FakeGame();
    game.r.hp = 0;
    game.death = true;
    game.click = async () => {
        game.death = false;
        game.r.hp = 50;
        game.r.zone = "SAFE";
    };
    const result = await game.cycle().run();
    assert.equal(result.ok, false);
    assert.match(result.message, /마을로 돌아온 뒤/);
    assert.deepEqual(game.names(), []);
});

test("재개가 켜져도 세 번째 사망은 마을 확인 후 멈춘다", async () => {
    const game = new FakeGame();
    game.r.hp = 0;
    game.death = true;
    const cycle = game.cycle({ death_resume: true });
    cycle["deaths"] = 2;
    game.click = async (point) => {
        assert.deepEqual(point, { x: 300, y: 200 });
        game.death = false;
        game.r.hp = 50;
        game.r.zone = "SAFE";
    };
    await assert.rejects(cycle["_restart"](), /3번 죽었어요.*마을로 돌아온 뒤/);
});

test("사냥 중 사망창이 계속되면 마을 미확인을 알린다", async () => {
    const game = new FakeGame();
    let count = -1;

    game.on_tick = (g) => {
        if (g.first_tele !== null && !g.death) {
            g.r.hp = 0;
            g.death = true;
            count = g.inputs.length;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /마을로 돌아왔는지 확인하지 못했어요/);
    assert.deepEqual(game.names().slice(count), Array(3).fill("클릭(300,200)×1"));
});

test("열쇠도 안 되고 말하는 섬에도 못 가면 안전존에서 멈춘다", async () => {
    const game = new FakeGame();
    game.inn_available = false;

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /말하는 섬 여관/);
    assert.equal(game.count("F10"), 1);
    assert.equal(game.count("F12"), 1);
    assert.equal(game.r.zone, "SAFE");
    assert.equal(result.turns, 0);
});

test("안전존에서 열쇠가 없으면 사냥을 시작하지 않는다", async () => {
    const game = new FakeGame();
    game.safe(false);
    game.inn_available = false;

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /말하는 섬 여관/);
    assert.equal(game.count("F6"), 0);
    assert.equal(game.count("F11"), 0);
});

test("게임 장면이 두 번 연속 그대로면 멈춘다", async () => {
    const game = new FakeGame();

    game.field();
    game.frozen = true;
    game.drain = false;

    const result = await game.cycle({ tele_idle_sec: 5, tele_tab: "F1" }).run();

    assert.equal(result.ok, false);
    assert.match(result.message, /키를 눌렀는데 화면이 바뀌지 않아 멈췄어요/);
    assert.match(result.message, /귀환을 확인하지 못했어요/);
    assert.equal(game.count("F11"), 2);
    assert.equal(game.count("F12"), 1);
});

test("stop 뒤에는 귀환을 포함한 입력이 없다", async () => {
    const game = new FakeGame();
    const cycle = game.cycle();
    let count = -1;

    game.on_tick = (g) => {
        if (g.first_tele !== null && count < 0) {
            count = g.inputs.length;
            cycle.stop();
        }
    };

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.match(result.message, /정지/);
    assert.ok(count >= 0);
    assert.equal(game.inputs.length, count);
    assert.equal(game.count("F12"), 0);
    assert.equal(game.count("F10"), 0);
});

test("시작 전에 stop을 부르면 입력이 없다", async () => {
    const game = new FakeGame();
    const cycle = game.cycle();

    cycle.stop();

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.equal(game.inputs.length, 0);
});

test("화면이 끊긴 동안 입력을 쉬고 복구 뒤 이어서 한다", async () => {
    const game = new FakeGame();
    let count = -1;

    game.on_tick = (g) => {
        if (g.clock.now() >= 100 && g.clock.now() < 2100) {
            if (count < 0) {
                count = g.inputs.length;
            }

            g.disconnected = true;
            assert.equal(g.inputs.length, count);
        } else if (g.disconnected) {
            g.disconnected = false;
            g.advance();
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(count, 1);
    assert.ok(game.inputs.every((entry) => entry.at < 100 || entry.at >= 2100));
});

test("1초 넘게 새 판독이 없으면 정지 요청까지 입력하지 않는다", async () => {
    const game = new FakeGame();
    game.stale = true;
    const cycle = game.cycle();

    game.on_tick = (g) => {
        if (g.clock.now() >= 3000) {
            cycle.stop();
        }
    };

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.ok(game.inputs.every((entry) => entry.at <= 1000));
    assert.equal(game.count("F6"), 0);
});

test("InputBlocked는 재시도와 귀환 없이 끝낸다", async () => {
    const game = new FakeGame();

    game.on_input = (_g, name) => {
        if (name === "F6") {
            throw new InputBlocked("게임에 포커스가 없습니다.");
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.equal(result.message, "게임에 포커스가 없습니다.");
    assert.equal(game.count("F6"), 1);
    assert.equal(game.count("F12"), 0);
    assert.equal(game.count("F10"), 0);
});

test("축순 경로에서 시작 위치 미확인과 두루마리 키 없음은 귀환으로 복구한다", async () => {
    const game = new FakeGame();

    game.r.zone = "UNKNOWN";
    game.r.zone_seen = false;
    game.r.place = null;
    game.r.black = 0;

    const cycle = game.cycle({ talk: NONE });
    cycle["_town_start"] = async () => "REST";
    assert.equal(await cycle["_start"](), "REST");
    assert.equal(game.count("F12"), 1);
    assert.equal(game.count("F8"), 0);
});

test("시작할 때 이미 전투존이면 이동과 입장을 건너뛴다", async () => {
    const game = new FakeGame();
    game.field();

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F6"), 0);
    assert.equal(game.count("Alt+G"), 0);
    assert.equal(game.count("F11"), 1);
});

test("시작할 때 노멀존이면 축순 없이 입장한다", async () => {
    const game = new FakeGame();
    game.normal();

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F6"), 0);
    assert.equal(game.count("클릭(200,150)×1"), 1);
});

test("장소 이름을 못 읽어도 검은 비율로 여관방을 확인한다", async () => {
    const game = new FakeGame();

    game.r.place = null;
    game.r.black = 0.32;

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F10"), 1);
    assert.ok(game.names().indexOf("F6") < game.names().indexOf("F10"));
});

test("HP를 계속 못 읽으면 사망창을 확인하고 귀환한다", async () => {
    const game = new FakeGame();
    game.drain = false;
    let unread_at = -1;

    game.on_tick = (g) => {
        if (g.first_tele !== null && unread_at < 0) {
            unread_at = g.clock.now();
            g.r.hp = null;
        }
    };

    const result = await game.cycle().run();
    const home = game.inputs.find((entry) => entry.name === "F12");

    assert.equal(result.ok, false);
    assert.match(result.message, /HP/);
    assert.ok(home);
    assert.ok(home.at - unread_at > 10_000);
    assert.equal(game.r.zone, "SAFE");
});

test("마을 안 전투존이면 귀환을 한 번 더 누른다", async () => {
    const game = new FakeGame();
    game.ats_available = false;
    let first_home = false;

    game.on_tick = (g) => {
        if (!first_home && g.count("F12") === 1 && g.r.zone === "SAFE") {
            first_home = true;
            g.r.town_combat = true;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.equal(game.count("F12"), 2);
    assert.equal(game.r.town_combat, false);
});

test("HP 10%와 MP 100%이면 물약과 메디테이션 없이 HP 90%까지 기다린다", async () => {
    const game = new FakeGame();
    game.r.hp = 10;
    game.r.mp = 100;
    let ready_at = -1;
    let potion_reads = 0;

    Object.defineProperty(game, "blue_potion", {
        value: async () => {
            potion_reads++;
            return "OFF";
        }
    });

    const cycle = game.cycle({
        potion_on: true,
        potion: "F5",
        potion_tab: "F3",
        mp_full: 100
    });

    game.on_tick = (g) => {
        if (g.count("F6") > 0) {
            return;
        }

        if (g.clock.now() >= 10_000) {
            if (ready_at < 0) {
                ready_at = g.clock.now();
            }

            g.r.hp = 90;
        } else if (g.clock.now() >= 5000) {
            g.r.hp = 89;
        }
    };

    game.on_input = (g, name) => {
        if (name === "F6") {
            assert.equal(g.r.hp, 90);
            assert.ok(ready_at >= 0);
            assert.ok(g.clock.now() - ready_at >= 1000);
            cycle.stop();
        }
    };

    const result = await cycle.run();

    assert.match(result.message, /정지/);
    assert.equal(game.count("F6"), 1);
    assert.equal(game.count("F7"), 0);
    assert.equal(game.count("F5"), 0);
    assert.equal(game.count("F9"), 0);
    assert.equal(potion_reads, 0);
    assert.ok(game.reports.some((line) => line.includes("HP 회복 10% / 90%")));
    assert.ok(game.reports.some((line) => line.includes("HP 회복 89% / 90%")));
});

test("포탈 입장에 실패하고 HP가 낮으면 여관에서 회복한 뒤 다시 출발한다", async () => {
    const game = new FakeGame();
    game.portal_available = false;
    let hurt = false;
    let safe_at = -1;
    const cycle = game.cycle();

    game.on_tick = (g) => {
        if (hurt && g.r.zone === "SAFE") {
            if (safe_at < 0) {
                safe_at = g.clock.now();
            }

            // 가짜 여관은 도착하면 HP를 채우므로 15초 동안 낮게 둔다.
            g.r.hp = g.clock.now() - safe_at >= 15_000 ? 95 : 60;
        }
    };

    game.on_input = (g, name) => {
        // 귀환 주문서를 쓴 뒤에 맞은 것으로 둔다. 그 전에 맞으면 이동 중 피격으로 처리된다.
        if (name === "F12" && !hurt) {
            hurt = true;
        }

        if (name === "F6" && hurt) {
            assert.equal(g.r.hp, 95);
            cycle.stop();
        }
    };

    const result = await cycle.run();

    assert.match(result.message, /정지/);
    assert.equal(hurt, true);
    assert.equal(game.count("F6"), 2);
    assert.ok(game.reports.some((line) => line.includes("HP 회복 60% / 90%")));
});

test("HP 89%에서 회복 제한 시간이 지나면 출발하지 않는다", async () => {
    const game = new FakeGame();
    game.r.hp = 89;
    game.r.mp = 100;

    const result = await game.cycle({ rest_max_min: 1 }).run();

    assert.equal(result.ok, false);
    assert.equal(result.message, "HP가 1분 안에 90%까지 차지 않았어요");
    assert.ok(game.clock.now() >= 60_000);
    assert.equal(game.count("F6"), 0);
    assert.equal(game.count("F7"), 0);
    assert.equal(game.count("F9"), 0);
});

test("HP와 MP가 모두 낮으면 둘 다 회복한 뒤 출발한다", async () => {
    for (const hp_first of [true, false]) {
        const game = new FakeGame();
        game.r.hp = 10;
        game.r.mp = 20;
        game.recover = false;
        const cycle = game.cycle({ mp_full: 100 });

        game.on_tick = (g) => {
            if (g.clock.now() >= (hp_first ? 5000 : 10_000)) {
                g.r.hp = 90;
            }

            if (g.clock.now() >= (hp_first ? 10_000 : 5000)) {
                g.r.mp = 100;
            }
        };

        game.on_input = (g, name) => {
            if (name === "F6") {
                assert.equal(g.r.hp, 90);
                assert.equal(g.r.mp, 100);
                assert.ok(g.clock.now() >= 10_000);
                cycle.stop();
            }
        };

        const result = await cycle.run();

        assert.match(result.message, /정지/);
        assert.equal(game.count("F6"), 1);
        assert.equal(game.count("F7"), 1);
        assert.equal(game.equipment, 1);
    }
});

test("HP만 기다리다가 MP가 떨어지면 MP 회복을 시작한다", async () => {
    const game = new FakeGame();
    game.r.hp = 10;
    let dropped = false;
    const cycle = game.cycle({ mp_full: 100 });

    game.on_tick = (g) => {
        if (!dropped && g.clock.now() >= 6000) {
            dropped = true;
            g.r.mp = 20;
        }

        if (g.clock.now() >= 12_000) {
            g.r.hp = 90;
        }
    };

    game.on_input = (g, name) => {
        if (name === "F7") {
            assert.equal(dropped, true);
            assert.equal(g.r.mp, 20);
        }

        if (name === "F6") {
            assert.equal(g.r.hp, 90);
            assert.equal(g.r.mp, 100);
            cycle.stop();
        }
    };

    const result = await cycle.run();

    assert.match(result.message, /정지/);
    assert.equal(game.count("F6"), 1);
    assert.equal(game.count("F7"), 1);
    assert.equal(game.count("F9"), 2);
});

test("MP가 목표보다 4% 낮게 멈춰도 HP를 기다리는 동안 재시전하지 않는다", async () => {
    const game = new FakeGame();
    game.r.hp = 40;
    game.r.mp = 20;
    game.recover = false;
    const cycle = game.cycle({ mp_full: 100, rest_max_min: 2 });

    game.on_tick = (g) => {
        if (g.count("F7") > 0) {
            g.r.mp = 96;
        }

        if (g.clock.now() >= 105_000) {
            g.r.hp = 90;
        }
    };

    game.on_input = (g, name) => {
        if (name === "F6") {
            assert.equal(g.r.hp, 90);
            assert.equal(g.r.mp, 96);
            cycle.stop();
        }
    };

    const result = await cycle.run();

    assert.match(result.message, /정지/);
    assert.equal(game.count("F6"), 1);
    assert.equal(game.count("F7"), 1);
    assert.ok(game.reports.some((line) => line.includes("HP 회복 40% / 90%")));
});

test("마지막 턴은 HP 10%여도 MP 회복과 세트 복귀 뒤 끝낸다", async () => {
    const game = new FakeGame();

    game.on_tick = (g) => {
        if (g.count("F10") > 0 && g.r.zone === "SAFE") {
            g.r.hp = 10;
        }
    };

    const result = await game.cycle({ turns: 1, rest_max_min: 1 }).run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);
    assert.equal(game.r.hp, 10);
    assert.equal(game.r.mp, 100);
    assert.equal(game.equipment, 1);
    assert.equal(game.count("F6"), 1);
    assert.equal(game.count("F7"), 1);
    assert.ok(game.clock.now() < 60_000);
});

test("회복 중 HP를 계속 못 읽으면 출발하지 않는다", async () => {
    const game = new FakeGame();
    game.r.hp = 10;

    game.on_tick = (g) => {
        if (g.reports.some((line) => line.includes("HP 회복 10%"))) {
            g.r.hp = null;
        }
    };

    const result = await game.cycle({ rest_max_min: 1 }).run();

    assert.equal(result.ok, false);
    assert.match(result.message, /HP/);
    assert.equal(game.count("F6"), 0);
    assert.equal(game.count("F7"), 0);
});

test("HP 회복 중 정지하면 추가 입력 없이 멈춘다", async () => {
    const game = new FakeGame();
    game.r.hp = 10;
    const cycle = game.cycle();
    let stopped_count = -1;

    game.on_tick = (g) => {
        if (stopped_count < 0
            && g.reports.some((line) => line.includes("HP 회복 10%"))) {
            stopped_count = g.inputs.length;
            cycle.stop();
        }
    };

    const result = await cycle.run();

    assert.match(result.message, /정지/);
    assert.ok(stopped_count >= 0);
    assert.equal(game.inputs.length, stopped_count);
    assert.equal(game.count("F6"), 0);
});

test("HP 회복 중 제한 시간을 바꾸면 새 설정을 적용한다", async () => {
    const game = new FakeGame();
    game.r.hp = 40;
    const cycle = game.cycle({ rest_max_min: 2 });
    let updated = false;

    game.on_tick = (g) => {
        if (!updated && g.clock.now() >= 10_000) {
            updated = true;
            cycle.update({ rest_max_min: 1 });
        }
    };

    const result = await cycle.run();

    assert.equal(updated, true);
    assert.equal(result.message, "HP가 1분 안에 90%까지 차지 않았어요");
    assert.ok(game.clock.now() >= 60_000);
    assert.ok(game.clock.now() < 70_000);
    assert.equal(game.count("F6"), 0);
});

test("HP 회복 중 예약 종료 시각이 되면 출발하지 않는다", async () => {
    const game = new FakeGame();
    game.r.hp = 10;
    const cycle = game.cycle();
    let scheduled = false;
    const stop_at = Date.now() - 1000;

    game.on_tick = (g) => {
        if (!scheduled && g.reports.some((line) => line.includes("HP 회복 10%"))) {
            scheduled = true;
            cycle.update({ stop_on: true, stop_at });
        }
    };

    const result = await cycle.run();

    assert.equal(scheduled, true);
    assert.equal(result.scheduled_at, stop_at);
    assert.match(result.message, /예약/);
    assert.equal(game.count("F6"), 0);
    assert.equal(game.count("F7"), 0);
});

// 폰과 같이 여관에 도착하면 한 턴으로 세고, 회복이 안 되면 멈춘다.
test("MP가 끝까지 차지 않으면 다음 턴으로 가지 않고 멈춘다", async () => {
    const game = new FakeGame();
    game.recover = false;

    const result = await game.cycle({ rest_max_min: 1 }).run();

    assert.equal(result.ok, false);
    assert.equal(result.turns, 1);
    assert.match(result.message, /MP/);
});

test("선택 입력을 없음으로 설정할 수 있다", async () => {
    const game = new FakeGame();

    game.on_tick = (g) => {
        if (g.r.zone === "COMBAT" && g.r.ats) {
            g.r.mp = 5;
        }

        if (g.r.zone === "SAFE" && g.count("F10") > 0) {
            g.r.mp = 100;
        }
    };

    const result = await game.cycle({ tele: NONE, medi: NONE, set: NONE }).run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F11"), 0);
    assert.equal(game.count("F7"), 0);
    assert.equal(game.count("F9"), 0);
    assert.equal(game.count(NONE), 0);
});

test("심연은 일반 땅과 다른 줄을 고른다", async () => {
    const game = new FakeGame();

    const result = await game.cycle({ place: 1 }).run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("클릭(300,226)×1"), 1);
    assert.equal(game.count("클릭(300,200)×1"), 0);
});

for (const [place, y] of [[2, 493], [3, 519], [4, 545]] as const) {
    test(`그림자 신전 ${place}번은 해당 줄만 고른다`, async () => {
        const game = new FakeGame();

        const result = await game.cycle({ place }).run();

        assert.equal(result.ok, true, result.message);
        assert.equal(game.count("클릭(879,568)×1"), 1);
        assert.equal(game.count(`클릭(350,${y})×1`), 1);
    });
}

test("설정 기본값과 범위를 검사한다", () => {
    const checked = check_turn_settings({
        scroll: "잘못된 키",
        tele: NONE,
        set: NONE,
        medi: NONE,
        home: NONE,
        place: 5,
        hp_return: -1,
        mp_return: NaN,
        mp_full: 101,
        tele_idle_sec: 0,
        tele_max_sec: 601,
        turns: 1.5,
        rest_max_min: 0
    });

    assert.equal(checked.error, "사냥터를 확인해 주세요");

    assert.deepEqual(checked.settings, {
        ...DEFAULT_TURN_SETTINGS,
        tele: NONE,
        set: NONE,
        medi: NONE,
        hp_return: 0,
        mp_full: 100,
        tele_idle_sec: 1,
        tele_max_sec: 600,
        rest_max_min: 1
    });

    assert.deepEqual(check_turn_settings(null).settings, DEFAULT_TURN_SETTINGS);
    assert.deepEqual(check_turn_settings([]).settings, DEFAULT_TURN_SETTINGS);
});

test("같은 키를 두 행동에 쓰면 입력 전에 멈춘다", async () => {
    const game = new FakeGame();

    const result = await game.cycle({ tele: "F12", tele_tab: "F1" }).run();

    assert.equal(result.ok, false);
    assert.match(result.message, /같은 키/);
    assert.match(result.message, /F12/);
    assert.equal(game.inputs.length, 0);
});

test("회복 시작 때 안전존 판독이 잠깐 늦어져도 기다린다", async () => {
    const game = new FakeGame();
    let started = -1;
    const cycle = new TurnCycle({
        eyes: game,
        hands: game,
        clock: game.clock,
        settings: { turns: 1, tele_magic: false },
        report: (status) => {
            if (started < 0 && status.includes("MP 회복")) {
                started = game.clock.now();
                game.r.zone = "UNKNOWN";
                game.advance();
            }
        }
    });

    game.on_tick = (g) => {
        if (started >= 0 && g.clock.now() - started >= 1200
            && g.r.zone === "UNKNOWN") {
            g.r.zone = "SAFE";
        }
    };

    const result = await cycle.run();

    assert.equal(result.ok, true, result.message);
    assert.ok(started >= 0);
    assert.equal(game.count("F12"), 0);
});

test("회복 중 안전존 판독이 잠깐 흔들려도 계속한다", async () => {
    const game = new FakeGame();
    game.r.mp = 20;
    let changed_at = -1;

    game.on_tick = (g) => {
        if (changed_at < 0 && g.count("F7") === 1) {
            changed_at = g.clock.now();
            g.r.zone = "UNKNOWN";
        }

        if (changed_at >= 0 && g.clock.now() - changed_at >= 1800
            && g.r.zone === "UNKNOWN") {
            g.r.zone = "SAFE";
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.ok(changed_at >= 0);
    assert.equal(game.count("F12"), 0);
});

test("회복 중 안전존 밖 판독이 3초 넘게 이어지면 귀환한다", async () => {
    const game = new FakeGame();
    game.r.mp = 20;
    let changed_at = -1;

    game.on_tick = (g) => {
        if (changed_at < 0 && g.count("F7") === 1) {
            changed_at = g.clock.now();
            g.r.zone = "COMBAT";
            g.r.place = null;
        }
    };

    const result = await game.cycle().run();
    const home = game.inputs.find((entry) => entry.name === "F12");

    assert.equal(result.ok, false);
    assert.match(result.message, /안전존/);
    assert.ok(home);
    assert.ok(home.at - changed_at > 3000);
    assert.equal(game.r.zone, "SAFE");
});

test("귀환 중 HP 0이어도 사망창이 없으면 다음 귀환을 시도한다", async () => {
    const game = new FakeGame();
    game.inn_available = false;

    game.on_input = (g, name) => {
        if (name === "F10") {
            g.r.hp = 0;
        }
    };

    const result = await game.cycle().run();
    const inn = game.inputs.find((entry) => entry.name === "F10");
    const home = game.inputs.find((entry) => entry.name === "F12");

    assert.equal(result.ok, false);
    assert.match(result.message, /말하는 섬 여관/);
    assert.ok(inn);
    assert.ok(home);
    assert.ok(home.at - inn.at < 6000);
    assert.equal(game.r.zone, "SAFE");
});

test("귀환 중 HP를 못 읽어도 귀환 키를 늦추지 않는다", async () => {
    const game = new FakeGame();
    game.inn_available = false;

    game.on_input = (g, name) => {
        if (name === "F10") {
            g.r.hp = null;
        }
    };

    const result = await game.cycle().run();
    const inn = game.inputs.find((entry) => entry.name === "F10");
    const home = game.inputs.find((entry) => entry.name === "F12");

    assert.equal(result.ok, false);
    assert.ok(inn);
    assert.ok(home);
    assert.ok(home.at - inn.at < 6000);
});

test("귀환 중 사망하면 확인된 리스타트만 누른다", async () => {
    const game = new FakeGame();
    game.inn_available = false;
    let count = -1;

    game.on_input = (g, name) => {
        if (name === "F10") {
            g.r.hp = 0;
            g.death = true;
            count = g.inputs.length;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /마을로 돌아왔는지 확인하지 못했어요/);
    assert.deepEqual(game.names().slice(count), Array(3).fill("클릭(300,200)×1"));
    assert.equal(game.count("F12"), 0);
});

test("살아 있을 때 리스타트 창은 Escape로 한 번 닫는다", async () => {
    const game = new FakeGame();
    game.drain = false;
    let opened = false;
    let closed = false;

    game.on_tick = (g) => {
        if (!opened && g.first_tele !== null) {
            opened = true;
            g.death = true;
        }
    };

    game.on_input = (g, name) => {
        if (opened && name === "Escape") {
            g.death = false;
            closed = true;
            g.drain = true;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(closed, true);
    assert.equal(game.count("Escape"), 3);
    assert.equal(game.count("F12"), 0);
});

test("살아 있는 리스타트 창이 10초 안에 세 번 열리면 귀환한다", async () => {
    const game = new FakeGame();
    game.drain = false;
    let opened = false;
    let closes = 0;
    let reopen_at = -1;

    game.on_tick = (g) => {
        if (!opened && g.first_tele !== null) {
            opened = true;
            g.death = true;
        }

        if (reopen_at >= 0 && g.clock.now() >= reopen_at && closes < 3) {
            reopen_at = -1;
            g.death = true;
        }
    };

    game.on_input = (g, name) => {
        if (opened && name === "Escape") {
            closes++;
            g.death = false;
            reopen_at = g.clock.now() + 100;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /리스타트 창/);
    assert.equal(closes, 3);
    assert.equal(game.count("F12"), 1);
    assert.equal(game.r.zone, "SAFE");
});

test("HP 3%에서는 리스타트 창에 Escape를 누르지 않는다", async () => {
    const game = new FakeGame();
    const cycle = game.cycle();

    game.r.hp = 3;
    game.death = true;

    game.on_tick = (g) => {
        if (g.clock.now() >= 2000) {
            cycle.stop();
        }
    };

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.deepEqual(game.names(), []);
});

test("시작 Escape 두 번 뒤 메뉴가 보이면 한 번 더 닫는다", async () => {
    const game = new FakeGame();

    game.on_input = (g, name) => {
        if (name === "Escape") {
            g.death = g.count("Escape") === 2;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.deepEqual(game.names().slice(0, 4), [
        "Escape", "Escape", "Escape", "F1"
    ]);
    assert.equal(game.count("Escape"), 3);
});

test("시작 메뉴가 두 번 더 눌러도 남으면 멈춘다", async () => {
    const game = new FakeGame();

    game.on_input = (g, name) => {
        if (name === "Escape" && g.count("Escape") >= 2) {
            g.death = true;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /닫히지/);
    assert.equal(game.count("Escape"), 4);
    assert.equal(game.count("F1"), 0);
});

test("게임 화면 정지 뒤 귀환에 성공하면 확인 문구를 남긴다", async () => {
    const game = new FakeGame();

    game.field();
    game.frozen = true;
    game.drain = false;

    game.on_input = (g, name) => {
        if (name === "F12") {
            g.frozen = false;
        }
    };

    const result = await game.cycle({ tele_tab: "F1" }).run();

    assert.equal(result.ok, false);
    assert.match(result.message, /화면이 바뀌지 않아/);
    assert.match(result.message, /귀환을 확인했어요/);
    assert.equal(game.count("F12"), 1);
    assert.equal(game.r.zone, "SAFE");
});

test("포탈 여유가 10 미만인 자리는 누르지 않는다", async () => {
    const game = new FakeGame();

    game.portal = async () => ({
        at: game.clock.now(),
        clear: true,
        label: { x: 180, y: 100 },
        pick: { x: 200, y: 150, free: 9, visible: 1 }
    });

    game.clock.limit = 900_000;
    const result = await game.cycle().run();

    assert.equal(result.ok, false);
    assert.match(result.message, /3번/);
    assert.equal(game.count("클릭(200,150)×1"), 0);
});

test("포탈 여유가 정확히 10이면 또렷한 자리를 누른다", async () => {
    const game = new FakeGame();

    game.portal = async () => ({
        at: game.clock.now(),
        clear: true,
        label: { x: 180, y: 100 },
        pick: { x: 200, y: 150, free: 10, visible: 0.5 }
    });

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("클릭(200,150)×1"), 1);
});

test("그림자 신전은 땅 심연이 함께 보여도 글자 네 줄로 고른다", async () => {
    const game = new FakeGame();

    game.lines = async () => [];

    const result = await game.cycle({ place: 3 }).run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("클릭(350,519)×1"), 1);
    assert.equal(game.count("클릭(300,226)×1"), 0);
});

test("그림자 신전 글자 하나가 빠지면 신전 심연으로 묶음을 확인한다", async () => {
    const game = new FakeGame();
    const original_find = game.find.bind(game);

    game.find = async (name) => {
        if (name === "shadow_hdr" && game.dialog === "portal") {
            return [467, 519, 545].map((y) => hit(350, y, y !== 467));
        }

        if (name === "shadow_abyss" && game.dialog === "portal") {
            return [hit(350, 545)];
        }

        return original_find(name);
    };

    game.lines = async () => [{ y: 493, yellow: true }];

    const result = await game.cycle({ place: 2 }).run();

    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("클릭(350,493)×1"), 1);
});

test("그림자 신전 글자 세 줄만 있고 신전 심연이 없으면 누르지 않는다", async () => {
    const game = new FakeGame();
    const original_find = game.find.bind(game);

    game.find = async (name) => {
        if (name === "shadow_hdr" && game.dialog === "portal") {
            return [467, 519, 545].map((y) => hit(350, y, y !== 467));
        }

        return original_find(name);
    };

    game.lines = async () => [];

    const result = await game.cycle({ place: 3 }).run();

    assert.equal(result.ok, false);
    assert.equal(game.count("클릭(350,519)×1"), 0);
    assert.equal(game.count("F12"), 3);
});

test("귀환 처리 중 새 귀환 요청이 생겨도 밖에 남지 않는다", async () => {
    const game = new FakeGame();
    let hit_once = false;
    let failed_home = false;

    game.on_tick = (g) => {
        if (!hit_once && g.normal_at !== null && g.clock.now() - g.normal_at >= 50) {
            hit_once = true;
            g.r.hp = 70;
            g.home_available = false;
        }
    };

    game.on_input = (g, name) => {
        if (name === "F12" && !failed_home) {
            failed_home = true;
        }

        if (name === "F10" && failed_home) {
            g.home_available = true;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.equal(failed_home, true);
    assert.equal(game.r.zone, "SAFE");
});

test("위험 귀환은 여관열쇠 앞에서 축소 화면을 읽지 않는다", async () => {
    const game = new FakeGame();
    game.drain = false;

    let dropped_at = -1;
    let reads_before_inn = 0;
    const original_thumb = game.thumb.bind(game);

    game.thumb = async () => {
        if (dropped_at >= 0 && game.count("F10") === 0) {
            reads_before_inn++;
        }

        return original_thumb();
    };

    game.on_tick = (g) => {
        if (g.first_tele !== null && dropped_at < 0
            && g.clock.now() - g.first_tele >= 3500) {
            dropped_at = g.clock.now();
            g.r.hp = 25;
        }
    };

    const result = await game.cycle().run();

    assert.equal(result.ok, true, result.message);
    assert.ok(dropped_at >= 0);
    assert.equal(reads_before_inn, 0);
    assert.equal(game.count("F10"), 1);
});

test("화면 끊김 뒤에도 HP 위험 확인 간격을 다시 센다", async () => {
    const game = new FakeGame();
    game.drain = false;
    let disconnected_at = -1;
    let resumed_at = -1;

    game.on_tick = (g) => {
        if (g.first_tele !== null && disconnected_at < 0) {
            disconnected_at = g.clock.now();
            g.disconnected = true;
            return;
        }

        if (g.disconnected && g.clock.now() - disconnected_at >= 2000) {
            g.disconnected = false;
            resumed_at = g.clock.now();
            g.r.hp = 30;
            g.advance();
        }
    };

    const result = await game.cycle().run();
    const inn = game.inputs.find((entry) => entry.name === "F10");

    assert.equal(result.ok, true, result.message);
    assert.ok(inn);
    assert.ok(resumed_at >= 0);
    assert.ok(inn.at - resumed_at >= 240);
    assert.ok(inn.at - resumed_at <= 320);
});

test("순간이동 위험 조건과 최대 간격은 0으로 끌 수 있다", () => {
    const checked = check_turn_settings({
        tele_hp: 0,
        tele_drop: 0,
        tele_max_sec: 0
    });

    assert.equal(checked.error, null);
    assert.equal(checked.settings.tele_hp, 1);
    assert.equal(checked.settings.tele_drop, 0);
    assert.equal(checked.settings.tele_max_sec, 0);
});

test("숫자가 바뀌는 순간 1초쯤 못 읽어도 그대로 이어 간다", async () => {
    const plain = new FakeGame();
    assert.equal((await plain.cycle().run()).ok, true);

    const game = new FakeGame();
    let blinks = 0;
    let saved: { hp: number | null; mp: number | null } | null = null;

    // 5초마다 1초씩 HP와 MP를 못 읽는다.
    game.on_tick = (g) => {
        const blind = g.clock.now() % 5000 >= 1000 && g.clock.now() % 5000 < 2000;

        if (blind && saved === null) {
            saved = { hp: g.r.hp, mp: g.r.mp };
            blinks++;
        }

        if (blind) {
            g.r.hp = null;
            g.r.mp = null;
        } else if (saved !== null) {
            g.r.hp = saved.hp;
            g.r.mp = saved.mp;
            saved = null;
        }
    };

    const result = await game.cycle().run();

    assert.ok(blinks > 0);
    assert.equal(result.ok, true, result.message);
    assert.equal(game.count("F12"), 0);
    assert.equal(game.count("F10"), plain.count("F10"));
});

test("제한 시각에 첫 회복 확인을 마치면 다음 화면까지 확인한다", async () => {
    const game = new FakeGame();
    game.r.hp = 80;
    const cycle = game.cycle({ rest_max_min: 1 });
    let start = -1;
    const pause = cycle["_pause"].bind(cycle);
    cycle["_pause"] = async (ms) => {
        if (ms === 1000 && start < 0) {
            start = game.clock.now();
        }
        return pause(ms);
    };
    game.on_tick = (g) => {
        if (start >= 0 && g.clock.now() - start >= 60_000) {
            g.r.hp = 90;
        }
    };
    await cycle["_rest"]();
    assert.ok(game.clock.now() - start >= 61_000);
});

test("HP 대기 중 MP가 목표 근처에서 흔들려도 큰 하락에만 다시 시전한다", async () => {
    const game = new FakeGame();
    game.r.hp = 70;
    game.r.mp = 20;
    const cycle = game.cycle({ mp_full: 100 });
    game.on_tick = (g) => {
        const t = g.clock.now();
        if (t >= 25_000) {
            g.r.hp = 90;
            g.r.mp = 100;
        } else if (t >= 18_000) {
            g.r.mp = g.count("F7") >= 2 ? 100 : 30;
        } else if (t >= 5000) {
            g.r.mp = Math.floor(t / 3000) % 2 ? 100 : 99;
            assert.ok(g.count("F7") <= 1);
        }
    };
    await cycle["_rest"]();
    assert.equal(game.count("F7"), 2);
});

test("사냥 세트 복귀로 HP 비율이 낮아지면 출발을 보류한다", async () => {
    const game = new FakeGame();
    game.equipment = 2;
    let departure_hp: number | null = null;
    const cycle = game.cycle();
    game.on_input = (g, name) => {
        if (name === "F9") {
            g.r.hp = 82;
        }
        if (name === "F6") {
            departure_hp = g.r.hp;
            cycle.stop();
        }
    };
    game.on_tick = (g) => {
        if (g.clock.now() >= 30_000) {
            g.r.hp = 90;
        }
    };
    await cycle.run();
    assert.ok(game.count("F9") > 0);
    assert.equal(departure_hp, 90);
    assert.equal(game.count("F6"), 1);
});

test("출발 전 판독 실패와 이전 SAFE 값은 건너뛰고 마을에서 출발한다", async () => {
    const game = new FakeGame();
    const cycle = game.cycle();
    cycle["slots"].departure = async () => {};
    game.r.place = null;
    game.r.hp = null;
    game.r.zone = "UNKNOWN";
    game.r.zone_seen = false;
    const start = game.clock.now();
    game.on_tick = (g) => {
        g.r.hp = 90;
        g.r.zone = "SAFE";
        g.r.zone_seen = g.clock.now() - start >= 500;
    };
    cycle["_slot"] = async () => { throw new Error("출발 확인"); };
    await assert.rejects(cycle["_go"](), /출발 확인/);
    assert.ok(game.clock.now() - start >= 500);
});

test("출발 전 비안전존은 서로 다른 화면에서 연속 확인 후 귀환한다", async () => {
    const game = new FakeGame();
    const cycle = game.cycle();
    cycle["slots"].departure = async () => {};
    game.r.zone = "COMBAT";
    game.r.hp = 82;
    const start = game.clock.now();
    game.on_tick = (g) => {
        const t = g.clock.now() - start;
        g.r.zone_seen = t !== 500;
    };
    await assert.rejects(cycle["_go"](), { route: "fatal", message: "출발 전 안전존을 벗어났어요" });
    assert.ok(game.clock.now() - start >= 1100);
    assert.equal(game.count("F6"), 0);
});

test("출발 직전에 HP를 회복한다", async () => {
    const game = new FakeGame();
    const cycle = game.cycle();
    let hits = 0;
    game.r.hp = 70;
    game.on_tick = (g) => { g.r.hp = 90; };
    cycle["slots"].departure = async () => {};
    cycle["_slot"] = async () => {
        assert.equal(game.r.hp, 90);
        hits++;
        throw new Error("출발 확인");
    };
    await assert.rejects(cycle["_go"](), /출발 확인/);
    assert.equal(hits, 1);
});

test("출발 전 HP를 계속 읽지 못하면 종료한다", async () => {
    const game = new FakeGame();
    game.r.hp = null;
    const cycle = game.cycle();
    cycle["slots"].departure = async () => {};
    await assert.rejects(cycle["_go"](), /HP를 계속 읽지 못했어요/);
    assert.equal(game.count("F6"), 0);
});

function unknown_start() {
    const game = new FakeGame();
    Object.assign(game.r, { zone: "UNKNOWN", zone_seen: false, place: null, black: 0 });
    const cycle = game.cycle({ route: "PC" });
    cycle["_town_start"] = async (inn) => {
        assert.equal(inn, true);
        assert.equal(cycle["guard"], null);
        return "REST";
    };
    return { game, cycle };
}

// 마을 장식과 사람을 ATS 표시로 잘못 보고 사냥을 시작한 일이 있었다.
for (const flicker of [true, false]) {
    test(`ATS 매니저 시작 · 존 글자 없이 ATS 표시가 ${flicker ? "깜빡이면 마을 확인부터" : "계속 보이면 사냥"}`, async () => {
        const game = new FakeGame();
        Object.assign(game.r, {
            zone: "UNKNOWN", zone_seen: false, place: null, black: 0, ats: true, ats_time: true
        });
        game.on_tick = (g) => {
            g.r.ats = g.r.ats_time = !flicker || Math.floor(g.clock.now() / 300) % 2 === 0;
        };
        const cycle = game.cycle({ product: "ats", route: "SHRINE" });
        let town = 0;
        cycle["slots"].check_icons = async () => {};
        cycle["slots"].field_start = async () => {};
        cycle["shop"].to_oren = async () => { town++; return true; };
        cycle["_town_start"] = async () => "REST";
        assert.equal(await cycle["_start"](), flicker ? "REST" : "HUNT");
        assert.equal(town, flicker ? 1 : 0);
    });
}

for (const mode of ["오렌", "이동 실패", "빈 칸", "키 없음", "귀환 실패"]) {
    test("PC 시작 위치 미확인 · " + mode, async () => {
        const { game, cycle } = unknown_start();
        let homes = 0;
        if (mode === "키 없음") cycle["settings"].talk = NONE;
        cycle["slots"].talk = async () => { throw new SlotFailure("빈 칸"); };
        cycle["shop"].to_oren = async () => {
            assert.ok(cycle["guard"] && cycle["shopping"]);
            if (mode === "빈 칸") await cycle["_prepare_slot"]("talk");
            return mode === "오렌";
        };
        cycle["_home"] = async (urgent) => {
            assert.ok(urgent && cycle["homing"]);
            homes++;
            return mode !== "귀환 실패";
        };
        if (mode === "귀환 실패") {
            await assert.rejects(cycle["_start"](), /오렌.*귀환도 확인하지 못했어요/);
        } else {
            assert.equal(await cycle["_start"](), "REST");
        }
        assert.equal(homes, mode === "오렌" ? 0 : 1);
        assert.ok(game.clock.time >= 6000);
    });
}

test("PC 시작 직전 새 화면에서 마을을 읽으면 이동하지 않는다", async () => {
    const { game, cycle } = unknown_start();
    const next = game.next.bind(game);
    game.next = async (after, timeout) => {
        if (timeout === 1500) game.safe(false);
        return next(after, timeout);
    };
    assert.equal(await cycle["_start"](), "REST");
    // 탭(F1)만 바꿔 그림을 확인하고 물건은 쓰지 않는다.
    assert.deepEqual(game.names().filter((name) => name !== "F1"), ["Escape", "Escape"]);
});

test("장비교환 칸이 턴 언데드 그림이면 출발 전에 멈추고 누르지 않는다", async () => {
    const game = elf_game();
    const slots = game.slots.bind(game);

    game.slots = async (...args: Parameters<Eyes["slots"]>) => {
        const view = await (slots as Eyes["slots"])(...args);

        if (args[2] === 4) {
            view.icon = {
                id: "TURN", score: 1, tp: 0, ret: 0,
                sequence: game.look()!.sequence, at: game.clock.now(), cell: 4
            };
        }

        return view;
    };

    const result = await game.cycle().run();
    assert.equal(result.ok, false);
    assert.match(result.message, /턴 언데드 그림이에요.*장비교환/);
    assert.equal(game.count("F9"), 0);
    assert.equal(game.count("F6"), 0);
});

for (const missing of ["화면", "HP"]) {
    test("PC 시작 때 " + missing + " 없으면 복구 입력 없음", async () => {
        const { game, cycle } = unknown_start();
        if (missing === "화면") game.disconnected = true;
        else game.r.hp = null;
        // 영상 연결 종료는 확장이 감지해 사이클을 정지시킨다.
        if (missing === "화면") {
            game.on_tick = () => { if (game.clock.time >= 3000) cycle.stop(); };
        }
        const result = await cycle.run();
        assert.equal(result.ok, false);
        assert.match(result.message, missing === "화면" ? /정지/ : /HP를 계속 읽지/);
        assert.deepEqual(game.names(), []);
    });
}

test("귀환 실패 후 탈출 오류에도 오렌은 한 번만 시도", async () => {
    const game = new FakeGame();
    game.normal();
    const cycle = game.cycle();
    let calls = 0;
    cycle["_escape_before_talk"] = async () => { throw new SlotFailure("순간이동"); };
    cycle["shop"].to_oren = async () => {
        assert.ok(cycle["homing"] && cycle["shopping"]);
        calls++;
        return true;
    };
    assert.match(await cycle["_rescue"]("HP 위험"), /HP 위험.*\n그 뒤 말하는 두루마리/);
    assert.equal(await cycle["_rescue"]("원인"), "원인");
    assert.equal(calls, 1);
});

test("귀환 후 두루마리 오류는 원인 유지, 입력 차단은 전달", async () => {
    for (const error of [new SlotFailure("칸"), new Error("오류"), new InputBlocked("차단")]) {
        const game = new FakeGame();
        game.normal();
        const cycle = game.cycle();
        cycle["shop"].to_oren = async () => { throw error; };
        const result = cycle["_rescue"]("원인");
        if (error instanceof InputBlocked) await assert.rejects(result, /차단/);
        else assert.equal(await result, "원인");
    }
});

test("귀환 후 두 번째 화면이 없거나 안전하거나 HP가 낮으면 입력 금지", async () => {
    for (const change of [null, { ats: true }, { zone: "SAFE" }, { town_combat: true },
        { place: "OREN" }, { place: "INN" }, { hp: null }, { hp: 3 }]) {
        const game = new FakeGame();
        game.normal();
        const cycle = game.cycle();
        if (!change) game.stale = true;
        else game.on_tick = () => { Object.assign(game.r, change); };
        assert.equal(await cycle["_rescue"]("원인"), "원인");
        assert.equal(cycle["rescue_used"], false);
        assert.deepEqual(game.names(), []);
    }
});

test("예약 귀환 5회 실패 뒤 오렌에 가도 실패 원인과 예약 시각 유지", async () => {
    const game = new FakeGame();
    game.normal();
    const cycle = game.cycle();
    cycle["slots"].read_view = async () => null;
    cycle["shop"].to_oren = async () => true;
    const result = await cycle["_scheduled_return"]();
    assert.equal(result.ok, false);
    assert.match(result.message, /예약 귀환 실패.*\n그 뒤 말하는 두루마리/);
    assert.equal(result.scheduled_at, cycle["settings"].stop_at);
});

test("ATS 위험은 다른 두 판독이 필요하고 마을, 여관, ATS 켜짐에서 해제", () => {
    const game = new FakeGame();
    game.normal();
    for (const safe of [{ place: "OREN" }, { place: "INN" }, { ats: true },
        { zone: "SAFE" }, { town_combat: true }]) {
        const warning = new AtsWarning();
        warning.observe(game.look());
        warning.observe(game.look());
        assert.equal(warning.danger, false);
        game.advance();
        warning.observe(game.look());
        assert.equal(warning.danger, true);
        game.advance();
        warning.observe(Object.assign({ ...game.r }, safe));
        assert.equal(warning.danger, false);
    }
});

for (const route of ["move", "frozen"]) {
    test(route + " 귀환 칸 오류도 공통 오렌 복구 뒤 정지", async () => {
        const game = new FakeGame();
        game.normal();
        const cycle = game.cycle();
        cycle["_slot"] = async () => { throw new SlotFailure("귀환 칸 확인 실패"); };
        cycle["shop"].to_oren = async () => true;

        if (route === "move") {
            cycle["phase"] = "GO";
            cycle["moving_hp"] = 100;
            game.r.hp = 10;
        } else {
            cycle["_start_guard"]();
            cycle["unchanged"] = 1;
            cycle["scenes"] = [{
                ...game.r, at: -4000, sequence: 0, thumb: await game.thumb()
            }];
        }
        const watch = route === "move" ? cycle["_watch_zone"](game.r)
            : cycle["_watch_scenes"](game.r);
        const request = await watch.catch((error) => error);
        assert.equal(request.route, route);
        await assert.rejects(cycle["_resolve_request"](request),
            /귀환 칸 확인 실패\n그 뒤 말하는 두루마리/);
        assert.equal(cycle["rescue_used"], true);
    });
}

test("시작 두루마리 칸 준비 중 ATS가 켜지면 사냥 분기로 복귀", async () => {
    const { game, cycle } = unknown_start();
    cycle["slots"].talk = async () => {
        game.r.ats = true;
        game.advance();
    };
    cycle["slots"].field_start = async () => {};
    assert.equal(await cycle["_start"](), "HUNT");
    assert.deepEqual(game.names(), ["Escape", "Escape", "Escape", "Escape"]);
});

test("두루마리 목록이 열린 채 COMBAT을 읽으면 목록을 닫고 사냥한다", async () => {
    const { game, cycle } = unknown_start();
    cycle["slots"].talk = async () => {
        game.dialog = "bookmark";
        game.r.zone = "COMBAT";
        game.r.zone_seen = true;
        game.advance();
    };
    cycle["slots"].field_start = async () => {
        assert.equal(game.dialog, "none");
    };
    assert.equal(await cycle["_start"](), "HUNT");
    assert.equal(game.dialog, "none");
});

test("시작 복구 중 입력 차단은 귀환을 시도하지 않는다", async () => {
    const { game, cycle } = unknown_start();
    cycle["shop"].to_oren = async () => { throw new InputBlocked("입력 차단"); };
    await assert.rejects(cycle["_start"](), InputBlocked);
    assert.deepEqual(game.names(), ["Escape", "Escape"]);
});

test("귀환 실패 때 인증과 설정 오류, 정지, ATS 켜짐, 키 없음은 복구 금지", async () => {
    for (const mode of ["인증", "설정", "정지", "ATS", "키 없음"]) {
        const game = new FakeGame();
        game.normal();
        const cycle = game.cycle(mode === "설정" ? { route: "PC", talk: NONE } : {});
        if (mode === "인증") cycle["events"] = { can_run: () => "인증 실패" };
        if (mode === "설정") cycle["settings"].talk = "F8";
        if (mode === "정지") cycle.stop();
        if (mode === "ATS") game.r.ats = true;
        if (mode === "키 없음") cycle["settings"].talk = NONE;
        if (mode === "정지") await assert.rejects(cycle["_rescue"]("원인"), /정지/);
        else assert.equal(await cycle["_rescue"]("원인"), "원인");
        assert.equal(cycle["rescue_used"], false);
        assert.deepEqual(game.names(), []);
    }
});

test("PC 시작 위치가 노멀존이거나 HP가 3 이하면 복구하지 않는다", async () => {
    for (const normal of [true, false]) {
        const { game, cycle } = unknown_start();
        if (normal) game.normal();
        else game.r.hp = 3;
        const result = await cycle.run();
        assert.equal(result.ok, false);
        assert.equal(game.count("F8") + game.count("F12"), 0);
        if (normal) assert.deepEqual(game.names(), []);
    }
});

test("귀환 실패 후 칸 준비 중 ATS가 켜지면 두루마리를 누르지 않는다", async () => {
    const game = new FakeGame();
    game.normal();
    const cycle = game.cycle();
    cycle["slots"].talk = async () => {
        game.r.ats = true;
        game.advance();
    };
    assert.equal(await cycle["_rescue"]("원인"), "원인");
    assert.equal(cycle["rescue_used"], true);
    assert.deepEqual(game.names(), []);
});

test("시작 복구 중 HP 위험으로 요청한 귀환은 빈 칸으로 처리하지 않는다", async () => {
    const { cycle, game } = unknown_start();
    cycle["shop"].to_oren = async () => {
        for (let i = 0; i < 5; i++) {
            game.r.hp = 12;
            await game.clock.wait(50);
            await cycle["_read"]();
        }
        return true;
    };
    await assert.rejects(cycle["_start"](), (error: unknown) =>
        error instanceof Error && "route" in error && error.route === "urgent");
    assert.equal(game.count("F12"), 0);
});

for (const gap of [300, 500, 1000]) {
    test(`턴 언데드 키 주기 ${gap}ms와 MP 부족 확인 간격`, async () => {
        const game = new FakeGame();
        game.drain = false;
        Object.assign(game, { ats_sample: async () => ({ cooldown: false, exp: null, light: [] }) });
        let count = 0;
        game.on_input = (g, name) => {
            if (name === "F5" && ++count === 5) g.r.mp = 5;
        };
        const result = await game.cycle({ undead_on: true, undead_spin_ms: gap }).run();
        assert.ok(result.ok, result.message);
        const keys = game.inputs.filter(i => i.name === "F5").map(i => i.at);
        assert.equal(keys.length, 5);
        assert.deepEqual(keys.slice(1).map((at, i) => at - keys[i]!), Array(4).fill(gap));
        assert.ok(game.inputs.find(i => i.name === "F10")!.at - keys[4]! >= 240);
    });
}

test("0.3초 간격으로 키를 누른 뒤 HP 급락 시 클릭보다 귀환이 먼저다", async () => {
    const game = new FakeGame();
    game.drain = false;
    game.on_input = (g, name) => {
        if (name === "F5") g.r.hp = 15;
    };
    await game.cycle({ undead_on: true, undead_spin_ms: 300, urgent_resume: false }).run();
    assert.ok(game.names().includes("F5"));
    assert.ok(game.names().includes("F10"));
    assert.ok(!game.names().includes("클릭(720,315)×1"));
});

test("입장 ATS 확인 화면에서 첫 텔까지 판독 지연 포함 500ms 이내", async () => {
    const times: number[] = [];
    for (const delay of [55, 75, 95, 115, 135]) {
        const game = new FakeGame();
        game.field();
        game.r.ats = game.r.ats_time = false;
        const cycle = game.cycle();
        let seen = -1;
        game.on_tick = g => {
            if (g.r.ats && seen < 0) seen = g.r.at;
        };
        for (const method of ["slots", "thumb", "find"] as const) {
            const original = game[method].bind(game);
            Object.assign(game, { [method]: async (...args: never[]) => {
                for (let left = delay; left > 0; left -= 50) {
                    await game.clock.wait(Math.min(left, 50));
                }
                return Reflect.apply(original, game, args);
            } });
        }
        await cycle["_entry_ats"]([]);
        assert.ok(seen >= 0 && game.first_tele !== null);
        times.push(game.first_tele - seen);
    }
    console.log("첫 텔(ms)", times);
    assert.ok(Math.max(...times) <= 500);
});

test("고기 끄면 판독과 입력이 그대로다", async () => {
    const a = new FakeGame(), b = new FakeGame();
    Object.assign(b, { meat: () => assert.fail("꺼진 판독") });
    await a.cycle().run();
    await b.cycle({ eat_meat: false }).run();
    assert.deepEqual(b.inputs, a.inputs);
});

test("사망 후 재개해 출발 전에 배고픔 두 화면을 확인한다", async () => {
    const game = new FakeGame();
    let calls = 0;
    game.r.hp = 0;
    game.death = true;
    const click = game.click.bind(game);
    game.click = async (p, n) => {
        if (!game.death) return click(p, n);
        game.death = false;
        game.r.hp = 100;
        game.safe(true);
    };
    Object.assign(game, { meat: async () => {
        assert.equal(game.death, false);
        assert.equal(game.count("F6"), 0);
        return { sequence: ++calls, pct: 100 };
    } });
    const result = await game.cycle({ death_resume: true, death_wait_min: 0, eat_meat: true }).run();
    assert.equal(result.ok, true, result.message);
    assert.equal(calls, 2);
});

for (const zone of ["NORMAL", "SAFE"] as const) {
    test(zone+"에서 ATS와 남은시간이 보여도 첫 텔 금지", async () => {
        const game = new FakeGame();
        game.field();
        game.r.zone = zone;
        const cycle = game.cycle();
        await cycle["_first_tele"](game.r);
        assert.equal(game.count("F11"), 0);
    });
}

test("일시적으로 HP를 못 읽으면 새 화면에서 장비보다 먼저 첫 텔", async () => {
    const game = new FakeGame();
    game.field();
    game.on_tick = g => { g.r.hp = g.clock.now() < 350 ? null : 100; };
    const cycle = game.cycle();
    await cycle["_entry_ats"]([]);
    await cycle["_first_tele"](game.r);
    assert.equal(game.count("F11"), 1);
    assert.equal(game.first_tele, 350);
    assert.ok(game.reports.some(s => s.includes("재시도")));
    assert.equal(game.count("F9"), 0);
});

test("이용시간 초과 표시가 첫 텔보다 우선한다", async () => {
    const game = new FakeGame();
    game.field();
    game.expired = true;
    await assert.rejects(game.cycle()["_entry_ats"]([]), e => e.route === "time");
    assert.equal(game.count("F11"), 0);
});

test("입장 직후 HP 위험 귀환이 첫 텔보다 우선한다", async () => {
    const game = new FakeGame();
    game.field();
    game.r.hp = 10;
    const cycle = game.cycle();
    cycle["_start_guard"]();
    await assert.rejects(cycle["_entry_ats"]([]), e => e.route === "urgent");
    assert.equal(game.count("F11"), 0);
});

test("텔 미설정이면 입장 때 텔 탭과 키 입력 없음", async () => {
    const game = new FakeGame();
    game.field();
    const cycle = game.cycle({ tele: NONE, buy_tele: false });
    await cycle["_entry_ats"]([]);
    assert.deepEqual(game.names(), []);
});

test("첫 텔이 계속 막히면 2초 후 재시도를 끝낸다", async () => {
    const game = new FakeGame();
    game.field();
    game.r.hp = null;
    const cycle = game.cycle();
    await cycle["_first_tele"](game.r);
    assert.equal(game.count("F11"), 0);
    assert.ok(game.clock.now() <= 2025);
});

test("안전존 밖에서는 고기 판독과 구매를 하지 않는다", async () => {
    for (const zone of ["NORMAL", "COMBAT", "UNKNOWN"] as const) {
        const game = new FakeGame();
        game.r.zone = zone;
        Object.assign(game, { meat: () => assert.fail("안전존 밖") });
        await game.cycle({ eat_meat: true })["_eat_meat"]();
        assert.deepEqual(game.names(), []);
    }
});

test("전투존이 직접 보이면 남은시간 글자를 기다리지 않고 첫 텔", async () => {
    const game = new FakeGame();
    game.field();
    game.on_tick = g => { g.r.ats_time = false; };
    game.r.ats_time = false;
    await game.cycle()["_entry_ats"]([]);
    assert.equal(game.count("F11"), 1);
    assert.ok(game.first_tele !== null && game.first_tele <= 500);
});

test("존을 모르면 남은시간이 보일 때까지 첫 텔을 누르지 않는다", async () => {
    const game = new FakeGame();
    game.field();
    game.r.zone = "UNKNOWN";
    game.r.ats_time = false;
    await game.cycle()["_first_tele"](game.r);
    assert.equal(game.count("F11"), 0);
});

test("획득 판독 실패는 사냥을 계속하고 이름만 보인 안내는 한 번만 남긴다", async () => {
    const game = new FakeGame();
    let reads = 0;
    Object.assign(game, { pickup: async () => {
        if (++reads === 1) throw new Error("읽기 실패");
        return { nalppa: 0, mamul: 0, strange: true };
    } });
    game.drain = false;
    game.on_tick = g => { if (reads >= 3) g.drain = true; };
    const result = await game.cycle().run();
    assert.equal(result.ok, true, result.message);
    assert.ok(reads >= 3);
    assert.equal(game.reports.filter(s => s.includes("‘획득’")).length, 1);
});

// 요정 단축키 그림까지 읽는 가짜 게임
function elf_game(arrow_id = "ARROW"): FakeGame {
    const game = new FakeGame();
    const slots = game.slots.bind(game);
    const pictures: Record<number, string> = { 0: "SOUL", 3: "HEAL", 10: arrow_id, 18: arrow_id };

    game.drain = false;
    game.inventory[1][0] = "none";
    game.inventory[1][3] = "none";
    game.inventory[3][2] = 1000;

    game.slots = async (timeout?: number, _spell?: number, cell?: number) => {
        const view = await slots(timeout);

        if (cell !== undefined && pictures[cell]) {
            view.icon = {
                id: pictures[cell]!, score: 1, tp: 0, ret: 0,
                sequence: game.look()!.sequence, at: game.clock.now(), cell
            };
        }

        return view;
    };

    return game;
}

// 말하는 두루마리로 오렌에 가는 것까지 흉내 낸다.
function elf_cycle(game: FakeGame, settings: object = {}, oren = true) {
    const cycle = game.cycle({ ...ELF, ...settings });
    const shop = (cycle as unknown as { shop: {
        near_bius: boolean;
        to_oren(): Promise<boolean>;
    } }).shop;

    shop.to_oren = async () => {
        game.inputs.push({ name: "OREN", at: game.clock.now(), zone: game.r.zone } as InputRecord);

        if (oren) {
            game.safe(false);
            game.r.place = "OREN";
            shop.near_bius = true;
        }

        return oren;
    };

    return cycle;
}

const ELF = {
    product: "ats" as const,
    undead: "없음",
    soul_on: true, soul: "F5", heal: "F8", soul_low: 5,
    arrow_on: true, arrow: "F7", arrow_tab: "F3" as const, arrow_idle_sec: 60,
    scroll: "F6", tele_tab: "F2" as const, talk: "F8", home_min: 5, scroll_min: 1,
    buy_arrow: false, refill_on: false, sell_nalppa: false, death_resume: true,
    debuff_on: false, dmg_on: false, party_on: false, buy_red: false
};

test("ATS 매니저는 소울과 힐을 쓰고 화살이 부족하면 화살 칸을 누르지 않고 귀환한다", async () => {
    const game = elf_game();

    game.on_tick = (g) => {
        if (g.first_tele !== null && g.r.zone === "COMBAT") {
            g.r.mp = 45;

            if (g.clock.now() - g.first_tele >= 8500) {
                g.inventory[3][2] = 290;
            }
        }
    };

    const result = await elf_cycle(game).run();
    assert.match(result.message, /화살.*귀환/);
    assert.ok(game.count("F5") >= 1);
    // 힐은 나에게 쓰도록 늘 두 번씩 이어서 누른다.
    const heals = game.inputs.filter((i) => i.zone === "COMBAT" && i.name === "F8").length;
    assert.ok(heals >= 4 && heals % 2 === 0, String(heals));
    assert.equal(game.inputs.filter((i) => i.zone === "COMBAT" && i.name === "F7").length, 0);
    assert.equal(game.r.zone, "SAFE");
});

test("화살이 줄지 않으면 텔레포트하고 줄고 있으면 머문다", async () => {
    for (const shooting of [true, false]) {
        const game = elf_game();
        let arrows = 5000;
        game.inventory[2][2] = arrows;

        game.on_tick = (g) => {
            if (g.first_tele !== null && g.r.zone === "COMBAT") {
                g.r.mp = 100;

                if (shooting) {
                    g.inventory[2][2] = --arrows;
                }

                if (g.clock.now() - g.first_tele >= 40_000) {
                    g.inventory[2][2] = 290;
                }
            }
        };

        await elf_cycle(game, { soul_on: false, heal_on: false, arrow_tab: "F2", arrow_idle_sec: 7 }).run();
        const moves = game.inputs.filter((i) => i.name === "F11" && i.zone === "COMBAT").length;
        assert.ok(shooting ? moves === 2 : moves >= 4, `${shooting} ${moves}`);
    }
});

test("다른 탭의 화살은 드물게 보고 바로 순간이동 탭으로 돌아온다", async () => {
    for (const unread of [false, true]) {
        const game = elf_game();

        game.on_tick = (g) => {
            if (g.first_tele === null || g.r.zone !== "COMBAT") return;
            g.r.mp = 100;
            if (unread) g.inventory[3][2] = null;
            if (g.clock.now() - g.first_tele >= 100_000) g.r.hp = 20;
        };

        await elf_cycle(game, { soul_on: false, heal_on: false, arrow_idle_sec: 5, death_resume: false, urgent_resume: false }).run();
        const field = game.inputs.filter((i) => i.zone === "COMBAT").map((i) => i.name);
        const looks = field.filter((name) => name === "F3").length;

        assert.ok(looks >= 3 && looks <= 9, `${unread} ${looks}`);
        field.forEach((name, n) => {
            if (name === "F3") assert.equal(field[n + 1], "F2", field.join(" "));
        });
        // 화살이 다른 탭에 있으면 안 줄어 보여도 순간이동하지 않는다.
        assert.ok(field.filter((name) => name === "F11").length <= 2, field.join(" "));
    }
});

test("ATS 매니저는 사냥 중 꺼진 ATS를 다시 누르지 않고 화살을 확인한 뒤 귀환한다", async () => {
    for (const shooting of [false, true]) {
        const game = elf_game();
        let arrows = 5000;
        let off = false;

        game.on_tick = (g) => {
            if (g.first_tele === null || g.r.zone !== "COMBAT") return;
            g.r.mp = 100;
            const time = g.clock.now() - g.first_tele;
            if (shooting) g.inventory[3][2] = --arrows;
            if (time >= 10_000) { off = true; g.r.ats = false; }
            if (time >= 60_000) g.r.hp = 20;
        };

        const result = await elf_cycle(game, {
            soul_on: false, heal_on: false, arrow_idle_sec: 0,
            death_resume: false, urgent_resume: false, trouble_resume: false, turns: 3
        }).run();
        const field = game.inputs.filter((i) => i.zone === "COMBAT").map((i) => i.name);

        assert.equal(off, true);
        // 켜기 한 번뿐이다. 잘못 누르면 켜진 ATS가 꺼진다.
        assert.ok(field.filter((name) => name === "Alt+G").length <= 1, field.join(" "));
        if (shooting) assert.match(result.message, /HP/);
        else assert.match(result.message, /ATS가 꺼졌어요.*귀환하고 멈췄어요/);
    }
});

test("ATS 매니저를 사냥터에서 사냥 중에 시작하면 텔레포트 없이 이어서 사냥한다", async () => {
    const game = elf_game();
    game.r.zone = "COMBAT";
    game.r.ats = true;
    game.r.mp = 100;
    game.r.hp = 100;
    let end = 0;

    game.on_tick = (g) => {
        end ||= g.clock.now() + 15_000;
        if (g.clock.now() >= end) g.r.hp = 20;
    };

    await elf_cycle(game, {
        soul_on: false, heal_on: false, arrow_idle_sec: 0,
        death_resume: false, urgent_resume: false, trouble_resume: false
    }).run();

    const field = game.inputs.filter((i) => i.zone === "COMBAT").map((i) => i.name);
    assert.ok(field.includes("F12"), field.join(" "));
    assert.equal(field.filter((name) => name === "F11").length, 0, field.join(" "));
});

test("ATS 매니저 단축키 그림이 다르면 출발 전에 멈춘다", async () => {
    const game = elf_game("RET");
    const result = await elf_cycle(game).run();
    assert.equal(result.ok, false);
    assert.match(result.message, /F3 탭 F7 그림이 귀환 주문서/);
    for (const key of ["F5", "F7", "F8", "F6", "F12", "Alt+G"]) assert.equal(game.count(key), 0);
});

test("ATS 매니저는 여관 대신 오렌에서 준비하고 사냥 뒤에도 오렌으로 돌아온다", async () => {
    const game = elf_game();
    game.clock.limit = 900_000;

    game.on_tick = (g) => {
        if (g.r.zone === "COMBAT") {
            g.r.mp = 0;
        }
    };

    const started = game.clock.now();
    const result = await elf_cycle(game, {
        turns: 2, loop_on: true, loop_min: 1, mp_return: 0, mp_full: 90, rest_max_min: 3
    }).run();
    const names = game.inputs.map((item) => item.name);

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 2);
    assert.equal(game.count("F10"), 0);
    assert.equal(game.count("OREN"), 3);
    assert.ok(names.indexOf("OREN") < names.indexOf("F6"));
    // MP가 0이어도 정한 시간까지 사냥한다.
    assert.ok(game.clock.now() - started >= 120_000);
});

test("ATS 매니저는 위험하면 귀환 주문서를 먼저 쓰고 오렌으로 간다", async () => {
    const game = elf_game();
    let hit = false;

    game.on_tick = (g) => {
        if (!hit && g.first_tele !== null && g.r.zone === "COMBAT") {
            hit = true;
            g.r.hp = 20;
        }
    };

    await elf_cycle(game, { turns: 1 }).run();
    const names = game.inputs.map((item) => item.name);
    const at = names.lastIndexOf("F12");
    assert.ok(at > 0);
    assert.ok(names.indexOf("OREN", at) > at);
    assert.equal(game.count("F10"), 0);
});

test("ATS 매니저는 마을에서 소울과 힐을 번갈아 써서 회복하고 출발한다", async () => {
    const game = elf_game();
    game.field();
    game.r.zone = "SAFE";
    game.r.hp = 60;
    game.r.mp = 60;
    let seen = 0;

    game.on_tick = (g) => {
        for (; seen < g.inputs.length; seen++) {
            const name = g.inputs[seen]!.name;
            if (name === "F5") { g.r.hp! -= 9; g.r.mp! += 5; }
            if (name === "F8") { g.r.hp! = Math.min(100, g.r.hp! + 5); g.r.mp! -= 1; }
        }
    };

    await game.cycle({ ...ELF, refill_on: true, mp_full: 90 })["_refill"](true);
    assert.ok(game.count("F5") >= 3 && game.count("F8") >= 4);
    assert.ok(game.r.hp === 100 && game.r.mp! >= 90, `${game.r.hp} ${game.r.mp}`);
});

test("ATS 매니저가 오렌에 못 가면 여관열쇠를 쓰지 않고 멈춘다", async () => {
    const game = elf_game();
    const result = await elf_cycle(game, {}, false).run();
    assert.equal(result.ok, false);
    assert.match(result.message, /오렌에 가지 못했어요/);
    assert.equal(game.count("F10"), 0);
    assert.equal(game.count("F6"), 0);
});

test("말하는 두루마리 칸이 다른 물건이면 한 번도 누르지 않고 멈춘다", async () => {
    for (const product of ["ats", "turn"] as const) {
        const game = elf_game();
        const slots = game.slots.bind(game);

        game.clock.limit = 900_000;
        game.r.place = "OREN";
        game.inn_available = false;
        game.slots = async (...args: Parameters<typeof slots>) => {
            const view = await slots(...args);
            const cell = (args as unknown[])[2];

            if (cell === 11) {
                view.icon = {
                    id: "WAFER", score: 1, tp: 0, ret: 0,
                    sequence: game.look()!.sequence, at: game.clock.now(), cell: 11
                };
            }

            return view;
        };

        const cycle = game.cycle(product === "ats" ? { ...ELF, talk: "F8", talk_tab: "F2" }
            : { talk: "F8", talk_tab: "F2" });
        const result = await cycle.run();
        assert.equal(result.ok, false);
        assert.match(result.message, /F2 탭 F8 그림이 말하는 두루마리가 아니에요/, product);
        assert.equal(game.count("F8"), 0);
    }
});

function elf_hunt(settings: object, on: (game: FakeGame, seen: { debuff: boolean; damage: number }) => void) {
    const game = elf_game();
    const seen = { debuff: false, damage: 0, inventory: false, events: [] as string[] };
    const find = game.find.bind(game);
    const press = game.press.bind(game);

    game.clock.limit = 1_800_000;
    game.find = async (name) => name === "inv_close"
        ? seen.inventory ? [{ left: 1030, top: 10, x: 1040, y: 20, width: 20, height: 20, score: 1, yellow: false }] : []
        : find(name);
    game.press = async (key) => {
        if (key === "Tab") seen.inventory = !seen.inventory;
        return press(key);
    };
    Object.assign(game, {
        debuffs: async () => seen.debuff ? ["silence"] : [],
        damage: async () => seen.inventory && seen.damage > 0
            ? { label: true, value: seen.damage } : { label: false, value: null }
    });
    game.on_tick = (g) => on(g, seen);
    const cycle = elf_cycle(game, { mp_return: 0, mp_full: 90, loop_on: true, loop_min: 3, turns: 2, ...settings });
    return { game, seen, cycle };
}

test("ATS 매니저는 디버프에 걸리면 귀환하고 풀린 뒤에 다시 출발한다", async () => {
    let first = true;
    let home_at = 0;
    const { game, cycle } = elf_hunt({ debuff_on: true }, (g, seen) => {
        if (first && g.r.zone === "COMBAT" && g.first_tele !== null) { first = false; seen.debuff = true; }
        if (seen.debuff && g.r.zone === "SAFE") {
            home_at ||= g.clock.now();
            if (g.clock.now() - home_at > 20_000) seen.debuff = false;
        }
    });
    const result = await cycle.run();
    assert.equal(result.ok, true, result.message);
    assert.ok(game.reports.some((row) => /사일런스 걸림 → 바로 귀환/.test(row)));
    assert.ok(home_at > 0);
    // 디버프가 남은 동안에는 축순을 쓰지 않는다.
    assert.equal(game.inputs.filter((row) => row.name === "F6"
        && row.at > home_at && row.at < home_at + 20_000).length, 0);
});

test("디버프가 리무브로 풀리면 귀환하지 않고 계속 사냥한다", async () => {
    let first = true;
    const { game, cycle } = elf_hunt({
        debuff_on: true, debuff_mode: 1, remove: "F9", remove_tab: "F1", turns: 1, loop_min: 1
    }, (g, seen) => {
        if (first && g.r.zone === "COMBAT" && g.first_tele !== null) { first = false; seen.debuff = true; }
        if (g.inputs.filter((row) => row.name === "F9").length >= 2) seen.debuff = false;
    });
    const result = await cycle.run();
    assert.equal(result.ok, true, result.message);
    assert.ok(game.reports.some((row) => /디버프 풀림 → 사냥 계속/.test(row)), game.reports.join("\n"));
    assert.equal(game.reports.some((row) => /바로 귀환|안 풀림/.test(row)), false);
    assert.equal(game.count("F9"), 2);
});

test("디버프가 마을에서 안 풀리면 정한 시간 뒤 멈춘다", async () => {
    const { cycle } = elf_hunt({ debuff_on: true, debuff_wait_min: 1 }, (g, seen) => {
        if (g.r.zone === "COMBAT" && g.first_tele !== null) seen.debuff = true;
    });
    const result = await cycle.run();
    assert.equal(result.ok, false);
    assert.match(result.message, /1분이 지나도 디버프\(사일런스\)가 안 풀려요/);
});

test("무기가 손상되면 귀환하고 숫돌 키가 없으면 출발하지 않는다", async () => {
    const { game, cycle } = elf_hunt({ dmg_on: true, whet: "없음" }, (_g, seen) => { seen.damage = 2; });
    const result = await cycle.run();
    assert.equal(result.ok, false);
    assert.match(result.message, /숫돌 키가 '안 씀'/);
    assert.ok(game.reports.some((row) => /무기 손상도 2 → 귀환해서 수리/.test(row)));
    assert.equal(game.count("F6"), 1);
});

test("사냥 최대 시간이 지나면 귀환하고 멈춘다", async () => {
    const { game, cycle } = elf_hunt({ hunt_max_min: 5, loop_min: 2, turns: 0 }, () => {});
    const result = await cycle.run();
    assert.equal(result.ok, false);
    assert.match(result.message, /사냥 5분이 지났어요/);
    // 2분씩 두 번 돌아온 뒤 세 번째 사냥에서 멈춘다.
    assert.equal(game.count("F6"), 3);
});

const READ_FAIL = "화면 판독 응답이 올바르지 않습니다. (lines)";

for (const elf of [false, true]) {
    const label = elf ? "ATS 매니저" : "턴사냥";
    const make = (game: FakeGame, settings: object) => elf
        ? elf_cycle(game, settings) : game.cycle(settings);
    const start = () => elf ? elf_game() : new FakeGame();

    test(`${label}: 입장 중 판독이 한 번 실패하면 귀환하고 다시 입장한다`, async () => {
        const game = start();
        const lines = game.lines.bind(game);
        let failed = 0;

        game.lines = async () => {
            if (game.dialog === "portal" && failed === 0) {
                failed++;
                throw new Error(READ_FAIL);
            }

            return lines();
        };

        game.clock.limit = 900_000;
        const result = await make(game, {
            turns: 1, place: 2, ...(elf ? { loop_on: true, loop_min: 1, mp_return: 0 } : {})
        }).run();

        assert.equal(result.ok, true, result.message);
        assert.equal(failed, 1);
        assert.ok(game.count("F12") >= 1);
    });

    test(`${label}: 입장 중 판독이 계속 실패하면 마을로 돌아와 멈춘다`, async () => {
        const game = start();
        game.clock.limit = 1_800_000;
        game.lines = async () => {
            if (game.dialog === "portal") throw new Error(READ_FAIL);
            return [];
        };

        const result = await make(game, { turns: 1, place: 2 }).run();

        assert.equal(result.ok, false);
        assert.match(result.message, /입장에 3번 실패/);
        assert.equal(game.r.zone, "SAFE");
        assert.ok(game.count("F12") >= 6);
    });

    test(`${label}: 사냥 중 뜻밖의 오류가 나면 귀환부터 하고 멈춘다`, async () => {
        const game = start();
        const thumb = game.thumb.bind(game);
        game.thumb = async () => {
            if (game.first_tele !== null && game.r.zone === "COMBAT") throw new Error(READ_FAIL);
            return thumb();
        };

        const result = await make(game, { turns: 1 }).run();

        assert.equal(result.ok, false);
        assert.match(result.message, /올바르지.*귀환하고/s);
        assert.equal(game.r.zone, "SAFE");
        assert.ok(game.count("F12") >= 1);
    });

    test(`${label}: 사냥 화면 판독이 모두 죽어도 확인해 둔 귀환 자리를 누른다`, async () => {
        const game = start();
        const dead = () => game.first_tele !== null && game.r.zone === "COMBAT";
        const slots = game.slots.bind(game);
        const thumb = game.thumb.bind(game);
        const find = game.find.bind(game);
        game.slots = async (...args: Parameters<Eyes["slots"]>) => {
            if (dead()) throw new Error("화면 판독 응답이 3초를 넘었습니다.");
            return (slots as Eyes["slots"])(...args);
        };
        game.thumb = async () => {
            if (dead()) throw new Error(READ_FAIL);
            return thumb();
        };
        game.find = async (name) => {
            if (dead()) throw new Error(READ_FAIL);
            return find(name);
        };

        const result = await make(game, { turns: 1 }).run();

        assert.equal(result.ok, false);
        assert.match(result.message, /귀환하고/);
        assert.equal(game.r.zone, "SAFE");
        assert.equal(game.count("F12"), 1);
    });

    test(`${label}: 귀환이 안 되면 정한 횟수만 누르고 위치를 확인하라고 한다`, async () => {
        const game = start();
        game.home_available = false;
        game.inn_available = false;
        const thumb = game.thumb.bind(game);
        game.thumb = async () => {
            if (game.first_tele !== null) throw new Error(READ_FAIL);
            return thumb();
        };

        const result = await make(game, { turns: 1 }).run();

        assert.equal(result.ok, false);
        assert.match(result.message, /귀환을 확인하지 못했어요/);
        assert.ok(game.count("F12") >= 1 && game.count("F12") <= 12, `${game.count("F12")}`);
    });

    test(`${label}: 판독 오류 때 마을 안 전투존이면 그대로 두지 않고 귀환한다`, async () => {
        const game = start();
        const thumb = game.thumb.bind(game);
        game.thumb = async () => {
            if (game.first_tele !== null && game.r.zone === "COMBAT") {
                Object.assign(game.r, { zone: "SAFE", town_combat: true });
                throw new Error(READ_FAIL);
            }
            return thumb();
        };

        const result = await make(game, { turns: 1 }).run();

        assert.match(result.message, /올바르지/);
        assert.ok(game.count("F12") >= 1);
    });

    test(`${label}: 오류가 난 순간 사용자가 멈추면 귀환 키를 누르지 않는다`, async () => {
        const game = start();
        const thumb = game.thumb.bind(game);
        const cycle = make(game, { turns: 1 });
        game.thumb = async () => {
            if (game.first_tele !== null) {
                cycle.stop();
                throw new Error(READ_FAIL);
            }
            return thumb();
        };

        const result = await cycle.run();

        assert.equal(result.ok, false);
        assert.equal(game.count("F12"), 0);
        assert.equal(game.r.zone, "COMBAT");
    });
}

test("축순 입력부터 첫 텔까지 우선, 20초 만료와 실패 해제", async () => {
    for (const fail of [false, true]) {
        const game = new FakeGame();
        const cycle = game.cycle();
        const seen: number[] = [];
        game.on_input = (g, key) => {
            if (key === "F6") {
                seen.push(cycle.priority);
                if (fail) {
                    const at = g.clock.time;
                    g.clock.time += 19999;
                    seen.push(cycle.priority);
                    g.clock.time++;
                    seen.push(cycle.priority);
                    g.clock.time = at;
                    throw new Error("축순 실패");
                }
            }
            if (key === "F11") seen.push(cycle.priority);
        };
        await cycle.run();
        assert.deepEqual(seen, fail ? [1, 1, 3] : [1, 1]);
        assert.equal(cycle.priority, 3);
        assert.equal(game.reports.filter(s => /포탈 이동 .*목록 .*도착 .*대화창 .*층 선택 .*입장 .*첫 텔/.test(s)).length, fail ? 0 : 1);
    }
});

test("전투 중 늦은 슬롯 답은 한 번만 요청하고 진짜 안 보이면 재확인 뒤 귀환", async () => {
    for (const missing of [false, true]) {
        const game = new FakeGame();
        const original = game.slots.bind(game);
        let at = -1;
        let reads = 0;
        game.slots = async timeout => {
            if (game.r.zone === "COMBAT" && !game.first_tele && game.tab === 2) {
                if (at < 0) at = game.clock.now();
                reads++;
                if (missing) return { tab: null, slots: Array(8).fill(null) };
                assert.equal(timeout, 3000);
                while (game.clock.now() - at < 1200) await game.clock.wait(50);
            }
            return original();
        };
        const result = await game.cycle().run();
        assert.ok(at >= 0);
        if (missing) {
            assert.match(result.message, /탭 안 보임.*귀환하고 멈췄어요/);
            assert.ok(game.inputs.some(i => i.name === "F10" && i.at - at >= 5900));
            assert.equal(game.count("F11"), 0);
        } else {
            assert.equal(result.ok, true, result.message);
            assert.equal(reads, 1);
            assert.equal(game.count("F11"), 1);
        }
    }
});

test("슬롯 재확인 도중 HP가 떨어지면 남은 5초를 기다리지 않고 귀환", async () => {
    const game = new FakeGame();
    const original = game.slots.bind(game);
    let start = -1;
    let danger = -1;
    game.slots = async timeout => {
        if (game.r.zone !== "COMBAT" || game.tab !== 2) return original(timeout);
        if (start < 0) start = game.clock.now();
        if (game.clock.now() - start >= 1100 && timeout === 3000) {
            return new Promise<SlotView>(() => {});
        }
        return { tab: null, slots: Array(8).fill(null) };
    };
    game.on_tick = g => {
        if (start >= 0 && g.clock.now() - start >= 1400 && g.r.zone === "COMBAT") {
            if (danger < 0) danger = g.clock.now();
            g.r.hp = 20;
        }
    };
    await game.cycle().run();
    assert.ok(danger >= 0);
    const home = game.inputs.find(i => i.name === "F10" && i.at >= danger);
    assert.ok(home && home.at - danger < 1000);
    assert.equal(game.count("F11"), 0);
});

test("텔을 끈 경우 입장 확인 때 우선권과 시간 기록을 끝낸다", async () => {
    const game = new FakeGame();
    const cycle = game.cycle({ tele: "없음" });
    game.on_tick = g => {
        if (g.reports.some(s => s.includes("포탈 이동 "))) cycle.stop();
    };
    await cycle.run();
    assert.equal(cycle.priority, 3);
    assert.ok(game.reports.some(s => /포탈 이동 .*입장 /.test(s) && !s.includes("첫 텔")));
    assert.equal(game.count("F11"), 0);
});
