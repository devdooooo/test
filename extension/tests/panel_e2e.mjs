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
        && document.querySelectorAll("#hunt-keys select").length === 36
        && !document.getElementById("hunt-fields").disabled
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

async function shot(name, width = 412) {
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

    assert.equal(png.readUInt32BE(16), width * 2);
    assert.equal(png.readUInt32BE(20), 1830);

    await writeFile(join(resolve(shots), `${name}.png`), png);
}

async function select_group(name) {
    const selector = `[data-group="${name}"] .group-head`;

    const expanded = await panel.evaluate(`
        document.querySelector(${JSON.stringify(selector)})
            ?.getAttribute("aria-expanded") === "true"
    `);

    if (!expanded) {
        await click(selector);
    }

    assert.equal(await panel.evaluate(`
        document.querySelector(${JSON.stringify(selector)})
            ?.getAttribute("aria-expanded")
    `), "true");
}

async function resize_panel(width) {
    await panel.send("Emulation.setDeviceMetricsOverride", {
        width,
        height: 915,
        deviceScaleFactor: 2,
        mobile: false
    });

    await panel.evaluate(`new Promise((done) => requestAnimationFrame(() =>
        requestAnimationFrame(() => done(true))
    ))`);
}

async function check_settings_width(width) {
    await resize_panel(width);

    for (const name of [
        "place", "prepare", "hunt", "return", "trouble", "finish", "advanced"
    ]) {
        await select_group(name);

        const result = await panel.evaluate(`(() => {
            const page = document.querySelector("#settings");
            const fields = document.querySelector("#hunt-fields");
            const tabs = [...document.querySelectorAll("#tabs button")];

            return {
                page: page.scrollWidth - page.clientWidth,
                fields: fields.scrollWidth - fields.clientWidth,
                tabs: new Set(tabs.map((item) =>
                    Math.round(item.getBoundingClientRect().top)
                )).size,
                count: document.querySelectorAll(
                    ".group-head[aria-expanded='true']"
                ).length
            };
        })()`);

        assert.ok(result.page <= 1, `${width}px ${name} 설정 화면 가로 넘침`);
        assert.ok(result.fields <= 1, `${width}px ${name} 설정 칸 가로 넘침`);
        assert.equal(result.tabs, 1, `${width}px 아래 탭 한 줄`);
        assert.equal(result.count, 1, `${width}px 설정 한 칸만 펼치기`);
    }

    await select_group("hunt");
}

async function shot_wide() {
    if (!shots) {
        return;
    }

    await resize_panel(1200);
    await select_group("hunt");

    await panel.evaluate(`(async () => {
        document.querySelector("#settings").scrollTop = 0;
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
    assert.equal(png.readUInt32BE(16), 2400);
    assert.equal(png.readUInt32BE(20), 1830);

    await writeFile(join(resolve(shots), "settings_wide.png"), png);
    await resize_panel(412);
}

async function run() {
    await prepare();

    for (const id of ["home", "shortcuts", "settings", "reports", "images"]) {
        await switch_tab(id);
    }

    await switch_tab("settings");

    assert.deepEqual(await panel.evaluate(`
        [...document.querySelectorAll("#hunt-fields > [data-group]")]
            .map((item) => item.dataset.group)
    `), ["place", "prepare", "hunt", "return", "trouble", "finish", "advanced"]);

    assert.equal(await panel.evaluate(`document.getElementById("quick") === null`), true);

    await wait_for(() => panel.evaluate(
        `document.getElementById("stop").disabled`
    ), "대기 중 긴급 정지 비활성화");

    assert.equal(await panel.evaluate(`
        document.querySelector('[data-group="hunt"] .group-head')
            .getAttribute("aria-expanded")
    `), "true");

    assert.equal(await panel.evaluate(`
        document.querySelectorAll("#setting-tele_hp").length
    `), 1);

    await check_settings_width(412);
    await check_settings_width(1200);
    await resize_panel(412);
    await select_group("hunt");
    await fold("위험할 때 텔레포트", true);

    const previous_hp = await setting("tele_hp");

    await panel.evaluate(`(() => {
        const input = document.querySelector("#setting-tele_hp");
        input.focus();
        input.value = "61";
        input.dispatchEvent(new Event("input", { bubbles: true }));
        return true;
    })()`);

    await delay(650);
    assert.equal(await setting("tele_hp"), previous_hp);
    assert.equal(await panel.evaluate(
        `document.querySelector("#setting-tele_hp").value`
    ), "61");

    await panel.evaluate(`(() => {
        const input = document.querySelector("#setting-tele_hp");
        input.dispatchEvent(new Event("change", { bubbles: true }));
        input.blur();
        return true;
    })()`);

    await wait_setting("tele_hp", 61);

    await wait_for(() => panel.evaluate(`
        document.querySelector('[data-setting="tele_hp"]')
            .textContent.includes("61%로 저장했어요")
    `), "숫자 저장 결과");

    await set_input("#setting-tele_hp", 96);
    assert.equal(await setting("tele_hp"), 61);

    assert.equal(await panel.evaluate(`
        document.querySelector("#setting-tele_hp-error").textContent
    `), "저장 안 됨 · 1부터 95까지 입력해 주세요. 지금은 61%예요.");

    assert.equal(await panel.evaluate(`
        document.querySelector('[data-group="hunt"] .group-warning').hidden
    `), false);

    await panel.evaluate(`(() => {
        const input = document.querySelector("#setting-tele_hp");
        input.focus();
        input.dispatchEvent(new KeyboardEvent("keydown", {
            key: "Escape",
            bubbles: true
        }));
        return true;
    })()`);

    assert.equal(await panel.evaluate(`
        document.querySelector("#setting-tele_hp").value
    `), "61");

    assert.equal(await panel.evaluate(`
        document.querySelector("#setting-tele_hp").getAttribute("aria-invalid")
    `), "false");

    await fold("턴 언데드", true);
    await click("#setting-undead_on");
    await wait_setting("undead_on", true);
    await resize_panel(360);
    await delay(350);
    for (const n of [2, 1]) {
        await click(`.range-options input[value="${n}"] + span`);
        await wait_setting("undead_ring", n);
        const label = n === 1 ? "바로 옆 8방향" : "바로 옆과 한 칸 바깥까지";
        assert.ok(await panel.evaluate(`document.body.innerText.includes("${label}")`));
    }
    await set_input("#setting-undead_spin_ms", "0.3");
    await wait_setting("undead_spin_ms", 300);
    await set_input("#setting-undead_spin_ms", "0.5");
    await wait_setting("undead_spin_ms", 500);
    {
        const clip = await panel.evaluate(`(async () => {
            const card = document.querySelector('[data-card="undead"]');
            card.scrollIntoView({ block: "center", behavior: "instant" });
            await new Promise(done => requestAnimationFrame(() => requestAnimationFrame(done)));
            const { x, y, width, height } = card.getBoundingClientRect();
            if (card.scrollWidth > card.clientWidth || x < 0 || x + width > innerWidth) {
                throw new Error("턴 언데드 카드가 가로로 넘칩니다.");
            }
            return { x: x + scrollX, y: y + scrollY, width, height, scale: 1 };
        })()`);
        if (shots) {
            await mkdir(resolve(shots), { recursive: true });
            const result = await panel.send("Page.captureScreenshot", {
                format: "png", clip
            });
            const png = Buffer.from(result.data, "base64");
            assert.ok(Math.abs(png.readUInt32BE(16) - clip.width * 2) <= 2);
            await writeFile(join(resolve(shots), "undead_spin.png"), png);
        }
    }
    await resize_panel(412);
    await click("#setting-undead_on");
    await wait_setting("undead_on", false);

    const previous_switch = await panel.evaluate(`
        document.querySelector("#setting-hp_tele_on").checked
    `);

    await click("#setting-hp_tele_on");
    await wait_setting("hp_tele_on", !previous_switch);
    await click("#setting-hp_tele_on");
    await wait_setting("hp_tele_on", previous_switch);

    await select_group("finish");
    await fold("반복 횟수", true);

    assert.equal(await panel.evaluate(
        `document.querySelector("#hunt-turns").checkVisibility()`
    ), true);

    assert.equal(await panel.evaluate('document.querySelector("#hunt-turns").value'), "0");
    await fold("반복 횟수", false);
    assert.equal(await panel.evaluate('document.querySelector("#hunt-turns").checkVisibility()'), false);
    await fold("반복 횟수", true);
    await set_input("#hunt-turns", 3);
    await wait_setting("turns", 3);
    await set_input("#hunt-turns", 0);
    await wait_setting("turns", 0);
    await fold("예약 종료", true);
    assert.equal(await panel.evaluate('document.querySelector("#setting-stop_min").value'), "60");
    await set_input("#setting-stop_min", 35);
    assert.equal(await panel.evaluate('document.querySelector("#setting-stop_min").getAttribute("aria-invalid")'), "true");
    await set_input("#setting-stop_min", 30);
    await wait_setting("stop_min", 30);
    await click("#setting-stop_on");
    await wait_setting("stop_on", true);
    const deadline = await setting("stop_at");
    assert.ok(Math.abs(deadline - Date.now() - 1800000) < 10000);
    await wait_for(() => panel.evaluate(
        'document.querySelector("#settings").textContent.includes("종료 예정")'
    ), "예약 종료 시각 표시");

    await select_group("return");
    await fold("귀환 MP · HP", true);
    await set_input("#hunt-hp", 42);
    await wait_setting("hp_return", 42);
    assert.equal(await setting("stop_at"), deadline);

    await set_input("#hunt-hp", 101);

    assert.equal(await panel.evaluate(
        `document.getElementById("hunt-hp").getAttribute("aria-invalid")`
    ), "true");

    assert.equal(await setting("hp_return"), 42);

    await set_input("#hunt-hp", 42);
    await fold("귀환 MP · HP", false);

    assert.ok(await panel.evaluate(`
        [...document.querySelectorAll("#settings .fold-summary")]
            .some((item) => !item.hidden && item.textContent.includes("HP 42%"))
    `));

    await fold("귀환 MP · HP", true);
    await set_input("#hunt-hp", 43);
    await wait_setting("hp_return", 43);

    await select_group("finish");
    await fold("예약 종료", true);
    await set_input("#setting-stop_min", 40);
    await wait_setting("stop_min", 40);
    await click("#setting-stop_on");
    await wait_setting("stop_on", false);
    await wait_setting("stop_at", 0);

    await wait_for(() => panel.evaluate(`
        document.querySelector('[data-setting="stop_on"]')
            .textContent.includes("껐어요")
    `), "예약 종료 끄기 저장 결과");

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
    await select_group("return");
    await fold("귀환 MP · HP", true);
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
        undead_report: [
            { end: Date.now(), place: "그림자 신전 1층", tries: 5, hit: 3, miss: 1, up: 2, same: 2 },
            { end: Date.now() - 86400000, place: "버림받은 자들의 땅:심연",
                tries: 40, hit: 30, miss: 10, up: 30, same: 10 },
            { end: Date.now(), place: "그림자 신전 2층",
                tries: 2, hit: 0, miss: 0, up: 0, same: 0 }
        ],
        turn_report: [{
            end: Date.now() - 86400000, turn_ms: 120000, hunt_ms: 90000,
            gain: 0.05, rest_ms: 20000, place: "그림자 신전 2층"
        }, {
            end: Date.now() - 86400000, turn_ms: 120000, hunt_ms: 90000,
            gain: 0.05, rest_ms: 1000, rest_cut: true, place: "그림자 신전 2층"
        }, {
            end: Date.now(),
            turn_ms: 60000, rest_ms: 10000,
            hunt_ms: 45000,
            gain: 0.1234, place: "그림자 신전 1층"
        }, {
            end: Date.now() - 86400000, turn_ms: 120000, hunt_ms: 90000,
            gain: 0.1, place: "버림받은 자들의 땅:심연"
        }, {
            end: Date.now() - 86400000 * 2, turn_ms: 60000, hunt_ms: 45000,
            gain: 0.5
        }, {
            end: Date.now() - 86400000 * 10, turn_ms: 60000, hunt_ms: 45000,
            gain: 0.2
        }, {
            end: Date.now() - 86400000 * 10, turn_ms: 60000, hunt_ms: 45000,
            gain: 0.2, place: "중단 사냥터", rest_ms: 3000, rest_cut: true
        }]
    })`);

    await click("#report-open");
    await dialog_title("📊 사냥 기록");
    assert.ok(await panel.evaluate(`
        document.querySelector(".report-text").textContent.split("턴성공률 : 75%").length === 5
    `));

    assert.ok(await panel.evaluate(`
        document.querySelector(".report-text").textContent.includes("+0.1234%")
    `));

    const places = () => panel.evaluate(`document.querySelector(".report-places").textContent`);
    assert.match(await places(), /그림자 신전 1층최고경험치\+0\.1234%턴성공률75%성공 3 · 실패 1시간당 \+8\.0771%/);
    assert.ok((await places()).includes("시간당 +8.0771%"));
    assert.ok((await places()).includes("1회 평균 +0.1234% · 1회사냥 45초 + 회복 10초"));
    assert.ok((await places()).includes("사냥 1분 30초 + 회복 20초회복 시간 1판 보정"));
    assert.match(await places(), /버림받은 자들의 땅:심연경험치\+0\.1000%턴성공률75%성공 30 · 실패 10/);
    assert.match(await places(), /그림자 신전 2층경험치\+0\.1000%턴성공률판정 없음.*시간당 \+3\.0000% \(이전 방식\).*이전 기록 .* · 1회/);
    assert.equal(await panel.evaluate('document.querySelector(".report-filters [aria-pressed=true]").value'), "week");
    assert.ok((await places()).includes("시간당은 사냥 + 회복 시간 기준이에요."));
    assert.equal(await panel.evaluate('document.querySelectorAll(".report-bar").length'), 2);
    assert.ok(await panel.evaluate('document.querySelector(".report-text").textContent.includes("■ 시간당 (사냥 + 회복)")'));
    if (shots) await mkdir(resolve(shots), { recursive: true });
    for (const width of [1000, 440, 360]) {
        await resize_panel(width);
        const layout = await panel.evaluate(`(() => {
            const dialog = document.querySelector("#report-dialog");
            const body = dialog.querySelector(".popup-body");
            const summary = dialog.querySelector(".report-text").getBoundingClientRect();
            const section = dialog.querySelector(".report-places").getBoundingClientRect();
            const color = state => getComputedStyle(dialog.querySelector("[aria-pressed=" + state + "]")).backgroundColor;
            if (color(true) === color(false)) throw new Error("선택한 기간의 색이 같아요");
            const old = dialog.querySelector(".report-places .report-place").parentElement.lastElementChild;
            if (innerWidth >= 440 && old.getBoundingClientRect().bottom > body.getBoundingClientRect().bottom) {
                throw new Error("이전 기록이 화면 밖에 있어요");
            }
            return [dialog.offsetWidth, body.scrollWidth - body.clientWidth,
                dialog.scrollWidth - dialog.clientWidth, summary.left < section.left,
                section.bottom <= summary.top];
        })()`);
        assert.deepEqual(layout, [Math.min(920, width - 16), 0, 0, width >= 760, width < 760]);
        if (width === 1000) await shot("report_popup_wide", width);
        if (width === 440) await shot("report_popup_narrow", width);
    }
    await resize_panel(412);
    await click(".report-filters [value=today]");
    assert.doesNotMatch(await places(), /최고|버림받은|이전 기록/);
    assert.match(await places(), /그림자 신전/);
    assert.match(await places(), /그림자 신전 1층경험치.*그림자 신전 2층경험치—턴성공률/);
    await click(".report-filters [value=all]");
    assert.match(await places(), /이전 기록 .* · 2회/);
    assert.match(await places(), /중단 사냥터.*시간당 —/);
    // 창을 연 채로 판이 저장되어도 고른 기간, 스크롤, 지우기 확인이 그대로다.
    assert.equal(await panel.evaluate('document.querySelector(".report-live").hidden'), true);
    await click("#report-clear");
    const kept = () => panel.evaluate(`(() => {
        const body = document.querySelector("#report-dialog .popup-body");
        return [document.querySelector(".report-filters [aria-pressed=true]").value,
            document.querySelector("#report-clear").textContent, body.scrollTop];
    })()`);
    await panel.evaluate('document.querySelector("#report-dialog .popup-body").scrollTop = 120');
    const before_save = await kept();
    assert.deepEqual(before_save, ["all", "한 번 더 누르면 지움", 120]);
    await panel.evaluate(`chrome.storage.local.get("turn_report").then(({ turn_report }) =>
        chrome.storage.local.set({ turn_report: [...turn_report, {
            end: Date.now(), turn_ms: 60000, hunt_ms: 45000, rest_ms: 10000,
            gain: 0.2, nalppa: 4, mamul: 3, place: "그림자 신전:심연"
        }] }))`);
    await wait_for(async () => /그림자 신전:심연최고경험치\+0\.2000%/.test(await places()), "저장된 판 자동 갱신");
    assert.ok(await panel.evaluate('document.querySelector(".report-text").textContent.includes("+0.3234% · 2회")'));
    assert.match(await places(), /날빠 4 · 마물 3/);
    assert.ok(await panel.evaluate('document.querySelector(".report-text").textContent.includes("날빠 4 · 마물 3")'));
    assert.deepEqual(await kept(), before_save);

    // 진행 중인 판은 가짜 답으로 화면만 확인한다.
    await panel.evaluate(`(() => {
        const send = chrome.runtime.sendMessage.bind(chrome.runtime);
        window.live_turn = { phase: "hunt", place: "버림받은 자들의 땅:심연",
            hunt_ms: 83000, rest_ms: 0, gain: 0.0512, nalppa: 1, mamul: 2, hit: 7, miss: 2 };
        chrome.runtime.sendMessage = (message) => message.action === "report_live"
            ? Promise.resolve({ ok: true, live: window.live_turn }) : send(message);
    })()`);
    const live_text = () => panel.evaluate('(card => card.hidden ? "" : card.textContent)(document.querySelector(".report-live"))');
    await wait_for(async () => await live_text()
        === "지금 판사냥 중버림받은 자들의 땅:심연날빠 1 · 마물 2경험치+0.0512%턴성공률78%성공 7 · 실패 2사냥 1분 23초", "지금 판 칸");
    for (const width of [1000, 440, 360]) {
        await resize_panel(width);
        await panel.evaluate('document.querySelector("#report-dialog .popup-body").scrollTop = 0');
        assert.deepEqual(await panel.evaluate(`(() => {
            const body = document.querySelector("#report-dialog .popup-body");
            const top = (name) => body.querySelector(name).getBoundingClientRect();
            return [body.scrollWidth - body.clientWidth,
                top(".report-live").bottom <= top(".report-places").top,
                top(".report-live").bottom <= top(".report-text").top];
        })()`), [0, true, true]);
        if (width === 1000) await shot("report_live_wide", width);
        if (width === 440) await shot("report_live_narrow", width);
    }
    await resize_panel(412);
    await panel.evaluate('Object.assign(window.live_turn, { phase: "rest", rest_ms: 41000 })');
    await wait_for(async () => (await live_text()).endsWith("사냥 1분 23초 + 회복 41초"), "회복 중 표시");
    await panel.evaluate('window.live_turn = null');
    await wait_for(async () => await live_text() === "", "사냥이 끝나면 지금 판 숨김");

    await click("#report-clear");

    await wait_for(() => panel.evaluate(`
        document.querySelector(".report-text").textContent.includes("아직 기록이 없어요")
    `), "기록 지우기");
    assert.match(await places(), /다음 사냥부터 사냥터별로 기록돼요/);
    assert.doesNotMatch(await places(), /그림자|이전 기록/);
    assert.deepEqual(await panel.evaluate(`chrome.storage.local.get("undead_report").then(r => r.undead_report)`), []);

    await click_text("닫기");

    if (shots && !process.argv.includes("--report-only")) {
        await mkdir(resolve(shots), { recursive: true });

        await switch_tab("home");
        await fold("설정 프로필", false);
        await fold("인증", false);

        await switch_tab("settings");
        await select_group("return");
        await fold("귀환 MP · HP", false);
        await select_group("hunt");

        await delay(5200);

        for (const id of ["home", "shortcuts", "settings", "reports", "images"]) {
            await switch_tab(id);

            await panel.evaluate(`
                document.getElementById(${JSON.stringify(id)}).scrollTop = 0
            `);

            await shot(id);
        }

        await switch_tab("settings");
        await shot_wide();
        await switch_tab("home");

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

async function split_test() {
    assert.equal(await panel.evaluate('document.querySelector("#slot-picker") === null && !document.body.classList.contains("split")'), true);
    const size = (width, height) => panel.send("Emulation.setDeviceMetricsOverride", {
        width, height, deviceScaleFactor: 1, mobile: false
    });
    const frame = expression => panel.evaluate(`(() => {
        const w = frames[0], d = w.document, q = selector => d.querySelector(selector);
        return ${expression};
    })()`);
    async function open() {
        await panel.send("Page.navigate", { url: extension_url + "/screens.html" });
        await wait_for(() => panel.evaluate(`frames.length === 2 && [...document.querySelectorAll("iframe")].every(f =>
            f.contentDocument?.querySelector("#shortcut-fields:enabled")) &&
            document.querySelector("aside span")?.textContent.includes("로그")`), "두 화면 준비");
    }
    async function capture(name) {
        await wait_for(() => frame('!q("#notice").textContent'), "안내 사라짐");
        await delay(350);
        const result = await panel.send("Page.captureScreenshot", { format: "png" });
        if (name !== "keys-preview") {
            await writeFile(join(dist, "ui-" + name + ".png"), Buffer.from(result.data, "base64"));
        }
        const widths = await panel.evaluate(`[document, ...[...document.querySelectorAll("iframe")].map(f => f.contentDocument)]
            .map(d => d.documentElement.scrollWidth - d.documentElement.clientWidth)`);
        assert.deepEqual(widths, [0, 0, 0]);
        assert.equal(await frame('q("header").scrollWidth <= q("header").clientWidth'), true);
        assert.equal(await panel.evaluate(`[...document.querySelectorAll("iframe")].every(f => {
            const buttons = [...f.contentDocument.querySelectorAll("header button")].filter(b => b.offsetWidth);
            return buttons.every((b, i) => buttons.slice(i + 1).every(other => {
                const a = b.getBoundingClientRect(), c = other.getBoundingClientRect();
                return a.right <= c.left || c.right <= a.left || a.bottom <= c.top || c.bottom <= a.top;
            }));
        })`), true);
    }
    await size(1200, 640);
    await panel.evaluate('localStorage.setItem("last-page", "settings")');
    await open();

    // 게임 화면을 못 받았어도 마지막에 쓴 두 화면 모양으로 열고 할 일을 보여 준다.
    await panel.send("Page.navigate", { url: extension_url + "/panel.html" });
    await wait_for(() => panel.evaluate(`location.pathname === "/screens.html" && frames.length === 2
        && [...document.querySelectorAll("iframe")].every(f =>
            f.contentDocument?.querySelector("#shortcut-fields:enabled")
            && f.contentDocument.querySelector("#hunt-status").textContent.includes("두두 아이콘을 눌러 주세요"))`),
    "두 화면 모양으로 다시 열기");
    await writeFile(join(dist, "ui-no-capture.png"),
        Buffer.from((await panel.send("Page.captureScreenshot", { format: "png" })).data, "base64"));
    await panel.evaluate('document.getElementById("one-screen").click()');
    await wait_for(() => panel.evaluate('location.pathname === "/panel.html" && document.querySelectorAll("#tabs button").length === 5'),
        "한 화면 고르기");
    assert.equal(await panel.evaluate('localStorage.getItem("two-screens")'), null);
    await open();
    await wait_for(() => panel.evaluate('document.querySelector("aside").innerText.includes("오른쪽 턴사냥 로그")'), "같은 프로그램 제목");
    // 로그 내용과 프로그램은 그대로 두고 읽는 쪽만 바꾼다.
    await frame(`(() => {
        const send = w.chrome.runtime.sendMessage.bind(w.chrome.runtime);
        w.chrome.runtime.sendMessage = async message => {
            if (message.action !== "state") return send(message);
            if (w.freeze) return new Promise(() => {});
            const reply = await send(message);
            reply.state.video_side = "right";
            if (w.late) {
                reply.state.product = "ats";
                reply.state.slot_counts = Object.fromEntries(Array.from({length: 24}, (_, i) => [i, 100 + i]));
                w.freeze = true;
            }
            return reply;
        };
    })()`);
    await wait_for(() => panel.evaluate('document.querySelector("aside span").textContent === "오른쪽 턴사냥 로그"'), "읽는 쪽 변경");
    await frame("w.late = true");
    await wait_for(() => frame('d.body.dataset.product === "ats"'), "상태 먼저 도착");
    assert.equal(await frame('q(".items").childElementCount'), 0);
    await frame('w.chrome.storage.local.set({ hunt_product: "ats" })');
    await wait_for(() => frame('q(".items").textContent.includes("화살")'), "다음 상태 없이 설정 반영");
    await frame(`(async () => {
        const storage = w.chrome.storage.local;
        const { ats_turn_settings } = await storage.get("ats_turn_settings");
        w.saved_ats = ats_turn_settings;
        await storage.set({ ats_turn_settings: {
            ...ats_turn_settings, arrow_tab: "F2", arrow: "F7", tele_magic: true
        } });
    })()`);
    await wait_for(() => frame('q(".items b")?.textContent === "110" && !q(".items").textContent.includes("순간이동")'), "단축키와 사냥 설정 반영");
    await frame('w.chrome.storage.local.set({ hunt_product: "turn", ats_turn_settings: w.saved_ats })');
    await open();
    await frame(`(() => {
        w.sample_logs = count => window.dispatchEvent(new MessageEvent("message", {
            origin: w.location.origin, source: w, data: {
            kind: "lane-log", product: "턴사냥",
            lines: Array.from({length: count}, (_, i) => i ? "주의 " + i : "주의 클릭 1회차 (139.16666666666666, 12)").join("\\n")
            }
        }));
        w.sample_logs(80);
    })()`);
    const scroll = () => panel.evaluate('document.querySelector("aside pre").scrollTop');
    await wait_for(async () => (await scroll()) > 0, "새 로그 따라가기");
    await panel.evaluate('document.querySelector("aside pre").scrollTop = 20');
    await frame("w.sample_logs(81)");
    await wait_for(() => panel.evaluate('document.querySelectorAll("aside pre .warn").length === 81'), "주의 표시");
    assert.equal(await scroll(), 20);
    assert.deepEqual(await panel.evaluate(`(() => {
        const row = document.querySelector("aside pre .warn");
        return [row.textContent, row.dataset.original];
    })()`), ["주의 클릭 1회차 (139.2, 12)", "주의 클릭 1회차 (139.16666666666666, 12)"]);
    await frame('q("#product [value=ats]").click()');
    await wait_for(() => panel.evaluate('document.querySelector("aside").innerText.includes("ATS 매니저 로그")'), "다른 프로그램 제목");
    await wait_for(() => frame('q(".items").textContent.includes("화살")'), "ATS 물품");
    await capture("open");
    // 기록이 맨 앞 탭이고 사냥 효율이 창 없이 바로 보인다. 문제 신고는 더보기에 있다.
    assert.equal(await frame('q("#tabs").firstElementChild.dataset.page'), "reports");
    await frame('q("[data-page=reports]").click()');
    await wait_for(() => frame('q("#reports").firstElementChild.id === "report-inline" && Boolean(q("#report-inline .report-places"))'), "기록 바로 보기");
    await frame(`(async () => {
        const now = Date.now();
        const turn = (place, minute, gain) => ({ place, end: now - minute * 60000, gain,
            turn_ms: 1260000, hunt_ms: 1080000, rest_ms: 90000, nalppa: 2, mamul: 1 });
        await w.chrome.storage.local.set({ ats_turn_report: [
            turn("그림자 신전 1층", 90, 0.21), turn("그림자 신전 1층", 60, 0.24),
            turn("버림받은 자들의 땅", 35, 0.17), turn("그림자 신전 2층", 5, 0.31)
        ] });
    })()`);
    await wait_for(() => frame('q("#report-inline .report-place strong")?.textContent.startsWith("그림자 신전 2층")'), "사냥터별 효율");
    assert.equal(await frame('d.querySelectorAll("#report-inline .report-places .report-place").length'), 3);
    assert.equal(await frame('d.querySelectorAll("dialog[open]").length + d.querySelectorAll("#report-open").length'), 0);
    assert.equal(await frame('q("#problem-open").closest(".page").id'), "home");
    await frame('q("[data-page=shortcuts]").click()');
    assert.equal(await frame('q("#slot-grid").getBoundingClientRect().bottom <= w.innerHeight'), true);
    await frame('q("[data-page=settings]").click()');
    await frame('q("[data-group=prepare] .group-head").click()');
    await capture("settings-open");
    await frame('q("[data-group=prepare] .group-head").click()');
    for (const page of ["reports", "images", "home", "settings"]) {
        await frame(`q("[data-page=${page}]").click()`);
        if (page !== "settings") await capture(page === "home" ? "more" : page);
    }
    await frame(`(() => {
        const send = w.chrome.runtime.sendMessage.bind(w.chrome.runtime);
        const at = Date.now();
        w.chrome.runtime.sendMessage = async message => {
            const reply = await send(message);
            if (message.action === "state") {
                reply.state.halt = { kind: "auto", at, reason: "게임 화면이 사라졌습니다." };
            }
            return reply;
        };
    })()`);
    await wait_for(() => frame('!q("#halt").hidden'), "자동 멈춤 안내");
    await capture("halt");
    await frame('q("#halt").click()');
    await capture("halt-open");
    await open();
    await wait_for(() => frame('q(".items").textContent.includes("화살")'), "ATS 설정 복원");
    assert.equal(await frame('[...d.querySelectorAll(".items b")].every(b => b.textContent === "—")'), true);
    assert.equal(await frame('q("#ats-setup").offsetWidth'), 0);
    assert.equal(await frame('q("[data-group=finish]").getBoundingClientRect().bottom <= 580'), true);
    await click("#toggle-log");
    await open();
    assert.equal(await panel.evaluate('document.querySelector("aside").hidden'), true);
    await click("#rail");
    await size(960, 720);
    await open();
    assert.equal(await panel.evaluate('document.querySelector("aside").hidden'), true);
    await wait_for(() => frame('q(".items").textContent.includes("화살")'), "다시 연 ATS 물품");
    await capture("closed");
    await frame('q("#product [value=turn]").click()');
    await wait_for(() => frame('d.body.dataset.product === "turn" && !q("#shortcut-fields").disabled'), "턴사냥 전환");
    await frame('q("[data-page=shortcuts]").click()');
    await frame('q(".shortcut-cell:not([data-action])").click()');
    await frame("w.scrollTo(0, 0)");
    // 전체 키 설정은 한 줄에 두 개씩 작게 나온다.
    await frame('q("#shortcut-fields details").open = true');
    assert.equal(await frame('[...d.querySelectorAll(".shortcut-item")].filter(row => row.offsetHeight).every(row => row.offsetHeight <= 42)'), true);
    await frame('q("#shortcut-fields details").open = false');
    await capture("keys-preview");
    // 사용자가 본 배치: 장비교환이 턴 언데드 칸에 있고 진짜 장비교환은 지정되지 않았다.
    await frame(`(async () => {
        const send = w.chrome.runtime.sendMessage.bind(w.chrome.runtime);
        const png = async name => {
            const bytes = new Uint8Array(await (await w.fetch("skills/" + name.toLowerCase() + ".png")).arrayBuffer());
            return "data:image/png;base64," + w.btoa(Array.from(bytes, v => String.fromCharCode(v)).join(""));
        };
        const layout = {
            F1: [null, "HEAL", "GREATER", null, "TURN", null, "TELEPORT", "RET"],
            F2: ["TURN", "TELE", "MEDI", "TALK", "EQUIP", "KEY", "TP", null],
            F3: [null, null, null, null, null, null, null, null]
        };
        const counted = ["RET", "TELE", "TP"];
        const slot_book = {};
        for (const [tab, names] of Object.entries(layout)) {
            slot_book[tab] = {
                tab: Number(tab[1]),
                slots: names.map(name => !name ? "empty" : counted.includes(name) ? 32 : "none"),
                icons: await Promise.all(names.map(name => png(name ?? "HEAL"))),
                ids: names.map(name => name && !counted.includes(name) ? name : null)
            };
        }
        const ready = state => Object.assign(state, {
            state: "running", attached: true, capturing: true, video_reader: true,
            session: 1, connection_id: 1, hunting: w.fake_hunt === true, busy: false
        });
        w.real_send = w.chrome.runtime.sendMessage;
        w.chrome.runtime.sendMessage = async message => {
            if (message.action === "read_slots") {
                const reply = await send({ ...message, action: "state" });
                return { ok: true, state: ready(reply.state), slot_book };
            }
            const reply = await send(message);
            if (reply?.state) ready(reply.state);
            return reply;
        };
        const { turn_settings } = await w.chrome.storage.local.get("turn_settings");
        w.saved_turn = turn_settings;
        await w.chrome.storage.local.set({ turn_settings: { ...turn_settings,
            undead: "F5", undead_tab: "F2", set: "F9", set_tab: "F1", scroll: "F6", scroll_tab: "F2",
            medi: "F7", medi_tab: "F2", talk: "F8", talk_tab: "F2", inn: "F10", inn_tab: "F2",
            tele: "F11", tele_tab: "F2", home: "F12", home_tab: "F1" } });
    })()`);
    const cell = (tab, key) => `q('.shortcut-cell[data-tab="${tab}"][data-key="${key}"]')`;
    await wait_for(() => frame('q("#hunt-key-undead").value === "F5" && !q("#slot-scan").disabled'), "사용자 배치");
    await frame('q("#slot-scan").click()');
    await wait_for(() => frame('!q("#slot-fix").hidden'), "맞추기 제안");
    assert.equal(await frame(cell("F1", "F9") + ".dataset.level"), "error");
    assert.match(await frame(cell("F2", "F9") + ".textContent"), /장비교환/);
    assert.match(await frame('q("#slot-fix p").textContent'), /장비교환 → F2 탭 F9/);
    await frame(cell("F2", "F9") + ".click()");
    await capture("keys-wrong");
    const pictures = await frame(`Object.fromEntries([...d.querySelectorAll("#slot-picker button")]
        .filter(b => b.dataset.action !== "clear").map(b => [b.dataset.action, [b.textContent, b.querySelector("img")?.src ?? ""]]))`);
    assert.equal(pictures.set[0], "장비교환");
    assert.equal(pictures.talk[0], "두루마리");
    assert.notEqual(pictures.set[1], pictures.undead[1]);
    for (const [action, [, image]] of Object.entries(pictures)) {
        if (!["ats", "potion"].includes(action)) assert.ok(image, action);
    }
    await frame('q("#slot-fix button").click()');
    await wait_for(() => frame('q("#hunt-tab-set").value === "F2" && q("#hunt-key-set").value === "F9"'), "한 번에 맞추기");
    await wait_for(() => frame(cell("F2", "F9") + '.dataset.level === "normal"'), "맞은 칸 초록");
    await capture("keys");
    assert.equal(await frame('q("#slot-fix button").textContent'), "되돌리기");
    await frame('q("#slot-fix button").click()');
    await wait_for(() => frame('q("#hunt-tab-set").value === "F1"'), "되돌리기");

    // 사냥 중에는 잠기고 이유가 보인다. 멈추면 칸을 누르고 장비교환을 골라 바로 바꾼다.
    assert.equal(await frame('q("#slot-lock").hidden'), true);
    await frame("w.fake_hunt = true");
    await wait_for(() => frame('!q("#slot-lock").hidden && q("#shortcut-fields").disabled'), "잠긴 이유");
    await capture("keys-lock");
    await frame("w.fake_hunt = false");
    await wait_for(() => frame('q("#slot-lock").hidden && !q("#shortcut-fields").disabled'), "잠금 풀림");
    await frame(cell("F2", "F9") + ".click()");
    await frame('q("#slot-picker [data-action=set]").click()');
    await wait_for(() => frame(`(async () => {
        const { turn_settings } = await w.chrome.storage.local.get("turn_settings");
        return turn_settings.set_tab === "F2" && turn_settings.set === "F9";
    })()`), "직접 바꾼 장비교환 저장");
    await frame('w.chrome.runtime.sendMessage = w.real_send');
    await frame('w.chrome.storage.local.set({ turn_settings: w.saved_turn })');
    await open();
    await wait_for(() => frame('d.body.dataset.product === "turn" && !q("#shortcut-fields").disabled'), "원래 배치");
    await frame('q("[data-page=shortcuts]").click()');
    await frame('q(".shortcut-cell:not([data-action])").click()');
    const pick = action => frame(`q("#slot-picker [data-action=${action}]").click()`);
    await pick("medi");
    await wait_for(() => frame('q(".shortcut-cell[data-selected=true]").dataset.action === "medi"'), "메디 이동");
    await pick("home");
    assert.match(await frame('q("#slot-selection").textContent'), /이미 쓰는/);
    await pick("clear");
    await wait_for(() => frame('q("#hunt-key-medi").value === "없음"'), "메디 비우기");
    await frame(`(() => {
        const send = w.chrome.runtime.sendMessage.bind(w.chrome.runtime);
        w.chrome.runtime.sendMessage = async message => {
            const reply = await send(message);
            if (message.action === "state") {
                reply.state.hunting = true;
                reply.state.capturing = true;
                reply.state.slot_counts = Object.fromEntries(Array.from({length:24}, (_, i) => [i, i % 2 ? 0 : 9999]));
            }
            return reply;
        };
    })()`);
    await wait_for(() => frame('q("#shortcut-fields").disabled && q(".items .bad b")?.textContent === "0"'), "사냥 중 잠금과 물품 부족");
    assert.equal(await frame('q("#slot-picker button").matches(":disabled")'), true);
    assert.equal(await frame('q(".items").textContent.includes("9,999")'), true);
    assert.equal(await frame(`(() => {
        const send = w.chrome.runtime.sendMessage.bind(w.chrome.runtime);
        w.chrome.runtime.sendMessage = message => {
            if (message.action === "stop") w.stop_requested = true;
            return send(message);
        };
        const main = q("main");
        main.scrollTop = main.scrollHeight;
        const rect = q("#stop").getBoundingClientRect();
        if (!main.scrollTop || q("#tabs").getBoundingClientRect().top < 0) return false;
        d.elementFromPoint(rect.x + rect.width / 2, rect.y + rect.height / 2)?.click();
        return w.stop_requested === true;
    })()`), true);
    assert.equal(await frame(`(() => {
        const halt = q("#halt");
        halt.hidden = false;
        halt.dispatchEvent(new w.KeyboardEvent("keydown", {key: "Enter"}));
        return halt.getAttribute("aria-expanded") === "true" && q("#halt-guide").getClientRects().length > 0;
    })()`), true);
}

try {
    if (!process.argv.includes("--split-only")) await run();
    else await prepare();
    if (!shots && !process.argv.includes("--report-only")) await split_test();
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
