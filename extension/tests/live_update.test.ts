import test from "node:test";
import assert from "node:assert/strict";
import { TurnCycle } from "../src/core/cycle.ts";
import type { Eyes, Look } from "../src/core/eyes.ts";
import type { TurnSettings } from "../src/core/turn_settings.ts";
import { NONE } from "../src/core/turn_settings.ts";
import { extra_eyes } from "./extra_eyes.ts";

function fixture(settings: Partial<TurnSettings> = {}) {
    const s = {
        time: 0,
        hp: 100,
        mp: 100,
        field: true,
        town: false,
        tab: 1 as 1 | 2 | 3,
        keys: [] as string[],
        done: [] as number[],
        updated: false,
        can_run: null as string | null,
        tick: () => {}
    };

    function read(): Look {
        return {
            at: s.time,
            sequence: s.time + 1,
            hp: s.hp,
            mp: s.mp,
            zone: s.field ? "COMBAT" : "SAFE",
            zone_seen: true,
            town_combat: false,
            place: s.field ? null : s.town ? "OREN" : "INN",
            other_place: false,
            ats: s.field,
            ats_time: s.field,
            black: s.field ? 0 : 0.5
        };
    }

    const eyes: Eyes = {
        ...extra_eyes,
        look: read,
        next: async () => read(),
        find: async () => [],
        portal: async () => null,
        equip: async () => 1,
        lines: async () => [],
        thumb: async () => null,
        exp: async () => ({
            level: 45,
            pct: s.field ? 10 : 11
        }),
        slots: async () => ({
            tab: s.tab,
            slots: ["none", 28, "none", "none", "none", "none", 14, 7]
        })
    };

    const cycle = new TurnCycle({
        eyes,
        settings: {
            set: NONE,
            medi: NONE,
            turns: 1,
            buy_home: false,
            buy_scroll: false,
            buy_tele: false,
            tele_magic: false,
            tele_max_sec: 0,
            tele_idle_sec: 60,
            ...settings
        },
        clock: {
            now: () => s.time,
            wait: async (ms) => {
                assert.ok(ms > 0 && ms <= 50);
                s.time += ms;
                assert.ok(s.time < 180000);
                s.tick();
            }
        },
        hands: {
            press: async (name) => {
                s.keys.push(name);

                if (name === "F1" || name === "F2" || name === "F3") {
                    s.tab = Number(name.slice(1)) as 1 | 2 | 3;
                }

                if (name === "F10" || name === "F12") {
                    s.field = false;
                    s.hp = 100;
                    s.mp = 100;
                }
            },
            click: async () => {}
        },
        report: () => {},
        events: {
            can_run: () => s.can_run,
            level: () => {},
            turn_done: ({ turn }) => {
                s.done.push(turn);
            }
        }
    });

    return { s, cycle };
}

test("세트 반전을 바꾸면 기억한 장비 번호만 서로 바꾼다", () => {
    for (const initial of [1, 2, null] as const) {
        const { cycle, s } = fixture({ set_swap: false });
        const state = cycle as unknown as {
            equipment: 1 | 2 | null;
            settings: TurnSettings;
        };

        state.equipment = initial;
        cycle.update({ set_swap: true });

        const expected = initial === null ? null : initial === 1 ? 2 : 1;

        assert.equal(state.equipment, expected);
        assert.equal(state.settings.set_swap, true);

        cycle.update({ set_swap: true });
        cycle.update({ hp_return: 60 });
        assert.equal(state.equipment, expected);

        cycle.update({ set_swap: false });
        assert.equal(state.equipment, initial);
        assert.deepEqual(s.keys, []);
    }
});

test("순간이동 방식은 출발 때 바꾸고 기존 수량 감시를 취소한다", () => {
    const { cycle } = fixture({ tele_magic: false });
    const state = cycle as unknown as {
        settings: TurnSettings;
        slots: {
            supply: {
                kind: string;
                confirm(value: number): string;
            };
            generation: number;
            watch_enabled: boolean;
            watch_busy: boolean;
            exhausted: boolean;
            after_tele(sequence: number, at: number): void;
        };
        _apply_route(): void;
    };
    const slots = state.slots;
    const original = slots.supply;

    original.confirm(10);
    slots.after_tele(1, 100);
    slots.watch_busy = true;
    slots.exhausted = true;

    const generation = slots.generation;

    cycle.update({ tele_magic: true, place: 2 });
    cycle.update({ hp_return: 60 });

    assert.equal(state.settings.tele_magic, false);
    assert.equal(state.settings.place, 0);
    assert.equal(state.settings.hp_return, 60);
    assert.equal(slots.supply, original);
    assert.equal(slots.supply.kind, "scroll");
    assert.equal(slots.watch_enabled, true);
    assert.equal(slots.generation, generation);

    state._apply_route();

    assert.equal(state.settings.tele_magic, true);
    assert.equal(state.settings.place, 2);
    assert.notEqual(slots.supply, original);
    assert.equal(slots.supply.kind, "spell");
    assert.equal(slots.watch_enabled, false);
    assert.equal(slots.watch_busy, false);
    assert.equal(slots.exhausted, false);
    assert.equal(slots.generation, generation + 1);

    const spell = slots.supply;

    cycle.update({ tele_magic: false });

    assert.equal(state.settings.tele_magic, true);
    assert.equal(slots.supply, spell);

    state._apply_route();

    assert.equal(state.settings.tele_magic, false);
    assert.notEqual(slots.supply, spell);
    assert.equal(slots.supply.kind, "unknown");
    assert.equal(slots.watch_enabled, false);
    assert.equal(slots.generation, generation + 2);
});

test("순간이동 방식이 같거나 출발 전에 되돌리면 수량 기억을 유지한다", () => {
    const { cycle } = fixture({ tele_magic: false });
    const state = cycle as unknown as {
        settings: TurnSettings;
        slots: {
            supply: {
                kind: string;
                confirm(value: number): string;
            };
            generation: number;
            watch_enabled: boolean;
            after_tele(sequence: number, at: number): void;
        };
        _apply_route(): void;
    };
    const slots = state.slots;

    slots.supply.confirm(20);
    slots.after_tele(10, 100);

    const supply = slots.supply;
    const generation = slots.generation;

    cycle.update({ tele_magic: false, hp_return: 55 });
    state._apply_route();

    assert.equal(slots.supply, supply);
    assert.equal(slots.supply.kind, "scroll");
    assert.equal(slots.generation, generation);
    assert.equal(slots.watch_enabled, true);

    cycle.update({ tele_magic: true });
    cycle.update({ tele_magic: false });
    state._apply_route();

    assert.equal(state.settings.tele_magic, false);
    assert.equal(slots.supply, supply);
    assert.equal(slots.supply.kind, "scroll");
    assert.equal(slots.generation, generation);
    assert.equal(slots.watch_enabled, true);
});

test("실행 중 파란물약 단축키와 탭은 다음 사냥까지 고정한다", () => {
    const { cycle } = fixture({
        potion: "F5",
        potion_tab: "F3",
        potion_on: true
    });
    const state = cycle as unknown as {
        settings: TurnSettings;
        _apply_route(): void;
    };

    cycle.update({
        potion: "F6",
        potion_tab: "F1",
        hp_return: 60
    });
    state._apply_route();

    assert.equal(state.settings.potion, "F5");
    assert.equal(state.settings.potion_tab, "F3");
    assert.equal(state.settings.hp_return, 60);
});

test("지난 예약은 새 사냥보다 귀환이 먼저이며 마을 확인 후 끝난다", async () => {
    const { s, cycle } = fixture({ stop_on: true, stop_at: 1, home_tab: "F3" });
    s.town = true;
    const result = await cycle.run();
    assert.equal(result.ok, true);
    assert.deepEqual(s.keys, ["F3", "F12"]);
    assert.equal(result.scheduled_at, 1);
});

test("지난 예약은 이미 마을이면 귀환을 누르지 않고 끝난다", async () => {
    const { s, cycle } = fixture({ stop_on: true, stop_at: 1, home_tab: "F3" });
    s.field = false;
    s.town = true;
    const result = await cycle.run();
    assert.equal(result.ok, true);
    assert.deepEqual(s.keys, []);
    assert.equal(result.scheduled_at, 1);
});

test("예약 종료는 안전존만 보이면 3초마다 총 다섯 번 시도 후 알린다", async () => {
    const { s, cycle } = fixture({ stop_on: true, stop_at: 1 });
    const result = await cycle.run();
    assert.equal(result.ok, false);
    assert.match(result.message, /5회/);
    assert.equal(s.keys.filter((key) => key === "F12").length, 5);
    assert.equal(s.time, 15000);
});

test("사냥 중 예약 시각이 지나면 귀환하고 재출발하지 않는다", async () => {
    const { s, cycle } = fixture();
    s.town = true;
    s.tick = () => {
        if (s.time > 1500 && !s.updated) {
            s.updated = true;
            cycle.update({ stop_on: true, stop_at: 1 });
        }
    };
    const result = await cycle.run();
    assert.equal(result.scheduled_at, 1);
    assert.equal(result.ok, true);
    assert.deepEqual(s.keys.slice(-2), ["F1", "F12"]);
});

test("예약 중 사용자가 멈추면 추가 귀환 입력을 취소한다", async () => {
    const { s, cycle } = fixture({ stop_on: true, stop_at: 1 });
    s.tick = () => { if (s.time >= 500) cycle.stop(); };
    await assert.rejects(cycle.run(), /정지/);
    assert.equal(s.keys.filter((key) => key === "F12").length, 1);
});

test("실행 중 HP 귀환 기준은 바로 바뀌고 단축키는 유지한다", async () => {
    const { s, cycle } = fixture();

    s.tick = () => {
        if (s.time > 3000 && !s.updated) {
            s.updated = true;
            s.hp = 55;

            cycle.update({
                hp_return: 60,
                inn: "F5",
                inn_tab: "F3"
            });
        }
    };

    const result = await cycle.run();

    assert.equal(result.ok, true, result.message);
    assert.equal(s.keys.includes("F10"), true);
    assert.equal(s.keys.includes("F5"), false);
    assert.deepEqual(s.done, [1]);
});

test("HP 텔레포트를 끄면 위험 기준을 지나도 추가 텔레포트가 없다", async () => {
    const { s, cycle } = fixture({
        hp_tele_on: false,
        hp_return: 30,
        tele_hp: 70
    });

    s.tick = () => {
        if (s.field && s.time >= 5000) {
            s.hp = 50;
        }

        if (s.field && s.time >= 8000) {
            s.mp = 3;
        }
    };

    const result = await cycle.run();

    assert.equal(result.ok, true, result.message);
    assert.equal(s.keys.filter((key) => key === "F11").length, 1);
    assert.deepEqual(s.done, [1]);
});

test("시작 전에 실행 불가 안내가 있으면 키를 보내지 않는다", async () => {
    const { s, cycle } = fixture();

    s.can_run = "오늘 실행할 수 있는 턴을 다 썼어요";

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.equal(result.message, s.can_run);
    assert.deepEqual(s.keys, []);
});

test("사냥 중 시간 귀환 설정을 켜면 현재 사냥 시작부터 계산한다", async () => {
    const { s, cycle } = fixture();

    s.tick = () => {
        if (!s.updated && s.time >= 10000) {
            s.updated = true;
            cycle.update({ loop_on: true, loop_min: 1 });
        }
    };

    const result = await cycle.run();

    assert.equal(result.ok, true, result.message);
    assert.ok(s.time >= 60000 && s.time < 75000);
    assert.equal(s.keys.includes("F10"), true);
    assert.deepEqual(s.done, [1]);
});
