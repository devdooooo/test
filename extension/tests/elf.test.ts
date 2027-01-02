import { test } from "node:test";
import assert from "node:assert/strict";
import { ElfSkills, ArrowGuard, ArrowPace } from "../src/core/elf.ts";
import {
    ATS_ACTIONS, DEFAULT_TURN_SETTINGS, NONE, action_label, check_turn_settings,
    product_action, product_defaults,
    turn_status
} from "../src/core/turn_settings.ts";
import { read_hunt_settings } from "../src/ext/hunt_settings.ts";

const settings = product_defaults("ats");

test("폰 ATS 매니저와 단축키 이름, 순서, 처음 값이 같다", () => {
    const s = settings;
    assert.deepEqual(ATS_ACTIONS.map((a) =>
        `${action_label("ats", a)} ${s[`${a}_tab`]} ${s[a]}`), [
        "축순 F2 F11", "말하는 두루마리 F2 F9", "귀환 주문서 F1 F12", "순간이동 F1 F11",
        "화살 F1 F7", "체력 회복제 F1 F5", "힐 F1 F6", "숫돌 F2 F12", "파티 초대 F2 F5",
        "소울 F1 없음", "익힐 F1 없음", "리무브 F1 없음", "ATS F1 Alt+G"
    ]);
    assert.equal(check_turn_settings(s).error, null);
    assert.deepEqual(check_turn_settings(s).settings, s);

    for (const action of ["medi", "set", "potion", "inn", "undead"] as const) {
        assert.equal(product_action("ats", action), false);
        assert.equal(product_action("turn", action), true);
    }
});

test("예전 시험판의 손대지 않은 값만 새 처음 값으로 바뀐다", () => {
    const old = {
        ...DEFAULT_TURN_SETTINGS, product: "ats", keys_version: 1, talk: "F9", scroll: "F11",
        medi: "F7", hp_return: 45, arrow_min: 500
    } as Record<string, unknown>;
    for (const name of ["gheal", "gheal_tab", "red", "whet", "party", "remove", "arrow_less"]) delete old[name];

    const s = read_hunt_settings(old).settings;
    assert.deepEqual([s.scroll, s.talk, s.tele_tab, s.heal, s.arrow, s.soul_on, s.heal_on, s.arrow_on],
        ["F11", "F9", "F1", "F6", "F7", true, true, true]);
    assert.deepEqual([s.hp_return, s.arrow_min, s.medi], [45, 500, "없음"]);

    const moved = read_hunt_settings({ ...old, soul: "F8", soul_tab: "F3", heal: "F5", heal_tab: "F3",
        soul_on: true, greater: true }).settings;
    assert.deepEqual([moved.soul, moved.soul_tab, moved.gheal, moved.gheal_tab, moved.heal],
        ["F8", "F3", "F5", "F3", "F6"]);

    // 새로 저장한 값은 처음 값과 같아도 다시 바꾸지 않는다.
    const off = { ...settings, soul_on: false, heal: NONE };
    assert.deepEqual(read_hunt_settings(off).settings, off);
});

test("MP 구간별 소울과 일반 힐 두 번, 익힐 한 번", () => {
    const base = { ...settings, soul: "F5", gheal: "F9", heal_on: false };
    for (const [mp, sec] of [[50, 30], [60, 40], [80, 50]]) {
        for (const greater of [true, false]) {
            const s = { ...base, greater };
            const heal = greater ? "gheal" : "heal";
            const skills = new ElfSkills(0);
            const t = sec! * 1000;
            assert.equal(skills.next(s, t - 1, 90, mp!), null);
            assert.equal(skills.next(s, t, 59, mp!), null);
            assert.equal(skills.next(s, t, 90, mp!), "soul");
            skills.sent(s, "soul", t);
            assert.equal(skills.waiting, true);
            assert.equal(skills.next(s, t + 100, 90, mp!), null);
            assert.equal(skills.next(s, t + 100, 30, mp!), null);
            assert.equal(skills.next(s, t + 100, 44, mp!), heal);
            skills.sent(s, heal, t + 100);
            assert.equal(skills.next(s, t + 1000, 80, mp!), null);
            assert.equal(skills.next(s, t + 1100, 80, mp!), greater ? null : "heal");
            assert.equal(skills.waiting, false);
        }
    }

    // 간격과 기준을 바꾸면 그대로 따른다.
    const s = { ...base, soul_low_mp: 30, soul_low: 10 };
    assert.equal(new ElfSkills(0).next(s, 10_000, 90, 31), null);
    assert.equal(new ElfSkills(0).next(s, 10_000, 90, 30), "soul");
});

test("주기 힐은 정한 HP 미만에서 쓰고 키가 없으면 그 기능만 쉰다", () => {
    const s = settings;
    assert.equal(new ElfSkills(0).next(s, 20_000, 79, 80), "heal");
    assert.equal(new ElfSkills(0).next(s, 20_000, 80, 80), null);
    assert.equal(new ElfSkills(0).next({ ...s, heal: NONE }, 20_000, 79, 80), null);
    assert.equal(new ElfSkills(0).next(s, 60_000, 90, 60), null);
    assert.equal(check_turn_settings({ ...s, heal: NONE }).error, null);
    assert.ok(check_turn_settings({ ...s, heal: "F7" }).error);

    const only_soul = { ...s, soul: "F8", heal: NONE };
    const skills = new ElfSkills(0);
    assert.equal(skills.next(only_soul, 60_000, 90, 60), "soul");
    skills.sent(only_soul, "soul", 60_000);
    assert.equal(skills.waiting, false);
});

test("자동 조합은 키가 모두 있어야 켜지고 켜면 원래 소울·힐은 쉰다", () => {
    assert.match(check_turn_settings({ ...settings, combo_on: true }).error!, /소울/);
    assert.match(check_turn_settings({ ...settings, combo_on: true, combo_kind: 1, soul: "F8" }).error!, /익힐/);

    const s = check_turn_settings({ ...settings, combo_on: true, soul: "F8", combo_goal: 2 }).settings;
    assert.equal(s.combo_goal, 1);

    const notes: string[] = [];
    const skills = new ElfSkills(0, (note) => notes.push(note));
    assert.equal(skills.next(s, 500, 100, 90), null);
    assert.equal(skills.next(s, 1000, 100, 80), null);
    assert.equal(skills.next(s, 1500, 100, 80), "soul");
    skills.sent(s, "soul", 1500);
    assert.equal(skills.next(s, 2500, 91, 85), "heal");
    skills.sent(s, "heal", 2500);
    assert.equal(skills.next(s, 3500, 97, 84), "heal");
    skills.sent(s, "heal", 3500);
    skills.finish(4000);
    assert.match(notes[0]!, /유지형 · 소울 \+ 힐 2번/);
    assert.match(notes.at(-1)!, /다음 추천/);
});

test("화살은 이어서 확인될 때만 귀환하고 못 읽어도 사냥을 멈추지 않는다", () => {
    const guard = new ArrowGuard();
    let t = 0;
    const check = (n: unknown) => guard.check(n, 300, t += 1000);
    for (const n of [320, null, 301, 300]) assert.equal(check(n), null);
    assert.match(check(299)!, /299발/);
    for (let n = 0; n < 20; n++) assert.equal(check(null), null);

    // 갑자기 크게 줄어 보이면 네 번 확인한다.
    const jump = new ArrowGuard();
    assert.equal(jump.check(5000, 300, 0), null);
    for (const n of [200, 199, 198]) assert.equal(jump.check(n, 300, n), null);
    assert.match(jump.check(197, 300, 1)!, /197발/);

    // 빈 칸은 8초 넘게 이어져야 0발이다.
    const empty = new ArrowGuard();
    for (const at of [0, 3000, 6000]) assert.equal(empty.check("empty", 300, at), null);
    assert.match(empty.check("empty", 300, 9000)!, /0발/);
});

test("프로그램마다 없는 기능은 저장돼 있어도 켜지지 않는다", () => {
    const ats = check_turn_settings({
        product: "ats", undead_on: true, eat_meat: true, soul: "F5", undead: "F5"
    }).settings;

    assert.deepEqual([ats.product, ats.undead_on, ats.eat_meat, ats.undead], ["ats", false, false, "없음"]);
    assert.deepEqual([ats.medi, ats.set, ats.loop_on], ["없음", "없음", true]);

    const turn = check_turn_settings({
        soul_on: true, heal_on: true, arrow_on: true, buy_arrow: true, undead_on: true
    });

    assert.equal(turn.error, null);
    assert.deepEqual(
        [turn.settings.product, turn.settings.soul_on, turn.settings.heal_on,
            turn.settings.arrow_on, turn.settings.buy_arrow, turn.settings.undead_on],
        ["turn", false, false, false, false, true]
    );
    assert.deepEqual(turn.settings, { ...DEFAULT_TURN_SETTINGS, undead_on: true });
});

test("다른 탭의 화살은 줄어드는 속도에 맞춰 5~30초마다 본다", () => {
    const pace = new ArrowPace();

    assert.equal(pace.next(null, 0, 300), 30_000);
    assert.equal(pace.next(5000, 1000, 300), 30_000);
    assert.equal(pace.next(330, 31_000, 300), 5000);
    assert.equal(new ArrowPace().next(330, 0, 300), 16_000);

    // 일부 숫자만 읽어도 기준보다 많은 것이 확실하면 못 읽은 것으로 세지 않는다.
    const guard = new ArrowGuard();
    assert.equal(guard.check(null, 300, 0, { lo: 9990, hi: 9999 }), null);
    assert.equal(guard.unread, 0);
    guard.check(null, 300, 1000, { lo: 100, hi: 9999 });
    assert.equal(guard.unread, 1);
});

test("ATS 매니저 상태는 턴이 아니라 몇 번째 사냥인지 쓴다", () => {
    assert.equal(turn_status("ats", 1, "사냥 · MP 92%"), "1번째 사냥 · MP 92%");
    assert.equal(turn_status("ats", 2, "오렌으로 이동"), "2번째 사냥 · 오렌으로 이동");
    assert.equal(turn_status("turn", 2, "사냥 · MP 92%"), "2턴 · 사냥 · MP 92%");
});
