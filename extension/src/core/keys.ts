import type { KeyDefinition } from "./ports.ts";

export const ALT_MODIFIER = 1;

export const ALT_KEY: KeyDefinition = Object.freeze({
    name: "Alt",
    code: "AltLeft",
    key: "Alt",
    windowsVirtualKeyCode: 18,
    modifiers: ALT_MODIFIER,
    dangerous: true
});

const function_keys: KeyDefinition[] = Array.from(
    { length: 12 },
    (_, index) => {
        const number = index + 1;
        const name = `F${number}`;

        return Object.freeze({
            name,
            code: name,
            key: name,
            windowsVirtualKeyCode: 111 + number,
            modifiers: 0,
            dangerous: number >= 5
        });
    }
);

export const KEYS: readonly KeyDefinition[] = Object.freeze([
    ...function_keys,
    Object.freeze({
        name: "Escape",
        code: "Escape",
        key: "Escape",
        windowsVirtualKeyCode: 27,
        modifiers: 0,
        dangerous: false
    }),
    Object.freeze({
        name: "Tab",
        code: "Tab",
        key: "Tab",
        windowsVirtualKeyCode: 9,
        modifiers: 0,
        dangerous: false
    }),
    Object.freeze({
        name: "Alt+G",
        code: "KeyG",
        key: "g",
        windowsVirtualKeyCode: 71,
        modifiers: ALT_MODIFIER,
        dangerous: true
    })
]);

export function find_key(name: string): KeyDefinition | undefined {
    return KEYS.find((key) => key.name === name);
}

function type_key(
    name: string,
    code: string,
    key: string,
    vk: number
): KeyDefinition {
    return Object.freeze({
        name,
        code,
        key,
        windowsVirtualKeyCode: vk,
        modifiers: 0,
        dangerous: true
    });
}

// 상점에서만 쓰는 키다. 직접 입력과 단축키 선택 목록에는 넣지 않는다.
export const TYPE_KEYS: readonly KeyDefinition[] = Object.freeze([
    ...Array.from({ length: 10 }, (_, n) =>
        type_key(String(n), `Digit${n}`, String(n), 48 + n)
    ),
    ...[...new Set("tnsrksdlehd")].map((letter) =>
        type_key(
            letter,
            `Key${letter.toUpperCase()}`,
            letter,
            letter.toUpperCase().charCodeAt(0)
        )
    ),
    type_key("Backspace", "Backspace", "Backspace", 8),
    type_key("HangulMode", "Lang1", "HangulMode", 21)
]);

export function require_key(name: string): KeyDefinition {
    const key = find_key(name) ?? TYPE_KEYS.find((item) => item.name === name);

    if (!key) {
        throw new RangeError("등록되지 않은 키입니다.");
    }

    return key;
}

export function key_sequence(key: KeyDefinition): readonly KeyDefinition[] {
    return key.name === "Alt+G" ? [ALT_KEY, key] : [key];
}
