import test from "node:test";
import assert from "node:assert/strict";
import { setup_turn, buffs, places } from "../src/core/ats_setup.ts";
import type { SetupPort } from "../src/core/ats_setup.ts";
import { SafeInput, Guard } from "../src/core/guard.ts";

function simulate(failure = "") {
    let panel = "closed", high = false, menu = false, time = false, one = false, book = false;
    const buff = Array(18).fill("X"), turn = Array(16).fill("X");
    const saves: string[] = [];
    const clears: number[] = [];
    const io: SetupPort = {
        async wait() {},
        async read() {
            const flags = ["action", "magic"];
            if (panel === "settings") flags.push("settings", "off");
            if (panel === "buff") flags.push("buff", "items", "save");
            if (panel === "combat") flags.push("combat", "condition", "save");
            if (book) flags.push("book", ...(high ? ["haste"] : ["first", "shield", "armor", "turn"]));
            if (menu) flags.push("menu");
            if (time) flags.push("time");
            if (one) flags.push("one");
            return { flags, slots: (panel === "buff" ? buff : turn).join("") };
        },
        async tap(x, y, twice) {
            if (x === 1200) {
                assert.equal(twice, true);
                panel = "buff";
                return;
            }
            if (twice) {
                const isBuff = panel === "buff";
                if (isBuff) assert.ok(y >= 426);
                const i = (isBuff ? buffs : places).findIndex(p => p.x === x && p.y === y);
                assert.ok(i >= 0);
                clears.push(i);
                (isBuff ? buff : turn)[i] = "-";
                return;
            }
            switch (x) {
                case 1399: panel = "settings"; break;

                case 1225: book = true; break;
                case 1065: high = y === 225; break;
                case 418: saves.push(panel); break;
                case 160: panel = "combat"; break;
                case 203: menu = true; break;
                case 115: menu = false; time = true; break;
                case 134: assert.ok(time); break;
                default: assert.fail("예상 밖의 입력");
            }
        },
        async drag(x, y, sx, sy) {
            if (failure === panel) return;
            const isBuff = panel === "buff";
            const i = (isBuff ? buffs : places).findIndex(p => p.x === x && p.y === y);
            assert.deepEqual([sx, sy], isBuff ? [[1277,74],[1137,424],[1277,354]][i] : [1214,353]);
            (isBuff ? buff : turn)[i] = isBuff ? "SAH"[i] : "T";
        },
        async number() { one = failure !== "one"; }
    };
    return { io, saves, clears, buff, turn };
}

test("ATS 버프 18칸과 공격 16칸만 초기화하고 각각 저장", async () => {
    const s = simulate();
    await setup_turn(s.io);
    assert.equal(s.clears.length, 34);
    assert.equal(s.buff.join(""), "SAH" + "-".repeat(15));
    assert.equal(s.turn.join(""), "TTTTTTTTT-------");
    assert.deepEqual(s.saves, ["buff", "combat"]);
});

for (const phase of ["buff", "combat", "one"]) {
    test("ATS 판독 실패 시 저장 차단 " + phase, async () => {
        const s = simulate(phase);
        await assert.rejects(setup_turn(s.io), /확인 실패/);
        assert.deepEqual(s.saves, phase === "buff" ? [] : ["buff"]);
    });
}

test("드래그 중 포커스가 사라지면 마우스 해제 후 정지", async () => {
    const guard = new Guard();
    const token = guard.start();
    const events: string[] = [];
    const input = new SafeInput(guard, {
        async mouse_move() {}, async key_down() {}, async key_up() {},
        async mouse_down() { events.push("down"); },
        async mouse_up() { events.push("up"); }
    }, { now: () => 10000, async wait() {} });
    await assert.rejects(input.drag(token, async () => {
        guard.check({ game_found: true, fully_visible: true, last_frame_at: 9900,
            video_live: true, video_focused: events.length === 0, disconnected: false, click_on_video: true
        }, 10000, "click", token);
        return [{ x: 1, y: 1 }, { x: 8, y: 8 }];
    }, async () => { events.push("move"); }));
    assert.deepEqual(events, ["down", "up"]);
});
