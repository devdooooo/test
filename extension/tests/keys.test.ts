import test from "node:test";
import assert from "node:assert/strict";
import {
    ALT_KEY,
    ALT_MODIFIER,
    find_key,
    KEYS,
    key_sequence,
    require_key
} from "../src/core/keys.ts";

test("F1부터 F12까지 키 코드와 위험 여부", () => {
    assert.equal(KEYS.length, 15);

    for (let number = 1; number <= 12; number++) {
        const name = `F${number}`;
        const key = require_key(name);

        assert.equal(key.name, name);
        assert.equal(key.code, name);
        assert.equal(key.key, name);
        assert.equal(key.windowsVirtualKeyCode, 111 + number);
        assert.equal(key.modifiers, 0);
        assert.equal(key.dangerous, number >= 5);
        assert.deepEqual(key_sequence(key), [key]);
    }
});

test("Tab은 인벤토리 키로 등록한다", () => {
    const key = require_key("Tab");

    assert.equal(key.key, "Tab");
    assert.equal(key.code, "Tab");
    assert.equal(key.windowsVirtualKeyCode, 9);
    assert.equal(key.dangerous, false);
});

test("Alt+G는 Alt와 G 순서로 누르는 위험한 키다", () => {
    const key = require_key("Alt+G");

    assert.equal(key.code, "KeyG");
    assert.equal(key.key, "g");
    assert.equal(key.windowsVirtualKeyCode, 71);
    assert.equal(key.modifiers, ALT_MODIFIER);
    assert.equal(key.dangerous, true);

    assert.equal(ALT_KEY.code, "AltLeft");
    assert.equal(ALT_KEY.windowsVirtualKeyCode, 18);
    assert.equal(ALT_KEY.modifiers, 1);

    assert.deepEqual(key_sequence(key), [ALT_KEY, key]);
});

test("등록되지 않은 키를 입력하지 않는다", () => {
    assert.equal(find_key("F13"), undefined);
    assert.equal(find_key("Alt"), undefined);
    assert.throws(() => require_key("Enter"));
});
