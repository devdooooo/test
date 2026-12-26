import { test } from "node:test";
import * as assert from "node:assert/strict";

import {
    GRACE_MS,
    best_expiry,
    can_run,
    days_left,
    device_code,
    expiry_end,
    is_admin,
    is_blocked,
    is_licensed,
    parse_key,
    read_license,
    status_text,
    trial_left
} from "../src/ext/license.ts";

import type { LicenseView } from "../src/ext/license.ts";

const CODE = "DUDU-ABCD-EFGH";
const NOW = Date.UTC(2026, 11, 27, 3);

function view(): LicenseView {
    return {
        data: { ...read_license(undefined), code: CODE },
        info: null,
        now: NOW
    };
}

function base64url(bytes: Uint8Array): string {
    return btoa(String.fromCharCode(...bytes))
        .replace(/\+/g, "-")
        .replace(/\//g, "_")
        .replace(/=+$/, "");
}

test("기기코드는 앞 40비트를 5비트씩 읽는다", async () => {
    const seed = "00000000-0000-4000-8000-000000000001";
    const text = new TextEncoder().encode(`dudu-turnhunt-pc:${seed}`);
    const hash = new Uint8Array(await crypto.subtle.digest("SHA-256", text));
    const alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";

    const bits = Array.from(hash.slice(0, 5))
        .map((n) => n.toString(2).padStart(8, "0"))
        .join("");

    let expected = "";

    for (let i = 0; i < 40; i += 5) {
        expected += alphabet.charAt(parseInt(bits.slice(i, i + 5), 2));
    }

    const code = await device_code(seed);

    assert.equal(code, `DUDU-${expected.slice(0, 4)}-${expected.slice(4)}`);
    assert.equal(await device_code(seed), code);
});

test("저장값 검사에서 코드와 식별값을 따로 보존한다", () => {
    const seed = "00000000-0000-4000-8000-000000000001";

    assert.equal(read_license({ seed, code: 123 }).seed, seed);
    assert.equal(read_license({ seed: "깨짐", code: CODE }).code, CODE);

    const bad = read_license({
        code: CODE,
        trial: -1,
        server_url: "https://script.google.com.example.invalid/",
        blocked: "false",
        s_admin: true,
        s_trial_left: 99
    });

    assert.equal(bad.server_url, "");
    assert.equal(bad.s_admin, false);
    assert.equal(bad.trial, 0);
    assert.equal(bad.s_trial_left, 10);
});

test("체험과 차단 문구를 확인한다", () => {
    const v = view();

    assert.equal(trial_left(v), 10);
    assert.equal(status_text(v), "체험 중 · 10턴 남음 (전체 10턴)");
    assert.equal(can_run(v), true);

    v.data = { ...v.data, trial: 10 };

    assert.equal(can_run(v), false);
    assert.equal(status_text(v), "체험 10턴이 끝났어요. 인증이 필요해요");

    v.data = { ...v.data, blocked: true };
    v.info = { code: CODE, expiry: "20271231" };

    assert.equal(is_blocked(v), true);
    assert.equal(is_licensed(v), false);
    assert.equal(can_run(v), false);
    assert.equal(status_text(v), "⛔ 사용 중지된 기기예요. 관리자에게 문의해 주세요");
});

test("한국 날짜와 윤년을 검사한다", () => {
    assert.equal(expiry_end("20261227"), Date.UTC(2026, 11, 27, 15));
    assert.equal(expiry_end("20240229"), Date.UTC(2024, 1, 29, 15));
    assert.equal(expiry_end("20260229"), 0);
    assert.equal(expiry_end("20261301"), 0);
    assert.equal(expiry_end("20261232"), 0);
});

test("시트와 인증키 중 늦은 만료일을 쓴다", () => {
    const v = view();

    v.data = {
        ...v.data,
        server_url: "https://script.google.com/test",
        s_at: NOW,
        s_expiry: "20261230",
        s_trial_left: 0,
        s_admin: true
    };

    v.info = { code: CODE, expiry: "20261231" };

    assert.equal(best_expiry(v), "20261231");
    assert.equal(days_left(v), 4);
    assert.equal(is_admin(v), true);
    assert.equal(status_text(v), "✓ 인증됨 · 2026.12.31까지 (4일 남음)");

    v.now = NOW + GRACE_MS;

    assert.equal(is_admin(v), false);
    assert.equal(is_licensed(v), true);

    v.info = null;

    assert.equal(is_licensed(v), false);
    assert.equal(can_run(v), false);
    assert.equal(status_text(v), "📡 인터넷을 연결하고 인증을 확인해 주세요");
});

test("24시간 경계와 관리자 시계 되돌리기를 검사한다", () => {
    const v = view();

    v.data = {
        ...v.data,
        server_url: "https://script.google.com/test",
        s_at: NOW,
        s_admin: true,
        s_trial_left: 1
    };

    v.now = NOW + GRACE_MS - 1;
    assert.equal(can_run(v), true);
    assert.equal(is_admin(v), true);

    v.now++;
    assert.equal(can_run(v), false);
    assert.equal(is_admin(v), false);

    v.now = NOW - 1;
    assert.equal(is_admin(v), false);

    v.admin_clock_slack_ms = 1000;
    assert.equal(is_admin(v), true);
});

test("서버가 기억한 시각보다 시계를 되돌려도 인증이 살아나지 않는다", () => {
    const v = view();

    v.info = { code: CODE, expiry: "20261227" };
    v.data = {
        ...v.data,
        trial: 10,
        srv_time: expiry_end("20261227")
    };

    assert.equal(is_licensed(v), false);
    assert.equal(can_run(v), false);
    assert.equal(status_text(v), "⌛ 인증 만료 (2026.12.27)");
});

test("시험용 키 쌍으로 서명과 기기코드를 확인한다", async () => {
    const pair = await crypto.subtle.generateKey(
        { name: "ECDSA", namedCurve: "P-256" },
        false,
        ["sign", "verify"]
    );

    async function sign(payload: string): Promise<string> {
        const bytes = new TextEncoder().encode(payload);
        const signature = new Uint8Array(await crypto.subtle.sign(
            { name: "ECDSA", hash: "SHA-256" },
            pair.privateKey,
            bytes
        ));

        assert.equal(signature.length, 64);

        return `${base64url(bytes)}.${base64url(signature)}`;
    }

    const options = { public_key: pair.publicKey };
    const key = await sign(`v1;${CODE};20271231`);

    assert.deepEqual(await parse_key(CODE, key, options), {
        code: CODE,
        expiry: "20271231"
    });

    assert.equal(await parse_key("DUDU-BCDE-FGHJ", key, options), null);
    assert.equal(await parse_key(CODE, key), null);
    assert.equal(await parse_key(CODE, "깨진 키", options), null);
    assert.equal(await parse_key(CODE, `${key}.`, options), null);

    const wrong_date = await sign(`v1;${CODE};20270229`);
    const wrong_version = await sign(`v2;${CODE};20271231`);

    assert.equal(await parse_key(CODE, wrong_date, options), null);
    assert.equal(await parse_key(CODE, wrong_version, options), null);

    const [payload, signature] = key.split(".");
    const changed = signature![0] === "A" ? "B" : "A";
    const forged = `${payload}.${changed}${signature!.slice(1)}`;

    assert.equal(await parse_key(CODE, forged, options), null);
});
