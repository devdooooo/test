import test from "node:test";
import assert from "node:assert/strict";

import {
    DEFAULT_TURN_SETTINGS,
    route_place
} from "../src/core/turn_settings.ts";
import type { TurnSettings } from "../src/core/turn_settings.ts";
import {
    PROFILE_STORAGE,
    UNDO_STORAGE,
    apply_profile,
    delete_profile,
    profile_changes,
    read_profiles,
    save_profile
} from "../src/core/profile.ts";

test("옛 프로필의 귀환 HP만 80으로 제한한다", () => {
    const old = { ...DEFAULT_TURN_SETTINGS, hp_return: 95 };
    assert.equal(apply_profile(DEFAULT_TURN_SETTINGS, old).hp_return, 80);
    assert.throws(() => apply_profile(DEFAULT_TURN_SETTINGS, { ...old, hp_return: 96 }));
});

test("프로필과 되돌리기 저장 이름이 다르다", () => {
    assert.equal(PROFILE_STORAGE, "turn_profiles");
    assert.equal(UNDO_STORAGE, "turn_profile_undo");
});

test("빈 자리부터 저장하고 세 자리를 넘기지 않는다", () => {
    const s = { ...DEFAULT_TURN_SETTINGS };
    const first = save_profile([], 0, "첫 번째", s, 100);
    const second = save_profile(first, 0, "두 번째", s, 200);
    const third = save_profile(second, 0, "세 번째", s, 300);

    assert.deepEqual(third.map((p) => p.id), [1, 2, 3]);
    assert.equal(first.length, 1);

    assert.throws(
        () => save_profile(third, 0, "네 번째", s, 400),
        /3개/
    );

    const removed = delete_profile(third, 2);
    const reused = save_profile(removed, 0, "새 자리", s, 500);

    assert.deepEqual(removed.map((p) => p.id), [1, 3]);
    assert.equal(reused[1]?.name, "새 자리");
    assert.equal(third[1]?.name, "두 번째");
});

test("같은 자리에 덮어쓰고 이름은 20자까지 저장한다", () => {
    const s = { ...DEFAULT_TURN_SETTINGS };
    const first = save_profile([], 1, "기본", s, 100);
    const next = save_profile(first, 1, `  ${"가".repeat(25)}  `, s, 200);

    assert.equal(next.length, 1);
    assert.equal(next[0]?.name, "가".repeat(20));
    assert.equal(next[0]?.saved_at, 200);
    assert.equal(first[0]?.name, "기본");

    assert.throws(() => save_profile([], 4, "잘못된 자리", s, 0));
    assert.throws(() => save_profile([], 1, "  ", s, 0));
    assert.throws(() => save_profile([], 1, "잘못된 시각", s, NaN));
});

test("프로필은 설정 복사본과 단축키를 복원하고 현재 레벨을 유지한다", () => {
    const saved: TurnSettings = {
        ...DEFAULT_TURN_SETTINGS,
        hp_return: 42,
        potion: "F10",
        potion_tab: "F3",
        potion_on: true,
        buff1: "F5",
        set_swap: true,
        tele_magic: false,
        place: 1,
        last_level: 30
    };

    const profiles = save_profile([], 1, "사냥", saved, 100);
    saved.hp_return = 70;

    const now = {
        ...DEFAULT_TURN_SETTINGS,
        last_level: 56
    };

    const applied = apply_profile(now, profiles[0]!);

    assert.equal(applied.hp_return, 42);
    assert.equal(applied.potion, "F10");
    assert.equal(applied.potion_tab, "F3");
    assert.equal(applied.potion_on, true);
    assert.equal(applied.buff1, "F5");
    assert.equal(applied.set_swap, true);
    assert.equal(applied.tele_magic, false);
    assert.equal(applied.last_level, 56);
    assert.equal(now.hp_return, 35);

    applied.hp_return = 60;

    assert.equal(profiles[0]?.settings.hp_return, 42);
});

test("변경 목록은 폰 이름표와 단위를 사용한다", () => {
    const now = { ...DEFAULT_TURN_SETTINGS };
    const next = {
        ...now,
        loop_on: true,
        loop_min: 30,
        hp_return: 40,
        turns: 10,
        scroll_min: 5,
        potion: "F10",
        last_level: 45
    };

    assert.deepEqual(profile_changes(now, next), [
        { label: "시간마다 귀환", from: "꺼짐", to: "켜짐" },
        { label: "귀환 간격", from: "20분", to: "30분" },
        { label: "귀환 HP", from: "35%", to: "40%" },
        { label: "최대 반복", from: "0회", to: "10회" },
        { label: "축순 구매 기준", from: "1개 미만", to: "5개 미만" }
    ]);
});

test("현재 레벨로 갈 수 없는 일반 땅은 비교와 적용에서 제외한다", () => {
    const now: TurnSettings = {
        ...DEFAULT_TURN_SETTINGS,
        last_level: 50,
        place: 2,
        other_place: 1
    };

    const next: TurnSettings = {
        ...DEFAULT_TURN_SETTINGS,
        route: "PC",
        last_level: 40,
        place: 3,
        other_place: 0
    };

    const changes = profile_changes(now, next);

    assert.equal(changes.some((c) => c.label === "일그러짐 사냥터"), false);
    assert.deepEqual(changes.find((c) => c.label === "PC방 사냥터"), {
        label: "PC방 사냥터",
        from: "버림받은 자들의 땅:심연",
        to: "그림자 신전 2층"
    });

    const applied = apply_profile(now, next);

    assert.equal(applied.route, "PC");
    assert.equal(route_place(applied, "PC"), 3);
    assert.equal(route_place(applied, "SCROLL"), 2);
    assert.equal(applied.last_level, 50);
});

test("깨진 프로필을 제외하고 같은 자리는 최신 기록을 남긴다", () => {
    const settings = { ...DEFAULT_TURN_SETTINGS };
    const valid = { id: 1, name: "기본", saved_at: 100, settings };

    const list = read_profiles([
        null,
        [],
        valid,
        { ...valid, id: 4 },
        { ...valid, id: 2, settings: {} },
        { ...valid, id: 2, name: "" },
        { ...valid, id: 2, saved_at: "100" },
        { ...valid, id: 2, settings: { ...settings, loop_min: "30" } },
        { ...valid, id: 3, settings: { ...settings, tele_keep: 1000 } },
        { ...valid, name: "최신", saved_at: 300 },
        { ...valid, name: "과거", saved_at: 200 }
    ]);

    assert.equal(list.length, 1);
    assert.equal(list[0]?.name, "최신");
    assert.deepEqual(read_profiles(null), []);
    assert.deepEqual(read_profiles({}), []);
});
