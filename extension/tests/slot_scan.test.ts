import test from "node:test";
import assert from "node:assert/strict";

import {
    judge_slot,
    scan_slots,
    slot_fixes,
    SlotScanError,
    valid_slot_book,
    valid_slot_icon,
    valid_slot_icons
} from "../src/core/slot_scan.ts";
import type {
    SlotBook,
    SlotIcons,
    SlotScanPort
} from "../src/core/slot_scan.ts";
import {
    DEFAULT_TURN_SETTINGS,
    NONE
} from "../src/core/turn_settings.ts";
import type { TurnTab } from "../src/core/turn_settings.ts";
import {
    needs_keys_upgrade,
    read_hunt_settings,
    stored_hunt_settings
} from "../src/ext/hunt_settings.ts";

const ICON = "data:image/png;base64,"
    + "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwC"
    + "AAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=";

function page(tab: SlotIcons["tab"]): SlotIcons {
    return {
        tab,
        slots: Array.from({ length: 8 }, () => tab === null ? null : 10),
        icons: Array.from({ length: 8 }, () => ICON)
    };
}

function book(): SlotBook {
    return {
        F1: page(1),
        F2: page(2),
        F3: page(3)
    };
}

function fake_port(initial: SlotIcons["tab"] = 2) {
    let current_tab = initial;
    let now = 0;
    let active = true;
    let focus_count = 0;
    let reads = 0;

    const pressed: TurnTab[] = [];
    const frames: SlotIcons["tab"][] = [];

    const port: SlotScanPort = {
        now: () => now,
        current: () => active,

        async read(timeout) {
            if (timeout < 100) {
                now += timeout;
                throw new SlotScanError("새 화면 대기 시간 초과");
            }

            now += 100;
            reads++;

            const tab = frames.length > 0 ? frames.shift()! : current_tab;
            return page(tab);
        },

        async focus() {
            focus_count++;
        },

        async press(tab) {
            pressed.push(tab);
            current_tab = Number(tab.slice(1)) as 1 | 2 | 3;
        }
    };

    return {
        port,
        pressed,
        frames,
        stop: () => {
            active = false;
        },
        focus_count: () => focus_count,
        reads: () => reads,
        now: () => now
    };
}

test("세 탭을 읽고 처음 탭으로 돌아간다", async () => {
    for (const initial of [1, 2, 3] as const) {
        const fake = fake_port(initial);
        const result = await scan_slots(fake.port);

        assert.equal(valid_slot_book(result), true);
        assert.equal(fake.pressed.length, 3);
        assert.equal(fake.pressed.at(-1), `F${initial}`);
        assert.equal(fake.focus_count(), 1);
        assert.equal(fake.reads(), 7);

        for (const key of fake.pressed) {
            assert.match(key, /^F[123]$/);
            assert.doesNotMatch(key, /^F(?:[5-9]|1[0-2])$/);
            assert.notEqual(key, "Alt+G");
        }
    }
});

test("처음 탭을 모르면 포커스와 키 입력을 하지 않는다", async () => {
    const fake = fake_port(null);

    await assert.rejects(scan_slots(fake.port), /처음 탭/);

    assert.deepEqual(fake.pressed, []);
    assert.equal(fake.focus_count(), 0);
});

test("탭이 연속 두 번 확인될 때까지 기다린다", async () => {
    const fake = fake_port(2);

    fake.frames.push(2, 1, 2, 1, 1);

    await scan_slots(fake.port);

    assert.equal(fake.reads(), 9);
    assert.deepEqual(fake.pressed, ["F1", "F3", "F2"]);
});

test("탭 전환 실패는 한 번만 재시도하고 처음 탭으로 복귀한다", async () => {
    const fake = fake_port(2);

    fake.port.press = async (tab) => {
        fake.pressed.push(tab);
    };

    await assert.rejects(scan_slots(fake.port), /두 번/);

    assert.deepEqual(fake.pressed, ["F1", "F1", "F2"]);
    assert.ok(fake.now() >= 3000);
});

test("도중 정지하면 복귀 키를 포함해 추가 입력이 없다", async () => {
    const fake = fake_port(2);
    const original = fake.port.read;

    fake.port.read = async (timeout) => {
        const result = await original(timeout);

        if (fake.pressed.length === 1) {
            fake.stop();
        }

        return result;
    };

    await assert.rejects(scan_slots(fake.port), /중지/);
    assert.deepEqual(fake.pressed, ["F1"]);
});

test("처음 화면 응답이 잘못되면 아무 키도 누르지 않는다", async () => {
    const fake = fake_port();

    fake.port.read = async () => ({
        ...page(2),
        icons: []
    });

    await assert.rejects(scan_slots(fake.port), /응답/);
    assert.deepEqual(fake.pressed, []);
});

test("전환 중 판독 실패 시 처음 탭으로 복귀한다", async () => {
    const fake = fake_port(2);
    const original = fake.port.read;
    let failed = false;

    fake.port.read = async (timeout) => {
        if (!failed && fake.pressed.length === 1) {
            failed = true;
            throw new SlotScanError("판독 실패");
        }

        return original(timeout);
    };

    await assert.rejects(scan_slots(fake.port), /판독 실패/);
    assert.deepEqual(fake.pressed, ["F1", "F2"]);
});

test("이전 여관열쇠 기본값은 한 번만 F2로 옮긴다", () => {
    const old = Object.freeze({
        inn: "F10",
        inn_tab: "F1"
    });

    assert.equal(needs_keys_upgrade(old), true);

    const first = read_hunt_settings(old);
    assert.equal(first.settings.inn_tab, "F2");
    assert.equal(old.inn_tab, "F1");

    const saved = stored_hunt_settings({
        ...first.settings,
        inn_tab: "F1"
    });

    assert.equal(needs_keys_upgrade(saved), false);
    assert.equal(typeof saved.keys_version, "number");
    assert.equal(read_hunt_settings(saved).settings.inn_tab, "F1");
});

test("다른 여관열쇠 위치는 옮기지 않는다", () => {
    assert.equal(
        read_hunt_settings({ inn: "F5", inn_tab: "F1" }).settings.inn_tab,
        "F1"
    );

    assert.equal(
        read_hunt_settings({ inn: "F10", inn_tab: "F3" }).settings.inn_tab,
        "F3"
    );
});

test("그림을 읽기 전에는 아직 안 읽음으로 표시한다", () => {
    const settings = { ...DEFAULT_TURN_SETTINGS };

    assert.equal(judge_slot(settings, "inn", null).message, "아직 안 읽음");
    assert.equal(judge_slot(settings, "inn", null).level, "normal");
});

test("같은 칸에 배정한 두 물건 모두 오류다", () => {
    const settings = {
        ...DEFAULT_TURN_SETTINGS,
        talk: "F6"
    };

    for (const action of ["scroll", "talk"] as const) {
        const result = judge_slot(settings, action, null);

        assert.equal(result.message, "같은 칸");
        assert.equal(result.level, "error");
    }
});

test("빈 칸과 판독 실패를 구분한다", () => {
    const settings = { ...DEFAULT_TURN_SETTINGS };
    const values = book();

    values.F1.slots[7] = "empty";

    const empty = judge_slot(settings, "home", values);

    assert.equal(empty.message, "빈 칸");
    assert.equal(empty.level, "error");
    assert.equal(empty.icon, ICON);

    values.F1.slots[7] = null;

    const unknown = judge_slot(settings, "home", values);

    assert.equal(unknown.message, "못 읽음 · 눈으로 확인");
    assert.equal(unknown.level, "warning");
});

test("여관열쇠 빈 칸은 경고만 하고 PC방에서는 축순을 보지 않는다", () => {
    const settings = { ...DEFAULT_TURN_SETTINGS };
    const values = book();

    values.F2.slots[5] = "empty";
    assert.equal(judge_slot(settings, "inn", values).level, "warning");

    values.F2.slots[1] = "empty";
    assert.equal(judge_slot(settings, "scroll", values).level, "error");

    values.F2.slots[3] = "empty";
    assert.equal(judge_slot(settings, "talk", values).level, "warning");

    settings.route = "PC";
    assert.equal(judge_slot(settings, "scroll", values).level, "normal");
    assert.equal(judge_slot(settings, "talk", values).level, "error");
});

test("그림을 모르는 축순과 귀환의 숫자 없음은 경고다", () => {
    const values = book();
    const settings = { ...DEFAULT_TURN_SETTINGS };

    values.F2.slots[1] = "none";
    values.F1.slots[7] = "none";
    values.F2.slots[5] = "none";

    for (const action of ["scroll", "home"] as const) {
        const result = judge_slot(settings, action, values);

        assert.equal(result.message, "개수가 안 보여요");
        assert.equal(result.level, "warning");
    }

    assert.equal(judge_slot(settings, "inn", values).message, "아이콘 확인");
});

test("숫자 0도 실제 개수로 표시한다", () => {
    const values = book();
    values.F2.slots[1] = 0;

    const result = judge_slot(
        { ...DEFAULT_TURN_SETTINGS },
        "scroll",
        values
    );

    assert.equal(result.count, 0);
    assert.equal(result.message, "아이콘 확인");
});

test("ATS Alt+G와 사용하지 않는 키는 그림을 표시하지 않는다", () => {
    const settings = {
        ...DEFAULT_TURN_SETTINGS,
        medi: NONE
    };

    const ats = judge_slot(settings, "ats", book());
    const medi = judge_slot(settings, "medi", book());

    assert.equal(ats.message, "탭 없음");
    assert.equal(ats.icon, null);
    assert.equal(medi.message, "안 씀");
    assert.equal(medi.icon, null);
});

test("PNG 데이터 URL 형식과 길이를 검사한다", () => {
    assert.equal(valid_slot_icon(ICON), true);
    assert.equal(valid_slot_icon("https://example.com/icon.png"), false);
    assert.equal(valid_slot_icon("data:image/svg+xml;base64,AAAA"), false);
    assert.equal(valid_slot_icon(ICON + "!"), false);
    assert.equal(valid_slot_icon(ICON + "\n"), false);

    assert.equal(
        valid_slot_icon("data:image/png;base64," + "A".repeat(21000)),
        false
    );
});

test("칸 응답의 수와 값 범위를 검사한다", () => {
    assert.equal(valid_slot_icons(page(1)), true);
    assert.equal(valid_slot_icons(page(null)), true);
    assert.equal(valid_slot_icons({ ...page(1), tab: 4 }), false);
    assert.equal(valid_slot_icons({ ...page(1), icons: [] }), false);
    assert.equal(valid_slot_icons({ ...page(1), slots: [] }), false);
    assert.equal(valid_slot_icons({ ...page(1), extra: true }), false);
    assert.equal(valid_slot_icons({ ...page(1), tab: null }), false);

    for (const value of [-1, 100000, 1.5, NaN, "unknown", {}, undefined]) {
        const result = page(1);

        assert.equal(valid_slot_icons({
            ...result,
            slots: [value, ...result.slots.slice(1)]
        }), false);
    }

    assert.equal(valid_slot_book(book()), true);
    assert.equal(valid_slot_book({ ...book(), F1: page(2) }), false);
    assert.equal(valid_slot_book({ F1: page(1) }), false);
});

test("세 주문서는 그림이 맞고 숫자가 없으면 단축키 점검에 한 장으로 표시", () => {
    const values = book();
    const settings = { ...DEFAULT_TURN_SETTINGS, tele: "F11" };
    for (const [action, id] of [["tele", "TP"], ["home", "RET"], ["scroll", "TELE"]] as const) {
        const page = values[settings[`${action}_tab`]];
        const index = Number(settings[action].slice(1)) - 5;
        page.slots[index] = "none";
        page.ids ??= Array(8).fill(null);
        page.ids![index] = id;
        assert.ok(valid_slot_book(values));
        assert.equal(judge_slot(settings, action, values).count, 1);
        assert.equal(judge_slot(settings, action, values).level, "normal");
    }
    values.F2.ids![6] = "TELEPORT";
    assert.equal(judge_slot(settings, "tele", values).count, null);
});

test("장비교환이 턴 언데드 칸이면 오류로 보이고 맞는 칸을 찾아 준다", () => {
    const icons = book();
    icons.F1.ids = [null, null, null, null, "TURN", null, null, null];
    icons.F2.ids = ["TURN", null, null, "TALK", "EQUIP", null, null, null];
    icons.F3.ids = ["EQUIP", null, null, null, null, null, null, null];
    const settings = {
        ...DEFAULT_TURN_SETTINGS, set: "F9", set_tab: "F1" as const,
        undead: "F5", undead_tab: "F2" as const
    };
    const result = judge_slot(settings, "set", icons);

    assert.equal(result.level, "error");
    assert.match(result.message, /턴 언데드 그림/);
    assert.deepEqual(slot_fixes(settings, icons, () => true),
        [{ action: "set", tab: "F2", key: "F9" }]);

    // 맞는 칸에 있으면 같은 그림이 다른 칸에 또 있어도 옮기지 않는다.
    assert.deepEqual(slot_fixes({ ...settings, set_tab: "F2" }, icons, () => true), []);
    // 다른 기능이 쓰는 칸으로는 옮기지 않는다.
    assert.deepEqual(slot_fixes({ ...settings, potion_on: true, potion: "F9", potion_tab: "F2" }, icons, () => true),
        [{ action: "set", tab: "F3", key: "F5" }]);
    // 못 알아본 그림은 그대로 둔다.
    icons.F1.ids = Array(8).fill(null);
    assert.deepEqual(slot_fixes(settings, icons, () => true), []);
    assert.deepEqual(slot_fixes(settings, null, () => true), []);
});

test("세 칸을 차례로 옮기다가 끝이 막히면 앞의 칸도 옮기지 않는다", () => {
    const icons = book();
    icons.F1.ids = [null, null, "EQUIP", null, "RED", null, null, null];
    icons.F2.ids = ["MEDI", null, null, null, null, null, null, null];
    const settings = { ...DEFAULT_TURN_SETTINGS, undead: "F5", undead_tab: "F2" as const };

    assert.deepEqual(slot_fixes(settings, icons, () => true), []);
});
