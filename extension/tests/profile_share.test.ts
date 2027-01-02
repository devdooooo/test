import { product_action } from "../src/core/turn_settings.ts";
import { test } from "node:test";
import * as assert from "node:assert/strict";

import {
    ACTIONS,
    DEFAULT_TURN_SETTINGS
} from "../src/core/turn_settings.ts";

import {
    SHARED_PLACES,
    from_shared,
    is_profile_json,
    to_buttons,
    to_profile,
    to_shared
} from "../src/core/profile_share.ts";

test("폰 저장 이름과 정수 형식을 사용한다", () => {
    const settings = {
        ...DEFAULT_TURN_SETTINGS,
        loop_on: true,
        loop_min: 45,
        death_resume: false,
        buy_scroll: true,
        scroll_keep: 123,
        buy_tele: false,
        buy_home: true,
        home_clan: true,
        undead_on: true,
        undead_spin_ms: 800,
        turns: 0
    };

    const shared = to_shared(settings);

    assert.equal(shared.huntLoopOn, 1);
    assert.equal(shared.huntLoopMin, 45);
    assert.equal(shared.deathResume, 0);
    assert.equal(shared.autoBuy, 1);
    assert.equal(shared.buyCount, 123);
    assert.equal(shared.tpOn, 0);
    assert.equal(shared.retOn, 1);
    assert.equal(shared.retClan, 1);
    assert.equal(shared.turnUndead, 1);
    assert.equal(shared.undeadSpinMs, 800);
    assert.equal(shared.maxTurns, 0);

    assert.ok(Object.values(shared).every(Number.isInteger));
    assert.ok(is_profile_json(shared));

    for (const id of [
        "attackTele", "attackQuietSec", "rejoinOn", "buyGap",
        "lastLevel", "tpMagic", "intSetIs2"
    ]) {
        assert.equal(Object.hasOwn(shared, id), false);
    }
});

test("옛 귀환 HP 공유 값은 80으로 제한한다", () => {
    for (const hpReturn of [81, 95]) {
        assert.equal(from_shared({ ...DEFAULT_TURN_SETTINGS }, { hpReturn }).settings.hp_return, 80);
    }
});

test("범위 밖 값과 모르는 이름은 기존 설정을 바꾸지 않는다", () => {
    const now = { ...DEFAULT_TURN_SETTINGS };
    const original = { ...now };

    const result = from_shared(now, {
        huntLoopMin: 601,
        hpReturn: 96,
        hpTele: true,
        tpKeep: 1000,
        talkWait: 999,
        maxTurns: 1.5,
        attackTele: 1,
        attackQuietSec: 12,
        rejoinOn: 1,
        buyGap: 500,
        unknownValue: 123,
        lastLevel: 99
    });

    assert.deepEqual(now, original);
    assert.deepEqual(result.settings, original);
    assert.notEqual(result.settings, now);

    assert.ok(result.skipped.includes("공격 알림 텔레포트"));
    assert.ok(result.skipped.includes("공격 알림 대기"));
    assert.ok(result.skipped.includes("다른 기기 접속 후 재접속"));
    assert.ok(result.skipped.includes("방 대여 후 터치 간격"));
    assert.ok(result.skipped.includes("귀환 간격"));
});

test("폰의 두 사냥터 중 현재 이동 방법에 맞는 번호를 고른다", () => {
    for (const place of SHARED_PLACES) {
        const now = { ...DEFAULT_TURN_SETTINGS, last_level: 0 };

        const pc = from_shared(now, {
            pcRoom: 1,
            pcDungeon: place.phone,
            portalDungeon: 3
        });

        assert.equal(pc.error, null);
        assert.equal(pc.settings.route, "PC");
        assert.equal(pc.settings.place, place.pc);
        assert.equal(to_shared(pc.settings).pcDungeon, place.phone);

        const scroll = from_shared(now, {
            pcRoom: 0,
            pcDungeon: 3,
            portalDungeon: place.phone
        });

        assert.equal(scroll.settings.route, "SCROLL");
        assert.equal(scroll.settings.place, place.pc);
        assert.equal(to_shared(scroll.settings).portalDungeon, place.phone);
    }
});

test("일반 사냥터 0번은 50레벨부터 막고 PC방은 허용한다", () => {
    const now = {
        ...DEFAULT_TURN_SETTINGS,
        place: 2,
        last_level: 50
    };

    const blocked = from_shared(now, { pcRoom: 0, portalDungeon: 0 });

    assert.equal(blocked.settings.place, 2);
    assert.ok(blocked.skipped.includes("일그러짐 사냥터"));

    const pc = from_shared(now, { pcRoom: 1, pcDungeon: 0 });

    assert.equal(pc.settings.place, 0);
    assert.equal(pc.settings.route, "PC");

    const allowed = from_shared(
        { ...now, last_level: 49 },
        { pcRoom: 0, portalDungeon: 0 }
    );

    assert.equal(allowed.settings.place, 0);
});

test("MP 관계가 잘못되면 기존 두 값을 유지한다", () => {
    const now = { ...DEFAULT_TURN_SETTINGS };
    const result = from_shared(now, { mpReturn: 80, mpFull: 70 });

    assert.equal(result.settings.mp_return, now.mp_return);
    assert.equal(result.settings.mp_full, now.mp_full);
});

test("PC 단축키는 버튼 객체에만 넣고 다시 읽는다", () => {
    const now = {
        ...DEFAULT_TURN_SETTINGS,
        set_swap: true,
        tele_magic: true
    };

    const { shared, buttons } = to_profile(now);

    for (const action of ACTIONS) {
        if (!product_action("turn", action)) {
            assert.equal(Object.hasOwn(buttons, `pc_key_${action}`), false);
            continue;
        }

        assert.equal(buttons[`pc_key_${action}`], now[action]);
        assert.equal(buttons[`pc_tab_${action}`], now[`${action}_tab`]);
        assert.equal(Object.hasOwn(shared, `pc_key_${action}`), false);
    }

    assert.equal(buttons.intSetIs2, true);
    assert.equal(buttons.tpMagic, true);

    const result = from_shared(
        { ...now, set_swap: false, tele_magic: false },
        shared,
        buttons
    );

    assert.equal(result.error, null);
    assert.equal(result.settings.set_swap, true);
    assert.equal(result.settings.tele_magic, true);
    assert.deepEqual(to_buttons(result.settings), buttons);
});

test("잘못된 키와 탭을 무시하고 충돌은 오류로 반환한다", () => {
    const now = { ...DEFAULT_TURN_SETTINGS };

    const invalid = from_shared(now, {}, {
        pc_key_home: "Ctrl+X",
        pc_tab_home: "F9"
    });

    assert.equal(invalid.settings.home, now.home);
    assert.equal(invalid.settings.home_tab, now.home_tab);

    const conflict = from_shared(now, {}, {
        pc_key_home: now.inn,
        pc_tab_home: now.inn_tab
    });

    assert.ok(conflict.error);
    assert.deepEqual(conflict.settings, now);
});

test("서버의 프로필 객체 제한을 검사한다", () => {
    assert.equal(is_profile_json({ a: 1, b: "문자", c: true }), true);
    assert.equal(is_profile_json({ nested: {} }), false);
    assert.equal(is_profile_json({ value: Infinity }), false);
    assert.equal(is_profile_json({ "잘못된 이름": 1 }), false);
    assert.equal(is_profile_json({ ["a".repeat(41)]: 1 }), false);
    assert.equal(is_profile_json({ a: "가".repeat(101) }), false);
    assert.equal(is_profile_json({ a: "😀".repeat(100) }), true);

    const many = Object.fromEntries(
        Array.from({ length: 301 }, (_, i) => [`key_${i}`, i])
    );

    assert.equal(is_profile_json(many), false);

    const long = Object.fromEntries(
        Array.from({ length: 250 }, (_, i) => [`key_${i}`, "가".repeat(100)])
    );

    assert.equal(is_profile_json(long), false);
});
