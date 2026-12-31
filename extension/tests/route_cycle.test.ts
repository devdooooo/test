import type { Turn } from "../src/core/report.ts";
import test from "node:test";
import assert from "node:assert/strict";
import { InputBlocked } from "../src/core/guard.ts";
import { stop_why } from "../src/core/stop_why.ts";
import { SlotFailure } from "../src/core/turn_slots.ts";
import { TurnCycle } from "../src/core/cycle.ts";
import type { Eyes, Hit, ImageName, Look, SlotView } from "../src/core/eyes.ts";
import type { SlotValue } from "../src/core/slots.ts";
import type { TurnSettings } from "../src/core/turn_settings.ts";
import { NONE } from "../src/core/turn_settings.ts";
import type { Point } from "../src/core/ports.ts";
import { extra_eyes } from "./extra_eyes.ts";

function fixture(settings: Partial<TurnSettings> = {}) {
    const s = {
        time: 0,
        sequence: 1,
        stage: "inn",
        tab: 1 as 1 | 2 | 3,
        hp: 100 as number | null,
        stuck_quantity: false,
        deny_entry: false,
        lose_key: false,
        mp: 100,
        ats: false,
        talk: "none" as SlotValue,
        scroll: 28 as SlotValue,
        keeper: true,
        oracle: true,
        floor_clicks: [] as number[],
        unexpected_floor: false,
        white: false,
        stuck: false,
        normal: false,
        danger: false,
        urgent: false,
        key: true,
        home: true,
        paid: 0,
        entered: -1,
        first_tele: -1,
        keys: [] as { name: string; at: number; stage: string }[],
        logs: [] as string[]
    };

    function change(stage: string): void {
        s.stage = stage;
        s.sequence++;
    }

    function read(): Look {
        const oracle = ["oracle", "dialog", "floor"].includes(s.stage);
        const field = s.stage === "field";
        const normal = s.stage === "normal";

        return {
            at: s.time,
            sequence: s.sequence,
            hp: s.hp,
            mp: s.mp,
            zone: normal ? "NORMAL" : oracle || field ? "COMBAT" : "SAFE",
            zone_seen: true,
            town_combat: false,
            place: s.stage === "inn" ? "INN"
                : oracle || ["outside", "keeper", "quantity",
                    "rented"].includes(s.stage) ? "TALK"
                : s.stage === "town" ? "OREN" : null,
            other_place: false,
            ats: s.ats,
            ats_time: s.ats && field,
            black: s.stage === "inn" ? 0.5 : 0.1
        };
    }

    function hit(left: number, top: number, width = 100, height = 26): Hit {
        return {
            left,
            top,
            width,
            height,
            x: left + width / 2,
            y: top + height / 2,
            score: 1,
            yellow: !s.white
        };
    }

    async function find(name: ImageName): Promise<Hit[]> {
        if (name === "talk_inn" && s.stage === "list") {
            return [hit(70, 120, 132, 80)];
        }

        if (name === "ora_npc" && s.oracle
            && ["oracle", "dialog"].includes(s.stage)) {
            return [hit(700, 230, 206, 32)];
        }

        if (s.stage === "dialog") {
            if (name === "ora_title") {
                return [hit(60, 90)];
            }

            const destination = [
                "ora_land", "ora_abyss", "ora_shadow",
                "ora_shadow", "ora_shadow_abyss"
            ][settings.place ?? 0];

            if (name === destination) {
                return [hit(60, 320)];
            }
        }

        if (s.stage === "floor") {
            if (name === "ora_floor_ask") {
                return [hit(60, 150, 296, 26)];
            }

            if (name === "ora_floor_row") {
                return [hit(80, 300, 126, 26), hit(80, 350, 126, 26)];
            }

            if (name === "ora_fl1") {
                return [hit(220, 300, 40, 26)];
            }

            if (name === "ora_fl2") {
                return [hit(220, 350, 40, 26)];
            }
        }

        if (name === "innkeeper" && s.keeper && s.stage === "outside") {
            return [hit(800, 300, 62, 88)];
        }

        if (name === "enter_room" && s.stage === "keeper" && s.deny_entry) {
            return [hit(60, 390)];
        }

        if (name === "rent" && s.stage === "keeper") {
            return [hit(60, 320)];
        }

        if (name === "qty_ok" && s.stage === "quantity") {
            return [hit(590, 420, 260, 32)];
        }

        if (name === "rented" && s.stage === "rented") {
            return [hit(60, 250)];
        }

        return [];
    }

    const eyes: Eyes = {
        ...extra_eyes,
        look: read,
        next: async () => {
            s.sequence++;
            return read();
        },
        find,
        portal: async () => null,
        equip: async () => 1,
        lines: async () => [],
        thumb: async () => null,
        slots: async (): Promise<SlotView> => ({
            tab: s.tab,
            slots: s.tab === 2
                ? ["none", s.scroll, "none", s.talk, "none",
                    s.key ? "none" : "empty", 14, "none"]
                : ["none", "none", "none", "none", "none",
                    "none", "none", 7]
        })
    };

    async function press(name: string): Promise<void> {
        s.keys.push({ name, at: s.time, stage: s.stage });

        if (name === "F1" || name === "F2" || name === "F3") {
            s.tab = name === "F1" ? 1 : name === "F2" ? 2 : 3;
        } else if (name === "F8") {
            assert.equal(s.tab, 2);
            change("list");
        } else if (name === "Alt+G") {
            s.ats = !s.ats;
        } else if (name === "F11") {
            assert.equal(s.stage, "field");
            if (s.lose_key) s.key = false;
            s.first_tele = s.time;
        } else if (name === "F10") {
            assert.equal(s.tab, 2);

            if (s.key) {
                s.hp = 100;
                s.mp = 100;
                s.ats = false;
                s.first_tele = -1;
                change("inn");
            }
        } else if (name === "F12" && s.home) {
            s.hp = 100;
            s.ats = false;
            change("town");
        } else if (name === "Escape") {
            if (s.stage === "dialog" || s.stage === "floor") {
                change("oracle");
            } else if (s.stage === "quantity" && !s.stuck_quantity) {
                change("outside");
            } else if (s.stage === "rented" || s.stage === "keeper") {
                change("outside");
            }
        }

        s.sequence++;
    }

    async function click(p: Point): Promise<void> {
        if (p.x === 943 && p.y === 1005) {
            return;
        }

        if (s.stage === "list") {
            assert.deepEqual(p, { x: 97, y: 186 });

            if (!s.key && s.keys.some((item) => item.name === "F10")) {
                change("outside");
            } else {
                change("oracle");
            }
        } else if (s.stage === "oracle") {
            assert.deepEqual(p, { x: 803, y: 292 });
            change("dialog");
        } else if (s.stage === "dialog") {
            assert.equal(s.white, false);

            if (!s.stuck) {
                if (settings.place === 2 || settings.place === 3
                    || s.unexpected_floor) {
                    change("floor");
                } else {
                    s.entered = s.time;
                    change(s.normal ? "normal" : "field");
                }
            }
        } else if (s.stage === "floor") {
            assert.equal(p.x, 143);
            assert.ok(p.y === 313 || p.y === 363);

            s.floor_clicks.push(p.y === 313 ? 1 : 2);
            s.entered = s.time;
            change(s.normal ? "normal" : "field");
        } else if (s.stage === "outside") {
            change("keeper");
        } else if (s.stage === "keeper") {
            change(s.deny_entry && p.y === 403 ? "outside" : "quantity");
        } else if (s.stage === "quantity") {
            assert.deepEqual(p, { x: 620, y: 436 });
            s.paid++;
            s.key = true;
            change("rented");
        } else {
            assert.fail(`예상하지 않은 클릭 ${s.stage}`);
        }
    }

    const undead_places: (string | undefined)[] = [];
    const saved: Turn[] = [];
    const places: (string | undefined)[] = [];
    const cycle = new TurnCycle({
        events: {
            can_run: () => null,
            level: () => {},
            undead_done: total => undead_places.push(total.place),
            rest_done: ({ report }) => { if (report) saved.push(report); },
            turn_done: ({ report }) => places.push(report?.place)
        },
        settings: {
            route: "PC",
            place: 0,
            scroll_tab: "F2",
            talk_tab: "F2",
            talk: "F8",
            tele_tab: "F2",
            tele_magic: false,
            inn_tab: "F2",
            inn: "F10",
            home_tab: "F1",
            set: NONE,
            medi: NONE,
            turns: 1,
            ...settings
        },
        hands: { press, click },
        eyes,
        clock: {
            now: () => s.time,
            wait: async (ms) => {
                assert.ok(ms > 0 && ms <= 50);
                s.time += ms;
                s.sequence++;
                assert.ok(s.time < 180000);

                if (s.stage === "field") {
                    if (s.danger && s.entered >= 0
                        && s.time - s.entered >= 200) {
                        s.hp = 20;
                    }

                    if (s.first_tele >= 0 && s.time - s.first_tele >= 600) {
                        if (s.urgent) {
                            s.hp = 20;
                        } else {
                            s.mp = 3;
                        }
                    }
                }
            }
        },
        report: (message) => s.logs.push(message)
    });

    const count = (name: string) =>
        s.keys.filter((item) => item.name === name).length;

    return { s, cycle, count, eyes, saved, places, undead_places };
}

test("PC방 출발 직전 복구 표시가 생기면 말하는 두루마리를 쓰지 않는다", async () => {
    const { cycle, count, eyes } = fixture({ death_resume: true });
    let calls = 0;
    eyes.exp_recover = async () => ++calls >= 3;
    const result = await cycle.run();
    assert.match(result.message, /경험치 복구/);
    assert.equal(count("F8"), 0);
});

for (const [place, floor] of [[2, 1], [3, 2], [4, 0]] as const) {
    test(`PC방 그림자 신전 ${place} 두 턴과 여관 회복`, async () => {
        const { s, cycle, count } = fixture({ place, turns: 2 });

        s.scroll = "empty";

        const result = await cycle.run();

        assert.equal(result.ok, true, result.message);
        assert.equal(result.turns, 2);
        assert.deepEqual(s.floor_clicks, floor ? [floor, floor] : []);
        assert.equal(count("F6"), 0);
        assert.equal(count("F8"), 2);
        assert.equal(count("F10"), 2);
        assert.equal(count("Alt+G"), 2);
    });
}

test("PC방 그림자 신전 2층 도착 직후에도 HP를 감시한다", async () => {
    const { s, cycle, count } = fixture({ place: 3 });

    s.danger = true;

    const result = await cycle.run();
    const inn = s.keys.find((item) => item.name === "F10");

    assert.equal(result.ok, true, result.message);
    assert.deepEqual(s.floor_clicks, [2]);
    assert.ok(inn);
    assert.ok(inn.at - s.entered < 1200);
    assert.equal(count("Alt+G"), 0);
});

test("PC방 심연에서 예상 못 한 층 창이면 닫고 귀환 입력 없이 정지", async () => {
    const { s, cycle, count } = fixture({ place: 4 });

    s.unexpected_floor = true;

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.match(result.message, /예상하지 못한 층 선택 창/);
    assert.deepEqual(s.floor_clicks, []);
    assert.equal(count("F10"), 0);
    assert.equal(count("F12"), 0);
    assert.equal(count("Alt+G"), 0);
    assert.equal(s.stage, "oracle");
});

test("PC방 두 턴 모두 축순 없이 오라클로 간다", async () => {
    const { s, cycle, count } = fixture({ turns: 2 });
    s.scroll = "empty";

    const result = await cycle.run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 2);
    assert.equal(count("F6"), 0);
    assert.equal(count("F8"), 2);
    assert.equal(count("F10"), 2);
});

for (const value of ["empty", 0, null] as const) {
    test(`PC방 말하는 두루마리 ${value}이면 출발하지 않는다`, async () => {
        const { s, cycle, count } = fixture();

        s.talk = value;

        const result = await cycle.run();

        assert.equal(result.ok, false);
        assert.match(result.message, /말하는 두루마리/);
        assert.equal(count("F8"), 0);
        assert.equal(count("F6"), 0);

        if (value === null) {
            assert.ok(s.time >= 3000);
        }
    });
}

test("PC방 노멀존 시작은 Escape도 보내지 않는다", async () => {
    const { s, cycle } = fixture();

    s.stage = "normal";

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.match(result.message, /노멀존/);
    assert.equal(s.keys.length, 0);
});

test("PC방 오라클 앞 COMBAT 시작은 여관부터 간다", async () => {
    const { s, cycle } = fixture();

    s.stage = "oracle";

    const result = await cycle.run();

    assert.equal(result.ok, true, result.message);

    const inn = s.keys.findIndex((item) => item.name === "F10");
    const ats = s.keys.findIndex((item) => item.name === "Alt+G");

    assert.ok(inn >= 0 && ats > inn);
});

test("오라클 앞 COMBAT에 머무르면 ATS를 켜지 않는다", async () => {
    const { s, cycle, count } = fixture();

    s.stuck = true;

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.match(result.message, /3번 실패/);
    assert.equal(count("Alt+G"), 0);
    assert.equal(count("F10"), 0);
    assert.equal(count("F12"), 0);
});

test("오라클이 없으면 마을에서 그대로 멈춘다", async () => {
    const { s, cycle, count } = fixture();

    s.oracle = false;

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.match(result.message, /오라클/);
    assert.equal(count("F10"), 0);
    assert.equal(count("F12"), 0);
});

test("오라클 흰 줄에서는 귀환이나 사냥 입력이 없다", async () => {
    const { s, cycle, count } = fixture();

    s.white = true;

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.match(result.message, /고를 수 없어요/);
    assert.equal(count("F10"), 0);
    assert.equal(count("F12"), 0);
    assert.equal(count("Alt+G"), 0);
});

test("PC방 도착 직후 1.2초 대기 중에도 HP 귀환", async () => {
    const { s, cycle, count } = fixture();

    s.danger = true;

    const result = await cycle.run();
    const inn = s.keys.find((item) => item.name === "F10");

    assert.equal(result.ok, true, result.message);
    assert.ok(inn);
    assert.ok(inn.at - s.entered < 1200);
    assert.equal(count("Alt+G"), 0);
});

test("PC방에서 노멀존에 내리면 귀환하고 멈춘다", async () => {
    const { s, cycle, count } = fixture();

    s.normal = true;

    const result = await cycle.run();

    assert.equal(result.ok, false);
    assert.match(result.message, /노멀존/);
    assert.equal(count("F12"), 1);
    assert.equal(count("Alt+G"), 0);
    assert.equal(count("F6"), 0);
});

for (const urgent of [false, true]) {
    test(`${urgent ? "HP 위험" : "MP 부족"} 귀환 실패 뒤 대여하고 회복한다`,
        async () => {
            const { s, cycle, count } = fixture();

            s.key = false;
            s.urgent = urgent;

            const result = await cycle.run();

            assert.equal(result.ok, true, result.message);
            assert.equal(result.turns, 1);
            assert.equal(count("F10"), 2);
            assert.equal(count("F12"), 1);
            assert.equal(count("F8"), 2);
            assert.equal(s.paid, 1);
            assert.equal(s.stage, "inn");
            assert.ok(s.logs.includes("방 대여(아데나 사용)"));
        });
}

test("귀환 주문서도 실패하면 ATS를 끄지 않고 두루마리로 이동한다", async () => {
    const { s, cycle } = fixture();

    s.key = false;
    s.home = false;
    s.urgent = true;

    const result = await cycle.run();

    assert.equal(result.ok, true, result.message);
    assert.equal(s.paid, 1);

    const home = s.keys.findLastIndex((item) => item.name === "F12");
    const tele = s.keys.findLastIndex((item) => item.name === "F11");
    const talk = s.keys.findLastIndex((item) => item.name === "F8");

    assert.ok(home >= 0 && tele > home && talk > tele);
    assert.equal(s.keys.slice(home, talk).some((item) => item.name === "Alt+G"), false);
});

test("마을에서 여관열쇠가 빈 칸으로 시작해도 방을 빌려 한 바퀴 돈다", async () => {
    const { s, cycle } = fixture();

    s.key = false;
    s.stage = "outside";

    const result = await cycle.run();

    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);
    assert.equal(s.paid, 1);
});

test("여관열쇠가 빈 칸이면 위험할 때 1.5초 안에 귀환 주문서를 누른다", async () => {
    const { s, cycle } = fixture();

    s.key = false;
    s.urgent = true;

    const result = await cycle.run();
    const inn = s.keys.find((item) => item.name === "F10")!;
    const home = s.keys.find((item) => item.name === "F12")!;

    assert.equal(result.ok, true, result.message);
    assert.ok(home.at - inn.at <= 1500, String(home.at - inn.at));
});

for (const mode of ["셀레나", "선택지 없음", "여러 개", "위치 변경", "완료 글", "입장 실패"]) {
    test(mode + " 문제 뒤 창을 닫고 한 번만 재준비한다", async () => {
        const { cycle, s, eyes } = fixture();
        s.key = false;
        const find = eyes.find;
        let rents = 0;
        const retry = () => s.logs.some(m => m.includes("창을 닫고 준비부터 다시"));
        eyes.find = async (name, timeout) => {
            const hits = await find(name, timeout);
            if (retry()) {
                s.deny_entry = false;
                if (mode === "완료 글" && name === "already" && s.stage === "quantity") {
                    s.key = true;
                    return find("qty_ok");
                }
                return hits;
            }
            if (mode === "셀레나" && name === "innkeeper") return [];
            if (name === "rent" && hits.length) {
                if (mode === "선택지 없음") return [];
                if (mode === "여러 개") return [...hits, ...hits];
                if (mode === "위치 변경" && ++rents === 2) return [];
            }
            if (name === "rented" && hits.length) {
                s.key = false;
                if (mode === "완료 글") return [];
                s.deny_entry = mode === "입장 실패";
            }
            return hits;
        };
        const result = await cycle.run();
        assert.equal(result.ok, true, result.message);
        assert.equal(s.logs.filter(m => m.includes("창을 닫고 준비부터 다시")).length, 1);
        assert.equal(s.logs.filter(m => m.endsWith(" · 열린 창 닫기")).length, 2);
        if (mode === "완료 글") {
            assert.equal(s.paid, 1);
            assert.ok(s.logs.some(m => m.includes("이미 빌린 방")));
        }
        if (mode === "입장 실패") assert.ok(s.logs.some(m => m.includes("여관 방에 들어가지 못했어요")));
    });
}

for (const mode of ["단축키", "입력 차단", "정지"]) {
    test("셀레나 대화 중 " + mode + " 시 재준비하지 않는다", async () => {
        const { cycle, s, eyes } = fixture();
        s.key = false;
        const find = eyes.find;
        eyes.find = async (name, timeout) => {
            if (name === "qty_ok" && s.stage === "quantity") {
                if (mode === "단축키") throw new SlotFailure("단축키 확인 실패");
                if (mode === "입력 차단") throw new InputBlocked("입력 차단");
                cycle.stop();
            }
            return find(name, timeout);
        };
        const result = await cycle.run();
        assert.equal(result.ok, false);
        assert.ok(result.message.includes(mode), result.message);
        assert.equal(s.paid, 0);
        assert.equal(s.logs.some(m => m.includes("준비부터 다시")), false);
    });
}

for (const combat of [false, true]) {
    test("창을 닫은 뒤 " + (combat ? "마을 전투 중이면" : "일반 지역이면") + " 원인 보존", async () => {
        const { cycle, s, eyes } = rent_retry();
        const read = eyes.look;
        eyes.look = () => {
            const r = read()!;
            if (s.logs.at(-1)?.includes("방 대여 창 닫기")) {
                return { ...r, zone: combat ? "SAFE" : "NORMAL", town_combat: combat };
            }
            return r;
        };
        const result = await cycle.run();
        assert.equal(result.ok, false);
        assert.match(result.message, /방 대여 확인 단추/);
        assert.equal(s.logs.filter(m => m.endsWith(" · 열린 창 닫기")).length, 1);
    });
}

test("열쇠를 잃을 때마다 한 실행에서 세 번 대여하고 재준비하지 않는다", async () => {
    const { cycle, s } = fixture({ turns: 3 });
    s.lose_key = true;
    const result = await cycle.run();
    assert.equal(result.ok, true, result.message);
    assert.equal(s.paid, 3);
    assert.equal(s.logs.some(m => m.includes("준비부터 다시")), false);
});

function rent_retry(turns = 1, repeat_after = 0) {
    const game = fixture({ turns });
    const { s, eyes } = game;
    s.key = false;
    const find = eyes.find;
    let blocked = true;
    eyes.find = async (name, timeout) => {
        if (s.logs.at(-1)?.includes("창을 닫고 준비부터 다시")) blocked = false;
        if (name === "qty_ok" && s.stage === "quantity" && blocked) return [];
        return find(name, timeout);
    };
    if (repeat_after) {
        let completed = 0;
        const finish = game.cycle["_finish_turn"].bind(game.cycle);
        game.cycle["_finish_turn"] = async () => {
            await finish();
            blocked = ++completed === repeat_after;
        };
    }
    return game;
}

for (const urgent of [false, true]) {
    test(`${urgent ? "긴급" : "일반"} 귀환 중 확인 미검출로 창을 닫고 준비 후 다음 턴 진행`, async () => {
        const { s, cycle, count } = rent_retry(2);
        s.urgent = urgent;
        let rescues = 0;
        cycle["_rescue"] = async (reason) => {
            rescues++;
            return reason;
        };
        const result = await cycle.run();
        assert.equal(result.ok, true, result.message);
        assert.equal(rescues, 0);
        assert.equal(result.turns, 2);
        assert.equal(count("Alt+G"), 2);
        assert.equal(s.paid, 1);
        assert.deepEqual(s.keys.filter(k => k.stage === "quantity").map(k => k.name), ["Escape"]);
        assert.equal(s.logs.filter(m => m.endsWith(" · 열린 창 닫기")).length, 2);
        assert.ok(s.logs.includes("방 대여(아데나 사용)"));
    });
}

test("마을 시작 중 재준비는 턴으로 세지 않는다", async () => {
    const { cycle, s, count } = rent_retry();
    s.stage = "outside";
    const result = await cycle.run();
    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);
    assert.equal(count("Alt+G"), 1);
    assert.equal(s.paid, 1);
    assert.ok(s.logs.some(m => m.includes("창을 닫고 준비부터 다시")));
});

test("대여 창 뒤에 메뉴가 이어져도 사망 메뉴 반복으로 세지 않는다", async () => {
    const { cycle, s, eyes } = rent_retry();
    const find = eyes.find;
    const escapes = () => s.keys.filter(k => k.name === "Escape" && k.stage === "outside").length;
    eyes.find = async (name, timeout) => {
        if (name === "menu_restart" && s.stage === "outside"
            && s.logs.at(-1)?.includes("방 대여 창 닫기") && escapes() < 2) {
            return [{ x: 10, y: 10, left: 5, top: 5, width: 10, height: 10, score: 1, yellow: true }];
        }
        return find(name, timeout);
    };
    const result = await cycle.run();
    assert.equal(result.ok, true, result.message);
    assert.ok(s.logs.includes("방 대여 창 닫힘 확인 · Escape 3번"));
});

test("재준비 뒤 마지막 턴을 세면 더 출발하지 않는다", async () => {
    const { cycle, count } = rent_retry();
    const result = await cycle.run();
    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 1);
    assert.equal(count("Alt+G"), 1);
});

test("새 사냥을 마치면 다시 준비할 수 있다", async () => {
    const { cycle, s } = rent_retry(4, 2);
    s.lose_key = true;
    const result = await cycle.run();
    assert.equal(result.ok, true, result.message);
    assert.equal(result.turns, 4);
    assert.equal(s.logs.filter(m => m.includes("창을 닫고 준비부터 다시")).length, 2);
});

test("이전 사냥만 센 뒤 다시 막히면 중단한다", async () => {
    const { cycle, s } = rent_retry(2, 1);
    s.lose_key = true;
    const result = await cycle.run();
    assert.equal(result.turns, 1);
    assert.equal(result.message, "준비부터 다시 했지만 사냥을 한 바퀴도 못 돌고 또 방 대여에서 막혀 멈췄어요. 마지막 문제: 방 대여 확인 단추를 두 화면에서 확인하지 못했어요. 아데나를 쓰지 않았어요");
    assert.equal(stop_why(result.message).title, "방 대여 문제");
});

for (const mode of ["고정", "닫힘", "HP 없음", "정지", "차단", "같은 화면"]) {
    test(`대여 창 닫기 중 ${mode}`, async () => {
        const { cycle, s, eyes } = rent_retry();
        const next = eyes.next;
        let frames = 0;
        eyes.next = async (after, timeout) => {
            if (s.logs.at(-1)?.includes("준비부터 다시 해요")) {
                frames++;
                if (mode === "고정") s.stuck_quantity = true;
                if (mode === "닫힘") s.stage = "outside";
                if (mode === "HP 없음") s.hp = null;
                if (mode === "정지") cycle.stop();
                if (mode === "차단") throw new InputBlocked("입력 차단");
                if (mode === "같은 화면") return eyes.look();
            }
            return next(after, timeout);
        };
        const result = await cycle.run();
        assert.equal(s.keys.filter(k => k.stage === "quantity").length, mode === "고정" ? 3 : 0);
        if (mode === "닫힘") {
            assert.equal(frames, 2);
            assert.ok(s.logs.includes("방 대여 창 닫힘 확인 · Escape 0번"));
            assert.equal(result.ok, true, result.message);
        } else {
            assert.equal(result.ok, false);
            assert.equal(s.paid, 0);
            if (mode === "고정") {
                assert.equal(result.message, "방 대여 창이 ESC 3번에도 닫히지 않아 멈췄어요");
                assert.equal(stop_why(result.message).title, "방 대여 문제");
            }
            if (mode === "HP 없음") assert.match(result.message, /HP/);
            if (mode === "정지") assert.equal(result.message, "정지했어요");
            if (mode === "차단") assert.equal(result.message, "입력 차단");
            if (mode === "같은 화면") assert.match(result.message, /새 화면/);
        }
    });
}

for (const retry of [false, true]) {
    test(retry ? "재준비 뒤 세는 판은 원래 사냥터로 남긴다" : "사냥 중 설정 변경은 다음 판부터 기록한다", async () => {
        const route = { turns: 2, place: 0 };
        const { cycle, saved, places, s, undead_places } = retry ? rent_retry() : fixture(route);
        cycle["_exp"] = async () => ({ level: 45, pct: 15 });
        cycle["undead"].finish = end => ({ end, tries: 1, hit: 1, miss: 0, up: 1, same: 0 });
        const durations: number[] = [];
        const recover = cycle["_rest"].bind(cycle);
        cycle["_rest"] = async (wait = true) => {
            const start = s.time;
            s.time += places.length * 2000;
            await recover(wait);
            if (places.length) durations.push(s.time - start);
        };
        const hunt = cycle["_hunt"].bind(cycle);
        cycle["_hunt"] = async () => {
            // 가짜 오라클 목록도 다음 출발 때 새 사냥터를 보여 준다.
            route.place = 3;
            cycle.update({ place: route.place });
            return hunt();
        };
        const result = await cycle.run();
        assert.ok(result.ok, result.message);
        assert.equal(cycle["settings"].place, 3);
        if (retry) assert.ok(s.logs.some(m => m.includes("창을 닫고 준비부터 다시")));
        assert.deepEqual(undead_places, places);
        assert.deepEqual(saved.map(row => row.place), places);
        assert.deepEqual(saved.map(row => row.rest_ms), durations);
        assert.deepEqual(places, retry ? ["버림받은 자들의 땅"]
            : ["버림받은 자들의 땅", "그림자 신전 2층"]);
    });
}

test("한 판 안에 사냥터가 섞이면 마지막 사냥터도 쓰지 않는다", async () => {
    const { cycle, places } = fixture();
    cycle["_exp"] = async () => ({ level: 45, pct: 15 });
    cycle["exp_start"] = { level: 45, pct: 10 };
    for (const place of [0, 3, 3]) {
        cycle.update({ place });
        cycle["_apply_route"]();
        cycle["_start_hunt"]();
    }
    assert.equal(cycle["hunt_place"], null);
    await cycle["_finish_turn"]();
    assert.deepEqual(places, [undefined]);
});

for (const mode of ["연속", "정지", "오류", "예약", "사망", "재준비"]) {
    test("사냥 뒤 회복 시간과 저장 횟수 · " + mode, async () => {
        const { cycle, saved, places, s } = mode === "재준비"
            ? rent_retry(1) : fixture({ turns: 3 });
        cycle["_exp"] = async () => ({ level: 45, pct: 15 });
        const boundaries: number[] = [];
        const rests: number[] = [];
        const rest = cycle["_rest"].bind(cycle);
        cycle["_rest"] = async (wait = true) => {
            assert.equal(saved.length, rests.length);
            const start = s.time;
            if (!places.length) {
                s.time += 7000;
            } else {
                s.time += places.length * 1000;
                if (mode === "정지") {
                    cycle.stop();
                    assert.equal(saved.length, 1);
                    s.time += 500;
                    cycle["_check_stop"]();
                }
                if (mode === "오류") throw new Error("회복 오류");
                if (mode === "예약") {
                    cycle["settings"].stop_on = true;
                    cycle["settings"].stop_at = 1;
                    cycle["_check_stop"]();
                }
                if (mode === "사망") {
                    cycle["death"].due = () => true;
                    cycle["death"].feed = () => "DEAD";
                    s.sequence++;
                    await cycle["_pause"](10);
                    assert.fail("사망 감지 실패");
                }
            }
            await rest(wait);
            if (places.length) rests.push(s.time - start);
            boundaries.push(s.time);
        };
        let restarted = false;
        cycle["_restart"] = async () => {
            restarted = true;
            s.time += 5000;
            throw new Error("사망 종료");
        };
        const result = await cycle.run();
        assert.equal(restarted, mode === "사망");
        assert.equal(places.length, mode === "연속" ? 3 : 1, result.message);
        assert.equal(saved.length, places.length);
        if (mode === "연속" || mode === "재준비") {
            assert.ok(result.ok, result.message);
            assert.deepEqual(saved.map(t => t.rest_ms), rests);
            assert.ok(saved.every(t => !t.rest_cut));
            assert.equal(saved.reduce((sum, t) => sum + t.turn_ms, 0),
                boundaries.at(-1)! - boundaries[0]!);
        } else {
            assert.equal(saved[0]?.rest_cut, true);
            assert.ok(saved[0]!.rest_ms! >= 1000 && saved[0]!.rest_ms! <= 1010);
        }
    });
}

async function interrupted_rest(turns: number) {
    const { cycle, saved, places, s, eyes } = fixture({ turns });
    cycle["_exp"] = async () => ({ level: 45, pct: 15 });
    const rest = cycle["_rest"].bind(cycle);
    let interrupted = false;
    let departure = 0;
    let expected = 0;
    let end = 0;
    cycle["_rest"] = async (wait = true) => {
        if (!places.length) {
            await rest(wait);
            departure = s.time;
        } else if (!interrupted) {
            interrupted = true;
            cycle["rest_outside"] = s.time;
            s.time += 3100;
            await cycle["_watch_zone"]({ ...eyes.look()!, zone: "NORMAL" });
        } else {
            const start = s.time;
            await rest(wait);
            if (places.length === 1) {
                expected = 3100 + s.time - start;
                end = s.time;
            }
        }
    };
    cycle["_handle_return"] = async () => {
        assert.equal(saved.length, 0);
        s.time += 500;
        return "REST";
    };
    const result = await cycle.run();
    assert.ok(result.ok, result.message);
    assert.equal(saved.length, turns);
    assert.ok(expected >= 3100);
    assert.equal(saved[0]?.rest_ms, expected);
    assert.equal(saved[0]?.turn_ms, end - departure);
}

test("회복 중 귀환 뒤 다시 REST에 오면 두 회복만 합산한다", () => interrupted_rest(2));
test("마지막 목표 턴도 귀환 뒤 남은 회복을 포함한다", () => interrupted_rest(1));

test("경험치를 읽지 못한 판은 턴만 세고 저장하지 않는다", async () => {
    const { cycle, saved, places } = fixture();
    cycle["_exp"] = async () => null;
    const result = await cycle.run();
    assert.ok(result.ok, result.message);
    assert.equal(places.length, 1);
    assert.deepEqual(saved, []);
});

test("지금 판은 이미 읽은 값으로만 보이고 사냥 순서를 바꾸지 않는다", async () => {
    async function play(watch: boolean) {
        const { cycle, saved, s, eyes } = fixture({ turns: 2 });
        const seen: NonNullable<ReturnType<typeof cycle.live>>[] = [];
        let reads = 0;
        let samples = 0;
        cycle["_exp"] = async () => ({ level: 45, pct: reads++ % 2 ? 15.7 : 15 });
        Object.assign(eyes, {
            ats_sample: async () => {
                samples++;
                // 세 번째 값은 한 번만 잘못 읽힌 값이다.
                const pct = samples === 3 ? 60 : samples < 3 ? 15 : 15.5;
                return { cooldown: samples % 2 === 0, exp: { level: 45, pct }, light: [] };
            }
        });
        assert.equal(cycle.live(), null);
        const pause = cycle["_pause"].bind(cycle);
        cycle["_pause"] = async (ms: number) => {
            const look = await pause(ms);
            if (watch) seen.push(cycle.live()!);
            return look;
        };
        const result = await cycle.run();
        assert.ok(result.ok, result.message);
        cycle.stop();
        assert.equal(cycle.live(), null);
        return { seen, saved, samples, keys: s.keys, time: s.time };
    }

    const { seen, ...watched } = await play(true);
    const { seen: none, ...plain } = await play(false);
    const strip = (value: typeof plain) => ({ ...value, saved: value.saved.map(({ end, ...row }) => row) });
    assert.equal(none.length, 0);
    assert.deepEqual(strip(watched), strip(plain));

    const phases = seen.map((row) => row.phase).filter((phase, i, all) => phase !== all[i - 1]);
    assert.deepEqual(phases.slice(0, 4), ["ready", "hunt", "back", "rest"]);
    const hunts = seen.filter((row) => row.phase === "hunt");
    assert.ok(hunts.every((row) => row.gain === null || row.gain < 1), "잘못 읽은 값이 보임");
    assert.ok(hunts.some((row) => row.gain !== null && Math.abs(row.gain - 0.5) < 0.001));
    assert.ok(hunts.at(-1)!.hunt_ms > hunts[0]!.hunt_ms);
    assert.ok(hunts.some((row) => row.hit + row.miss > 0));
    const back = seen.find((row) => row.phase === "back")!;
    const rests = seen.filter((row) => row.phase === "rest");
    assert.ok(rests.every((row) => Math.abs(row.gain! - 0.7) < 0.001 && row.place));
    assert.deepEqual([rests[0]!.hit, rests[0]!.miss], [back.hit, back.miss]);
    assert.equal(rests[0]!.hunt_ms, watched.saved[0]!.hunt_ms);
});
