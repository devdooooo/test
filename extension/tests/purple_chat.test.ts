import test from "node:test";
import assert from "node:assert/strict";
import { close_purple_chat } from "../src/ext/purple_chat.ts";

function fixture(value = "", count = 1, left = 0) {
    const calls: string[] = [];
    const node = (x: number, width: number) => ({
        getBoundingClientRect: () => ({
            left: x, right: x + width, width, height: 16, top: 84, bottom: 100
        }),
        checkVisibility: () => true,
        contains(other: unknown) { return other === this; },
        matches: () => false,
        closest: () => null
    });
    const button = (innerText: string, x: number) => ({
        ...node(x, 10), innerText, click: () => calls.push(innerText)
    });
    const buttons = [button("보내기", 80), ...Array(count).fill(button("닫기", 90))];
    const group = {
        querySelector: () => null,
        querySelectorAll: (key: string) => key === "input, textarea" ? [field] : buttons
    };
    const field = {
        ...node(0, 80), placeholder: "대화를 입력해 주세요.", value, parentElement: group
    };
    const video = {
        isConnected: true, readyState: 4,
        getBoundingClientRect: () => ({ left, right: left + 100, top: 0, bottom: 100 }),
        focus: () => calls.push("영상")
    };
    const doc = {
        hasFocus: () => true, activeElement: video,
        querySelectorAll: (key: string) => key === "video" ? [video] : [field],
        elementFromPoint: (x: number) => x < 80 ? field : buttons[1]
    };
    const selector = { session: 2, revision: 3, read: () => ({ video, identity: 4 }) };
    // 실제 페이지 주입과 마찬가지로 바깥 모듈에 의존하지 않아야 한다.
    const run = new Function("globalThis", "document", "location",
        `return (${close_purple_chat.toString()})(1, 2, 3, 4)`);
    run({ dudu_video_selectors: { 1: selector } }, doc,
        { origin: "https://purpleon.plaync.com", pathname: "/webplay/linclassic" });
    assert.equal(field.value, value);
    return calls;
}

test("빈 채팅칸의 닫기만 누르고 영상에 초점을 돌린다", () => {
    assert.deepEqual(fixture(), ["닫기", "영상"]);
});

test("닫기가 없거나 둘이면 보내기를 포함해 아무것도 누르지 않는다", () => {
    assert.deepEqual(fixture("", 0), []);
    assert.deepEqual(fixture("", 2), []);
});

test("입력 중인 칸과 다른 영상의 칸은 그대로 둔다", () => {
    assert.deepEqual(fixture("작성 중"), []);
    assert.deepEqual(fixture(" "), []);
    assert.deepEqual(fixture("", 1, 110), []);
});
