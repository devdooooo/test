import { test } from "node:test";
import * as assert from "node:assert/strict";

import { ProfileClient } from "../src/ext/profile_client.ts";
import type { ClientFetch } from "../src/ext/license_client.ts";

const CODE = "DUDU-ABCD-EFGH";
const SERVER = "https://script.google.com/test";
const SHARE = "ABCD-EFGH";

function client(fetch: ClientFetch): ProfileClient {
    return new ProfileClient({
        fetch,
        version: "0.4.4",
        license: {
            async load() {
                return { code: CODE };
            },
            async check() {
                return true;
            },
            server_url() {
                return SERVER;
            }
        }
    });
}

test("프로필 여섯 요청의 몸통과 응답을 검사한다", async () => {
    const operations: string[] = [];

    const profile = client(async (url, init) => {
        assert.equal(url, SERVER);
        assert.equal(init?.method, "POST");
        assert.equal(init?.redirect, "follow");
        assert.equal(init?.credentials, "omit");
        assert.ok(init?.signal);

        assert.equal(
            new Headers(init?.headers).get("Content-Type"),
            "text/plain;charset=utf-8"
        );

        const body = JSON.parse(String(init?.body));

        assert.equal(body.app, "turnhunt");
        assert.equal(body.code, CODE);
        assert.equal(body.v, "0.4.4");

        operations.push(body.op);

        switch (body.op) {
            case "profileSave":
                assert.equal(body.id, 0);
                assert.equal(body.shared.hpReturn, 35);
                assert.equal(body.buttons.pc_key_home, "F12");

                return Response.json({ ok: true, id: 1, share: "" });

            case "profileList":
                return Response.json({
                    ok: true,
                    items: [
                        { id: 1, name: "시험", savedAt: 1000, share: "" }
                    ]
                });

            case "profileGet":
                return Response.json({
                    ok: true,
                    name: "시험",
                    shared: { hpReturn: 35 },
                    buttons: { pc_key_home: "F12" }
                });

            case "profileShare":
                assert.equal(body.on, true);

                return Response.json({ ok: true, share: SHARE });

            case "profileRead":
                return Response.json({
                    ok: true,
                    name: "시험",
                    shared: { hpReturn: 35 },
                    buttons: { pc_key_home: "F5" }
                });

            case "profileDelete":
                return Response.json({ ok: true });

            default:
                throw new Error("예상하지 못한 요청");
        }
    });

    const saved = await profile.save({
        id: 0,
        name: "시험",
        shared: { hpReturn: 35 },
        buttons: { pc_key_home: "F12" }
    });

    assert.deepEqual(saved, { ok: true, id: 1, share: "" });

    const list = await profile.list();

    assert.ok(list.ok);

    if (list.ok) {
        assert.equal(list.items[0]!.name, "시험");
    }

    const own = await profile.get(1);

    assert.ok(own.ok);

    if (own.ok) {
        assert.equal(own.buttons.pc_key_home, "F12");
    }

    assert.deepEqual(await profile.share(1, true), {
        ok: true,
        share: SHARE
    });

    const shared = await profile.read(SHARE);

    assert.deepEqual(shared, {
        ok: true,
        name: "시험",
        shared: { hpReturn: 35 }
    });

    assert.equal(Object.hasOwn(shared, "buttons"), false);

    assert.deepEqual(await profile.delete(1), { ok: true });

    assert.deepEqual(operations, [
        "profileSave",
        "profileList",
        "profileGet",
        "profileShare",
        "profileRead",
        "profileDelete"
    ]);
});

test("저장 주소가 없으면 인증 확인 후 같은 서버를 사용한다", async () => {
    let url = "";
    let checks = 0;

    const profile = new ProfileClient({
        version: "0.4.4",
        fetch: async (address) => {
            assert.equal(address, SERVER);

            return Response.json({ ok: true, items: [] });
        },
        license: {
            async load() {
                return { code: CODE };
            },
            async check(force) {
                assert.equal(force, true);
                checks++;
                url = SERVER;
                return true;
            },
            server_url() {
                return url;
            }
        }
    });

    assert.deepEqual(await profile.list(), { ok: true, items: [] });
    assert.equal(checks, 1);
});

test("서버 오류와 통신 실패 문구를 구분한다", async () => {
    const broken = client(async () => new Response("<html>오류</html>"));

    assert.deepEqual(await broken.list(), {
        ok: false,
        msg: "프로필 서버가 아직 준비되지 않았어요"
    });

    const offline = client(async () => {
        throw new Error("시험용 연결 끊김");
    });

    assert.deepEqual(await offline.list(), {
        ok: false,
        msg: "인터넷 연결을 확인해 주세요"
    });

    const denied = client(async () => Response.json({
        ok: false,
        msg: "차단된 기기예요"
    }));

    assert.deepEqual(await denied.list(), {
        ok: false,
        msg: "차단된 기기예요"
    });
});

test("잘못된 요청은 전송하지 않는다", async () => {
    let calls = 0;

    const profile = client(async () => {
        calls++;
        return Response.json({ ok: true });
    });

    assert.equal((await profile.get(4)).ok, false);
    assert.equal((await profile.delete(0)).ok, false);
    assert.equal((await profile.read("OOOO-1111")).ok, false);

    assert.equal((await profile.save({
        id: 0,
        name: "시험",
        shared: { hpReturn: Infinity },
        buttons: {}
    })).ok, false);

    assert.equal(calls, 0);
});

test("잘못된 성공 응답과 중복 번호를 거절한다", async () => {
    const bad_list = client(async () => Response.json({
        ok: true,
        items: [
            { id: 1, name: "하나", share: "", savedAt: 1000 },
            { id: 1, name: "둘", share: "", savedAt: 2000 }
        ]
    }));

    assert.equal((await bad_list.list()).ok, false);

    const bad_get = client(async () => Response.json({
        ok: true,
        name: "시험",
        shared: { hpReturn: {} },
        buttons: {}
    }));

    assert.equal((await bad_get.get(1)).ok, false);

    const bad_share = client(async () => Response.json({
        ok: true,
        share: ""
    }));

    assert.equal((await bad_share.share(1, true)).ok, false);
});
