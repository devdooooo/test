import test from "node:test";
import assert from "node:assert/strict";
import { RemoteEyes, valid_look } from "../src/ext/remote_eyes.ts";
import type { Look } from "../src/core/eyes.ts";
import { valid_scene_ask, type SceneAsk } from "../src/ext/protocol.ts";

function make_look(sequence = 1): Look {
    return {
        at: Date.now(),
        sequence,
        hp: 90,
        mp: 75,
        zone: "SAFE",
        zone_seen: true,
        town_combat: false,
        place: "OREN",
        other_place: false,
        ats: false,
        ats_time: false,
        black: 0.1
    };
}

function make_eyes(): { eyes: RemoteEyes; sent: SceneAsk[] } {
    const sent: SceneAsk[] = [];
    const eyes = new RemoteEyes((message) => {
        sent.push(message);
    });

    return { eyes, sent };
}

function answer(eyes: RemoteEyes, id: number, value: unknown): void {
    eyes.receive({ action: "answer", id, value });
}

test("새 화면만 보관하고 기다리던 요청을 깨운다", async () => {
    const { eyes } = make_eyes();
    const first = make_look();

    assert.equal(eyes.look(), null);

    eyes.receive({ action: "look", look: first });
    assert.deepEqual(eyes.look(), first);

    const waiting = eyes.next(1, 1000);

    eyes.receive({
        action: "look",
        look: { ...first, hp: 1 }
    });

    assert.equal(eyes.look()?.hp, 90);

    const second = make_look(2);
    eyes.receive({ action: "look", look: second });

    assert.deepEqual(await waiting, second);
    assert.deepEqual(await eyes.next(1, 100), second);
    assert.equal(await eyes.next(2, 0), null);

    eyes.disconnect();
});

test("1.5초가 지난 화면은 look과 next에서 사용하지 않는다", async () => {
    const { eyes } = make_eyes();
    const original_now = Date.now;
    let now = original_now();

    try {
        Date.now = () => now;

        eyes.receive({ action: "look", look: make_look() });

        assert.equal(eyes.look()?.sequence, 1);

        now += 1500;
        assert.equal(eyes.look()?.sequence, 1);

        now++;
        assert.equal(eyes.look(), null);
        assert.equal(await eyes.next(0, 0), null);

        eyes.receive({ action: "look", look: make_look(2) });

        assert.equal(eyes.look()?.sequence, 2);
    } finally {
        Date.now = original_now;
        eyes.disconnect();
    }
});

test("잘못된 화면 값은 반영하지 않는다", () => {
    const { eyes } = make_eyes();
    const now = Date.now();
    const first = make_look();

    eyes.receive({ action: "look", look: first });

    const invalid = [
        { hp: 101 },
        { mp: -1 },
        { hp: NaN },
        { zone: "OTHER" },
        { place: "UNKNOWN" },
        { other_place: 1 },
        { ats: "true" },
        { at: now - 5000 },
        { at: now + 5000 },
        { sequence: 1.5 },
        { black: Infinity },
        { black: 1.01 },
        { extra: true }
    ];

    for (const change of invalid) {
        const value = { ...first, sequence: 2, ...change };

        assert.equal(valid_look(value, now), false);
        eyes.receive({ action: "look", look: value });
    }

    assert.deepEqual(eyes.look(), first);
    eyes.disconnect();
});

test("응답 순서가 바뀌어도 번호로 짝을 맞춘다", async () => {
    const { eyes, sent } = make_eyes();

    const equip = eyes.equip();
    const lines = eyes.lines();

    assert.equal(sent.length, 2);
    assert.notEqual(sent[0]!.id, sent[1]!.id);

    answer(eyes, sent[1]!.id, [{ y: 120, yellow: true }]);
    answer(eyes, sent[0]!.id, 2);

    assert.equal(await equip, 2);
    assert.deepEqual(await lines, [{ y: 120, yellow: true }]);

    eyes.disconnect();
});

test("찾기와 포탈 요청에 필요한 값을 보낸다", async () => {
    const { eyes, sent } = make_eyes();

    const result = eyes.find("bookmark");
    const portal = eyes.portal(true, [{ x: 80, y: 90 }]);

    assert.deepEqual(sent[0], {
        action: "ask",
        id: sent[0]!.id,
        kind: "find",
        name: "bookmark"
    });

    assert.deepEqual(sent[1], {
        action: "ask",
        id: sent[1]!.id,
        kind: "portal",
        previous: true,
        avoid: [{ x: 80, y: 90 }]
    });

    answer(eyes, sent[0]!.id, []);
    answer(eyes, sent[1]!.id, null);

    assert.deepEqual(await result, []);
    assert.equal(await portal, null);
    eyes.disconnect();
});

test("잘못된 장비와 좌표 응답은 거절한다", async () => {
    const { eyes, sent } = make_eyes();

    const equip = eyes.equip();
    answer(eyes, sent[0]!.id, 3);
    await assert.rejects(equip, /올바르지/);

    const lines = eyes.lines();
    answer(eyes, sent[1]!.id, [{ y: 1080, yellow: false }]);
    await assert.rejects(lines, /올바르지/);

    const found = eyes.find("bookmark");

    answer(eyes, sent[2]!.id, [{
        x: 1440,
        y: 20,
        left: 1430,
        top: 10,
        width: 20,
        height: 20,
        score: 0.98,
        yellow: false
    }]);

    await assert.rejects(found, /올바르지/);

    const portal = eyes.portal(false, []);

    answer(eyes, sent[3]!.id, {
        at: Date.now(),
        label: { x: 100, y: 100 },
        clear: true,
        pick: { x: -1, y: 200, free: 1, visible: 1 }
    });

    await assert.rejects(portal, /올바르지/);
    eyes.disconnect();
});

test("축소본 크기와 화소 범위를 확인한다", async () => {
    const { eyes, sent } = make_eyes();
    const pixels = new Array<number>(72 * 42).fill(127);

    const first = eyes.thumb();
    answer(eyes, sent[0]!.id, pixels);

    const value = await first;

    assert.ok(value instanceof Uint8Array);
    assert.equal(value.length, 72 * 42);
    assert.equal(value[0], 127);

    const second = eyes.thumb();
    answer(eyes, sent[1]!.id, [1, 2]);
    await assert.rejects(second, /올바르지/);

    const third = eyes.thumb();
    pixels[0] = 256;
    answer(eyes, sent[2]!.id, pixels);
    await assert.rejects(third, /올바르지/);

    eyes.disconnect();
});

test("마법 칸만 숫자 검사에서 제외하도록 요청한다", async () => {
    const { eyes, sent } = make_eyes();
    const pending = eyes.slots(1000, 14);
    const request = sent[0]!;
    assert.ok(valid_scene_ask(request));
    assert.ok(request.kind === "slots" && request.spellCell === 14);
    for (const cell of [-1, 24, 1.2, "14"]) {
        assert.equal(valid_scene_ask({ ...request, spellCell: cell }), false);
    }
    const value = {
        tab: 2,
        slots: ["none", 28, null, "empty", 1, "none", null, 7],
        travel: [null, null, null, null, null, null, "spell", "home"]
    };
    answer(eyes, request.id, value);
    assert.deepEqual(await pending, value);
    eyes.disconnect();
});

test("탭과 F5부터 F12까지의 값을 순서대로 받는다", async () => {
    const { eyes, sent } = make_eyes();

    const pending = eyes.slots();
    const value = {
        tab: 2,
        slots: ["none", 28, null, "empty", 1, "none", 14, 7]
    };

    assert.equal(sent[0]?.kind, "slots");

    answer(eyes, sent[0]!.id, value);

    assert.deepEqual(await pending, value);
    eyes.disconnect();
});

test("잘못된 탭과 슬롯 범위를 거절한다", async () => {
    const { eyes, sent } = make_eyes();

    for (const value of [
        { tab: 0, slots: Array(8).fill(null) },
        { tab: 4, slots: Array(8).fill(null) },
        { tab: null, slots: Array(8).fill(1) },
        { tab: 1, slots: Array(7).fill(null) },
        { tab: 1, slots: Array(8).fill(-1) },
        { tab: 1, slots: Array(8).fill(100000) },
        { tab: 1, slots: Array(8).fill(1.5) },
        { tab: 1, slots: Array(8).fill("14") }
    ]) {
        const pending = eyes.slots();

        answer(eyes, sent.at(-1)!.id, value);

        await assert.rejects(pending, /올바르지/);
    }

    eyes.disconnect();
});

test("페이지에서 보낸 오류를 전달한다", async () => {
    const { eyes, sent } = make_eyes();
    const result = eyes.equip();

    eyes.receive({
        action: "answer",
        id: sent[0]!.id,
        error: "새 화면이 없습니다."
    });

    await assert.rejects(result, /새 화면이 없습니다/);
    eyes.disconnect();
});

test("연결을 끊으면 화면과 대기 요청을 모두 정리한다", async () => {
    const { eyes, sent } = make_eyes();

    eyes.receive({ action: "look", look: make_look() });

    const equip = eyes.equip();
    const find = eyes.find("bookmark");
    const next = eyes.next(1, 10000);

    eyes.disconnect();
    eyes.disconnect();

    await Promise.all([
        assert.rejects(equip, /연결이 끊어졌습니다/),
        assert.rejects(find, /연결이 끊어졌습니다/),
        assert.rejects(next, /연결이 끊어졌습니다/)
    ]);

    assert.equal(eyes.look(), null);

    answer(eyes, sent[0]!.id, 1);
    eyes.receive({ action: "look", look: make_look(2) });

    assert.equal(eyes.look(), null);
    await assert.rejects(eyes.lines(), /연결이 끊어졌습니다/);
    assert.equal(sent.length, 2);
});

test("3초 동안 답이 없으면 요청을 끝낸다", async () => {
    const { eyes, sent } = make_eyes();
    const result = eyes.equip();

    await assert.rejects(result, /3초/);

    answer(eyes, sent[0]!.id, 1);

    const next = eyes.equip();
    answer(eyes, sent[1]!.id, 2);

    assert.equal(await next, 2);
    eyes.disconnect();
});

test("범위를 넘게 잘못 읽은 숫자는 오류가 아니라 못 읽음이다", async () => {
    const { eyes, sent } = make_eyes();
    const point = { x: 500, y: 300 };
    const asks = [eyes.shop_qty(point), eyes.unit_price(point), eyes.weight()];

    answer(eyes, sent[0]!.id, 99999);
    answer(eyes, sent[1]!.id, 2147483647);
    answer(eyes, sent[2]!.id, 101);
    assert.deepEqual(await Promise.all(asks), [null, null, null]);

    const wrong = eyes.shop_qty(point);
    answer(eyes, sent[3]!.id, 1.5);
    await assert.rejects(wrong, /응답이 올바르지 않습니다/);
});
