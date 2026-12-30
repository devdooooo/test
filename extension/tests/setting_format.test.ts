import assert from "node:assert/strict";
import { test } from "node:test";
import {
    ms_text,
    range_text,
    read_integer,
    read_seconds
} from "../src/ext/setting_format.ts";

test("밀리초는 소수점 한 자리 이상으로 표시해요", () => {
    assert.equal(ms_text(0), "0.0");
    assert.equal(ms_text(500), "0.5");
    assert.equal(ms_text(1000), "1.0");
    assert.equal(ms_text(1250), "1.25");
    assert.equal(ms_text(1234), "1.234");
    assert.equal(ms_text(1500), "1.5");
    assert.equal(ms_text(10000), "10.0");
});

test("초를 정수 밀리초로 읽어요", () => {
    assert.equal(read_seconds("1"), 1000);
    assert.equal(read_seconds("1.0"), 1000);
    assert.equal(read_seconds("1.25"), 1250);
    assert.equal(read_seconds("1.234"), 1234);
    assert.equal(read_seconds(".5"), 500);
    assert.equal(read_seconds("0.001"), 1);
    assert.equal(read_seconds(" 3.0 "), 3000);

    for (const value of ["", " ", ".", "1.0001", "1.2345", "-1", "1e3", "NaN"]) {
        assert.equal(read_seconds(value), null);
    }
});

test("초 표시와 읽기를 반복해도 저장값이 바뀌지 않아요", () => {
    for (let ms = 300; ms <= 20000; ms++) {
        assert.equal(read_seconds(ms_text(ms)), ms);
    }
});

test("정수 칸은 빈 값과 소수를 받지 않아요", () => {
    assert.equal(read_integer("0"), 0);
    assert.equal(read_integer("65"), 65);
    assert.equal(read_integer(" 20 "), 20);

    for (const value of ["", " ", "1.1", "1.0", "-1", "1e2", "Infinity"]) {
        assert.equal(read_integer(value), null);
    }
});

test("범위 안내도 화면 단위를 사용해요", () => {
    assert.equal(range_text(500, 10000, true), "0.5부터 10까지 입력해 주세요.");
    assert.equal(range_text(1, 95, false), "1부터 95까지 입력해 주세요.");
});
