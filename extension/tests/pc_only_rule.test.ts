import test from "node:test";
import assert from "node:assert/strict";
import { PcOnly, pc_only_at_bottom } from "../src/core/pc_only.ts";

// 폰 PcOnlyTest.kt와 같은 경우
const cases: [string, number[], [number[], boolean][]][] = [
    ["처음부터 없다가 뜸", [], [[[], false], [[1021], true]]],
    ["예전 두 줄에 새 줄이 뜸", [994, 1021],
        [[[967, 994, 1021], true], [[967, 994, 1021], false]]],
    ["예전 줄이 그대로", [994, 1021], [[[994, 1021], false], [[1021, 994], false]]],
    ["예전 줄이 위로 밀리기만 함", [994, 1021],
        [[[967, 994], false], [[940, 967], false], [[940], false]]],
    ["밀린 뒤 새 줄이 뜸", [994, 1021], [[[967, 994], false], [[940, 1021], true]]],
    ["빈 목록 뒤 예전 줄이 다시 보임", [994, 1021], [[[], false], [[994, 1021], false]]],
    ["윗줄만 잠깐 안 읽힘", [994, 1021],
        [[[1021], false], [[994, 1021], false], [[967, 994, 1021], true]]],
    ["아래로 6을 넘게 움직여야 새 줄", [1000], [[[1000], false], [[1007], true]]],
    ["네 줄이 그대로면 새 줄이 아님", [940, 967, 994, 1021],
        [[[940, 967, 994, 1021], false]]]
];

for (const [name, before, steps] of cases) {
    test(`PC방 전용 안내: ${name}`, () => {
        const rule = new PcOnly(before);

        for (const [tops, expected] of steps) {
            assert.equal(rule.is_new(tops), expected);
        }
    });
}

test("PC방 전용 안내: 맨 아래 줄 판정", () => {
    assert.equal(pc_only_at_bottom([]), false);
    assert.equal(pc_only_at_bottom([967, 1004]), false);
    assert.equal(pc_only_at_bottom([1005]), true);
});
