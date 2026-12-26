import assert from "node:assert/strict";
import { spawn, spawnSync } from "node:child_process";
import { createHash, randomUUID } from "node:crypto";
import {
    access,
    mkdtemp,
    readFile,
    realpath,
    rm
} from "node:fs/promises";
import { tmpdir } from "node:os";
import { basename, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { setTimeout as delay } from "node:timers/promises";

const ROOT = fileURLToPath(new URL("../", import.meta.url));
const DIST = resolve(ROOT, "dist");
const BROWSER = process.env.E2E_BROWSER
    || "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe";

const GAME_URL = "https://purpleon.plaync.com/webplay/linclassic";
const EXTENSION_ID = createHash("sha256")
    .update(DIST, "utf16le")
    .digest("hex")
    .slice(0, 32)
    .split("")
    .map((digit) => String.fromCharCode(97 + Number.parseInt(digit, 16)))
    .join("");

const EXTENSION_URL = `chrome-extension://${EXTENSION_ID}`;
const STARTED_AT = Date.now();
const DEADLINE = STARTED_AT + 55000;
const PROFILE_PREFIX = "dudu-pc-e2e-";
const connections = new Set();
const completed = new Set();
const failures = [];
const page_token = randomUUID();

const cases = [
    ["a", "화면 수신 초당 5장 초과"],
    ["b", "포커스 없는 F1 차단"],
    ["c", "퀵슬롯 입력 시험 9회 성공"],
    ["d", "위험한 F5 확인과 새로고침 방지"],
    ["e", "시험 도중 멈춤과 입력 해제"],
    ["f", "끊김 안내 뒤 4초 이내 멈춤"],
    ["g", "아이콘을 다시 눌러 화면 수신"],
    ["h", "새로고침 뒤 멈춤"],
    ["i", "원본 영상에서 1440×1080 읽기"],
    ["j", "새로고침 뒤 원본 읽기 종료"]
];

let profile = "";
let profile_parent = "";
let browser = null;
let browser_error = null;
let port = 0;
let page = null;
let worker = null;
let panel = null;
let page_target_id = "";
let active_case = "준비";
let cleaning = false;
let cleanup_task = null;
let last_panel_state = null;
let network_error = null;
let navigation_count = 0;
let fake_document_count = 0;

function time_left() {
    return DEADLINE - Date.now();
}

function check_time() {
    if (time_left() <= 0) {
        throw new Error("전체 시험 시간이 초과되었습니다.");
    }

    if (browser_error) {
        throw browser_error;
    }

    if (network_error) {
        throw network_error;
    }
}

async function wait_for(
    check,
    description,
    timeout = 5000,
    interval = 80
) {
    const end = Math.min(Date.now() + timeout, DEADLINE);
    let last_error = "";

    while (Date.now() < end) {
        check_time();

        try {
            const value = await check();

            if (value) {
                return value;
            }
        } catch (error) {
            last_error = error instanceof Error
                ? error.message
                : String(error);
        }

        await delay(Math.min(interval, Math.max(1, end - Date.now())));
    }

    throw new Error(
        `${description} 시간 초과${last_error ? ` (${last_error})` : ""}`
    );
}

class Cdp {
    constructor(socket) {
        this.socket = socket;
        this.next_id = 0;
        this.pending = new Map();
        this.listeners = new Map();

        connections.add(this);

        socket.addEventListener("message", (event) => {
            let message;

            try {
                message = JSON.parse(event.data);
            } catch {
                return;
            }

            if (message.id !== undefined) {
                const pending = this.pending.get(message.id);

                if (!pending) {
                    return;
                }

                this.pending.delete(message.id);
                clearTimeout(pending.timer);

                if (message.error) {
                    pending.reject(new Error(
                        `${pending.method} ${message.error.message}`
                    ));
                } else {
                    pending.resolve(message.result);
                }

                return;
            }

            for (const listener of this.listeners.get(message.method) ?? []) {
                void Promise.resolve(listener(message.params)).catch((error) => {
                    if (!cleaning) {
                        network_error = error;
                    }
                });
            }
        });

        socket.addEventListener("close", () => {
            this.reject_all("CDP 연결이 종료되었습니다.");
        });

        socket.addEventListener("error", () => {
            this.reject_all("CDP 통신 오류가 발생했습니다.");
        });
    }

    static async connect(url) {
        const address = new URL(url);

        if (address.hostname !== "127.0.0.1"
            && address.hostname !== "localhost"
            && address.hostname !== "[::1]") {
            throw new Error("로컬 디버거 주소만 허용합니다.");
        }

        const socket = new WebSocket(url);

        await new Promise((resolve_open, reject) => {
            const timer = setTimeout(() => {
                socket.close();
                reject(new Error("CDP 연결 시간 초과"));
            }, Math.max(1, Math.min(3000, time_left())));

            socket.addEventListener("open", () => {
                clearTimeout(timer);
                resolve_open();
            }, { once: true });

            socket.addEventListener("error", () => {
                clearTimeout(timer);
                reject(new Error("CDP 연결 실패"));
            }, { once: true });
        });

        return new Cdp(socket);
    }

    on(method, listener) {
        const list = this.listeners.get(method) ?? [];
        list.push(listener);
        this.listeners.set(method, list);
    }

    reject_all(message) {
        for (const pending of this.pending.values()) {
            clearTimeout(pending.timer);
            pending.reject(new Error(message));
        }

        this.pending.clear();
        connections.delete(this);
    }

    send(method, params = {}, timeout = 5000) {
        if (this.socket.readyState !== WebSocket.OPEN) {
            return Promise.reject(new Error("CDP 연결이 닫혀 있습니다."));
        }

        const id = ++this.next_id;

        return new Promise((resolve_command, reject) => {
            const timer = setTimeout(() => {
                this.pending.delete(id);
                reject(new Error(`${method} 응답 시간 초과`));
            }, Math.max(1, Math.min(timeout, time_left())));

            this.pending.set(id, {
                method,
                timer,
                resolve: resolve_command,
                reject
            });

            try {
                this.socket.send(JSON.stringify({ id, method, params }));
            } catch (error) {
                clearTimeout(timer);
                this.pending.delete(id);
                reject(error);
            }
        });
    }

    async evaluate(expression, timeout = 5000) {
        const response = await this.send("Runtime.evaluate", {
            expression,
            awaitPromise: true,
            returnByValue: true,
            userGesture: true
        }, timeout);

        if (response.exceptionDetails) {
            const details = response.exceptionDetails;

            throw new Error(
                details.exception?.description
                ?? details.text
                ?? "페이지 코드 실행 실패"
            );
        }

        return response.result?.value;
    }

    close() {
        this.reject_all("시험 종료");
        try {
            this.socket.close();
        } catch {
            // 이미 닫힌 연결은 그대로 둔다.
        }
    }
}

function fake_html() {
    return `<!doctype html>
<html lang="ko">
<head>
<meta charset="utf-8">
<meta http-equiv="Content-Security-Policy"
content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; media-src blob:; img-src data:; connect-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'">
<link rel="icon" href="data:,">
<title>두두 PC 가짜 게임</title>
<style>
    html, body {
        margin: 0;
        padding: 0;
        overflow: hidden;
        background: #101820;
    }
    video {
        display: block;
        width: 960px;
        height: 720px;
        object-fit: contain;
        outline: none;
    }
    #notice {
        position: fixed;
        left: 20px;
        top: 20px;
        color: white;
        background: #982d33;
        font-size: 22px;
    }
</style>
</head>
<body>
<video tabindex="0" muted autoplay playsinline></video>
<div id="notice"></div>
<script>
    const canvas = document.createElement("canvas");
    canvas.width = 1440;
    canvas.height = 1080;

    const context = canvas.getContext("2d", { alpha: false });
    const video = document.querySelector("video");

    window.test_token = ${JSON.stringify(page_token)};
    window.document_id = crypto.randomUUID();
    window.received = [];
    window.current_slot = 1;
    window.draw_count = 0;

    const colors = {
        1: "#242424",
        2: "#eeeeee",
        3: "#808080"
    };

    function draw() {
        window.draw_count++;

        context.fillStyle = "#203f4e";
        context.fillRect(0, 0, 1440, 1080);

        context.fillStyle = "#65dfae";
        context.fillRect((window.draw_count * 11) % 1000, 180, 85, 85);

        context.fillStyle = colors[window.current_slot];
        context.fillRect(1125, 866, 303, 144);

        context.fillStyle = "#dbe9ef";
        context.font = "32px sans-serif";
        context.fillText("두두 PC 입력 시험", 80, 80);
    }

    function record(event) {
        window.received.push({
            type: event.type,
            key: event.key ?? "",
            code: event.code ?? "",
            trusted: event.isTrusted,
            x: event.clientX ?? null,
            y: event.clientY ?? null,
            at: Date.now(),
            video: event.target === video
        });
    }

    for (const name of ["mousedown", "mouseup", "mousemove"]) {
        video.addEventListener(name, (event) => {
            record(event);

            if (name === "mousedown") {
                video.focus();
            }
        });
    }

    window.addEventListener("keydown", (event) => {
        record(event);

        if (/^F(?:[1-9]|1[0-2])$/.test(event.key)) {
            event.preventDefault();
        }
    }, true);

    window.addEventListener("keyup", (event) => {
        record(event);
        event.preventDefault();
    }, true);

    video.addEventListener("keydown", (event) => {
        if (["F1", "F2", "F3"].includes(event.key)) {
            window.current_slot = Number(event.key.slice(1));
            draw();
        }
    });

    draw();
    video.srcObject = canvas.captureStream(30);
    video.play().catch(() => {});
    setInterval(draw, 33);
</script>
</body>
</html>`;
}

async function targets() {
    const response = await fetch(
        `http://127.0.0.1:${port}/json/list`,
        {
            signal: AbortSignal.timeout(
                Math.max(1, Math.min(1500, time_left()))
            ),
            redirect: "error"
        }
    );

    if (!response.ok) {
        throw new Error("디버거 대상 목록을 읽지 못했습니다.");
    }

    return response.json();
}

async function find_target(predicate, description, timeout = 5000) {
    return wait_for(async () => {
        const list = await targets();

        return list.find((target) =>
            predicate(target) && target.webSocketDebuggerUrl
        );
    }, description, timeout);
}

async function prepare_browser() {
    await access(BROWSER);
    await access(join(DIST, "manifest.json"));
    await access(join(DIST, "background.js"));
    await access(join(DIST, "page_reader.js"));

    profile_parent = await realpath(tmpdir());
    profile = await mkdtemp(join(profile_parent, PROFILE_PREFIX));

    browser = spawn(BROWSER, [
        "--headless=new",
        "--remote-debugging-address=127.0.0.1",
        "--remote-debugging-port=0",
        `--user-data-dir=${profile}`,
        `--load-extension=${DIST}`,
        `--disable-extensions-except=${DIST}`,
        `--allowlisted-extension-id=${EXTENSION_ID}`,
        "--no-first-run",
        "--no-default-browser-check",
        "--disable-background-networking",
        "--disable-component-update",
        "--disable-sync",
        "--disable-default-apps",
        "--disable-domain-reliability",
        "--disable-client-side-phishing-detection",
        "--disable-breakpad",
        "--disable-background-timer-throttling",
        "--disable-renderer-backgrounding",
        "--disable-backgrounding-occluded-windows",
        "--disable-features=OptimizationHints,MediaRouter",
        "--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE localhost",
        "--proxy-server=http://127.0.0.1:1",
        "--proxy-bypass-list=localhost;127.0.0.1;[::1]",
        "--window-size=1300,900",
        "about:blank"
    ], {
        windowsHide: true,
        stdio: "ignore",
        shell: false
    });

    browser.once("error", (error) => {
        browser_error = error;
    });

    browser.once("exit", (code) => {
        if (!cleaning) {
            browser_error = new Error(`시험 브라우저 종료 ${code}`);
        }
    });

    port = await wait_for(async () => {
        const content = await readFile(
            join(profile, "DevToolsActivePort"),
            "utf8"
        );

        const value = Number(content.split(/\r?\n/)[0]);

        return Number.isInteger(value) && value > 0 && value <= 65535
            ? value
            : null;
    }, "디버거 포트 준비", 8000);

    const page_target = await find_target(
        (target) => target.type === "page"
            && target.url === "about:blank",
        "빈 시험 탭"
    );

    page_target_id = page_target.id;
    page = await Cdp.connect(page_target.webSocketDebuggerUrl);

    await page.send("Page.enable");
    await page.send("Runtime.enable");

    page.on("Page.frameNavigated", ({ frame }) => {
        if (!frame.parentId) {
            navigation_count++;
        }
    });

    page.on("Fetch.requestPaused", async (request) => {
        const url = new URL(request.request.url);

        if (url.origin !== "https://purpleon.plaync.com") {
            await page.send("Fetch.failRequest", {
                requestId: request.requestId,
                errorReason: "BlockedByClient"
            });

            throw new Error("허용하지 않은 주소로 요청이 발생했습니다.");
        }

        if (request.resourceType !== "Document") {
            await page.send("Fetch.fulfillRequest", {
                requestId: request.requestId,
                responseCode: 204,
                body: ""
            });
            return;
        }

        fake_document_count++;

        await page.send("Fetch.fulfillRequest", {
            requestId: request.requestId,
            responseCode: 200,
            responseHeaders: [
                {
                    name: "Content-Type",
                    value: "text/html; charset=utf-8"
                },
                {
                    name: "Cache-Control",
                    value: "no-store"
                },
                {
                    name: "X-Content-Type-Options",
                    value: "nosniff"
                }
            ],
            body: Buffer.from(fake_html(), "utf8").toString("base64")
        });
    });

    await page.send("Fetch.enable", {
        patterns: [
            { urlPattern: "*", requestStage: "Request" }
        ]
    });

    const worker_target = await find_target(
        (target) => target.type === "service_worker"
            && target.url === `${EXTENSION_URL}/background.js`,
        "확장 서비스 워커",
        8000
    );

    worker = await Cdp.connect(worker_target.webSocketDebuggerUrl);

    const navigation = await page.send("Page.navigate", {
        url: GAME_URL
    });

    assert.equal(navigation.errorText, undefined);

    await wait_for(async () => page.evaluate(`(() => {
        const video = document.querySelector("video");

        return window.test_token === ${JSON.stringify(page_token)}
            && video?.readyState >= 2
            && video.videoWidth === 1440
            && video.videoHeight === 1080
            && window.draw_count >= 3;
    })()`), "가짜 게임 영상 준비", 5000);

    assert.equal(fake_document_count, 1);
}

async function dispatch_icon() {
    if (!worker || worker.socket.readyState !== WebSocket.OPEN) {
        const target = await find_target(
            (item) => item.type === "service_worker"
                && item.url === `${EXTENSION_URL}/background.js`,
            "서비스 워커 다시 연결"
        );

        worker = await Cdp.connect(target.webSocketDebuggerUrl);
    }

    const result = await worker.evaluate(`(async () => {
        const tabs = await chrome.tabs.query({
            url: "https://purpleon.plaync.com/*"
        });

        const tab = tabs.find((item) =>
            item.url === ${JSON.stringify(GAME_URL)}
        );

        if (!tab) {
            throw new Error("가짜 게임 탭을 찾지 못했습니다.");
        }

        if (typeof chrome.action.onClicked.dispatch !== "function") {
            throw new Error("아이콘 호출 기능을 사용할 수 없습니다.");
        }

        chrome.action.onClicked.dispatch(tab);

        return true;
    })()`);

    assert.equal(result, true);

    if (!panel || panel.socket.readyState !== WebSocket.OPEN) {
        const target = await find_target(
            (item) => item.type === "page"
                && item.url === `${EXTENSION_URL}/panel.html`,
            "조작 창 열기",
            6000
        );

        panel = await Cdp.connect(target.webSocketDebuggerUrl);
        await panel.send("Runtime.enable");

        await wait_for(async () => panel.evaluate(
            `Boolean(document.getElementById("start")
                && document.querySelectorAll("#keys button").length === 14)`
        ), "조작 창 준비");
    }
}

async function panel_state() {
    if (!panel) {
        return null;
    }

    const state = await panel.evaluate(`(async () => {
        const reply = await chrome.runtime.sendMessage({
            to: "background",
            action: "state"
        });

        const read = (id) => document.getElementById(id)?.textContent;

        return {
            ...reply.state,
            ui: {
                status: read("status"),
                reason: read("reason"),
                notice: read("notice"),
                result: read("result"),
                source: read("read-source"),
                version: read("version"),
                warning: read("reading-warning"),
                start_disabled: document.getElementById("start").disabled,
                test_disabled: document.getElementById("test").disabled
            }
        };
    })()`, 2000);

    last_panel_state = state;
    return state;
}

async function wait_state(predicate, description, timeout = 5000) {
    return wait_for(async () => {
        const state = await panel_state();
        return state && predicate(state) ? state : null;
    }, description, timeout);
}

async function click(id) {
    const result = await panel.evaluate(`(() => {
        const element = document.getElementById(${JSON.stringify(id)});

        if (!element) {
            throw new Error("찾을 수 없는 조작 버튼");
        }

        if (element.disabled) {
            return false;
        }

        element.click();
        return true;
    })()`);

    assert.equal(result, true, `${id} 버튼이 비활성입니다.`);
}

async function key_disabled(name) {
    return panel.evaluate(`(() => {
        const button = [...document.querySelectorAll("#keys button")]
            .find((item) => item.textContent === ${JSON.stringify(name)});

        if (!button) {
            throw new Error("키 버튼을 찾지 못했습니다.");
        }

        return button.disabled;
    })()`);
}

async function click_key(name) {
    const result = await panel.evaluate(`(() => {
        const button = [...document.querySelectorAll("#keys button")]
            .find((item) => item.textContent === ${JSON.stringify(name)});

        if (!button || button.disabled) {
            return false;
        }

        button.click();
        return true;
    })()`);

    assert.equal(result, true, `${name} 키 버튼이 비활성입니다.`);
}

async function start_input() {
    await wait_state(
        (state) => state.capturing
            && !state.busy
            && !state.ui.start_disabled,
        "시작 버튼 활성화"
    );

    await click("start");

    await wait_state(
        (state) => state.state === "running"
            && state.attached
            && !state.busy
            && !state.ui.test_disabled,
        "입력 시작"
    );
}

async function events() {
    return page.evaluate("window.received.map((event) => ({ ...event }))");
}

async function keydowns() {
    return (await events()).filter((event) => event.type === "keydown");
}

async function document_id() {
    return page.evaluate("window.document_id");
}

async function debugger_attached() {
    return worker.evaluate(`(async () => {
        const targets = await chrome.debugger.getTargets();

        const tabs = await chrome.tabs.query({
            url: "https://purpleon.plaync.com/*"
        });

        const tab = tabs.find((item) =>
            item.url === ${JSON.stringify(GAME_URL)}
        );

        const target = targets.find((item) => item.tabId === tab?.id);

        return target?.attached ?? false;
    })()`);
}

function assert_key_pairs(received) {
    const held = new Map();

    for (const event of received) {
        if (event.type === "keydown") {
            assert.equal(event.trusted, true, "신뢰되지 않은 키 누름");
            assert.equal(event.video, true, "게임 영상 밖에 전달된 키 누름");
            assert.equal(held.has(event.code), false, "키 중복 누름");
            held.set(event.code, event);
        }

        if (event.type === "keyup") {
            assert.equal(event.trusted, true, "신뢰되지 않은 키 해제");
            assert.equal(held.has(event.code), true, "누르지 않은 키 해제");
            held.delete(event.code);
        }
    }

    assert.deepEqual([...held.keys()], [], "떼지 않은 키가 남았습니다.");
}

async function run_case(id, execute) {
    active_case = id;

    const title = cases.find(([key]) => key === id)?.[1];

    try {
        check_time();
        await execute();
        check_time();

        completed.add(id);
        console.log(`[통과] ${id} ${title}`);
    } catch (error) {
        completed.add(id);
        failures.push(id);

        console.error(
            `[실패] ${id} ${title}`,
            error instanceof Error ? error.message : String(error)
        );

        await print_failure_state();

        throw error;
    }
}

async function print_failure_state() {
    let state = last_panel_state;

    if (panel && time_left() > 100) {
        try {
            state = await panel_state();
        } catch {
            // 연결이 끊어진 경우 마지막 정상 상태를 출력한다.
        }
    }

    console.error(JSON.stringify({
        case: active_case,
        elapsed_ms: Date.now() - STARTED_AT,
        fake_document_count,
        navigation_count,
        panel: state
    }, null, 4));
}

async function run_tests() {
    await prepare_browser();

    await run_case("a", async () => {
        await dispatch_icon();

        const state = await wait_state(
            (value) => value.capturing && value.stats.fps > 5,
            "초당 5장 초과 화면 수신",
            7000
        );

        assert.equal(state.attached, false);
        assert.ok(state.stats.frame_count > 5);

        console.log(`화면 수신 ${state.stats.fps}fps`);
    });

    await run_case("i", async () => {
        const state = await wait_state(
            (value) => value.reading?.source === "video"
                && value.reading.width === 1440
                && value.reading.height === 1080
                && value.reading.game_height === 1080
                && value.ui.source?.includes("원본 영상"),
            "원본 영상 읽기 보고서",
            5000
        );

        assert.equal(state.reading.warning, "");
        assert.equal(state.ui.warning, "");
        assert.match(state.ui.version, /^v\d+\.\d+\.\d+$/);
        assert.equal(state.attached, false);
        assert.equal(state.reading.slots.length, 8);
        assert.ok(Number.isFinite(state.reading.average_ms));
        assert.ok(Number.isFinite(state.reading.maximum_ms));
        assert.ok(state.reading_history.every((v) => v.source === "video"));

        const first_at = state.reading.at;

        await wait_state(
            (value) => value.reading?.source === "video"
                && value.reading.at > first_at,
            "원본 영상 읽기 갱신",
            2500
        );

        assert.equal((await keydowns()).length, 0);
        assert.equal((await events()).filter((v) =>
            v.type === "mousedown").length, 0);
    });

    await run_case("b", async () => {
        const before_connect = (await events()).length;
        await start_input();

        assert.equal(await page.evaluate(
            `document.activeElement === document.querySelector("video")`
        ), true);

        const connect_events = (await events()).slice(before_connect);

        assert.equal(connect_events.some((event) =>
            ["mousedown", "mouseup", "keydown", "keyup"].includes(event.type)
        ), false);

        await page.evaluate(`(() => {
            document.querySelector("video").blur();
            return true;
        })()`);

        assert.equal(await page.evaluate(
            `document.activeElement === document.querySelector("video")`
        ), false);

        const before = (await keydowns()).length;

        await wait_for(
            async () => !(await key_disabled("F1")),
            "F1 버튼 활성화"
        );

        await click_key("F1");

        await wait_state(
            (state) => !state.busy
                && state.logs.some((entry) =>
                    entry.message.includes("포커스가 없습니다")
                ),
            "포커스 없는 입력 차단",
            3000
        );

        await delay(200);

        assert.equal((await keydowns()).length, before);
    });

    await run_case("c", async () => {
        await wait_state(
            (state) => !state.busy && !state.ui.test_disabled,
            "시험 버튼 활성화"
        );

        const before = (await keydowns()).length;
        const started = Date.now();

        await click("test");

        const state = await wait_state(
            (value) => value.result?.started_at >= started
                && !value.busy
                && !value.testing,
            "9회 입력 시험 완료",
            13000
        );

        const result = state.result;

        console.log(JSON.stringify({
            success: result.success,
            missed: result.missed,
            average_ms: result.average_ms,
            longest_ms: result.longest_ms,
            latency_ms: result.steps.map((step) => step.latency_ms)
        }));

        assert.equal(result.cancelled, false);
        assert.equal(result.total, 9);
        assert.equal(result.success, 9);
        assert.equal(result.missed, 0);

        for (const step of result.steps) {
            assert.ok(Number.isFinite(step.latency_ms));
            assert.ok(step.latency_ms >= 0 && step.latency_ms <= 700);
        }

        const received = await events();
        const downs = received.filter((event) =>
            event.type === "keydown"
        ).slice(before);

        assert.deepEqual(downs.map((event) => event.key), [
            "F2", "F3", "F1",
            "F2", "F3", "F1",
            "F2", "F3", "F1"
        ]);

        const focus_click = received.find((event) =>
            event.type === "mousedown"
        );

        assert.ok(focus_click);
        assert.equal(focus_click.trusted, true);
        assert.equal(focus_click.video, true);
        assert.ok(Math.abs(focus_click.x - 960 * 0.655) <= 1);
        assert.ok(Math.abs(focus_click.y - 720 * 0.931) <= 1);

        assert_key_pairs(received);
    });

    await run_case("d", async () => {
        await wait_state(
            (state) => !state.busy && !state.ui.test_disabled,
            "직접 입력 준비"
        );

        assert.equal(await key_disabled("F5"), true);

        const before_id = await document_id();
        const before_navigation = navigation_count;
        const before_documents = fake_document_count;
        const before = (await keydowns()).length;

        await click("danger");

        await wait_for(
            async () => !(await key_disabled("F5")),
            "위험 체크 뒤 F5 활성화"
        );

        await click_key("F5");

        await wait_for(async () => {
            const received = await events();

            return received.some((event) =>
                event.type === "keyup" && event.key === "F5"
            );
        }, "F5 누름과 해제", 3000);

        await delay(350);

        const downs = (await keydowns()).slice(before);

        assert.equal(downs.length, 1);
        assert.equal(downs[0].key, "F5");
        assert.equal(downs[0].trusted, true);
        assert.equal(downs[0].video, true);

        assert.equal(await document_id(), before_id);
        assert.equal(navigation_count, before_navigation);
        assert.equal(fake_document_count, before_documents);

        assert_key_pairs(await events());

        await click("danger");
        assert.equal(await key_disabled("F5"), true);
    });

    await run_case("e", async () => {
        await wait_state(
            (state) => !state.busy && !state.ui.test_disabled,
            "두 번째 시험 준비"
        );

        const before = (await keydowns()).length;

        await click("test");

        await wait_for(async () => {
            const downs = await keydowns();

            return downs.length >= before + 2;
        }, "시험 중 두 번째 키 누름", 4000, 15);

        await click("stop");

        const stopped = await wait_state(
            (state) => state.state === "stopped"
                && !state.attached
                && !state.busy
                && !state.testing,
            "입력 멈춤과 디버거 해제",
            3000
        );

        assert.equal(stopped.capturing, true);
        assert.equal(stopped.reading, null);

        const count_at_stop = (await keydowns()).length;

        assert.ok(count_at_stop >= before + 2);
        assert.ok(count_at_stop < before + 9);

        await delay(950);

        assert.equal((await keydowns()).length, count_at_stop);
        assert_key_pairs(await events());

        // 시험용 CDP 연결 자체도 attached로 표시될 수 있다.
        // 해당 연결을 잠시 닫고 확장의 디버거 해제를 확인한다.
        page.close();
        page = null;

        try {
            await wait_for(
                async () => !(await debugger_attached()),
                "확장 디버거 실제 해제",
                2000
            );
        } finally {
            const target = await find_target(
                (item) => item.id === page_target_id,
                "가짜 게임 탭 다시 연결"
            );

            page = await Cdp.connect(target.webSocketDebuggerUrl);

            await page.send("Page.enable");
            await page.send("Runtime.enable");

            page.on("Page.frameNavigated", ({ frame }) => {
                if (!frame.parentId) {
                    navigation_count++;
                }
            });

            page.on("Fetch.requestPaused", async (request) => {
                const url = new URL(request.request.url);

                if (url.origin !== "https://purpleon.plaync.com") {
                    await page.send("Fetch.failRequest", {
                        requestId: request.requestId,
                        errorReason: "BlockedByClient"
                    });

                    throw new Error("허용하지 않은 주소로 요청이 발생했습니다.");
                }

                if (request.resourceType !== "Document") {
                    await page.send("Fetch.fulfillRequest", {
                        requestId: request.requestId,
                        responseCode: 204,
                        body: ""
                    });
                    return;
                }

                fake_document_count++;

                await page.send("Fetch.fulfillRequest", {
                    requestId: request.requestId,
                    responseCode: 200,
                    responseHeaders: [
                        {
                            name: "Content-Type",
                            value: "text/html; charset=utf-8"
                        },
                        {
                            name: "Cache-Control",
                            value: "no-store"
                        }
                    ],
                    body: Buffer.from(fake_html(), "utf8").toString("base64")
                });
            });

            await page.send("Fetch.enable", {
                patterns: [
                    { urlPattern: "*", requestStage: "Request" }
                ]
            });
        }
    });

    await run_case("f", async () => {
        await start_input();

        const started = Date.now();

        await page.evaluate(`(() => {
            document.getElementById("notice").textContent =
                "스트리밍 연결이 끊어졌습니다";

            return true;
        })()`);

        const state = await wait_state(
            (value) => value.state === "stopped"
                && !value.attached
                && !value.capturing
                && value.reason.includes("스트리밍"),
            "끊김 안내 감지와 화면 수신 해제",
            Math.max(1, 4000 - (Date.now() - started))
        );

        assert.ok(Date.now() - started <= 4000);
        assert.equal(state.testing, false);

        console.log(`끊김 감지 ${Date.now() - started}ms`);
    });

    await run_case("g", async () => {
        await page.evaluate(`(() => {
            document.getElementById("notice").textContent = "";
            return true;
        })()`);

        await page.send("Page.bringToFront");

        const previous = await panel_state();

        await dispatch_icon();

        const state = await wait_state(
            (value) => value.capturing
                && value.session !== previous.session
                && value.stats.fps > 5
                && value.stats.frame_count > 5,
            "아이콘으로 다시 화면 받기",
            7000
        );

        assert.equal(state.attached, false);
        assert.equal(state.testing, false);
        assert.equal(await page.evaluate("window.test_token"), page_token);
    });

    await run_case("h", async () => {
        await start_input();

        await wait_state(
            (value) => value.reading?.source === "video",
            "새로고침 직전 원본 영상 읽기",
            4000
        );

        const before_id = await document_id();
        const before_documents = fake_document_count;

        await page.send("Page.reload", {
            ignoreCache: true
        });

        await wait_state(
            (state) => state.state === "stopped"
                && !state.attached
                && !state.capturing,
            "새로고침 뒤 입력과 화면 수신 멈춤",
            4000
        );

        await wait_for(async () => {
            const id = await document_id();

            return id && id !== before_id;
        }, "가짜 게임 문서 새로고침", 3000);

        assert.equal(fake_document_count, before_documents + 1);
        assert.equal(await page.evaluate("window.test_token"), page_token);
        assert.equal((await keydowns()).length, 0);
    });

    await run_case("j", async () => {
        const stopped = await wait_state(
            (state) => !state.capturing
                && state.reading === null
                && state.ui.source === "못 읽음",
            "새로고침 뒤 원본 영상 값 지우기",
            3000
        );

        const last_at = stopped.reading_history.at(-1)?.at ?? 0;

        await delay(1200);

        const after = await panel_state();

        assert.equal(after.capturing, false);
        assert.equal(after.reading, null);
        assert.equal(after.session, stopped.session);
        assert.equal(after.reading_history.at(-1)?.at ?? 0, last_at);
        assert.equal(after.ui.source, "못 읽음");
        assert.equal((await keydowns()).length, 0);
    });
}

async function cleanup() {
    if (cleanup_task) {
        return cleanup_task;
    }

    cleaning = true;

    cleanup_task = (async () => {
        for (const connection of [...connections]) {
            connection.close();
        }

        if (browser?.pid
            && browser.exitCode === null
            && browser.signalCode === null) {
            if (process.platform === "win32") {
                const result = spawnSync(
                    "taskkill.exe",
                    ["/PID", String(browser.pid), "/T", "/F"],
                    {
                        windowsHide: true,
                        stdio: "ignore",
                        timeout: 2000,
                        shell: false
                    }
                );

                if (result.error || result.status !== 0) {
                    if (browser.exitCode === null) {
                        browser.kill();
                    }
                }
            } else {
                browser.kill("SIGKILL");
            }
        }

        if (browser && browser.exitCode === null) {
            await Promise.race([
                new Promise((resolve_exit) => {
                    browser.once("exit", resolve_exit);
                }),
                delay(500)
            ]);
        }

        if (profile) {
            const absolute = resolve(profile);
            const parent = resolve(profile_parent);
            const name = basename(absolute);

            if (dirname(absolute) !== parent
                || !name.startsWith(PROFILE_PREFIX)
                || name.length <= PROFILE_PREFIX.length
                || absolute === parent) {
                throw new Error("임시 폴더 경로 확인 실패");
            }

            const actual = await realpath(absolute).catch(() => null);

            if (actual !== null) {
                if (resolve(actual) !== absolute) {
                    throw new Error("임시 폴더 경로가 바뀌어 정리를 중단했습니다.");
                }

                await rm(absolute, {
                    recursive: true,
                    force: true,
                    maxRetries: 3,
                    retryDelay: 100
                });
            }
        }
    })();

    return cleanup_task;
}

function report_remaining() {
    for (const [id, title] of cases) {
        if (!completed.has(id)) {
            console.error(`[실패] ${id} ${title} · 앞 단계 실패로 미실행`);
        }
    }
}

const watchdog = setTimeout(() => {
    console.error("[실패] 전체 시험 시간 초과");

    console.error(JSON.stringify({
        case: active_case,
        panel: last_panel_state
    }, null, 4));

    report_remaining();

    void cleanup()
        .catch(() => {
            console.error("시험 환경 정리에 실패했습니다.");
        })
        .finally(() => process.exit(1));
}, 55000);

const hard_timeout = setTimeout(() => {
    console.error("[실패] 전체 60초 제한 초과");
    process.exit(1);
}, 60000);

async function interrupted() {
    process.exitCode = 1;

    try {
        await cleanup();
    } finally {
        process.exit(1);
    }
}

process.once("SIGINT", () => void interrupted());
process.once("SIGTERM", () => void interrupted());

try {
    await run_tests();

    console.log(
        `전체 ${completed.size}개 통과 · ${Date.now() - STARTED_AT}ms`
    );
} catch (error) {
    process.exitCode = 1;

    if (failures.length === 0) {
        console.error(
            "[실패] 시험 준비",
            error instanceof Error ? error.message : String(error)
        );

        await print_failure_state();
    }

    report_remaining();
} finally {
    clearTimeout(watchdog);

    try {
        await cleanup();
    } catch (error) {
        process.exitCode = 1;

        console.error(
            "[실패] 시험 환경 정리",
            error instanceof Error ? error.message : String(error)
        );
    }

    clearTimeout(hard_timeout);
}
