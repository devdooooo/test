import test from "node:test";
import assert from "node:assert/strict";
import { InnFailure, InnRoute, RentBlocked } from "../src/core/inn_route.ts";
import type { Hit, ImageName, Look } from "../src/core/eyes.ts";

function fixture() {
    const s = {
        time: 0,
        sequence: 1,
        stage: "town",
        already: false,
        keeper: true,
        travel: true,
        hp: 100 as number | null,
        unsafe_entry: false,
        rent_visible: true,
        keeper_rival: false,
        entry_visible: true,
        two_rents: false,
        single: false,
        weak: false,
        stop: false,
        stop_at_ok: false,
        key_works: true,
        enter_works: true,
        receipt: true,
        ok: 0,
        rent: 0,
        enter: 0,
        inn: 0,
        first_ok: -1,
        log: [] as string[]
    };

    function check(): void {
        if (s.stop) {
            throw new Error("긴급 정지");
        }
    }

    function read(): Look {
        check();

        return {
            at: s.time,
            sequence: s.sequence,
            hp: s.hp,
            mp: 5,
            zone: "SAFE",
            zone_seen: true,
            town_combat: s.unsafe_entry && s.inn > 0,
            place: s.stage === "room" ? "INN"
                : s.stage === "town" ? "OREN" : "TALK",
            other_place: false,
            black: 0.1,
            ats: false,
            ats_time: false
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
            yellow: false
        };
    }

    async function find(name: ImageName): Promise<Hit[]> {
        check();

        if (name === "talk_inn" && s.travel && s.stage === "list") {
            return [hit(70, 120, 132, 80)];
        }

        if (name === "innkeeper" && s.stage === "outside" && s.keeper) {
            if (s.keeper_rival) return [{ ...hit(120, 200), score: 0.79 }, hit(800, 300, 62, 88)];
            return [hit(800, 300, 62, 88)];
        }

        if (name === "rent" && s.stage === "dialog" && s.rent_visible) {
            if (s.two_rents) return [hit(60, 320), hit(60, 350)];
            return [hit(60, 320)];
        }

        if (name === "enter_room" && s.stage === "dialog" && s.entry_visible) {
            return [hit(60, 390)];
        }

        if (name === "already" && s.stage === "already") {
            return [hit(60, 220)];
        }

        if (name === "qty_ok" && s.stage === "quantity") {
            if (s.first_ok < 0) {
                s.first_ok = s.sequence;
            }

            if (s.single && s.first_ok !== s.sequence) {
                return [];
            }

            if (s.stop_at_ok) {
                s.stop = true;
            }

            return [{
                ...hit(590, 420, 260, 32),
                score: s.weak ? 0.69 : 0.96
            }];
        }

        if (name === "rented" && s.stage === "rented" && s.receipt) {
            return [hit(60, 250)];
        }

        return [];
    }

    const route = new InnRoute({
        now: () => s.time,
        check,
        read: async () => read(),
        pause: async (ms) => {
            check();
            s.time += ms;
            s.sequence++;
            assert.ok(s.time < 100000);
            return read();
        },
        find,
        talk: async () => {
            check();
            s.stage = "list";
        },
        close: async () => {
            check();
            s.stage = "outside";
        },
        click: async (p) => {
            check();

            if (s.stage === "list") {
                assert.deepEqual(p, { x: 97, y: 186 });
                s.stage = "outside";
            } else if (s.stage === "outside") {
                assert.equal(p.x, 831);
                s.stage = "dialog";
            } else if (s.stage === "dialog" && p.y === 333) {
                s.rent++;
                s.stage = s.already ? "already" : "quantity";
            } else if (s.stage === "quantity") {
                assert.deepEqual(p, { x: 620, y: 436 });
                s.ok++;
                s.stage = "rented";
            } else if (s.stage === "dialog" && p.y === 403) {
                s.enter++;
                s.stage = s.enter_works ? "room" : "outside";
            } else {
                assert.fail(`예상하지 않은 클릭 ${s.stage}`);
            }

            s.sequence++;
        },
        inn: async () => {
            check();
            s.inn++;
            s.stage = s.key_works ? "room" : "outside";
        },
        room: (r) => r.place === "INN",
        status: () => check(),
        log: (message) => s.log.push(message)
    });

    return { s, route };
}

test("대여가 안 보이고 입장만 보이면 결제와 입장을 모두 차단한다", async () => {
    const { s, route } = fixture();
    s.keeper_rival = true;
    s.rent_visible = false;
    await assert.rejects(route.run(), (e) => e instanceof RentBlocked && /방 대여 선택지/.test(e.message));
    assert.deepEqual([s.rent, s.ok, s.enter], [0, 0, 0]);
});

test("선택지를 못 찾으면 세 번만 시도하고 결제하지 않는다", async () => {
    const { s, route } = fixture();
    s.rent_visible = s.entry_visible = false;
    await assert.rejects(route.run(), /선택지를 확인하지/);
    assert.equal(s.log.filter((line) => line.includes("미검출")).length, 3);
    assert.equal(s.rent + s.enter + s.ok, 0);
});

test("홀과 방 대여 후보가 둘이면 결제하지 않는다", async () => {
    const { s, route } = fixture();
    s.two_rents = true;
    await assert.rejects(route.run(), (e) => e instanceof RentBlocked && /여러 개/.test(e.message));
    assert.equal(s.rent + s.ok, 0);
});

test("열쇠 실패 뒤 방 대여 한 번과 방 진입", async () => {
    const { s, route } = fixture();

    await route.run();

    assert.equal(s.stage, "room");
    assert.equal(s.rent, 1);
    assert.equal(s.ok, 1);
    assert.equal(s.inn, 1);
    assert.ok(s.log.includes("방 대여(아데나 사용)"));

    await assert.rejects(route.run(), /이미 실행/);
    assert.equal(s.ok, 1);
});

test("이미 빌린 방은 확인 입력과 아데나 사용이 없다", async () => {
    const { s, route } = fixture();

    s.already = true;
    await route.run();

    assert.equal(s.stage, "room");
    assert.equal(s.ok, 0);
});

test("확인 단추가 한 화면에만 있으면 누르지 않는다", async () => {
    const { s, route } = fixture();

    s.single = true;

    await assert.rejects(route.run(), (e) => e instanceof RentBlocked && /두 화면/.test(e.message));
    assert.equal(s.ok, 0);
});

test("다른 창의 0.69 확인 단추는 거절한다", async () => {
    const { s, route } = fixture();

    s.weak = true;

    await assert.rejects(route.run(), (e) => e instanceof RentBlocked && /두 화면/.test(e.message));
    assert.equal(s.ok, 0);
});

test("셀레나가 없으면 다른 좌표를 누르지 않는다", async () => {
    const { s, route } = fixture();

    s.keeper = false;

    await assert.rejects(route.run(), (e) => e instanceof RentBlocked && /셀레나/.test(e.message));
    assert.equal(s.rent, 0);
    assert.equal(s.ok, 0);
});

test("대여 확인 중 정지하면 추가 입력이 없다", async () => {
    const { s, route } = fixture();

    s.stop_at_ok = true;

    await assert.rejects(route.run(), /긴급 정지/);
    assert.equal(s.ok, 0);
    assert.equal(s.inn, 0);
});

test("완료 글이 없어도 대여 확인을 다시 누르지 않는다", async () => {
    const { s, route } = fixture();

    s.receipt = false;

    await assert.rejects(route.run(), (e) => e instanceof RentBlocked && /완료 글/.test(e.message));
    assert.equal(s.ok, 1);
});

for (const mode of ["이동", "HP", "입장 안전"]) {
    test(mode + " 확인 실패는 재준비 대상에서 제외한다", async () => {
        const { s, route } = fixture();
        if (mode === "이동") s.travel = false;
        if (mode === "HP") s.hp = null;
        if (mode === "입장 안전") {
            s.key_works = false;
            s.unsafe_entry = true;
        }
        await assert.rejects(route.run(), (e) => e instanceof InnFailure && !(e instanceof RentBlocked));
        assert.equal(s.enter, 0);
    });
}

test("이미 빌린 방에서 열쇠와 입장이 모두 실패하면 재준비 대상이다", async () => {
    const { s, route } = fixture();
    s.already = true;
    s.key_works = false;
    s.enter_works = false;
    await assert.rejects(route.run(), RentBlocked);
    assert.equal(s.ok, 0);
    assert.equal(s.enter, 1);
});

test("빌린 열쇠로 안 되면 셀레나에게 방 입장을 요청한다", async () => {
    const { s, route } = fixture();

    s.key_works = false;

    await route.run();

    assert.equal(s.enter, 1);
    assert.equal(s.ok, 1);
    assert.equal(s.stage, "room");
});

test("방 또는 홀로 들어간다도 실패하면 마을에 멈춘다", async () => {
    const { s, route } = fixture();

    s.key_works = false;
    s.enter_works = false;

    await assert.rejects(route.run(), (e) => e instanceof RentBlocked && /마을에서 멈췄어요/.test(e.message));
    assert.equal(s.enter, 1);
    assert.equal(s.ok, 1);
});
