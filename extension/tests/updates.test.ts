import test from "node:test";
import assert from "node:assert/strict";
import { newer, highest, check_version, reload_reason, reload_notice } from "../src/ext/updates.ts";

test("버전은 숫자 순으로 비교하고 같은 버전과 이전 버전은 제외", () => {
    assert.ok(newer("0.6.10", "0.6.9"));
    assert.ok(newer("0.10.0", "0.9.99"));
    assert.ok(!newer("0.6.10", "0.6.10"));
    assert.ok(!newer("0.6.99", "1.0.0"));
});

test("페이지 전체에서 정식 PC 버전만 선택", () => {
    const row = (tag_name: string, draft = false, prerelease = false) =>
        ({ tag_name, draft, prerelease });
    const first = highest([row("pc-manager-v0.6.9"), row("hunt-v3.0.0")]);
    const best = highest([
        row("pc-manager-v0.6.10"), row("pc-manager-v1.0.0", true),
        row("pc-manager-v2.0.0", false, true), row("pc-manager-v3.0.0-beta")
    ], first);
    assert.equal(highest([row("pc-manager-v0.1.0")], best), "0.6.10");
});

test("자동 확인은 한 시간마다, 수동 확인은 즉시", async () => {
    let calls = 0;
    const load = async () => { calls++; return "0.6.29"; };
    const save = async () => {};
    const old = await check_version(undefined, false, 0, load, save);
    assert.equal(await check_version(old, false, 3599999, load, save), old);
    assert.equal(calls, 1);
    await check_version(old, false, 3600000, load, save);
    await check_version(old, true, 1, load, save);
    assert.equal(calls, 3);
});

test("통신 실패도 기록하고 마지막 버전과 자동 확인 간격 유지", async () => {
    const old = { at: 0, version: "0.6.29", failed: false };
    const fail = async () => { throw new Error(); };
    let saved;
    const result = await check_version(old, true, 500, fail, async value => { saved = value; });
    assert.deepEqual(saved, { ...old, at: 500, failed: true });
    assert.equal(await check_version(result, false, 501, fail, fail), result);
});

test("사냥, 작업, 준비, 입력 시험 중에는 다시 불러오기 차단", () => {
    const idle = {
        state: "stopped" as const, busy: false, testing: false, hunting: false,
        attached: false, capturing: false, video_reader: false
    };
    assert.equal(reload_reason(idle, false), "");
    assert.ok(reload_reason(idle, true));
    assert.ok(reload_reason(null, false));
    assert.equal(reload_reason({ ...idle, state: "running", capturing: true, attached: true, video_reader: true }, false), "");
    for (const key of ["busy", "testing", "hunting"]) {
        assert.ok(reload_reason({ ...idle, [key]: true }, false));
    }
});

test("다시 불러온 버전과 오래된 표시", () => {
    const marker = { at: 100, version: "0.6.40" };
    assert.equal(reload_notice(marker, "0.6.41", 101), "0.6.40 → 0.6.41 버전으로 바뀌었어요");
    assert.equal(reload_notice(marker, marker.version, 101), "버전은 그대로예요 (0.6.40)");
    assert.equal(reload_notice(marker, marker.version, 30100), "");
    assert.equal(reload_notice(marker, marker.version, 99), "");
});
