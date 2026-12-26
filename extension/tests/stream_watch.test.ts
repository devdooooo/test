import test from "node:test";
import assert from "node:assert/strict";
import {
    PAUSE_MS,
    STOP_MS,
    StreamWatch
} from "../src/core/stream_watch.ts";

test("첫 관찰과 같은 숫자의 반복으로는 살아 있음을 확인하지 않는다", () => {
    const watch = new StreamWatch();

    assert.equal(watch.status(0).live, false);
    assert.equal(watch.observe(100, 0).state, "unknown");
    assert.equal(watch.observe(100, 500).live, false);
    assert.equal(watch.observe(101, 600).live, true);
    assert.equal(watch.status(600).last_change_at, 600);
});

test("1초 경계와 3초 경계에서 입력 쉬기와 정지를 구분한다", () => {
    const watch = new StreamWatch();

    watch.observe(10, 0);
    watch.observe(20, 500);

    assert.equal(watch.observe(20, 500 + PAUSE_MS).live, true);
    assert.equal(watch.observe(20, 501 + PAUSE_MS).state, "paused");
    assert.equal(watch.observe(20, 499 + STOP_MS).stalled, false);
    assert.equal(watch.observe(20, 500 + STOP_MS).stalled, true);
    assert.equal(watch.status(3500).live, false);
    assert.equal(watch.status(3500).longest_gap_ms, 3000);
});

test("1.5초 쉬었다가 새 프레임이 오면 정상으로 돌아온다", () => {
    const watch = new StreamWatch();

    watch.observe(1, 0);
    watch.observe(2, 100);
    assert.equal(watch.observe(2, 1600).state, "paused");

    const recovered = watch.observe(3, 1700);

    assert.equal(recovered.live, true);
    assert.equal(recovered.stalled, false);
    assert.equal(recovered.longest_gap_ms, 1600);
});

test("프레임 수가 줄어도 새 영상으로 인정한다", () => {
    const watch = new StreamWatch();

    watch.observe(500, 100);
    assert.equal(watch.observe(1, 200).live, true);
    assert.equal(watch.observe(0, 300).live, true);
    assert.equal(watch.status(300).last_change_at, 300);
});

test("처음부터 바뀌지 않는 프레임도 3초 뒤 멈춤으로 표시한다", () => {
    const watch = new StreamWatch();

    watch.observe(0, 0);

    assert.equal(watch.observe(0, 1001).state, "paused");
    assert.equal(watch.observe(0, 3000).state, "stalled");
    assert.equal(watch.observe(1, 3500).live, true);
});

test("null과 잘못된 숫자는 입력을 막고 멈춤 시계를 연장하지 않는다", () => {
    const watch = new StreamWatch();

    watch.observe(1, 0);
    watch.observe(2, 100);

    for (const value of [null, -1, 1.5, NaN, Infinity]) {
        assert.equal(watch.observe(value, 200).live, false);
    }

    assert.equal(watch.observe(null, 3100).stalled, true);
    assert.equal(watch.observe(5, 3200).live, false);
    assert.equal(watch.observe(6, 3300).live, true);
});

test("처음부터 숫자가 없어도 살아 있다고 판단하지 않는다", () => {
    const watch = new StreamWatch();

    assert.equal(watch.observe(null, 0).live, false);
    assert.equal(watch.observe(null, 3000).stalled, true);
    assert.equal(watch.observe(0, 3100).live, false);
    assert.equal(watch.observe(1, 3200).live, true);
});

test("시각이 뒤로 가면 처음부터 다시 확인한다", () => {
    const watch = new StreamWatch();

    watch.observe(10, 1000);
    watch.observe(11, 1500);

    assert.equal(watch.status(900).live, false);
    assert.equal(watch.observe(20, 900).state, "unknown");
    assert.equal(watch.status(900).longest_gap_ms, 0);
    assert.equal(watch.observe(21, 950).live, true);

    watch.reset();

    assert.equal(watch.status(2000).live, false);
    assert.equal(watch.status(2000).longest_gap_ms, 0);
});

test("같은 그림이어도 프레임 수가 계속 늘면 정상이다", () => {
    const watch = new StreamWatch();

    watch.observe(0, 0);

    for (let i = 1; i <= 20; i++) {
        const status = watch.observe(i * 15, i * 500);

        assert.equal(status.live, true);
        assert.equal(status.stalled, false);
    }

    assert.equal(watch.status(10000).longest_gap_ms, 500);
});
