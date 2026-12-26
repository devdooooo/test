import { test } from "node:test";
import * as assert from "node:assert/strict";

import {
    LICENSE_STORAGE_KEY,
    LicenseClient
} from "../src/ext/license_client.ts";

import type {
    ClientFetch,
    LicenseStorage
} from "../src/ext/license_client.ts";

import { device_code } from "../src/ext/license.ts";

const SEED = "00000000-0000-4000-8000-000000000001";
const SERVER = "https://script.google.com/test";
const FILE = "https://example.invalid/server.txt";
const BLOCK = "https://example.invalid/blocklist.txt";
const NOW = Date.UTC(2026, 11, 27, 3);

function memory(initial?: unknown): LicenseStorage {
    const values: Record<string, unknown> = {};

    if (initial !== undefined) {
        values[LICENSE_STORAGE_KEY] = initial;
    }

    return {
        async get(key) {
            return { [key]: structuredClone(values[key]) };
        },
        async set(next) {
            Object.assign(values, structuredClone(next));
        }
    };
}

function reply(fields: Record<string, unknown> = {}): Response {
    return new Response(JSON.stringify({
        ok: true,
        blocked: false,
        expiry: "",
        trialLeft: 10,
        admin: false,
        now: NOW,
        ...fields
    }));
}

function make_client(
    storage: LicenseStorage,
    fetch: ClientFetch,
    now = () => NOW,
    uuid = () => SEED
): LicenseClient {
    return new LicenseClient({
        storage,
        fetch,
        now,
        uuid,
        version: "0.4.4",
        urls: { server: FILE, blocklist: BLOCK }
    });
}

const offline: ClientFetch = async () => {
    throw new Error("시험용 연결 끊김");
};

test("겹친 불러오기에서 식별값을 한 번만 만든다", async () => {
    const storage = memory();
    let count = 0;

    const client = make_client(storage, offline, () => NOW, () => {
        count++;
        return SEED;
    });

    const states = await Promise.all([
        client.load(),
        client.load(),
        client.load()
    ]);

    assert.equal(count, 1);
    assert.equal(states[0]!.code, await device_code(SEED));
    assert.equal(states[0]!.code, states[2]!.code);

    const restored = make_client(storage, offline, () => NOW, () => {
        throw new Error("식별값을 새로 만들면 안 됨");
    });

    assert.equal((await restored.load()).code, states[0]!.code);
});

test("코드만 남거나 식별값만 남아도 기기를 보존한다", async () => {
    const code = await device_code(SEED);

    for (const raw of [{ code }, { seed: SEED }]) {
        const client = make_client(memory(raw), offline, () => NOW, () => {
            throw new Error("새 기기를 만들면 안 됨");
        });

        assert.equal((await client.load()).code, code);
    }

    const broken = make_client(memory({ code: "깨짐" }), offline);

    await assert.rejects(broken.load(), /기기코드/);
});

test("저장 실패 시 서버에 기기코드를 보내지 않는다", async () => {
    let calls = 0;

    const client = make_client({
        async get() {
            return {};
        },
        async set() {
            throw new Error("저장 실패");
        }
    }, async () => {
        calls++;
        return reply();
    });

    await assert.rejects(client.check(), /저장 실패/);
    assert.equal(calls, 0);
});

test("서버 주소는 6시간 동안 재사용하고 인증은 매번 확인한다", async () => {
    let now = NOW;
    let files = 0;
    let checks = 0;

    const client = make_client(memory(), async (url, init) => {
        assert.ok(init?.signal);

        if (url === FILE) {
            files++;
            return new Response(`잘못된 줄\n${SERVER}\n`);
        }

        const parsed = new URL(url);

        assert.equal(parsed.origin, "https://script.google.com");
        assert.equal(parsed.searchParams.get("op"), "check");
        assert.equal(parsed.searchParams.get("app"), "turnhunt");
        assert.equal(parsed.searchParams.get("v"), "0.4.4");
        assert.equal(parsed.searchParams.get("code"), await device_code(SEED));

        checks++;

        return reply({ now });
    }, () => now);

    await client.check();
    await client.check(true);

    assert.equal(files, 1);
    assert.equal(checks, 2);

    now += 6 * 3600000;
    await client.check();

    assert.equal(files, 2);
    assert.equal(checks, 3);
});

test("겹친 턴을 순서대로 한 번씩 처리한다", async () => {
    let left = 10;
    let active = 0;
    let maximum = 0;
    const ops: string[] = [];

    const client = make_client(memory(), async (url) => {
        if (url === FILE) {
            return new Response(SERVER);
        }

        active++;
        maximum = Math.max(active, maximum);

        const op = new URL(url).searchParams.get("op")!;

        ops.push(op);

        await Promise.resolve();

        if (op === "turn") {
            left--;
        }

        active--;

        return reply({ trialLeft: left });
    });

    await Promise.all([
        client.turn(),
        client.check(),
        client.turn(),
        client.turn()
    ]);

    assert.equal(maximum, 1);
    assert.deepEqual(ops, ["turn", "check", "turn", "turn"]);
    assert.equal(client.state().trial_left, 7);
});

test("실패한 턴을 자동 재전송하거나 로컬에서 다시 세지 않는다", async () => {
    let turns = 0;

    const client = make_client(memory(), async (url) => {
        if (url === FILE) {
            return new Response(SERVER);
        }

        if (new URL(url).searchParams.get("op") === "turn") {
            turns++;
            throw new Error("응답 유실");
        }

        return reply({ trialLeft: 8 });
    });

    await client.check();
    assert.equal(await client.turn(), false);
    assert.equal(client.state().trial_left, 8);
    await client.check();

    assert.equal(turns, 1);
});

test("잘못된 응답은 마지막 정상 인증을 덮어쓰지 않는다", async () => {
    let answer: Record<string, unknown> = {
        trialLeft: 4,
        admin: true,
        expiry: "20271231"
    };

    const client = make_client(memory(), async (url) =>
        url === FILE ? new Response(SERVER) : reply(answer)
    );

    await client.check();

    const previous = client.state();

    for (const invalid of [
        { ok: 1 },
        { blocked: "false" },
        { admin: "true" },
        { now: -1 },
        { expiry: "20260229" },
        { trialLeft: 11 },
        { trialLeft: 1.5 }
    ]) {
        answer = invalid;

        assert.equal(await client.check(), false);
        assert.deepEqual(client.state(), previous);
    }

    answer = { ok: false, blocked: true, admin: false };

    assert.equal(await client.check(), true);
    assert.equal(client.state().blocked, true);
    assert.equal(client.state().admin, false);
    assert.equal(client.state().can_run, false);
});

test("서버가 없을 때 주소는 매번 받고 차단 명단은 12시간마다 받는다", async () => {
    let now = NOW;
    let files = 0;
    let lists = 0;

    const client = make_client(memory(), async (url) => {
        if (url === FILE) {
            files++;
            return new Response("https://script.google.com.example.invalid/");
        }

        assert.equal(url, BLOCK);
        lists++;

        return new Response((await device_code(SEED)).toLowerCase(), {
            headers: { Date: new Date(now).toUTCString() }
        });
    }, () => now);

    await client.check();
    await client.check();

    assert.equal(files, 2);
    assert.equal(lists, 1);
    assert.equal(client.state().blocked, true);

    await client.check(true);
    assert.equal(lists, 2);

    now += 12 * 3600000;
    await client.check();

    assert.equal(lists, 3);
});

test("서버가 없을 때 체험 턴을 저장한다", async () => {
    const storage = memory();
    const client = make_client(storage, offline);

    await Promise.all(Array.from({ length: 10 }, () => client.turn()));

    assert.equal(client.state().trial_left, 0);
    assert.equal(client.state().can_run, false);

    const restored = make_client(storage, offline);

    assert.equal((await restored.load()).trial_left, 0);
});

test("시험용 인증키 등록과 다시 불러오기를 확인한다", async () => {
    const storage = memory();

    const pair = await crypto.subtle.generateKey(
        { name: "ECDSA", namedCurve: "P-256" },
        false,
        ["sign", "verify"]
    );

    const options = {
        storage,
        fetch: offline,
        now: () => NOW,
        uuid: () => SEED,
        version: "0.4.4",
        public_key: pair.publicKey
    };

    const client = new LicenseClient(options);
    const { code } = await client.load();

    function encode(bytes: Uint8Array): string {
        return btoa(String.fromCharCode(...bytes))
            .replace(/\+/g, "-")
            .replace(/\//g, "_")
            .replace(/=+$/, "");
    }

    async function issue(expiry: string): Promise<string> {
        const bytes = new TextEncoder().encode(`v1;${code};${expiry}`);
        const signature = new Uint8Array(await crypto.subtle.sign(
            { name: "ECDSA", hash: "SHA-256" },
            pair.privateKey,
            bytes
        ));

        return `${encode(bytes)}.${encode(signature)}`;
    }

    assert.match((await client.register("틀린 키"))!, /인증키가 맞지/);
    assert.match((await client.register(await issue("20251231")))!, /이미 만료/);
    assert.equal(await client.register(await issue("20271231")), null);
    assert.equal(client.state().licensed, true);

    await client.turn();

    assert.equal(client.state().trial_left, 10);

    const restored = new LicenseClient(options);

    assert.equal((await restored.load()).licensed, true);
});
