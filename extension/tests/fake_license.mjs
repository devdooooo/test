import { createServer } from "node:http";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import { resolve } from "node:path";

const ROOT = fileURLToPath(new URL("../", import.meta.url));

export async function fake_license() {
    const profiles = new Map();
    const reports = [];
    const calls = [];
    const apps = [];

    let mode = "licensed";
    let admin = false;
    let delay_ms = 0;
    let origin = "";
    let share_number = 0;

    function license_result() {
        return {
            ok: mode === "licensed",
            blocked: mode === "blocked",
            expiry: mode === "licensed" ? "20991231" : "",
            trialLeft: mode === "trial" ? 3 : 0,
            admin: admin && mode === "licensed",
            now: Date.now()
        };
    }

    function profile_result(body) {
        const id = body.id;
        const item = profiles.get(id);

        switch (body.op) {
            case "profileList":
                return {
                    ok: true,
                    items: [...profiles.values()].map((entry) => ({
                        id: entry.id,
                        name: entry.name,
                        savedAt: entry.savedAt,
                        share: entry.share
                    }))
                };

            case "profileSave": {
                const slot = id || [1, 2, 3].find((n) => !profiles.has(n));

                if (!slot) {
                    return { ok: false, msg: "프로필은 3개까지 저장할 수 있어요." };
                }

                const saved = {
                    id: slot,
                    name: body.name,
                    savedAt: Date.now(),
                    shared: body.shared,
                    buttons: body.buttons,
                    share: profiles.get(slot)?.share ?? ""
                };

                profiles.set(slot, saved);

                return { ok: true, id: slot, share: saved.share };
            }

            case "profileGet":
                return item ? { ok: true, ...item }
                    : { ok: false, msg: "프로필을 찾을 수 없어요" };

            case "profileRead": {
                const shared = [...profiles.values()].find((entry) =>
                    entry.share && entry.share === body.share
                );

                return shared ? {
                    ok: true,
                    name: shared.name,
                    shared: shared.shared
                } : { ok: false, msg: "공유 프로필을 찾을 수 없어요" };
            }

            case "profileShare":
                if (!item) {
                    return { ok: false, msg: "프로필을 찾을 수 없어요" };
                }

                item.share = body.on
                    ? `ABCD-EFG${"23456789"[share_number++ % 8]}`
                    : "";

                return { ok: true, share: item.share };

            case "profileDelete":
                profiles.delete(id);
                return { ok: true };

            default:
                return { ok: false, msg: "지원하지 않는 시험 요청" };
        }
    }

    const server = createServer(async (request, response) => {
        try {
            const url = new URL(request.url, origin);

            response.setHeader("Cache-Control", "no-store");
            response.setHeader("Content-Type", "text/plain; charset=utf-8");

            if (url.pathname === "/server.txt") {
                response.end(`${origin}/license`);
                return;
            }

            if (url.pathname === "/logserver.txt") {
                response.end(`${origin}/log`);
                return;
            }

            if (url.pathname === "/blocklist.txt") {
                response.end("");
                return;
            }

            if (request.method === "GET" && url.pathname === "/license") {
                const op = url.searchParams.get("op");

                calls.push(op);
                apps.push(`${url.searchParams.get("app")}:${op}`);

                if (delay_ms) {
                    await new Promise((done) => setTimeout(done, delay_ms));
                }

                response.end(JSON.stringify(license_result()));
                return;
            }

            if (request.method === "POST") {
                let text = "";

                for await (const chunk of request) {
                    text += chunk;

                    if (text.length > 500000) {
                        throw new Error("시험 요청 크기 초과");
                    }
                }

                const body = JSON.parse(text);

                if (url.pathname === "/log") {
                    reports.push({
                        note: body.note,
                        log: body.log
                    });

                    response.end(JSON.stringify({
                        ok: true,
                        id: "test-report",
                        type: "text",
                        images: 0,
                        why: ""
                    }));

                    return;
                }

                if (url.pathname === "/license") {
                    calls.push(body.op);
                    response.end(JSON.stringify(profile_result(body)));
                    return;
                }
            }

            response.statusCode = 404;
            response.end("시험 경로가 없습니다.");
        } catch {
            response.statusCode = 400;
            response.end("시험 요청 오류");
        }
    });

    await new Promise((done, reject) => {
        server.once("error", reject);
        server.listen(0, "127.0.0.1", done);
    });

    origin = `http://127.0.0.1:${server.address().port}`;

    // 기존 시험 종료 절차를 바꾸지 않아도 서버가 프로세스를 붙잡지 않는다.
    server.unref();

    const build = spawnSync(process.execPath, [
        "build.mjs",
        `--test-urls=${origin}`
    ], {
        cwd: ROOT,
        windowsHide: true,
        shell: false,
        stdio: "inherit"
    });

    if (build.error || build.status !== 0) {
        server.close();
        throw build.error ?? new Error("시험 확장을 빌드하지 못했습니다.");
    }

    return {
        origin,
        dist: resolve(ROOT, "dist-test", process.env.DUDU_TEST_PART ?? ""),
        reports,
        calls,
        apps,
        profiles,
        set_mode(value) {
            mode = value;
        },
        set_admin(value) {
            admin = value;
        },
        set_delay(value) {
            delay_ms = value;
        },
        close() {
            server.closeAllConnections();
            server.close();
        }
    };
}
