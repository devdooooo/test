import test from "node:test";
import assert from "node:assert/strict";

import {
    DEFAULT_TURN_SETTINGS,
    NONE
} from "../src/core/turn_settings.ts";

import {
    read_hunt_settings,
    validate_hunt_settings
} from "../src/ext/hunt_settings.ts";

test("저장한 설정이 없으면 기본 한 바퀴를 사용한다", () => {
    const result = read_hunt_settings(undefined);

    assert.equal(result.error, null);
    assert.equal(result.settings.turns, 1);
    assert.deepEqual(result.settings, DEFAULT_TURN_SETTINGS);
});

test("기존 설정이 일부만 있어도 나머지 기본값을 유지한다", () => {
    const result = read_hunt_settings({
        place: 3,
        hp_return: 42,
        mp_return: 12,
        turns: 5
    });

    assert.equal(result.error, null);
    assert.equal(result.settings.place, 3);
    assert.equal(result.settings.hp_return, 42);
    assert.equal(result.settings.mp_return, 12);
    assert.equal(result.settings.turns, 5);
    assert.equal(result.settings.scroll, DEFAULT_TURN_SETTINGS.scroll);
    assert.equal(result.settings.tele_idle_sec, DEFAULT_TURN_SETTINGS.tele_idle_sec);
});

test("중복 키 오류 문구를 그대로 전달한다", () => {
    const result = validate_hunt_settings({
        ...DEFAULT_TURN_SETTINGS,
        home: DEFAULT_TURN_SETTINGS.scroll
    });

    assert.equal(
        result.error,
        "축순와 귀환에 같은 키(F6)를 쓸 수 없어요"
    );
});

test("선택 항목은 없음으로 저장할 수 있다", () => {
    const result = validate_hunt_settings({
        ...DEFAULT_TURN_SETTINGS,
        tele: NONE,
        medi: NONE,
        set: NONE
    });

    assert.equal(result.error, null);
    assert.equal(result.settings.tele, NONE);
    assert.equal(result.settings.medi, NONE);
    assert.equal(result.settings.set, NONE);
});

test("잘못된 입력값을 기본값으로 바꿔 사냥을 시작하지 않는다", () => {
    for (const change of [
        { turns: 0 },
        { turns: 1.5 },
        { turns: NaN },
        { turns: Number.MAX_SAFE_INTEGER + 1 },
        { hp_return: 0 },
        { hp_return: 101 },
        { mp_return: -1 },
        { mp_return: 97 },
        { place: 5 },
        { home: "Escape" },
        { scroll: NONE }
    ]) {
        const result = validate_hunt_settings({
            ...DEFAULT_TURN_SETTINGS,
            ...change
        });

        assert.notEqual(result.error, null);
    }
});

test("예전 공통 탭은 새 탭 설정이 없을 때 이어 쓴다", () => {
    const result = read_hunt_settings({
        tab: "F2",
        scroll_tab: "F3"
    });

    assert.equal(result.error, null);
    assert.equal(result.settings.scroll_tab, "F3");
    assert.equal(result.settings.tele_tab, "F2");
    assert.equal(result.settings.home_tab, "F2");
    assert.equal(result.settings.inn_tab, "F2");
    assert.equal(result.settings.set_tab, "F2");
    assert.equal(result.settings.medi_tab, "F2");
    assert.equal(result.settings.ats_tab, "F2");
    assert.equal(Object.hasOwn(result.settings, "tab"), false);
});

test("다른 탭에는 같은 키를 지정할 수 있다", () => {
    const result = validate_hunt_settings({
        ...DEFAULT_TURN_SETTINGS,
        scroll: "F6",
        scroll_tab: "F2",
        home: "F6",
        home_tab: "F1"
    });

    assert.equal(result.error, null);
});

test("같은 탭의 같은 키는 거절한다", () => {
    const result = validate_hunt_settings({
        ...DEFAULT_TURN_SETTINGS,
        scroll: "F6",
        scroll_tab: "F2",
        home: "F6",
        home_tab: "F2"
    });

    assert.match(result.error ?? "", /같은 키/);
});

test("ATS에 슬롯 키를 배정하면 해당 탭의 중복을 검사한다", () => {
    const result = validate_hunt_settings({
        ...DEFAULT_TURN_SETTINGS,
        ats: "F6",
        ats_tab: "F1"
    });

    assert.match(result.error ?? "", /같은 키/);
});

test("F1부터 F3까지는 슬롯 키로 사용할 수 없다", () => {
    for (const key of ["F1", "F2", "F3", "F4", "Alt+G"]) {
        const result = validate_hunt_settings({
            ...DEFAULT_TURN_SETTINGS,
            scroll: key
        });

        assert.notEqual(result.error, null);
    }
});

test("설정 읽기는 원본을 바꾸지 않는다", () => {
    const raw = Object.freeze({
        ...DEFAULT_TURN_SETTINGS,
        turns: 3,
        place: 4
    });

    const result = read_hunt_settings(raw);

    assert.equal(result.error, null);
    assert.notEqual(result.settings, raw);
    assert.equal(raw.turns, 3);
    assert.equal(raw.place, 4);
});
