import { test } from "node:test";
import * as assert from "node:assert/strict";

import {
    LogClient,
    build_log_text
} from "../src/ext/log_client.ts";

import type { LogTextInput } from "../src/ext/log_client.ts";

const FILE = "https://example.invalid/logserver.txt";
const SERVER = "https://script.google.com/test";
const CODE = "DUDU-ABCD-EFGH";

function input(): LogTextInput {
    return {
        version: "0.4.4",
        code: CODE,
        events: ["사냥 시작", "귀환"],
        logs: ["판독 시작", "판독 완료"],
        stream: { fps: 12.5 },
        reading: {
            hp: 81,
            mp: 62,
            zone: "SAFE",
            image: "보내면 안 되는 이미지",
            video: "보내면 안 되는 영상"
        }
    };
}

test("폰 제목 두 부분 다음에 PC 상태를 덧붙인다", () => {
    const text = build_log_text(input());

    assert.ok(text.startsWith(`두두 PC ATS 매니저 최근 기록 · v0.4.4 · ${CODE}\n`));

    const events = text.indexOf("===== 활동 기록 =====");
    const logs = text.indexOf("===== 디버그 로그 (최근) =====");
    const pc = text.indexOf("===== PC 상태 =====");

    assert.ok(events > 0);
    assert.ok(events < logs);
    assert.ok(logs < pc);
    assert.ok(text.includes("사냥 시작\n귀환"));
    assert.ok(text.includes("12.5 fps"));
    assert.ok(text.includes("hp=81"));
    assert.ok(text.includes("mp=62"));
    assert.ok(!text.includes("보내면 안 되는"));
});

test("활동 기록이 비어 있으면 제목을 생략하고 최근 4000줄만 쓴다", () => {
    const text = build_log_text({
        ...input(),
        events: "  ",
        logs: Array.from({ length: 4001 }, (_, i) => `기록-${i}`)
    });

    assert.ok(!text.includes("===== 활동 기록 ====="));
    assert.ok(!text.includes("기록-0\n"));
    assert.ok(text.includes("기록-1\n"));
    assert.ok(text.includes("기록-4000"));
});

test("신고 몸통은 글자 필드 다섯 개와 길이 제한을 지킨다", async () => {
    let calls = 0;
    const source = {
        ...input(),
        logs: "앞부분" + "가".repeat(400000) + "끝부분"
    };

    const client = new LogClient({
        urls: { logserver: FILE },
        fetch: async (url, init) => {
            calls++;
            assert.ok(init?.signal);

            if (url === FILE) {
                return new Response(SERVER);
            }

            assert.equal(url, SERVER);
            assert.equal(init?.method, "POST");
            assert.equal(init?.redirect, "follow");

            const body = JSON.parse(String(init?.body));

            assert.deepEqual(Object.keys(body).sort(), [
                "app", "code", "log", "note", "v"
            ]);

            assert.equal(body.app, "elfats");
            assert.equal(body.v, "0.4.4");
            assert.equal(body.code, CODE);
            assert.equal(body.note.length, 500);
            assert.equal(body.log.length, 390000);
            assert.equal(body.log, build_log_text(source).slice(-390000));
            assert.ok(body.log.includes("끝부분"));
            assert.ok(!body.log.includes("앞부분"));

            return Response.json({
                ok: true,
                id: "시험기록",
                type: "턴사냥",
                images: 0,
                why: ""
            });
        }
    });

    const result = await client.send("나".repeat(600), source);

    assert.equal(calls, 2);
    assert.deepEqual(result, {
        ok: true,
        msg: "보냈어요. 관리자가 확인할게요 (7일 보관)"
    });
});

test("허용하지 않은 서버 주소에는 신고를 보내지 않는다", async () => {
    let calls = 0;

    const client = new LogClient({
        urls: { logserver: FILE },
        fetch: async (url) => {
            calls++;
            assert.equal(url, FILE);

            return new Response("https://script.google.com.example.invalid/");
        }
    });

    assert.deepEqual(await client.send("시험", input()), {
        ok: false,
        msg: "로그 서버가 아직 준비되지 않았어요"
    });

    assert.equal(calls, 1);
});

test("서버가 거절하거나 답이 깨지면 성공으로 표시하지 않는다", async () => {
    for (const body of [
        JSON.stringify({ ok: false, msg: "empty" }),
        JSON.stringify({ ok: true }),
        "<html>오류</html>"
    ]) {
        const client = new LogClient({
            urls: { logserver: FILE },
            fetch: async (url) => url === FILE
                ? new Response(SERVER)
                : new Response(body)
        });

        assert.deepEqual(await client.send("시험", input()), {
            ok: false,
            msg: "보내기 실패 · 인터넷 연결을 확인해 주세요"
        });
    }
});

test("신고 전송이 실패해도 자동 재전송하지 않는다", async () => {
    let posts = 0;

    const client = new LogClient({
        urls: { logserver: FILE },
        fetch: async (url) => {
            if (url === FILE) {
                return new Response(SERVER);
            }

            posts++;
            throw new Error("시험용 응답 유실");
        }
    });

    assert.equal((await client.send("시험", input())).ok, false);
    assert.equal(posts, 1);
});
