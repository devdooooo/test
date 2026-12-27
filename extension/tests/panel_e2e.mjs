import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { createHash } from "node:crypto";
import {
    mkdir,
    mkdtemp,
    readFile,
    rm,
    writeFile
} from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { setTimeout as delay } from "node:timers/promises";
import { fake_license } from "./fake_license.mjs";
import { silence, silence_notifications } from "./silent.mjs";

const BROWSER = process.env.E2E_BROWSER
    || "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe";

const shots_arg = process.argv.slice(2).find((arg) => arg.startsWith("--shots="));
const shots = shots_arg?.slice("--shots=".length);

const server = await fake_license();
const dist = server.dist;

const extension_id = createHash("sha256")
    .update(dist, process.platform === "win32" ? "utf16le" : "utf8")
    .digest("hex")
    .slice(0, 32)
    .split("")
    .map((char) => String.fromCharCode(97 + Number.parseInt(char, 16)))
    .join("");

const extension_url = `chrome-extension://${extension_id}`;
const profile = await mkdtemp(join(tmpdir(), "dudu-panel-e2e-"));

let browser;
let port;
let panel;
let worker;
let failure;

const connections = new Set();

async function wait_for(check, label, timeout = 8000) {
    const end = Date.now() + timeout;
    let last_error;

    while (Date.now() < end) {
        if (failure) {
            throw failure;
        }

        try {
            const result = await check();

            if (result) {
                return result;
            }
        } catch (error) {
            last_error = error;
        }

        await delay(60);
    }

    throw new Error(`${label} 시간 초과 ${last_error?.message ?? ""}`);
}

class Cdp {
    constructor(socket) {
        this.socket = socket;
        this.id = 0;
        this.pending = new Map();

        connections.add(this);

        socket.addEventListener("message", (event) => {
            const message = JSON.parse(event.data);
            const request = this.pending.get(message.id);

            if (!request) {
                return;
            }

            this.pending.delete(message.id);
            clearTimeout(request.timer);

            if (message.error) {
                request.reject(new Error(message.error.message));
            } else {
                request.resolve(message.result);
            }
        });
    }

    static async connect(address) {
        const url = new URL(address);

        assert.equal(url.protocol, "ws:");
        assert.ok(["127.0.0.1", "localhost", "[::1]"].includes(url.hostname));

        const socket = new WebSocket(address);

        await new Promise((done, reject) => {
            const timer = setTimeout(() => {
                socket.close();
                reject(new Error("디버거 연결 시간 초과"));
            }, 5000);

            socket.addEventListener("open", () => {
                clearTimeout(timer);
                done();
            }, { once: true });

            socket.addEventListener("error", () => {
                clearTimeout(timer);
                reject(new Error("디버거 연결 실패"));
            }, { once: true });
        });

        return new Cdp(socket);
    }

    send(method, params = {}) {
        const id = ++this.id;

        return new Promise((resolve, reject) => {
            const timer = setTimeout(() => {
                this.pending.delete(id);
                reject(new Error(`${method} 응답 시간 초과`));
            }, 10000);

            this.pending.set(id, { resolve, reject, timer });
            this.socket.send(JSON.stringify({ id, method, params }));
        });
    }

    async evaluate(expression) {
        const result = await this.send("Runtime.evaluate", {
            expression,
            awaitPromise: true,
            returnByValue: true,
            userGesture: true
        });

        if (result.exceptionDetails) {
            throw new Error(
                result.exceptionDetails.exception?.description
                    ?? result.exceptionDetails.text
            );
        }

        return result.result?.value;
    }

    close() {
        for (const request of this.pending.values()) {
            clearTimeout(request.timer);
            request.reject(new Error("시험 종료"));
        }

        this.pending.clear();
        this.socket.close();
    }
}

async function targets() {
    const result = await fetch(`http://127.0.0.1:${port}/json/list`, {
        redirect: "error",
        signal: AbortSignal.timeout(1500)
    });

    return result.json();
}

async function target(predicate) {
    return wait_for(async () => {
        const list = await targets();
        return list.find((item) => item.webSocketDebuggerUrl && predicate(item));
    }, "시험 브라우저 준비", 12000);
}

async function prepare() {
    browser = spawn(BROWSER, [
        "--headless=new",
        "--mute-audio",
        "--remote-debugging-address=127.0.0.1",
        "--remote-debugging-port=0",
        `--user-data-dir=${profile}`,
        `--load-extension=${dist}`,
        `--disable-extensions-except=${dist}`,
        `--allowlisted-extension-id=${extension_id}`,
        "--no-first-run",
        "--no-default-browser-check",
        "--disable-background-networking",
        "--disable-component-update",
        "--disable-sync",
        "--disable-default-apps",
        "--disable-domain-reliability",
        "--disable-client-side-phishing-detection",
        "--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE localhost, EXCLUDE 127.0.0.1",
        "--proxy-server=http://127.0.0.1:1",
        "--proxy-bypass-list=localhost;127.0.0.1;[::1]",
        "--window-size=412,915",
        "about:blank"
    ], {
        windowsHide: true,
        stdio: "ignore",
        shell: false
    });

    browser.once("error", (error) => {
        failure = error;
    });

    port = await wait_for(async () => {
        const text = await readFile(join(profile, "DevToolsActivePort"), "utf8");
        const value = Number(text.split(/\r?\n/)[0]);

        return Number.isInteger(value) && value > 0 ? value : null;
    }, "디버거 포트 준비", 12000);

    const service = await target((item) =>
        item.type === "service_worker"
        && item.url === `${extension_url}/background.js`
    );

    worker = await Cdp.connect(service.webSocketDebuggerUrl);
    await silence_notifications(worker);

    await worker.evaluate(`(async () => {
        await chrome.storage.local.set({ halt_sound_enabled: false });
        await chrome.tabs.create({ url: chrome.runtime.getURL("panel.html") });
        return true;
    })()`);

    const page = await target((item) =>
        item.type === "page" && item.url === `${extension_url}/panel.html`
    );

    panel = await Cdp.connect(page.webSocketDebuggerUrl);
    await silence(panel);

    await panel.send("Emulation.setDeviceMetricsOverride", {
        width: 412,
        height: 915,
        deviceScaleFactor: 2,
        mobile: false
    });

    await wait_for(() => panel.evaluate(`Boolean(
        document.querySelectorAll("#tabs button").length === 5
        && document.querySelectorAll("#hunt-keys select").length === 26
        && !document.getElementById("quick").disabled
    )`), "패널 초기화");
}

async function click(selector) {
    const selector_text = JSON.stringify(selector);

    await wait_for(() => panel.evaluate(`(() => {
        const element = document.querySelector(${selector_text});

        if (!element || element.disabled || !element.getClientRects().length) {
            return false;
        }

        element.click();
        return true;
    })()`), `${selector} 누르기`);
}

async function click_text(label, scope = "dialog[open]") {
    await wait_for(() => panel.evaluate(`(() => {
        const root = document.querySelector(${JSON.stringify(scope)});
        const button = [...(root?.querySelectorAll("button") ?? [])].find((item) =>
            item.textContent.trim() === ${JSON.stringify(label)}
            && item.getClientRects().length && !item.disabled
        );

        if (!button) {
            return false;
        }

        button.click();
        return true;
    })()`), `${label} 누르기`);
}

async function set_input(selector, value) {
    const result = await panel.evaluate(`(() => {
        const field = document.querySelector(${JSON.stringify(selector)});

        if (!field) {
            return false;
        }

        field.focus();
        field.value = ${JSON.stringify(String(value))};
        field.dispatchEvent(new Event("input", { bubbles: true }));
        field.dispatchEvent(new Event("change", { bubbles: true }));
        field.blur();

        return true;
    })()`);

    assert.equal(result, true, `${selector} 입력 실패`);
}

async function switch_tab(id) {
    await click(`#tabs [data-page="${id}"]`);

    const active = await panel.evaluate(`
        [...document.querySelectorAll("main > .page")]
            .filter((page) => !page.hidden).map((page) => page.id)
    `);

    assert.deepEqual(active, [id]);
}

async function fold(title, open) {
    const result = await panel.evaluate(`(() => {
        const head = [...document.querySelectorAll(".page:not([hidden]) .fold-head")]
            .find((item) => item.querySelector("strong")?.textContent
                === ${JSON.stringify(title)});

        if (!head) {
            return false;
        }

        if ((head.getAttribute("aria-expanded") === "true") !== ${open}) {
            head.click();
        }

        return head.getAttribute("aria-expanded") === ${JSON.stringify(String(open))};
    })()`);

    assert.equal(result, true, `${title} 카드 접기와 펼치기`);
}

async function setting(key) {
    return panel.evaluate(`(async () => {
        const stored = await chrome.storage.local.get("turn_settings");
        return stored.turn_settings?.[${JSON.stringify(key)}];
    })()`);
}

async function wait_setting(key, value) {
    await wait_for(async () => (await setting(key)) === value,
        `${key} 설정 저장`);
}

async function dialog_title(title) {
    await wait_for(() => panel.evaluate(
        `document.querySelector("dialog[open] h2")?.textContent === ${JSON.stringify(title)}`
    ), `${title} 창`);
}

async function read_license() {
    return panel.evaluate(`(async () => {
        const reply = await chrome.runtime.sendMessage({
            to: "background",
            action: "state"
        });

        const state = reply.state.license;

        return state && {
            can_run: state.can_run,
            licensed: state.licensed,
            blocked: state.blocked,
            trial_left: state.trial_left
        };
    })()`);
}

async function check_license(mode, predicate) {
    // 창을 열 때 시작한 확인이 끝나기 전에는 단추가 새 확인을 시작하지 않는다.
    await wait_for(() => panel.evaluate(`
        !document.getElementById("license-status").textContent.includes("확인 중")
    `), "앞선 인증 확인 끝");

    server.set_mode(mode);

    const count = server.calls.length;

    await click("#license-check");

    await wait_for(async () => {
        if (server.calls.length <= count) {
            return false;
        }

        const license = await read_license();

        return license && predicate(license);
    }, `${mode} 인증 확인`);
}

async function shot(name) {
    if (!shots) {
        return;
    }

    await panel.evaluate(`(async () => {
        await document.fonts.ready;
        await new Promise((done) => requestAnimationFrame(() =>
            requestAnimationFrame(done)
        ));
        return true;
    })()`);

    const result = await panel.send("Page.captureScreenshot", {
        format: "png",
        fromSurface: true,
        captureBeyondViewport: false
    });

    const png = Buffer.from(result.data, "base64");

    assert.equal(png.readUInt32BE(16), 824);
    assert.equal(png.readUInt32BE(20), 1830);

    await writeFile(join(resolve(shots), `${name}.png`), png);
}

async function run() {
    await prepare();

    for (const id of ["home", "shortcuts", "settings", "reports", "images"]) {
        await switch_tab(id);
    }

    await switch_tab("settings");

    assert.equal(await panel.evaluate(
        `document.querySelectorAll("#hunt-fields > .card").length`
    ), 11);

    assert.equal(await panel.evaluate(`document.querySelector("#hunt-turns").checkVisibility()
        && document.querySelector("#hunt-turns").closest(".card")
            === document.querySelector("#hunt-fields > .card")`), true);
    assert.equal(await panel.evaluate('document.querySelector("#hunt-turns").value'), "0");
    await fold("목표 턴", false);
    assert.equal(await panel.evaluate('document.querySelector("#hunt-turns").checkVisibility()'), false);
    await fold("목표 턴", true);
    await set_input("#hunt-turns", 3);
    await wait_setting("turns", 3);
    await set_input("#hunt-turns", 0);
    await wait_setting("turns", 0);
    await fold("귀환 · MP 회복", true);
    assert.equal(await panel.evaluate('document.querySelector("#setting-stop_min").value'), "60");
    await set_input("#setting-stop_min", 35);
    assert.equal(await panel.evaluate('document.querySelector("#setting-stop_min").getAttribute("aria-invalid")'), "true");
    await set_input("#setting-stop_min", 30);
    await wait_setting("stop_min", 30);
    await click("#setting-stop_on");
    await wait_setting("stop_on", true);
    const deadline = await setting("stop_at");
    assert.ok(Math.abs(deadline - Date.now() - 1800000) < 10000);
    assert.ok(await panel.evaluate('document.querySelector("#settings").textContent.includes("종료 예정")'));
    await set_input("#hunt-hp", 42);
    await wait_setting("hp_return", 42);
    assert.equal(await setting("stop_at"), deadline);

    await set_input("#hunt-hp", 101);

    assert.equal(await panel.evaluate(
        `document.getElementById("hunt-hp").getAttribute("aria-invalid")`
    ), "true");

    assert.equal(await setting("hp_return"), 42);

    await set_input("#hunt-hp", 42);
    await fold("귀환 · MP 회복", false);

    assert.ok(await panel.evaluate(`
        [...document.querySelectorAll("#settings .fold-summary")]
            .some((item) => !item.hidden && item.textContent.includes("HP 42%"))
    `));

    await click("#quick");
    await dialog_title("실시간 설정");
    await click('[data-item="stop_min"] button:last-child');
    await click('[data-item="stop_on"] button');
    await click('[data-item="hp_return"] button:last-child');
    await click("#live-save");
    await wait_setting("hp_return", 43);
    await wait_setting("stop_min", 40);
    await wait_setting("stop_at", 0);
    await dialog_title("저장했어요");
    await click_text("닫기");

    await switch_tab("home");
    await fold("설정 프로필", true);

    await click_text("프로필 저장", "#home");
    await dialog_title("프로필 저장");
    await click('dialog[open] button[aria-label^="1번 빈 자리"]');
    await dialog_title("새 프로필");
    await set_input("dialog[open] input", "시험 설정");
    await click_text("저장");
    await dialog_title("저장했어요");

    assert.equal(server.profiles.size, 1);

    await click_text("공유 코드 만들기");
    await dialog_title("공유 코드");

    const share = await panel.evaluate(
        `document.querySelector("dialog[open] .code-box").textContent`
    );

    assert.match(share, /^[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$/);

    await click_text("닫기");

    await switch_tab("settings");
    await fold("귀환 · MP 회복", true);
    await set_input("#hunt-hp", 51);
    await wait_setting("hp_return", 51);

    await switch_tab("home");
    await click_text("내 프로필 불러오기", "#home");
    await dialog_title("내 프로필");
    await click("dialog[open] .popup-body button");
    await dialog_title("시험 설정");
    await click_text("불러오기");

    await wait_for(() => panel.evaluate(
        `Boolean(document.querySelector("dialog[open] .change-line"))`
    ), "설정 비교표");

    await click_text("적용");
    await wait_setting("hp_return", 43);
    await click("#profile-undo");
    await dialog_title("되돌리기");
    await click_text("되돌리기");
    await wait_setting("hp_return", 51);

    await click_text("공유 코드로 불러오기", "#home");
    await dialog_title("공유 코드로 불러오기");
    await set_input("dialog[open] input", share);
    await click_text("불러오기");
    await dialog_title("시험 설정");
    await click_text("적용");
    await wait_setting("hp_return", 43);

    await fold("인증", true);
    await click("#license-open");
    await dialog_title("🔑 인증");

    await check_license("trial", (state) =>
        state.can_run && !state.licensed && state.trial_left === 3
    );

    await check_license("expired", (state) =>
        !state.can_run && !state.blocked
    );

    await check_license("blocked", (state) =>
        !state.can_run && state.blocked
    );

    await check_license("licensed", (state) =>
        state.can_run && state.licensed
    );

    await click_text("인증키 입력 ▼");
    await set_input("#license-key", "잘못된-시험키");
    await click("#license-register");

    await wait_for(() => panel.evaluate(`
        document.querySelector("#license-dialog .field-error")
            ?.textContent.includes("인증키")
    `), "잘못된 인증키 거절");

    await click_text("닫기");

    await switch_tab("reports");

    await click("#problem-open");
    await dialog_title("문제 신고");
    await set_input("#problem-note", "가짜 서버 신고 시험");
    await click_text("보내기");

    await wait_for(() => server.reports.length === 1, "문제 신고 저장");
    assert.equal(server.reports[0].note, "가짜 서버 신고 시험");
    assert.ok(!server.reports[0].log.includes("data:image"));

    await panel.evaluate(`chrome.storage.local.set({
        undead_report: [{ end: Date.now(), tries: 5, hit: 3, miss: 1, up: 2, same: 2 }],
        turn_report: [{
            end: Date.now(),
            turn_ms: 60000,
            hunt_ms: 45000,
            gain: 0.1234
        }]
    })`);

    await click("#report-open");
    await dialog_title("📊 사냥 기록");
    assert.ok(await panel.evaluate(`
        document.querySelector(".report-text").textContent.includes("5회 · 성공 75% · 경험치 오름 50%")
    `));

    assert.ok(await panel.evaluate(`
        document.querySelector(".report-text").textContent.includes("+0.1234%")
    `));

    await click("#report-clear");
    await click("#report-clear");

    await wait_for(() => panel.evaluate(`
        document.querySelector(".report-text").textContent.includes("아직 기록이 없어요")
    `), "기록 지우기");
    assert.deepEqual(await panel.evaluate(`chrome.storage.local.get("undead_report").then(r => r.undead_report)`), []);

    await click_text("닫기");

    if (shots) {
        await mkdir(resolve(shots), { recursive: true });

        await switch_tab("home");
        await fold("설정 프로필", false);
        await fold("인증", false);

        await switch_tab("settings");
        await fold("귀환 · MP 회복", false);

        await delay(3600);

        for (const id of ["home", "shortcuts", "settings", "reports", "images"]) {
            await switch_tab(id);

            await panel.evaluate(`
                document.getElementById(${JSON.stringify(id)}).scrollTop = 0
            `);

            await shot(id);
        }

        await switch_tab("home");
        await click("#quick");
        await dialog_title("실시간 설정");
        await shot("quick");
        await click_text("닫기");

        await fold("인증", true);
        await click("#license-open");
        await dialog_title("🔑 인증");

        await wait_for(() => panel.evaluate(`
            !document.getElementById("license-status").textContent.includes("확인 중")
        `), "인증 화면 준비");

        // 시험 화면에도 기기코드를 남기지 않는다.
        await panel.evaluate(`(() => {
            const style = document.createElement("style");
            style.textContent = "#license-code { color: transparent !important; }";
            document.head.append(style);
            return true;
        })()`);

        await shot("license");
    }

    console.log("패널 자동 시험 완료");
}

try {
    await run();
} finally {
    for (const connection of connections) {
        connection.close();
    }

    if (browser && browser.exitCode === null) {
        const exited = new Promise((done) => browser.once("exit", done));

        browser.kill();

        await Promise.race([exited, delay(3000)]);
    }

    server.close();

    await rm(profile, {
        recursive: true,
        force: true,
        maxRetries: 5,
        retryDelay: 300
    });
}
