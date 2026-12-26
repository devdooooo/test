import assert from "node:assert/strict";
import { test } from "node:test";
import {
    choose_video,
    same_video_layout,
    video_candidates
} from "../src/core/video_selection.ts";
import type { VideoCandidate } from "../src/core/video_selection.ts";

function candidate<T>(
    element: T,
    x: number,
    y = 0,
    extra: Partial<VideoCandidate<T>> = {}
): VideoCandidate<T> {
    return {
        element,
        x,
        y,
        width: 480,
        height: 360,
        source_width: 1440,
        source_height: 1080,
        visible: true,
        ...extra
    };
}

function collect<T>(items: VideoCandidate<T>[]): VideoCandidate<T>[] {
    return video_candidates(items, 1280, 800);
}

test("후보가 없으면 화면 없음", () => {
    assert.equal(choose_video([]), null);
});

test("한 화면에서는 저장된 오른쪽 선택을 무시한다", () => {
    const items = collect([candidate("게임", 10)]);

    assert.equal(choose_video(items, "right")!.element, "게임");
});

test("문서 순서와 관계없이 왼쪽부터, 같으면 위부터 고른다", () => {
    const original = [
        candidate("오른쪽", 600),
        candidate("아래", 10, 300),
        candidate("위", 10, 20)
    ];

    const items = collect(original);

    assert.deepEqual(items.map((item) => item.element), [
        "위", "아래", "오른쪽"
    ]);

    assert.equal(choose_video(items)!.element, "위");
    assert.equal(choose_video(items, "right")!.element, "오른쪽");
    assert.equal(original[0]!.element, "오른쪽");
});

test("숨김, 화면 밖, 크기 0, 다른 비율 영상은 제외한다", () => {
    const items = collect([
        candidate("숨김", 0, 0, { visible: false }),
        candidate("왼쪽 밖", -480),
        candidate("오른쪽 밖", 1280),
        candidate("위쪽 밖", 0, -360),
        candidate("아래쪽 밖", 0, 800),
        candidate("너비 없음", 0, 0, { width: 0 }),
        candidate("높이 없음", 0, 0, { height: 0 }),
        candidate("다른 비율", 0, 0, {
            source_width: 1920,
            source_height: 1080
        }),
        candidate("작은 원본", 0, 0, {
            source_width: 640,
            source_height: 480
        }),
        candidate("게임", 20)
    ]);

    assert.deepEqual(items.map((item) => item.element), ["게임"]);
});

test("1078×808과 일부만 보이는 영상도 후보로 센다", () => {
    const items = collect([
        candidate("작은 영상", -10, 0, {
            source_width: 1078,
            source_height: 808
        })
    ]);

    assert.equal(items.length, 1);
    assert.equal(choose_video(items)!.element, "작은 영상");
});

test("원본 화질 변경은 같은 요소와 배치를 유지한다", () => {
    const before = collect([candidate("게임", 0)]);
    const after = collect([
        candidate("게임", 0, 0, {
            source_width: 1078,
            source_height: 808
        })
    ]);

    assert.equal(same_video_layout(before, after), true);
});

test("연결한 요소의 삭제, 교체, 이동, 크기 변경을 구별한다", () => {
    const left = {};
    const right = {};
    const before = collect([
        candidate(left, 0),
        candidate(right, 500)
    ]);

    assert.equal(same_video_layout(before, collect([
        candidate(right, 500)
    ])), false);

    assert.equal(same_video_layout(before, collect([
        candidate({}, 0),
        candidate(right, 500)
    ])), false);

    assert.equal(same_video_layout(before, collect([
        candidate(right, 0),
        candidate(left, 500)
    ])), false);

    assert.equal(same_video_layout(before, collect([
        candidate(left, 1),
        candidate(right, 500)
    ])), false);

    assert.equal(same_video_layout(before, collect([
        candidate(left, 0, 0, { width: 479 }),
        candidate(right, 500)
    ])), false);

    assert.equal(same_video_layout(before, collect([
        candidate(right, 500),
        candidate(left, 0)
    ])), true);
});
