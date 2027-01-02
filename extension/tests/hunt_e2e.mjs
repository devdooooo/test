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
import { writeFile } from "node:fs/promises";
import { basename, dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { setTimeout as delay } from "node:timers/promises";

import { fake_html, load_templates } from "./hunt_fake.mjs";
import { install_ats } from "./ats_fake.mjs";
import { patterns } from "../src/core/ats_setup.ts";

import { silence, silence_notifications } from "./silent.mjs";

const ROOT = fileURLToPath(new URL("../", import.meta.url));
import { fake_license } from "./fake_license.mjs";

const fake_server = await fake_license();
const DIST = fake_server.dist;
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
const PROFILE_PREFIX = "dudu-hunt-e2e-";
const TOKEN = randomUUID();

// HUNT_VIDEO=1078x808 처럼 화질이 낮은 영상으로도 돌려 본다.
const VIDEO = (process.env.HUNT_VIDEO ?? "1440x1080").split("x").map(Number);

const STARTED = Date.now();
const TOTAL_MS = 355000 + 16 * 40000 + 120000 + 3 * 110000;
const DEADLINE = STARTED + TOTAL_MS;
let case_deadline = Infinity;

const CASES = [
    ["ats", "사냥 전 턴스킬 초기화 후 수동 확인 대기"],
    ["a", "여관방에서 출발해 한 바퀴 완료"],
    ["rest_stop", "회복 도중 정지 시 인증과 회복 로그는 각각 한 번"],
    ["shadow", "그림자 신전 목록에서 골라 들어가 한 바퀴"],
    ["b", "HP 부족 뒤 1초 안에 여관열쇠"],
    ["c", "사망창 뒤 입력 정지"],
    ["d", "축순이 없으면 구매 없이 정지"],
    ["e", "같은 그림이 계속 오면 변화 없음 정지"],
    ["icons", "사냥 중 다른 탭 아이콘과 대기 중 무알림"],
    ["disconnect", "사냥 중 연결 해제 알림"],
    ["f", "사냥 도중 긴급 정지"],
    ["g", "노멀존 3초 뒤 귀환"],
    ["h", "사냥 중 입력 시험과 직접 입력 거절"],
    ["i", "숫자 없는 축순 한 장으로 사냥터 진입"],
    ["j", "순간이동 두 장 소진 뒤 여관열쇠 귀환"],
    ["k", "순간이동 마법으로 한 바퀴 완료"],
    ["q", "단축키 칸 읽기는 탭만 바꾸고 원래 탭으로 복귀"],
    ["oracle_miss", "오라클 첫 클릭 실패 후 커서를 치우고 입장"],
    ["l", "PC방 오라클로 한 바퀴 완료"],
    ["m", "축순 칸이 비어도 PC방 출발"],
    ["n", "오라클 흰 줄이면 선택 없이 정지"],
    ["rent_retry", "한 실행에서 세 번 대여하고 재준비 없이 목표 턴 완료"],
    ["o", "여관열쇠 실패 뒤 방 대여 한 번으로 완료"],
    ["p", "이미 빌린 방은 대여 확인 없이 완료"],
    ["t", "마을에서 여관열쇠 빈 칸으로 시작해도 방을 빌려 출발"],
    ["r", "PC방 그림자 신전 2층으로 한 바퀴 완료"],
    ["s", "PC방 그림자 신전 심연에서 예상 못 한 층 창이면 정지"],
    ["slot_wrong", "다른 물건이면 결제 전 정지"],
    ["slot_empty", "구매 후 빈 칸이면 재시작해도 결제 차단"],
    ["covered", "채팅창이 가려져도 구매 없이 사냥 시작"],
    ["u", "비우스 귀환 주문서 16개 구매"],
    ["u_chat", "개수를 넣을 때 채팅 입력칸이 포커스를 가져가도 구매"],
    ["kk", "사냥터에서 귀환 주문서 없이 시작하면 오렌에서 사고 다시 사냥"],
    ["v", "구매 합계 불일치 시 결제 없이 사냥"],
    ["w", "무게 50% 이상이면 날빠 두 줄만 판매"],
    ["x", "사망 뒤 재시작과 사냥 재개"],
    ["y", "새 PC방 전용 안내가 나오면 3초 안에 정지"],
    ["z", "이전 PC방 전용 안내는 무시하고 입장"],
    ["aa", "꺼진 파란물약 한 번 사용"],
    ["aa_on", "켜진 파란물약 추가 사용 없음"],
    ["bb", "사냥 중 귀환 HP 저장 즉시 적용"],
    ["cc", "트리아 시장에서 축순 27개 구매 뒤 사냥"],
    ["ee", "턴 언데드 1범위 순환"],
    ["ff", "HP 비상 귀환과 회복 뒤 한 번만 사냥 재개"],
    ["gg", "두 화면에서 왼쪽 HP 판독과 한 바퀴 완료"],
    ["hh", "오른쪽 화면 선택과 HP 40% 판독"],
    ["ii", "사냥 중 선택한 화면이 사라지면 다른 화면 입력 없이 정지"],
    ["two", "두 게임을 함께 사냥하고 위험이 겹쳐도 둘 다 귀환"],
    ["two_portal", "느린 포탈 이동 중 다른 화면의 위험 텔과 긴급 귀환"],
    ["two_chat", "오른쪽 구매 뒤 빈 채팅칸을 닫고 사냥"],
    ["two_apart", "한쪽 정지와 한쪽 사라짐이 다른 쪽을 멈추지 않음"],
    ["two_late", "사냥 중 두 번째 게임이 켜지고 꺼져도 계속, 전체 멈춤"],
    ["one_ats", "한 화면에서 ATS 매니저로 바꿔 한 바퀴, 다시 턴사냥"],
    ["ats_town", "ATS 매니저 디버프 귀환과 무기 숫돌 수리"],
    ["two_ats", "턴사냥과 ATS 매니저를 섞어 두 화면 동시 사냥"],
    ["jj", "HP 10% 비상 귀환 뒤 MP 100%에서 HP 90%까지 기다렸다가 재출발"]
];

const connections = new Set();
const passed = new Set();

let profile = "";
let profile_parent = "";
let browser = null;
let port = 0;
let page = null;
let worker = null;
let panel = null;
let active_case = "준비";
let last_game = null;
let last_state = null;
let problem = null;
let cleaning = false;
let cleanup_task = null;
let document_count = 0;
let navigation_count = 0;

function remaining() {
    return Math.min(DEADLINE, case_deadline) - Date.now();
}

function check() {
    if (problem) {
        throw problem;
    }

    if (Date.now() >= case_deadline) {
        throw new Error(`${active_case} 시험 40초 제한 초과`);
    }

    if (remaining() <= 0) {
        throw new Error("전체 시험 시간이 지났습니다.");
    }
}

async function wait_for(check_value, description, timeout = 5000, interval = 60) {
    const end = Math.min(DEADLINE, case_deadline, Date.now() + timeout);

    while (Date.now() < end) {
        check();

        const value = await check_value();

        if (value) {
            return value;
        }

        await delay(Math.min(interval, Math.max(1, end - Date.now())));
    }

    throw new Error(`${description} 시간 초과`);
}

class Cdp {
    constructor(socket) {
        this.socket = socket;
        this.next_id = 0;
        this.pending = new Map();
        this.listeners = new Map();

        connections.add(this);

        socket.addEventListener("message", (event) => {
            const message = JSON.parse(event.data);

            if (message.id !== undefined) {
                const request = this.pending.get(message.id);

                if (!request) {
                    return;
                }

                clearTimeout(request.timer);
                this.pending.delete(message.id);

                if (message.error) {
                    request.reject(new Error(
                        `${request.method} ${message.error.message}`
                    ));
                } else {
                    request.resolve(message.result);
                }

                return;
            }

            for (const listener of this.listeners.get(message.method) ?? []) {
                void Promise.resolve().then(() =>
                    listener(message.params)
                ).catch((error) => {
                    if (!cleaning) {
                        problem = error;
                    }
                });
            }
        });

        socket.addEventListener("close", () => {
            this.reject_all("CDP 연결이 끊어졌습니다.");
        });

        socket.addEventListener("error", () => {
            this.reject_all("CDP 통신 오류");
        });
    }

    static async connect(url) {
        const address = new URL(url);

        assert.ok(["localhost", "127.0.0.1", "[::1]"].includes(address.hostname));
        assert.equal(address.protocol, "ws:");

        const socket = new WebSocket(url);

        await new Promise((resolve_open, reject) => {
            const timer = setTimeout(() => {
                socket.close();
                reject(new Error("CDP 연결 시간 초과"));
            }, 3000);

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
        for (const request of this.pending.values()) {
            clearTimeout(request.timer);
            request.reject(new Error(message));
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
            }, Math.max(1, Math.min(timeout, remaining())));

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
                details.exception?.description ?? details.text
            );
        }

        return response.result?.value;
    }

    close() {
        this.reject_all("시험 종료");
        this.socket.close();
    }
}

async function targets() {
    const response = await fetch(
        `http://127.0.0.1:${port}/json/list`,
        {
            signal: AbortSignal.timeout(1500),
            redirect: "error"
        }
    );

    if (!response.ok) {
        throw new Error("디버거 대상 목록 조회 실패");
    }

    return response.json();
}

async function target(predicate, description) {
    return wait_for(async () => {
        const list = await targets();

        return list.find((item) =>
            item.webSocketDebuggerUrl && predicate(item)
        );
    }, description, 8000);
}

async function prepare() {
    await access(BROWSER);
    await access(join(DIST, "manifest.json"));
    await access(join(DIST, "background.js"));
    await access(join(DIST, "page_reader.js"));

    const templates = await load_templates();
    const html = fake_html(templates, TOKEN, VIDEO);

    profile_parent = await realpath(tmpdir());
    profile = await mkdtemp(join(profile_parent, PROFILE_PREFIX));

    browser = spawn(BROWSER, [
        "--headless=new",
        "--mute-audio",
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
        "--host-resolver-rules=MAP * ~NOTFOUND, EXCLUDE localhost, EXCLUDE 127.0.0.1",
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
        problem = error;
    });

    browser.once("exit", (code) => {
        if (!cleaning) {
            problem = new Error(`시험 브라우저 종료 ${code}`);
        }
    });

    port = await wait_for(async () => {
        try {
            const text = await readFile(
                join(profile, "DevToolsActivePort"),
                "utf8"
            );

            const value = Number(text.split(/\r?\n/)[0]);

            return Number.isInteger(value) && value > 0 && value <= 65535
                ? value : null;
        } catch {
            return null;
        }
    }, "디버거 포트 준비", 8000);

    const blank = await target(
        (item) => item.type === "page" && item.url === "about:blank",
        "빈 시험 탭"
    );

    page = await Cdp.connect(blank.webSocketDebuggerUrl);

    await page.send("Page.enable");
    await page.send("Runtime.enable");

    page.on("Page.frameNavigated", ({ frame }) => {
        if (!frame.parentId) {
            navigation_count++;
        }
    });

    page.on("Fetch.requestPaused", async (request) => {
        const url = request.request.url;

        if (url !== GAME_URL || request.resourceType !== "Document"
            || document_count !== 0) {
            await page.send("Fetch.failRequest", {
                requestId: request.requestId,
                errorReason: "BlockedByClient"
            });

            if (request.resourceType === "Document") {
                throw new Error("예상하지 않은 페이지 이동");
            }

            return;
        }

        document_count++;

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
            body: Buffer.from(html, "utf8").toString("base64")
        });
    });

    await page.send("Fetch.enable", {
        patterns: [{ urlPattern: "*", requestStage: "Request" }]
    });

    const background = await target(
        (item) => item.type === "service_worker"
            && item.url === `${EXTENSION_URL}/background.js`,
        "확장 서비스 워커"
    );

    worker = await Cdp.connect(background.webSocketDebuggerUrl);
    await silence_notifications(worker);

    const navigation = await page.send("Page.navigate", { url: GAME_URL });

    assert.equal(navigation.errorText, undefined);

    await wait_for(async () => page.evaluate(`(() => {
        const video = document.querySelector("video");

        return window.test_token === ${JSON.stringify(TOKEN)}
            && video?.readyState >= 2
            && video.videoWidth === ${VIDEO[0]}
            && video.videoHeight === ${VIDEO[1]}
            && window.draw_count >= 5;
    })()`), "가짜 게임 영상 준비", 7000);

    assert.equal(document_count, 1);

    await worker.evaluate(`(async () => {
        const tabs = await chrome.tabs.query({
            url: "https://purpleon.plaync.com/*"
        });

        const tab = tabs.find((item) =>
            item.url === ${JSON.stringify(GAME_URL)}
        );

        if (!tab || typeof chrome.action.onClicked.dispatch !== "function") {
            throw new Error("가짜 게임 탭의 확장 아이콘 호출 실패");
        }

        chrome.action.onClicked.dispatch(tab);
        return true;
    })()`);

    const popup = await target(
        (item) => item.type === "page"
            && item.url === `${EXTENSION_URL}/panel.html`,
        "조작 창 열기"
    );

    panel = await Cdp.connect(popup.webSocketDebuggerUrl);
    await panel.send("Runtime.enable");
    await silence(panel);

    await wait_for(async () => panel.evaluate(`Boolean(
        document.getElementById("hunt-start")
        && document.querySelectorAll("#hunt-keys select").length === 36
    )`), "턴사냥 조작 창 준비");

    await wait_state(
        (state) => state.capturing && state.video_reader
            && state.reading?.source === "video"
            && state.stats.fps > 5,
        "원본 영상 읽기 시작",
        8000
    );

    // 예전 두 화면 시험은 한 화면 창에서 그대로 본다.
    await panel.evaluate('sessionStorage.setItem("one-screen", "1")');

    // 사냥 중 순간이동 대기 시간만 줄인다.
    await panel.evaluate(`(async () => {
        const stored = await chrome.storage.local.get("turn_settings");

        await chrome.storage.local.set({
            turn_settings: {
                ...stored.turn_settings,
                tele_magic: false,
                tele_idle_sec: 1,
                tele_max_sec: 2,
                turns: 1,
                place: 0,
                scroll_tab: "F2",
                talk_tab: "F2",
                talk: "F8",
                tele_tab: "F2",
                home_tab: "F1",
                route: "SCROLL",
                inn: "F10",
                inn_tab: "F2",
                set_tab: "F1",
                medi_tab: "F1",
                ats_tab: "F1",
                // 아래 기본 시험은 구매와 재개 없이 본다.
                buy_tele: false,
                buy_home: false,
                buy_scroll: false,
                sell_nalppa: false,
                urgent_resume: false,
                trouble_resume: false,
                death_resume: false
            }
        });

        return true;
    })()`);

    await panel.send("Page.reload", { ignoreCache: true });
    await delay(400);

    await wait_for(async () => panel.evaluate(`Boolean(
        document.querySelectorAll("#hunt-keys select").length === 36
        && !document.getElementById("hunt-fields").disabled
    )`), "시험 설정 다시 읽기");
}

async function game() {
    last_game = await page.evaluate("window.hunt_game.snapshot()");
    return last_game;
}

async function state() {
    last_state = await panel.evaluate(`(async () => {
        const reply = await chrome.runtime.sendMessage({
            to: "background",
            action: "state"
        });

        const element = (id) => document.getElementById(id);
        const halt = element("halt");

        return {
            ...reply.state,
            ui: {
                title: element("halt-title").textContent,
                message: element("halt-reason").textContent,
                visible: !halt.hidden && halt.getClientRects().length > 0,
                completed: halt.dataset.completed,
                status: element("hunt-status").textContent,
                notice: element("notice").textContent,
                start_disabled: element("start").disabled,
                hunt_disabled: element("hunt-start").disabled,
                test_disabled: element("test").disabled,
                click_disabled: element("click").disabled,
                keys_disabled: [...document.querySelectorAll("#keys button")]
                    .every((button) => button.disabled)
            }
        };
    })()`);

    return last_state;
}

async function wait_state(predicate, description, timeout = 5000) {
    return wait_for(async () => {
        const value = await state();
        return predicate(value) ? value : null;
    }, description, timeout);
}

async function wait_game(predicate, description, timeout = 20000) {
    return wait_for(async () => {
        const value = await game();

        if (predicate(value)) {
            return value;
        }

        const current = await state();

        if (current.state === "stopped") {
            throw new Error(`${description} 전에 정지 ${current.reason}`);
        }

        return null;
    }, description, timeout, 80);
}

async function click(id) {
    const result = await panel.evaluate(`(() => {
        const button = document.getElementById(${JSON.stringify(id)});

        if (!button || button.disabled) {
            return false;
        }

        button.click();
        return true;
    })()`);

    assert.equal(result, true, `${id} 버튼 비활성`);
}

async function command(action) {
    return panel.evaluate(`chrome.runtime.sendMessage(
        ${JSON.stringify({ to: "background", ...action })}
    )`);
}

function downs(value) {
    return value.inputs.filter((item) =>
        item.type === "keydown" || item.type === "mousedown"
    );
}

function keys(value, code) {
    return value.inputs.filter((item) =>
        item.type === "keydown" && item.code === code
    );
}

function ordered(values, expected) {
    let index = 0;

    for (const value of values) {
        if (value === expected[index]) {
            index++;
        }
    }

    assert.equal(
        index,
        expected.length,
        `순서 확인 실패 ${expected[index] ?? ""} · ${values.join(", ")}`
    );
}

function check_inputs(value) {
    for (const item of downs(value)) {
        assert.equal(item.trusted, true, "신뢰되지 않은 입력");
        assert.equal(item.video, true, "게임 영상 밖의 입력");
        assert.ok(Number.isSafeInteger(item.at));
        assert.ok(["SAFE", "NORMAL", "COMBAT"].includes(item.zone));
    }

    assert.deepEqual(value.unexpected, []);

    if (!value.pc && !value.rent_mode && !value.shop_mode) {
        assert.equal(keys(value, "F8").length, 0,
            "말하는 두루마리를 눌렀습니다.");
    }

    if (value.pc) {
        assert.equal(keys(value, "F6").length, 0, "PC방에서 축순 입력");
    }

    for (const code of ["F6", "F8", "F10", "F11"]) {
        const inputs = keys(value, code);

        assert.ok(inputs.every((item) => item.tab === 2),
            `${code}을 F2 탭 밖에서 눌렀습니다.`);
    }

    for (const code of ["F7", "F9", "F12"]) {
        assert.ok(keys(value, code).every((item) => item.tab === 1),
            `${code}을 F1 탭 밖에서 눌렀습니다.`);
    }
}

async function start(mode = "normal", hunt = true) {
    const before = await state();

    if (before.state === "running") {
        if (before.hunting || before.busy) {
            await click("stop");
        } else {
            await disconnect();
        }
    }

    await wait_state(
        (value) => !value.attached && !value.hunting
            && !value.busy && !value.ui.start_disabled,
        "앞선 입력 정리",
        5000
    );

    await page.evaluate(
        `window.hunt_game.reset(${JSON.stringify(mode)})`
    );

    await delay(650);

    await wait_state(
        (value) => value.video_reader
            && value.reading?.source === "video"
            && value.reading.hp_bar >= 95
            && value.reading.mp_bar >= (mode === "elf" ? 55 : 97)
            && value.stream.live,
        "여관방 HP와 MP 판독",
        5000
    );

    await click("start");

    await wait_state(
        (value) => value.state === "running"
            && value.attached
            && !value.busy
            && !value.ui.hunt_disabled,
        "턴사냥 시작 가능",
        5000
    );

    if (!hunt) {
        return;
    }

    const route = [
        "pc", "oracle_miss", "pc_empty", "pc_white", "pc_floor2", "pc_abyss_floor",
        "pc_only", "pc_old"
    ].includes(mode) ? "PC" : "SCROLL";

    const destination = ["pc_floor2", "shadow", "elf"].includes(mode) ? "3"
        : mode === "pc_abyss_floor" ? "4" : "0";

    const selected = await panel.evaluate(`(() => {
        const route = document.getElementById("hunt-route");
        const place = document.getElementById("hunt-place");
        const inn = document.getElementById("hunt-tab-inn");

        route.value = ${JSON.stringify(route)};
        inn.value = "F2";

        route.dispatchEvent(new Event("change", { bubbles: true }));

        // 이동 방법을 바꾸면 기억한 사냥터로 돌아가므로 그 다음에 고른다.
        place.value = ${JSON.stringify(destination)};
        place.dispatchEvent(new Event("change", { bubbles: true }));

        return {
            route: route.value,
            place: place.value,
            inn: inn.value,
            shadow: [...place.options].slice(2).map((item) => ({
                disabled: item.disabled,
                text: item.textContent
            }))
        };
    })()`);

    assert.equal(selected.route, route);
    assert.equal(selected.place, destination);
    assert.equal(selected.inn, "F2");
    assert.equal(selected.shadow.length, 3);

    for (const option of selected.shadow) {
        assert.equal(option.disabled, false);
        assert.doesNotMatch(option.text, /준비 중/);
    }

    await click("hunt-start");

    await wait_state(
        (value) => value.hunting && value.busy && value.attached,
        "턴사냥 시작 응답",
        3000
    );

    assert.equal(await page.evaluate("window.test_token"), TOKEN);
}

async function combat() {
    await start();

    const value = await wait_game(
        (item) => item.stage === "combat" && item.ats,
        "전투존 진입과 ATS 켜기",
        30000
    );

    ordered(value.history.map((item) => item.name), [
        "inn",
        "book",
        "double",
        "portal",
        "portal_click",
        "dialog",
        "land_click",
        "step",
        "step_click",
        "combat",
        "ats_on"
    ]);

    const clicks = downs(value).filter((item) =>
        item.type === "mousedown" && item.stage === "book"
    );

    assert.deepEqual(clicks.map(item => item.count), [1, 1, 2]);
    assert.ok(Math.abs(clicks[0].x - 443) < 8 && Math.abs(clicks[0].y - 84) < 4);
    assert.ok(clicks[1].at - clicks[0].at >= 350);
    assert.ok(clicks[2].at - clicks[1].at >= 70);

    assert.ok(keys(value, "F6").length >= 1);
    assert.ok(keys(value, "F6").every((item) => item.tab === 2));
    assert.ok(keys(value, "F2").length >= 1);

    assert.ok(keys(value, "KeyG").some((item) =>
        item.alt && item.zone === "COMBAT"
    ));

    check_inputs(value);
    return value;
}

async function trigger(mode) {
    return page.evaluate(
        `window.hunt_game.trigger(${JSON.stringify(mode)})`
    );
}

async function stopped(timeout = 12000) {
    return wait_state(
        (value) => value.state === "stopped"
            && !value.hunting
            && !value.attached
            && !value.busy
            && value.ui.visible,
        "停止 띠와 입력 연결 해제",
        timeout
    );
}

async function no_more_inputs(ms = 1200) {
    const before = await game();
    const count = downs(before).length;

    await delay(ms);

    const after = await game();

    assert.equal(downs(after).length, count, "정지 뒤 추가 입력");
    check_inputs(after);
}

async function disconnect() {
    // 작업이 막 끝나면 화면이 새 상태를 받은 뒤에 버튼이 켜진다.
    await wait_for(async () => panel.evaluate(
        '!document.getElementById("disconnect").disabled'
    ), "연결 해제 버튼", 3000);
    await click("disconnect");
}

async function stop_if_running() {
    const current = await state();

    if (current.hunting || current.busy) {
        await click("stop");
    } else if (current.state === "running") {
        // 할 일이 없으면 긴급 정지 대신 연결 해제를 누른다.
        await disconnect();
        await wait_state((value) => value.state === "stopped" && !value.attached,
            "연결 해제", 5000);
        return;
    }

    await stopped(5000);
}

async function read_turn_settings() {
    return panel.evaluate(`(async () => {
        const stored = await chrome.storage.local.get("turn_settings");
        return stored.turn_settings;
    })()`);
}

async function write_turn_settings(settings) {
    await panel.evaluate(`(async () => {
        await chrome.storage.local.set({
            turn_settings: ${JSON.stringify(settings)}
        });

        return true;
    })()`);

    // 이전 화면의 설정이 사냥 시작 때 다시 저장되지 않게 한다.
    await panel.send("Page.reload", { ignoreCache: true });
    await delay(400);

    await wait_for(async () => panel.evaluate(`Boolean(
        document.readyState === "complete"
        && document.querySelectorAll("#hunt-keys select").length === 36
        && !document.getElementById("hunt-fields").disabled
    )`), "변경한 시험 설정 다시 읽기");
}

async function with_turn_settings(patch, execute) {
    const previous = await read_turn_settings();

    assert.ok(previous && typeof previous === "object");

    try {
        await write_turn_settings({
            ...previous,
            ...patch
        });

        const stored = await read_turn_settings();

        for (const [name, value] of Object.entries(patch)) {
            assert.equal(stored[name], value, `${name} 설정 저장 실패`);
        }

        await execute();
    } finally {
        // 시험이 실패해도 다음 시험에 설정을 남기지 않는다.
        const deadline = case_deadline;
        case_deadline = Infinity;

        try {
            const current = await state();

            if (current.hunting || current.state === "running") {
                await stop_if_running();
            }
        } finally {
            try {
                await write_turn_settings(previous);
                assert.deepEqual(await read_turn_settings(), previous);
            } finally {
                case_deadline = deadline;
            }
        }
    }
}

function history_count(value, name) {
    return value.history.filter((item) => item.name === name).length;
}

async function new_case(id, patch, execute) {
    await run_case(id, async () => {
        case_deadline = Date.now() + 40000;

        try {
            await with_turn_settings(patch, execute);
            check();
        } finally {
            case_deadline = Infinity;
        }
    });
}

async function wait_hunting(description) {
    return wait_game(
        (item) => item.stage === "combat" && item.ats,
        description,
        38000
    );
}

const ONLY = process.env.HUNT_CASES?.split(",");
if (ONLY?.includes("two")) {
    for (const name of ["two_chat", "two_portal"]) {
        if (!ONLY.includes(name)) ONLY.push(name);
    }
}

async function run_case(id, execute) {
    // 고칠 때는 HUNT_CASES=u,v 처럼 일부만 돌린다.
    if (ONLY && !ONLY.includes(id)) {
        return;
    }

    active_case = id;

    const title = CASES.find(([key]) => key === id)[1];
    const started = Date.now();

    check();

    await execute();

    assert.equal(document_count, 1);
    assert.equal(navigation_count, 1);
    assert.equal(await page.evaluate("window.test_token"), TOKEN);

    const current = await state();

    assert.ok(current.logs.length <= 300);

    passed.add(id);

    console.log(`[통과] ${id} ${title} · ${Date.now() - started}ms`);
}

async function select_video(side) {
    await wait_for(async () => panel.evaluate(`(() => {
        const box = document.getElementById("video-selector");
        const button = document.getElementById("video-${side}");

        return Boolean(box && !box.hidden && button && !button.disabled);
    })()`), "게임 화면 선택 버튼 준비");

    await click(`video-${side}`);

    await wait_state(
        (value) => value.video_count === 2
            && value.video_side === side
            && !value.busy
            && value.reading?.source === "video"
            && (side === "left"
                ? value.reading.hp_bar >= 95
                : value.reading.hp_bar >= 37 && value.reading.hp_bar <= 43),
        `${side === "left" ? "왼쪽" : "오른쪽"} HP 판독`,
        6000
    );

    await wait_for(async () => panel.evaluate(`(() => {
        const button = document.getElementById("video-${side}");
        return button.getAttribute("aria-pressed") === "true";
    })()`), "선택한 화면 표시");
}

async function dual_case(id, side, execute) {
    await run_case(id, async () => {
        case_deadline = Date.now() + 40000;

        try {
            // 앞선 시험에서 체험 10턴을 다 썼을 수 있어 가짜 서버로 인증한다.
            const license = await command({ action: "license", op: "check" });
            assert.equal(license.ok, true, license.error);

            const before = await state();

            if (before.attached || before.hunting) {
                await stop_if_running();
            }

            await wait_state(
                (value) => !value.attached && !value.busy,
                "두 화면 시험 전 입력 정리"
            );

            await page.evaluate(`(() => {
                window.hunt_game.reset("normal");
                window.hunt_game.add_second();
                return true;
            })()`);

            await wait_for(async () => (await game()).second_ready,
                "두 번째 영상 준비");

            await wait_state(
                (value) => value.video_count === 2,
                "게임 화면 두 개 확인"
            );

            await select_video(side);
            await execute();

            const after = await game();

            assert.deepEqual(after.second_inputs, [],
                "두 번째 화면에 입력이 전달되었습니다.");

            check();
        } finally {
            try {
                const current = await state();

                if (current.attached || current.hunting) {
                    await stop_if_running();
                }

                await page.evaluate("window.hunt_game.remove_second()");

                await wait_state(
                    (value) => value.video_count === 1
                        && !value.attached && !value.busy,
                    "단일 화면 복구"
                );

                await wait_for(async () => panel.evaluate(
                    'document.getElementById("video-selector").hidden'
                ), "한 화면에서 선택 버튼 숨김");

                check();
            } finally {
                case_deadline = Infinity;
            }
        }
    });
}

// 두 번째 게임과 2번 화면을 다루는 함수. 번호는 1과 2다.
const GAMES = { 1: "hunt_game", 2: "hunt_twin" };

function lane_eval(lane, expression) {
    return panel.evaluate(`(async () => {
        const frame = document.querySelectorAll("iframe")[${lane - 1}];
        return ((document, chrome) => (${expression}))(
            frame.contentDocument, frame.contentWindow.chrome);
    })()`);
}

async function lane_state(lane) {
    const reply = await lane_eval(lane,
        'chrome.runtime.sendMessage({ to: "background", action: "state" })');
    return reply.state;
}

async function lane_wait(lane, predicate, description, timeout = 8000) {
    let value = null;

    try {
        return await wait_for(async () => {
            value = await lane_state(lane);
            return predicate(value) ? value : null;
        }, `${lane}번 ${description}`, timeout);
    } catch (error) {
        console.log(lane, value?.reason, value?.hunt_status, value?.halt?.reason,
            JSON.stringify(value?.logs.slice(-15).map((item) => item.message)));
        throw error;
    }
}

async function lane_game(lane) {
    return page.evaluate(`window.${GAMES[lane]}.snapshot()`);
}

async function lane_click(lane, id) {
    await wait_for(() => lane_eval(lane,
        `!document.getElementById(${JSON.stringify(id)}).disabled`),
    `${lane}번 ${id} 버튼`, 5000);
    await lane_eval(lane, `document.getElementById(${JSON.stringify(id)}).click()`);
}

async function lane_hunt(lane) {
    await lane_click(lane, "start");
    await lane_wait(lane, (value) => value.attached && !value.busy, "입력 연결");
    await lane_click(lane, "hunt-start");
    await lane_wait(lane, (value) => value.hunting, "사냥 시작");
}

async function lane_combat(lane) {
    return wait_for(async () => {
        const value = await lane_game(lane);

        if (value.stage === "combat" && value.ats) {
            return value;
        }

        const current = await lane_state(lane);
        assert.equal(current.hunting, true,
            `${lane}번 정지 ${current.reason} ${JSON.stringify(current.logs.slice(-12))}`);
        return null;
    }, `${lane}번 전투존`, 45000, 150);
}

// 프로그램이 보냈다고 적은 키와 게임이 받은 키가 화면마다 같아야 한다.
function check_lane_keys(got, sent, old_count, lane) {
    // 게임을 읽은 직후 기록된 마지막 한 키만 다음 입력일 수 있다.
    for (const pending of [0, 1]) {
        const count = sent.length - pending;
        const skipped = got.length - count;
        if (count < 0 || skipped < 0 || skipped > old_count) continue;
        if (sent.slice(0, count).every((key, i) => got[skipped + i] === key)) return;
    }
    assert.fail(lane + "번 화면 키 순서 또는 개수 불일치 " + JSON.stringify({ got, sent }));
}

check_lane_keys(["A", "B"], ["A", "B", "C"], 0, 1);
check_lane_keys(["X", "A", "B"], ["A", "B"], 1, 1);
check_lane_keys(["X", "A", "B"], ["A", "B", "C"], 1, 1);
for (const prefix of [[], ["X"]]) {
    const sent = ["A", "B", "C"];
    assert.throws(() => check_lane_keys([...prefix, "A", "C"], sent, prefix.length, 1));
    assert.throws(() => check_lane_keys([...prefix, "A", "Y", "C"], sent, prefix.length, 2));
    assert.throws(() => check_lane_keys([...prefix, "Y", ...sent], sent, prefix.length, 2));
    assert.throws(() => check_lane_keys([...prefix, "A"], sent, prefix.length, 1));
}

async function lane_inputs(lane, since) {
    const value = await lane_game(lane);
    const current = await lane_state(lane);
    const inputs = value.inputs.filter((item) => item.type === "keydown" && item.at >= since);
    // 보관된 첫 기록보다 늦게 들어온 키는 비교에서 뺄 수 없다.
    const old_count = current.logs.length === 300
        ? inputs.filter((item) => item.at <= current.logs[0].at).length : 0;
    const got = inputs.map((item) => item.code);
    const sent = current.logs.filter((item) => item.at >= since - 200
        && item.message.startsWith("키 입력 "))
        .map((item) => item.message.slice(5));

    check_lane_keys(got, sent, old_count, lane);
    assert.deepEqual(value.unexpected, [], `${lane}번 화면 엉뚱한 입력`);

    for (const item of value.inputs) {
        assert.equal(item.video, true);
        assert.equal(item.trusted, true);
    }

    return value;
}

async function open_screens() {
    await wait_for(async () => panel.evaluate(`(() => {
        const frames = document.querySelectorAll("iframe");
        return frames.length === 2 && [...frames].every((frame) =>
            frame.contentDocument.querySelectorAll("#hunt-keys select").length === 36
            && !frame.contentDocument.getElementById("hunt-fields").disabled);
    })()`), "두 화면 나란히 보는 창", 8000);

    // 새 창 안의 소리도 내지 않는다.
    await silence(panel);
}

async function two_case(id, execute) {
    await run_case(id, async () => {
        case_deadline = Date.now() + 110000;

        try {
            await command({ action: "license", op: "check" });
            const before = await state();

            if (before.attached || before.hunting) {
                await stop_if_running();
            }

            await page.evaluate('window.hunt_game.reset("normal")');
            await panel.evaluate('sessionStorage.removeItem("one-screen")');
            await execute();
        } finally {
            try {
                await panel.evaluate(`(async () => {
                    await chrome.runtime.sendMessage({
                        to: "background", action: "stop_all"
                    }).catch(() => undefined);
                    sessionStorage.setItem("one-screen", "1");

                    if (!location.pathname.endsWith("panel.html")) {
                        location.replace("panel.html");
                    }
                })()`).catch(() => undefined);
                await delay(700);
                await page.evaluate("window.remove_twin()");
                await wait_state((value) => value.video_count === 1
                    && !value.attached && !value.busy, "단일 화면 복구", 8000);
            } finally {
                case_deadline = Infinity;
            }
        }
    });
}

async function run() {
    await prepare();

    await two_case("two", async () => {
        await page.evaluate("window.add_twin()");
        await open_screens();

        // 2번 설정은 처음에 1번 것을 가져온다.
        const saved = await panel.evaluate(
            'chrome.storage.local.get(["turn_settings", "turn_settings@2"])');
        assert.equal(saved["turn_settings@2"].turns, 1);
        assert.equal(saved["turn_settings@2"].scroll_tab, "F2");

        for (const lane of [1, 2]) {
            const value = await lane_wait(lane, (item) => item.video_reader
                && item.reading?.hp_bar >= 95, "HP 판독", 12000);
            assert.equal(value.video_side, lane === 1 ? "left" : "right");
        }

        const since = Date.now();
        await lane_hunt(1);
        await lane_hunt(2);

        if (process.env.SHOT_TWO) {
            const shot = await panel.send("Page.captureScreenshot", { format: "png" });
            await writeFile(process.env.SHOT_TWO, Buffer.from(shot.data, "base64"));
        }

        await Promise.all([lane_combat(1), lane_combat(2)]);
        await lane_inputs(1, since);
        await lane_inputs(2, since);

        // 같은 순간에 두 게임 모두 위험해진다. 둘 다 빨리 귀환해야 한다.
        const at = await page.evaluate(`(() => {
            const at = window.hunt_game.trigger("hp");
            window.hunt_twin.trigger("hp");
            return at;
        })()`);

        const times = await Promise.all([1, 2].map((lane) => wait_for(async () => {
            const value = await lane_game(lane);
            return keys(value, "F10").find((item) => item.at >= at)?.at;
        }, `${lane}번 비상 귀환`, 4000, 50)));

        const late = times.map((time) => time - at);
        console.log(`동시 위험 귀환 ${late.join("ms, ")}ms · 차이 ${Math.abs(late[0] - late[1])}ms`);
        assert.ok(Math.max(...late) < 1500, `귀환이 늦었습니다 ${late}`);
        await delay(300);
        await lane_inputs(1, since);
        await lane_inputs(2, since);

        for (const lane of [1, 2]) {
            assert.equal((await lane_game(lane)).stage, "inn");
        }
    });

    await two_case("two_portal", async () => {
        await page.evaluate("window.add_twin()");
        await open_screens();
        const saved = await panel.evaluate('chrome.storage.local.get("turn_settings@2")');
        try {
            await panel.evaluate(`chrome.storage.local.set({
                "turn_settings@2": { ...${JSON.stringify(saved["turn_settings@2"])},
                    tele_idle_sec: 60, tele_max_sec: 0, hp_tele_on: true, tele_hp: 65 }
            })`);
            for (const lane of [1, 2]) {
                await lane_wait(lane, s => s.reading?.hp_bar >= 95, "HP 판독", 12000);
            }
            const since = Date.now();
            await lane_hunt(2);
            await lane_combat(2);
            await wait_for(async () => (await lane_game(2)).tele_count > 0, "첫 텔", 6000);
            await delay(1600);
            await lane_hunt(1);
            await wait_for(async () => (await lane_game(1)).stage === "book", "축순 목록", 45000, 40);
            const danger = await page.evaluate("window.slow_portal = true; window.hunt_twin.trigger('danger_tele')");
            const key_after = (key, at) => wait_for(async () =>
                keys(await lane_game(2), key).find(k => k.at >= at), key, 4000, 40);
            await key_after("F11", danger);
            const home = await page.evaluate("window.hunt_twin.trigger('hp')");
            await key_after("F10", home);
            await lane_combat(1);
            await lane_wait(1, s => s.logs.some(l => l.at >= home && l.message.includes("포탈 이동 ")
                && l.message.includes("첫 텔")), "포탈 시간");
            assert.ok(keys(await lane_game(1), "F11").some(k => k.at >= home));
            await lane_inputs(1, since);
            await lane_inputs(2, since);
        } finally {
            await page.evaluate("window.slow_portal = false");
            await panel.evaluate(`chrome.storage.local.set(${JSON.stringify(saved)})`);
        }
    });

    await two_case("two_chat", async () => {
        const saved = await panel.evaluate('chrome.storage.local.get("turn_settings@2")');
        const settings = {
            ...await read_turn_settings(), buy_home: true, home_min: 5,
            home_keep: 20, home_clan: false, talk_wait_ms: 1000
        };
        await panel.evaluate(`chrome.storage.local.set({"turn_settings@2": ${JSON.stringify(settings)}})`);
        try {
            await page.evaluate("window.add_twin(); window.hunt_twin.reset('buy_chat')");
            await open_screens();
            await lane_wait(2, (item) => item.reading?.hp_bar >= 95, "HP 판독", 12000);
            await lane_hunt(2);
            const value = await lane_combat(2);
            assert.deepEqual(value.buy_qty, [16]);
            assert.equal(value.leaked_digits, 0);
            assert.ok(value.chat_steals >= 2 && value.chat_closed >= 1);
            assert.ok(!value.chat_sent && !value.chat_nonempty);
            assert.equal(await page.evaluate('!!document.getElementById("chat-input-two")'), false);
        } finally {
            await panel.evaluate(`chrome.storage.local.set(${JSON.stringify(
                saved["turn_settings@2"] ? saved : { "turn_settings@2": await read_turn_settings() }
            )})`);
        }
    });

    await two_case("two_apart", async () => {
        await page.evaluate("window.add_twin()");
        await open_screens();
        await lane_wait(1, (item) => item.reading?.hp_bar >= 95, "HP 판독", 12000);
        await lane_wait(2, (item) => item.reading?.hp_bar >= 95, "HP 판독", 12000);
        await lane_hunt(1);
        await lane_hunt(2);
        await Promise.all([lane_combat(1), lane_combat(2)]);

        // 1번만 멈춘다. 2번은 입력 연결까지 그대로여야 한다.
        await lane_click(1, "stop");
        await lane_wait(1, (value) => !value.attached && !value.hunting
            && value.halt?.kind === "emergency", "정지");
        const count = downs(await lane_game(1)).length;
        const other = downs(await lane_game(2)).length;
        await wait_for(async () => downs(await lane_game(2)).length > other,
            "2번 순간이동 계속", 9000);
        assert.equal(downs(await lane_game(1)).length, count, "멈춘 1번에 입력");
        assert.equal((await lane_state(2)).hunting, true);

        // 1번을 다시 시작하고 2번 게임을 없앤다.
        await page.evaluate('window.hunt_game.reset("normal")');
        await delay(700);
        await lane_hunt(1);
        await lane_combat(1);
        await page.evaluate("window.hunt_twin.remove()");
        const gone = await lane_wait(2, (value) => !value.hunting && !value.attached,
            "사라짐 정지", 5000);
        assert.match(gone.halt.reason, /게임 화면/,
            JSON.stringify(gone.logs.slice(-25).map((item) => `${item.at % 100000} ${item.message}`), null, 1));
        await delay(1500);
        assert.equal((await lane_state(1)).hunting, true);
        await trigger("mp");
        await lane_wait(1, (value) => value.halt?.completed, "한 바퀴 완료", 18000);
    });

    await two_case("two_late", async () => {
        await panel.evaluate('sessionStorage.setItem("one-screen", "1")');
        await start();
        await delay(1000);
        await page.evaluate("window.add_twin()");
        await wait_state((value) => value.video_count === 2 && value.hunting,
            "사냥 중 두 번째 게임");
        await wait_hunting("두 번째 게임이 켜진 뒤 전투존");
        await page.evaluate("window.remove_twin()");
        await wait_state((value) => value.video_count === 1, "두 번째 게임 종료");
        await delay(3500);
        assert.equal((await state()).hunting, true);

        // 다시 켜고 둘 다 사냥하다가 전체 멈춤 한 번으로 함께 멈춘다.
        await page.evaluate("window.add_twin()");
        await panel.evaluate('sessionStorage.removeItem("one-screen")');
        await open_screens();
        await lane_wait(2, (item) => item.reading?.hp_bar >= 95, "HP 판독", 12000);
        await lane_hunt(2);
        await lane_wait(2, (value) => value.hunting, "사냥");
        await panel.evaluate('document.getElementById("stop-all").click()');

        for (const lane of [1, 2]) {
            const value = await lane_wait(lane, (item) => !item.hunting
                && !item.attached, "전체 멈춤");
            assert.equal(value.halt.kind, "emergency");
        }

        const counts = [downs(await lane_game(1)).length, downs(await lane_game(2)).length];
        await delay(1200);
        assert.deepEqual([downs(await lane_game(1)).length,
            downs(await lane_game(2)).length], counts, "전체 멈춤 뒤 입력");
    });

    // ATS 매니저 설정. 모의 게임의 요정 단축키 자리와 같다.
    const ELF = {
        product: "ats", keys_version: 1,
        scroll: "F6", scroll_tab: "F2", talk: "F8", talk_tab: "F2",
        ats: "Alt+G", ats_tab: "F1", tele: "F11", tele_tab: "F2",
        home: "F12", home_tab: "F1",
        medi: "없음", set: "없음", undead: "없음", potion: "없음",
        soul: "F5", soul_tab: "F1", heal: "F8", heal_tab: "F1",
        arrow: "F7", arrow_tab: "F3",
        gheal: "없음", refill_on: true, refill_hp: 90, arrow_idle_sec: 60,
        soul_on: true, soul_sec: 5, soul_low: 5, soul_high: 5,
        arrow_on: true, arrow_min: 300, buy_arrow: false,
        tele_magic: false, tele_idle_sec: 60, tele_max_sec: 0,
        mp_full: 70, turns: 1, route: "SCROLL", place: 0, loop_on: false,
        buy_tele: false, buy_home: false, buy_scroll: false, sell_nalppa: false,
        debuff_on: false, dmg_on: false, party_on: false, buy_red: false,
        urgent_resume: false, trouble_resume: false, death_resume: false
    };

    async function save_elf(lane) {
        const key = lane === 1 ? "ats_turn_settings" : "ats_turn_settings@2";
        await panel.evaluate(`chrome.storage.local.set(
            { ${JSON.stringify(key)}: ${JSON.stringify(ELF)} })`);
    }

    async function choose(lane, product) {
        await wait_for(() => lane_eval(lane,
            `!document.querySelector('#product button[value="${product}"]').disabled`), "프로그램 단추");
        await lane_eval(lane, `document.querySelector('#product button[value="${product}"]').click()`);
        await lane_wait(lane, (value) => value.product === product && !value.busy, `${product} 선택`);
        await wait_for(() => lane_eval(lane,
            `document.body.dataset.product === ${JSON.stringify(product)}`), "화면 이름 바꾸기");
    }

    const marks = (value, name) => value.history.filter((item) => item.name === name).length;

    await run_case("one_ats", async () => {
        const choose_one = async (product) => {
            await wait_for(() => panel.evaluate(
                `!document.querySelector('#product button[value="${product}"]').disabled`), "프로그램 단추");
            await panel.evaluate(`document.querySelector('#product button[value="${product}"]').click()`);
            await wait_state((value) => value.product === product && !value.busy, `${product} 선택`);
            await wait_for(() => panel.evaluate(
                `document.body.dataset.product === ${JSON.stringify(product)}`), "화면 이름 바꾸기");
        };
        const shown = (selector) => panel.evaluate(
            `getComputedStyle(document.querySelector('${selector}')).display !== "none"`);

        const turn_before = await panel.evaluate('chrome.storage.local.get("turn_settings")');
        await save_elf(1);
        await choose_one("ats");

        try {
            assert.equal(await panel.evaluate('document.getElementById("brand-title").textContent'), "두두 ATS 매니저");
            for (const id of ["eat_meat", "undead"]) assert.equal(await shown(`[data-card="${id}"]`), false, id);
            for (const id of ["soul", "heal", "arrow"]) assert.equal(await shown(`[data-card="${id}"]`), true, id);
            assert.equal(await shown('[data-action="undead"]'), false);
            assert.equal(await shown("#ats-setup"), false);

            // 단축키는 폰 앱과 같은 이름과 순서로 보인다.
            assert.deepEqual(await panel.evaluate(`[...document.querySelectorAll("#hunt-keys .shortcut-item")]
                .filter((row) => getComputedStyle(row).display !== "none")
                .map((row) => row.querySelector(".shortcut-title span").textContent)`), [
                "축순", "말하는 두루마리", "귀환 주문서", "순간이동", "화살", "체력 회복제", "힐",
                "숫돌", "파티 초대", "소울", "익힐", "리무브", "ATS"
            ]);

            if (process.env.PANEL_SHOT) {
                for (const name of ["shortcuts", "settings"]) {
                    await panel.evaluate(`document.querySelector('#tabs button[data-page="${name}"]')?.click()`);
                    await panel.evaluate(`document.querySelector('[data-group="hunt"] .group-head')?.click()`);
                    const size = await panel.evaluate("[document.documentElement.scrollWidth, document.documentElement.scrollHeight]");
                    const shot = await panel.send("Page.captureScreenshot", {
                        captureBeyondViewport: true,
                        clip: { x: 0, y: 0, width: size[0], height: Math.min(size[1], 3000), scale: 1 }
                    });
                    await writeFile(`${process.env.PANEL_SHOT}-${name}.png`, Buffer.from(shot.data, "base64"));
                }

                // 접힌 설정을 모두 펴서 묶음마다 한 장씩 남긴다.
                await panel.send("Emulation.setDeviceMetricsOverride",
                    { width: 900, height: 3600, deviceScaleFactor: 1, mobile: false });

                for (const id of ["prepare", "hunt", "return", "finish"]) {
                    await panel.evaluate(`document.querySelector('[data-group="${id}"] .group-head').click()`);
                    await panel.evaluate(`document.querySelectorAll('[data-group="${id}"] .fold-head')
                        .forEach((item) => { if (item.closest("section").querySelector(".card-body").hidden) item.click(); })`);
                    await delay(300);
                    const shot = await panel.send("Page.captureScreenshot", { format: "png" });
                    await writeFile(`${process.env.PANEL_SHOT}-${id}.png`, Buffer.from(shot.data, "base64"));
                }

                await panel.send("Emulation.clearDeviceMetricsOverride");
            }

            const refused = await command({ action: "ats_setup", confirmed: true });
            assert.equal(refused.ok, false);

            await start("elf");
            // 사냥 중에는 프로그램을 바꿀 수 없다.
            const locked = await command({ action: "product", product: "turn" });
            assert.equal(locked.ok, false);
            assert.equal(locked.state.hunting, true);

            await wait_game((value) => marks(value, "soul") >= 1 && marks(value, "heal") >= 2,
                "소울 뒤 힐 두 번", 40000);
            await trigger("arrow");
            const done = await wait_state((value) => !value.hunting && value.halt, "화살 부족 정지", 75000);
            assert.match(done.halt.reason, /화살/);
            const value = await game();
            assert.equal(value.zone, "SAFE");
            // 폰 앱처럼 오렌에서 준비하고 여관열쇠는 쓰지 않는다.
            assert.ok(marks(value, "talk_town") >= 1);
            // 출발 전에 마을에서 소울과 힐로 MP 70%를 채운다.
            assert.ok(marks(value, "town_soul") >= 2);
            assert.equal(keys(value, "F10").length, 0);
            assert.equal(keys(value, "F7").length, 0);
            assert.deepEqual(value.unexpected, []);
            assert.ok(fake_server.apps.includes("elfats:check"));
        } catch (error) {
            const value = await state();
            console.log(error.message, value.reason, value.hunt_status, await panel.evaluate('document.getElementById("hunt-status").textContent'),
                JSON.stringify(value.logs.slice(-20).map((item) => item.message)));
            throw error;
        } finally {
            if ((await state()).hunting) {
                await stop_if_running();
            }

            await choose_one("turn");
        }

        // 턴사냥 설정은 그대로 남아 있어야 한다.
        assert.deepEqual(await panel.evaluate('chrome.storage.local.get("turn_settings")'), turn_before);
        assert.equal(await shown('[data-card="undead"]'), true);
        assert.equal(await shown('[data-card="soul"]'), false);
    });

    await run_case("ats_town", async () => {
        await save_elf(1);
        await panel.evaluate(`chrome.storage.local.get("ats_turn_settings").then((stored) =>
            chrome.storage.local.set({ ats_turn_settings: { ...stored.ats_turn_settings,
                turns: 9, loop_on: true, debuff_on: true, dmg_on: true, dmg_sec: 30,
                whet: "F10", whet_tab: "F1" } }))`);
        await wait_for(() => panel.evaluate(
            `!document.querySelector('#product button[value="ats"]').disabled`), "프로그램 단추");
        await panel.evaluate(`document.querySelector('#product button[value="ats"]').click()`);
        await wait_state((value) => value.product === "ats" && !value.busy, "ATS 매니저 선택");

        try {
            await start("elf");
            await wait_game((value) => value.stage === "combat" && marks(value, "heal") >= 1, "사냥 시작", 40000);

            await trigger("debuff");
            await wait_game((value) => value.zone === "SAFE", "디버프 귀환", 15000);
            await delay(5000);
            let value = await game();
            assert.equal(value.zone, "SAFE", "디버프가 남았는데 출발했다");
            await trigger("debuff_end");
            await wait_game((item) => item.stage === "combat", "디버프가 풀린 뒤 출발", 60000);

            await trigger("damage");
            await wait_game((item) => item.zone === "SAFE", "무기 손상 귀환", 60000);
            value = await wait_game((item) => item.stage === "combat", "수리한 뒤 출발", 90000);
            assert.equal(marks(value, "whet"), 2);
            assert.equal(value.bag, false);

            await trigger("arrow");
            await wait_state((item) => !item.hunting && item.halt, "화살 부족 정지", 75000);
            value = await game();
            assert.deepEqual(value.unexpected, []);

            const book = await panel.evaluate('chrome.storage.local.get("ats_attack_report")');
            assert.deepEqual(book.ats_attack_report.debuffs.map((row) => [row.names, row.did]),
                [[["사일런스"], ["home", "gone"]]]);

            if (process.env.PANEL_SHOT) {
                await panel.evaluate(`document.querySelector('#tabs button[data-page="reports"]')?.click()`);
                await panel.evaluate(`document.getElementById("attack-open").click()`);
                await delay(400);
                const shot = await panel.send("Page.captureScreenshot", { format: "png" });
                await writeFile(`${process.env.PANEL_SHOT}-attack.png`, Buffer.from(shot.data, "base64"));
                await panel.evaluate(`document.getElementById("attack-dialog").close()`);
            }
        } catch (error) {
            const value = await state();
            const seen = await game();
            console.log(error.message, value.reason, value.hunt_status, seen.stage, seen.damage,
                JSON.stringify(value.logs.slice(-25).map((item) => item.message)), JSON.stringify(seen.unexpected));
            throw error;
        } finally {
            if ((await state()).hunting) await stop_if_running();
            await wait_for(() => panel.evaluate(
                `!document.querySelector('#product button[value="turn"]').disabled`), "프로그램 단추");
            await panel.evaluate(`document.querySelector('#product button[value="turn"]').click()`);
            await wait_state((value) => value.product === "turn" && !value.busy, "턴사냥 선택");
        }
    });

    await two_case("two_ats", async () => {
        await page.evaluate("window.add_twin()");
        await open_screens();

        // 모의 1번 게임은 순간이동해도 배경이 같아 오래 사냥하면 멈춘다. 이동을 드물게 한다.
        await panel.evaluate(`(async () => {
            const names = ["turn_settings", "turn_settings@2"];
            const stored = await chrome.storage.local.get(names);

            for (const name of names) {
                await chrome.storage.local.set({
                    [name]: { ...stored[name], tele_idle_sec: 60, tele_max_sec: 0 }
                });
            }
        })()`);

        for (const elf of [2, 1]) {
            const turn = elf === 1 ? 2 : 1;
            const games = { 1: "hunt_game", 2: "hunt_twin" };
            await save_elf(elf);
            await choose(elf, "ats");
            await choose(turn, "turn");
            await page.evaluate(`window.${games[elf]}.reset("elf")`);
            await page.evaluate(`window.${games[turn]}.reset("normal")`);

            for (const lane of [1, 2]) {
                await lane_wait(lane, (item) => item.reading?.hp_bar >= 95, "HP 판독", 12000);
            }

            const since = Date.now();
            await lane_hunt(1);
            await lane_hunt(2);
            await Promise.all([lane_combat(1), lane_combat(2)]);

            if (process.env.SHOT_TWO && elf === 2) {
                const shot = await panel.send("Page.captureScreenshot", { format: "png" });
                await writeFile(process.env.SHOT_TWO, Buffer.from(shot.data, "base64"));
            }

            await wait_for(async () => {
                const value = await lane_game(elf);
                return marks(value, "soul") >= 1 && marks(value, "heal") >= 2;
            }, `${elf}번 소울과 힐`, 25000);

            for (const lane of [1, 2]) {
                const value = await lane_state(lane);
                assert.ok(value.hunting, `${lane} ${JSON.stringify(value.logs.slice(-25).map((item) => item.message))}`);
            }

            const at = await page.evaluate(`(() => {
                const at = window.hunt_game.trigger("hp");
                window.hunt_twin.trigger("hp");
                return at;
            })()`);

            const late = await Promise.all([1, 2].map(async (lane) => await wait_for(async () =>
                keys(await lane_game(lane), lane === elf ? "F12" : "F10").find((item) => item.at >= at)?.at,
            `${lane}번 비상 귀환`, 4000, 50) - at));

            console.log(`ATS ${elf}번 · 동시 위험 귀환 ${late.join("ms, ")}ms`);
            assert.ok(Math.max(...late) < 1500, `귀환이 늦었습니다 ${late}`);
            await delay(300);

            for (const lane of [1, 2]) {
                const value = await lane_inputs(lane, since);
                assert.equal(value.zone, "SAFE");
                assert.equal(lane === elf || value.stage === "inn", true);
                assert.equal(marks(value, "soul") > 0, lane === elf);
                await lane_wait(lane, (item) => !item.hunting && !item.attached, "정지", 15000);
            }

            await choose(elf, "turn");
        }

        // 뒤 시험이 쓰는 값으로 되돌린다.
        await panel.evaluate(`(async () => {
            const stored = await chrome.storage.local.get("turn_settings");
            await chrome.storage.local.set({
                turn_settings: { ...stored.turn_settings, tele_idle_sec: 1, tele_max_sec: 2 }
            });
        })()`);
    });

    await run_case("ats", async () => {
        await start("normal", false);
        await page.evaluate(`(${install_ats.toString()})(${JSON.stringify(patterns)})`);
        await delay(500);
        await panel.evaluate("window.confirm = () => { throw new Error('확인 창이 뜨면 안 됩니다.'); }");
        try {
            await click("ats-setup");
            const info = await wait_for(async () => {
                const text = await panel.evaluate('document.getElementById("ats-setup-info").textContent');
                return /^[✓✗]/.test(text) ? text : null;
            }, "턴스킬 초기화 결과", 60000);
            const result = await page.evaluate("window.ats_result");
            const current = await state();
            assert.deepEqual(result.saves, ["buff", "combat"], JSON.stringify([result, info, current.reason]));
            assert.equal(result.clears, 2);
            assert.equal(result.drags, 12);
            assert.equal(current.hunting, false);
            assert.equal(current.state, "running");
            assert.equal(current.attached, true);
            assert.match(info, /^✓ 턴스킬 초기화.*1초/);
        } finally {
            await panel.evaluate("delete window.confirm");
            await page.evaluate("window.end_ats()");
            await stop_if_running();
        }
    });

    await run_case("a", async () => {
        const before = fake_server.calls.length;
        await combat();

        const hunting = await wait_game(
            (value) => value.tele_count >= 1,
            "전투존 순간이동",
            10000
        );

        assert.ok(keys(hunting, "F11").some((item) =>
            item.zone === "COMBAT"
        ));

        const at = await trigger("mp");

        await wait_game(
            (value) => keys(value, "F10").some((item) => item.at >= at),
            "MP 부족 뒤 여관열쇠",
            6000
        );

        const result = await stopped(18000);
        const value = await game();

        assert.equal(result.halt?.completed, true);
        assert.equal(result.ui.completed, "true");
        assert.equal(result.ui.title, "턴사냥 완료");
        assert.match(result.ui.message, /턴사냥 완료/);
        assert.equal(result.hunt_turns, 1);
        assert.equal(result.attached, false);
        assert.equal(value.stage, "inn");
        assert.equal(value.mp, 100);

        // 여관 도착, 회복, 마침 각 한 줄, 원본 로그가 저장된다.
        const saved = await worker.evaluate(`chrome.storage.local.get(null).then((all) => ({
            rows: Object.keys(all).filter((key) => key.startsWith("round_log:"))
                .flatMap((key) => all[key]),
            raw: all.raw_rounds ?? []
        }))`);
        const rows = saved.rows.map((row) => JSON.parse(row)).slice(-3);
        assert.deepEqual(rows.map((row) => row.kind), ["turn", "rest", "done"]);
        assert.equal(rows[1].n, rows[0].n);
        assert.ok(rows[1].restMs > 0 && rows[1].turnMs >= rows[1].restMs);
        assert.equal(fake_server.calls.slice(before).filter(op => op === "turn").length, 1);
        assert.ok(saved.raw.length >= 1 && saved.raw.length <= 50);
        assert.ok(saved.raw.some((round) => round.lines.length > 3));
        assert.ok(value.recovered_at >= at);

        ordered(value.history.map((item) => item.name), [
            "double",
            "portal_click",
            "land_click",
            "step_click",
            "ats_on",
            "tele",
            "mp_low",
            "inn_key",
            "recovered"
        ]);

        assert.equal(keys(value, "F10").length, 1);

        check_inputs(value);
        await no_more_inputs(600);
    });

    await run_case("rest_stop", async () => {
        const before = fake_server.calls.length;
        const live = () => panel.evaluate(`chrome.runtime.sendMessage({
            to: "background", action: "report_live" }).then(reply => reply.live)`);
        assert.equal(await live(), null);
        await combat();
        await wait_game(value => value.tele_count >= 1, "전투존 순간이동");
        await wait_for(async () => (await live())?.phase === "hunt", "지금 판 사냥 중");
        const first = await live();
        await delay(300);
        assert.ok((await live()).hunt_ms > first.hunt_ms);
        await trigger("chat_before");
        await delay(1200);
        await trigger("chat_after");
        await wait_for(async () => {
            const row = await live();
            return row?.nalppa === 1 && row.mamul === 3;
        }, "채팅 획득 실시간 판독", 6000);
        await trigger("mp_slow");
        await wait_state(value => value.hunt_turns === 1 && value.hunting, "회복 시작", 12000);
        await delay(300);
        assert.equal((await game()).mp, 20);
        const resting = await live();
        assert.equal(resting.phase, "rest");
        assert.ok(resting.rest_ms > 0);
        assert.equal(resting.nalppa, 1);
        assert.equal(resting.mamul, 3);
        await panel.evaluate('document.getElementById("stop").click()');
        await stopped();
        assert.equal(await live(), null);
        await wait_for(async () => worker.evaluate(`chrome.storage.local.get("turn_report").then(
            ({ turn_report }) => turn_report?.reduce((n, t) => n + (t.mamul ?? 0), 0) === 3)`),
            "정지 뒤 마물 세 개만 보존");
        const rows = await worker.evaluate(`chrome.storage.local.get(null).then(all =>
            Object.keys(all).filter(key => key.startsWith("round_log:")).sort()
                .flatMap(key => all[key]).slice(-3).map(line => JSON.parse(line)))`);
        assert.deepEqual(rows.map(row => row.kind), ["turn", "rest", "stop"]);
        assert.ok(rows[1].restMs > 0 && rows[1].turnMs >= rows[1].restMs);
        assert.equal(fake_server.calls.slice(before).filter(op => op === "turn").length, 1);
    });

    await run_case("b", async () => {
        await combat();

        const at = await trigger("hp");

        const value = await wait_game(
            (item) => keys(item, "F10").some((key) => key.at >= at),
            "HP 부족 뒤 여관열쇠",
            2000
        );

        const key = keys(value, "F10").find((item) => item.at >= at);
        const elapsed = key.at - at;

        assert.ok(elapsed >= 0 && elapsed <= 1000,
            `HP 귀환에 ${elapsed}ms 걸렸습니다.`);

        assert.equal(key.zone, "COMBAT");

        console.log(`HP 귀환 ${elapsed}ms`);

        await stop_if_running();
        await no_more_inputs(500);
    });

    await run_case("c", async () => {
        // 재개 설정은 꺼 두고 모의 게임에서 리스타트 클릭만 허용한다.
        await start("resume");
        await wait_hunting("사망 전 사냥 시작");
        const at = await trigger("death");
        const result = await stopped(55000);
        const value = await game();

        assert.equal(result.halt?.kind, "auto");
        assert.notEqual(result.halt?.completed, true);
        assert.equal(result.ui.title, "자동으로 멈춤");
        assert.match(result.ui.message, /사망|죽|부활/);
        assert.equal(value.restart_clicks, 1);
        assert.equal(value.stage, "town");
        const after = downs(value).filter((item) => item.at > at + 250);
        assert.ok(after.every((item) => item.type === "mousedown" && item.stage === "death"));
        assert.ok(after.length <= 1);

        await no_more_inputs();
    });

    await run_case("shadow", async () => {
        await start("shadow");
        await wait_game((value) => value.stage === "combat" && value.ats,
            "그림자 신전 진입과 ATS 켜기", 30000);
        await trigger("mp");

        const result = await stopped(18000);
        const value = await game();

        assert.equal(result.halt?.completed, true, result.halt?.reason);
        assert.equal(history_count(value, "shadow_click_2"), 1);
        assert.equal(history_count(value, "land_click"), 0);
        assert.equal(result.logs.some((item) => item.message.includes("올바르지")), false);
    });

    await run_case("d", async () => {
        await start("missing");

        const result = await stopped(25000);
        const value = await game();

        assert.equal(result.halt?.kind, "auto");
        assert.notEqual(result.halt?.completed, true);
        assert.match(result.ui.message, /축순|주문서|기억|목록/);

        assert.ok(keys(value, "F6").length >= 1);
        assert.equal(value.stage, "inn");

        assert.equal(downs(value).some((item) =>
            item.type === "mousedown"
        ), false, "축순이 없는데 클릭했습니다.");

        assert.equal(value.history.some((item) =>
            item.name === "book"
        ), false);

        assert.equal(keys(value, "KeyG").length, 0);
        assert.equal(keys(value, "F11").length, 0);

        await no_more_inputs(600);
    });

    await run_case("e", async () => {
        await start("frozen");

        const before = await game();
        const result = await stopped(75000);
        const after = await game();

        assert.ok(after.frames > before.frames + 5,
            "같은 그림의 새 영상 프레임이 들어오지 않았습니다.");

        assert.ok(downs(after).length > 0);
        assert.equal(result.halt?.kind, "auto");
        assert.notEqual(result.halt?.completed, true);
        assert.match(result.ui.message, /화면이 바뀌지 않아|탭으로 바뀌지 않았어요/);
        assert.equal(result.stream.stalled, false);

        await no_more_inputs(600);
    });

    await run_case("disconnect", async () => {
        await combat();
        await wait_game((item) => history_count(item, "tele") > 0, "ATS 켜짐 판독 뒤 순간이동");
        await worker.evaluate(`(() => {
            const create = chrome.notifications.create;
            globalThis.last_notice = null;
            chrome.notifications.create = (options) => {
                globalThis.last_notice = options;
                return create(options);
            };
        })()`);
        // 입장 직후의 ATS 확인이 끝난 다음 사냥 중 꺼짐을 재현한다.
        await delay(1000);
        await trigger("ats_off");
        await delay(650);
        assert.equal(await panel.evaluate('document.getElementById("disconnect").hidden'), true);
        await command({ action: "disconnect" });
        const result = await stopped(5000);
        assert.equal(result.halt?.kind, "emergency");
        assert.equal(result.halt?.reason, "[연결 해제]를 눌러 사냥을 멈췄어요.");
        assert.equal(result.halt.ats_off, true);
        assert.equal(result.ui.title, "⚠ ATS 꺼짐 · 바로 확인");
        const notice = await worker.evaluate("globalThis.last_notice");
        assert.equal(notice.title, result.ui.title);
        assert.match(notice.message, /^마지막으로 본 화면.*[\s\S]*연결 해제[\s\S]*할 일/);
        await no_more_inputs(500);
    });

    await run_case("f", async () => {
        await combat();
        // 모의 게임에서 ATS를 켠 직후에는 마지막 판독이 아직 꺼짐일 수 있다.
        await wait_game((item) => history_count(item, "tele") > 0, "ATS 켜짐 판독 뒤 순간이동");

        const supported = await worker.evaluate(
            `typeof chrome.commands.onCommand.dispatch === "function"`
        );

        const at = supported
            ? await worker.evaluate(`(() => {
                const at = Date.now();
                chrome.commands.onCommand.dispatch("stop-manager");
                return at;
            })()`)
            : await panel.evaluate(`(() => {
                const at = Date.now();
                document.getElementById("stop").click();
                return at;
            })()`);

        const result = await stopped(4000);
        const value = await game();

        assert.equal(result.halt?.kind, "emergency");
        assert.equal(result.ui.title, "긴급 정지됨");

        assert.equal(downs(value).some((item) =>
            item.at > Math.max(at, result.halt.at)
        ), false);

        await no_more_inputs(1500);
    });

    await run_case("g", async () => {
        await combat();

        const at = await trigger("normal");

        const value = await wait_game(
            (item) => keys(item, "F12").some((key) => key.at >= at),
            "노멀존 3초 뒤 귀환키",
            6500
        );

        const key = keys(value, "F12").find((item) => item.at >= at);
        const elapsed = key.at - at;

        assert.equal(key.zone, "NORMAL");
        assert.ok(elapsed >= 2900 && elapsed <= 5500,
            `노멀존 귀환에 ${elapsed}ms 걸렸습니다.`);

        console.log(`노멀존 귀환 ${elapsed}ms`);

        await stop_if_running();
        await no_more_inputs(500);
    });

    await run_case("h", async () => {
        await combat();

        const current = await wait_state(
            (value) => value.hunting
                && value.ui.test_disabled
                && value.ui.click_disabled
                && value.ui.keys_disabled,
            "사냥 중 직접 입력 버튼 비활성"
        );

        assert.equal(current.busy, true);

        // 입장 직후에는 사냥이 스스로 텔 탭(F2)을 누른다. 첫 텔이 끝난 뒤부터 센다.
        await wait_game((item) => item.tele_count >= 1, "입장 직후 첫 텔", 5000);

        const before = await game();

        for (const action of [
            { action: "test", threshold: 8 },
            { action: "key", name: "F5", dangerous: true },
            {
                action: "click",
                ratio: { x: 0.11, y: 0.11 },
                dangerous: true
            },
            { action: "focus" },
            { action: "emulate", enabled: true }
        ]) {
            const reply = await command(action);

            assert.equal(reply.ok, false);
            assert.match(reply.error, /사냥 중/);
            assert.equal(reply.state.hunting, true);
            assert.equal(reply.state.testing, false);
        }

        const after = await game();
        const extra = after.inputs.slice(before.inputs.length);

        assert.equal(extra.some((item) =>
            item.type === "keydown"
                && ["F2", "F3", "F5"].includes(item.code)
        ), false);

        assert.equal(extra.some((item) =>
            item.type === "mousedown"
                && Math.abs(item.x - 158) < 5
                && Math.abs(item.y - 119) < 5
        ), false);

        await stop_if_running();
        await no_more_inputs(700);
    });

    await run_case("i", async () => {
        await start("no_number");
        await wait_game(value => value.stage === "combat", "축순 한 장 사용", 30000);
        const value = await game();
        assert.equal(keys(value, "F6").length, 1);
        assert.equal(value.scroll_remaining, 0);
        await stop_if_running();
        await no_more_inputs(500);
    });

    await run_case("j", async () => {
        await start("two_tele");

        await wait_game(
            (value) => value.stage === "combat" && value.ats,
            "두 장으로 전투존 진입",
            30000
        );

        const result = await stopped(20000);
        const value = await game();

        assert.equal(result.halt?.kind, "auto");
        assert.notEqual(result.halt?.completed, true);
        assert.match(result.ui.message, /순간이동 주문서를 다 썼어요/);
        assert.equal(value.tele_remaining, 0);
        assert.equal(value.tele_count, 2);
        assert.equal(keys(value, "F11").length, 2);
        assert.equal(keys(value, "F10").length, 1);
        assert.equal(value.zone, "SAFE");

        ordered(value.history.map((item) => item.name), [
            "combat",
            "ats_on",
            "tele",
            "tele",
            "inn_key",
            "inn"
        ]);

        check_inputs(value);
        await no_more_inputs(700);
    });

    await run_case("q", async () => {
        await start("normal", false);

        const first = (await game()).slot;
        await click("slot-scan");

        const read = () => panel.evaluate(`(() => ({
            status: document.getElementById("slot-scan-status").textContent,
            icons: document.querySelectorAll("#slot-grid img[src^='data:image/png']").length,
            inn: document.getElementById("hunt-tab-inn").value
                + document.getElementById("hunt-key-inn").value,
            scroll: document.querySelector("[data-action=scroll] .shortcut-count").textContent,
            error: document.getElementById("shortcut-error").textContent,
            blocked: document.getElementById("hunt-start").disabled
        }))()`);

        const shown = await wait_for(async () => {
            const value = await read();
            return value.icons === 24 ? value : null;
        }, "24칸 그림 읽기", 12000);

        const value = await game();

        assert.equal(shown.inn, "F2F10");
        assert.match(shown.scroll, /^\d+$/);
        assert.equal(shown.error, "");
        assert.equal(value.slot, first);
        assert.ok(value.inputs.every((item) => item.type === "mousedown"
            || item.type === "mouseup"
            || ["F1", "F2", "F3"].includes(item.code)));

        if (process.env.SHOT) {
            const shot = await panel.send("Page.captureScreenshot", {
                format: "png",
                captureBeyondViewport: true
            });

            await writeFile(process.env.SHOT, Buffer.from(shot.data, "base64"));
        }

        // 그림 칸으로 고르기, 같은 칸이면 시작을 막기
        await panel.evaluate(`(() => {
            document.querySelector("[data-action=medi] .shortcut-title").click();
            document.querySelector("#slot-grid [data-tab=F2][data-key=F10]").click();
        })()`);

        const same = await wait_for(async () => {
            const next = await read();
            return next.error.includes("같은 칸") && next.blocked ? next : null;
        }, "같은 칸 표시", 3000);

        assert.match(same.error, /여관열쇠/);
        assert.match(same.error, /메디테이션/);

        await panel.evaluate(`(() => {
            document.querySelector("#slot-grid [data-tab=F1][data-key=F7]").click();
        })()`);

        await wait_for(async () => (await read()).error === "",
            "같은 칸 해제", 3000);

        await no_more_inputs(500);

        if (process.env.SPLIT_SHOT) {
            await panel.send("Emulation.setDeviceMetricsOverride",
                { width: 1200, height: 840, deviceScaleFactor: 1, mobile: false });
            await panel.evaluate('document.getElementById("two-screens").click()');
            await wait_for(() => panel.evaluate('frames[0]?.document.querySelector("#slot-scan:enabled") != null'),
                "두 화면 단축키 준비");
            await lane_eval(1, 'document.querySelector("[data-page=shortcuts]").click()');
            await lane_click(1, "slot-scan");
            await wait_for(() => lane_eval(1, 'document.querySelectorAll("#slot-grid img[src]").length === 24'),
                "두 화면 24칸 읽기", 12000);
            await lane_eval(1, 'document.querySelector(".shortcut-cell[data-action=medi]").click()');
            await delay(600);
            assert.equal(await lane_eval(1, 'document.querySelector("#slot-picker [data-action=medi] img").src === document.querySelector(".shortcut-cell[data-action=medi] img").src'), true);
            const shot = await panel.send("Page.captureScreenshot", { format: "png" });
            await writeFile(join(DIST, "ui-keys.png"), Buffer.from(shot.data, "base64"));
            await panel.send("Emulation.setDeviceMetricsOverride",
                { width: 1200, height: 640, deviceScaleFactor: 1, mobile: false });
            await choose(1, "ats");
            if (!(await lane_state(1)).attached) await lane_click(1, "start");
            await lane_eval(1, 'document.querySelector("[data-page=shortcuts]").click()');
            await lane_click(1, "slot-scan");
            await wait_for(() => lane_eval(1, 'document.querySelectorAll("#slot-grid img[src]").length === 24 && !document.querySelector("#shortcut-fields").disabled'),
                "ATS 아이콘 읽기", 12000);
            await wait_for(() => lane_eval(1, '!document.querySelector("#notice").textContent'), "전환 안내 사라짐");
            await lane_eval(1, 'document.querySelector("main").scrollTop = 0');
            assert.equal(await lane_eval(1, 'document.querySelector("#slot-grid").getBoundingClientRect().bottom <= innerHeight'), true);
            const ats = await panel.send("Page.captureScreenshot", { format: "png" });
            await writeFile(join(DIST, "ui-keys-ats.png"), Buffer.from(ats.data, "base64"));
            await choose(1, "turn");
            await panel.evaluate('document.getElementById("one-screen").click()');
            await wait_for(() => panel.evaluate('!!document.querySelector("#hunt-fields:enabled")'), "한 화면 복귀");
            await panel.send("Emulation.clearDeviceMetricsOverride");
        }
    });

    await new_case("k", { tele_magic: true }, async () => {
        const started = Date.now();

        await start("spell");

        const hunting = await wait_game(
            (value) => value.stage === "combat"
                && value.ats
                && value.tele_count >= 1,
            "순간이동 마법 사용",
            30000
        );

        assert.equal(hunting.tele_remaining, null);
        assert.ok(hunting.mp < 100);
        assert.ok(hunting.history.some((item) =>
            item.name === "tele_spell"
        ));

        const current = await state();

        assert.ok(current.logs.some((entry) =>
            entry.at >= started
                && entry.message === "순간이동: 마법(개수 없음)"
        ));

        assert.equal(current.logs.some((entry) =>
            entry.at >= started
                && entry.message.includes("순간이동 주문서를 다 썼어요")
        ), false);

        const at = await trigger("mp");

        await wait_game(
            (value) => keys(value, "F10").some((item) => item.at >= at),
            "마법 사용 뒤 MP 부족 귀환",
            6000
        );

        const result = await stopped(18000);
        const value = await game();

        assert.equal(result.halt?.completed, true);
        assert.equal(result.ui.completed, "true");
        assert.equal(result.ui.title, "턴사냥 완료");
        assert.equal(result.hunt_turns, 1);
        assert.equal(result.attached, false);
        assert.equal(value.stage, "inn");
        assert.equal(value.zone, "SAFE");
        assert.equal(value.mp, 100);
        assert.equal(value.tele_remaining, null);
        assert.equal(keys(value, "F10").length, 1);

        ordered(value.history.map((item) => item.name), [
            "combat",
            "ats_on",
            "tele_spell",
            "mp_low",
            "inn_key",
            "recovered"
        ]);

        check_inputs(value);
        await no_more_inputs(500);
    });

    for (const [id, mode] of [["l", "pc"], ["oracle_miss", "oracle_miss"], ["m", "pc_empty"]]) {
        await run_case(id, async () => {
            await start(mode);

            const hunting = await wait_game(
                (value) => value.stage === "combat"
                    && value.ats && value.tele_count >= 1,
                "PC방 오라클 입장과 순간이동",
                35000
            );

            assert.equal(keys(hunting, "F6").length, 0);
            assert.equal(keys(hunting, "F8").length, 1);

            if (mode === "oracle_miss") {
                ordered(hunting.history.map(item => item.name), [
                    "oracle_click", "oracle_clear", "oracle_click", "oracle_dialog"
                ]);
            }

            if (mode === "pc_empty") {
                assert.equal(hunting.scroll_remaining, 0);
            }

            ordered(hunting.history.map((item) => item.name), [
                "talk_key",
                "talk_list",
                "talk_click",
                "oracle",
                "oracle_click",
                "oracle_dialog",
                "oracle_land",
                "combat",
                "ats_on",
                "tele"
            ]);

            const ats = keys(hunting, "KeyG")[0];

            assert.ok(ats);
            assert.equal(ats.stage, "combat");
            assert.ok(ats.at - hunting.combat_at >= 1100);

            await trigger("mp");

            const result = await stopped(20000);
            const value = await game();

            assert.equal(result.halt?.completed, true);
            assert.equal(result.hunt_turns, 1);
            assert.equal(value.stage, "inn");
            assert.equal(value.mp, 100);
            assert.equal(keys(value, "F6").length, 0);
            assert.equal(keys(value, "F10").length, 1);

            check_inputs(value);
            await no_more_inputs(400);
        });
    }

    await run_case("n", async () => {
        await start("pc_white");

        const result = await stopped(30000);
        const value = await game();

        assert.equal(result.halt?.kind, "auto");
        assert.notEqual(result.halt?.completed, true);
        assert.match(result.ui.message, /고를 수 없어요.*레벨|이용 시간/);
        assert.equal(keys(value, "F6").length, 0);
        assert.equal(keys(value, "F10").length, 0);
        assert.equal(keys(value, "F12").length, 0);
        assert.equal(keys(value, "KeyG").length, 0);
        assert.equal(value.stage, "oracle_dialog");

        assert.equal(downs(value).some((item) =>
            item.type === "mousedown" && item.stage === "oracle_dialog"
        ), false);

        check_inputs(value);
        await no_more_inputs(400);
    });

    await run_case("t", async () => {
        await start("town_rent");

        const value = await wait_game(
            (item) => item.stage === "combat" && item.ats,
            "방을 빌린 뒤 사냥 시작",
            45000
        );

        assert.equal(value.rent_count, 1);
        ordered(value.history.map((item) => item.name), [
            "outside", "talk_key", "keeper_click", "rent_ok", "inn", "combat"
        ]);

        await trigger("mp");

        const result = await stopped(20000);

        assert.equal(result.halt?.completed, true);
        assert.equal((await game()).rent_count, 1);
        check_inputs(await game());
    });

    await run_case("rent_retry", () => with_turn_settings({ turns: 2 }, async () => {
        await start("town_rent");
        for (const paid of [1, 2]) {
            await wait_game(
                item => item.stage === "combat" && item.ats && item.rent_count === paid,
                "대여 후 사냥 시작", 60000
            );
            await trigger("mp_no_key");
        }
        const result = await stopped(65000);
        const value = await game();
        assert.equal(result.halt?.completed, true);
        assert.equal(result.hunt_turns, 2);
        assert.equal(value.rent_count, 3);
        assert.equal(value.rent_clicks, 3);
        assert.equal(keys(value, "Escape").filter(k => k.stage === "quantity").length, 0);
        assert.equal(value.stage, "inn");
        check_inputs(value);
    }));

    for (const [id, mode] of [["o", "rent"], ["p", "already"]]) {
        await run_case(id, async () => {
            const started = Date.now();

            await start(mode);

            await wait_game(
                (value) => value.stage === "combat"
                    && value.ats && value.tele_count >= 1,
                "여관 대여 시험 사냥 시작",
                30000
            );

            await trigger("mp");

            const result = await stopped(45000);
            const value = await game();

            assert.equal(result.halt?.completed, true);
            assert.equal(result.hunt_turns, 1);
            assert.equal(result.attached, false);
            assert.equal(value.stage, "inn");
            assert.equal(value.mp, 100);

            assert.equal(keys(value, "F10").length, 2);
            assert.equal(keys(value, "F12").length, 1);
            assert.equal(keys(value, "F8").length, 1);
            assert.equal(value.rent_clicks, 1);
            assert.equal(value.rent_count, mode === "rent" ? 1 : 0);

            ordered(value.history.map((item) => item.name), [
                "mp_low",
                "inn_failed",
                "home_key",
                "talk_key",
                "talk_click",
                "outside",
                "keeper_click",
                "rent_click",
                mode === "rent" ? "rent_ok" : "already",
                "inn_key",
                "inn",
                "recovered"
            ]);

            const paid = result.logs.filter((item) =>
                item.at >= started
                    && item.message.includes("방 대여(아데나 사용)")
            );

            assert.equal(paid.length, mode === "rent" ? 1 : 0);

            assert.equal(downs(value).filter((item) =>
                item.type === "mousedown" && item.stage === "quantity"
            ).length, mode === "rent" ? 1 : 0);

            check_inputs(value);
            await no_more_inputs(400);
        });
    }

    await run_case("r", async () => {
        await start("pc_floor2");

        const hunting = await wait_game(
            (value) => value.stage === "combat"
                && value.ats && value.tele_count >= 1,
            "PC방 그림자 신전 2층 입장과 순간이동",
            40000
        );

        assert.deepEqual(hunting.floor_clicks, [2]);
        assert.equal(keys(hunting, "F6").length, 0);
        assert.equal(keys(hunting, "F8").length, 1);

        const floor_inputs = downs(hunting).filter((item) =>
            item.type === "mousedown" && item.stage === "floor"
        );

        assert.equal(floor_inputs.length, 1);
        assert.ok(Math.abs(floor_inputs[0].x - 144) <= 6);
        assert.ok(Math.abs(floor_inputs[0].y - 364) <= 6);

        const ats = keys(hunting, "KeyG")[0];

        assert.ok(ats);
        assert.equal(ats.stage, "combat");
        assert.ok(ats.at - hunting.combat_at >= 1100);

        ordered(hunting.history.map((item) => item.name), [
            "talk_key",
            "talk_click",
            "oracle",
            "oracle_click",
            "oracle_dialog",
            "ora_shadow",
            "floor",
            "floor_2",
            "combat",
            "ats_on",
            "tele"
        ]);

        await trigger("mp");

        const result = await stopped(20000);
        const value = await game();

        assert.equal(result.halt?.completed, true);
        assert.equal(result.ui.title, "턴사냥 완료");
        assert.equal(result.hunt_turns, 1);
        assert.equal(result.attached, false);
        assert.equal(value.stage, "inn");
        assert.equal(value.mp, 100);
        assert.deepEqual(value.floor_clicks, [2]);
        assert.equal(keys(value, "F10").length, 1);
        assert.equal(keys(value, "F12").length, 0);

        ordered(value.history.map((item) => item.name), [
            "floor_2", "combat", "ats_on", "tele",
            "mp_low", "inn_key", "inn", "recovered"
        ]);

        check_inputs(value);
        await no_more_inputs(400);
    });

    await run_case("s", async () => {
        await start("pc_abyss_floor");

        const result = await stopped(35000);
        const value = await game();

        assert.equal(result.halt?.kind, "auto");
        assert.notEqual(result.halt?.completed, true);
        assert.equal(result.attached, false);
        assert.match(result.ui.message, /그림자 신전 심연.*예상하지 못한 층 선택 창/);

        ordered(value.history.map((item) => item.name), [
            "oracle_click",
            "oracle_dialog",
            "ora_shadow_abyss",
            "floor",
            "floor_closed",
            "oracle"
        ]);

        assert.deepEqual(value.floor_clicks, []);
        assert.equal(value.stage, "oracle");
        assert.equal(value.tele_count, 0);
        assert.equal(keys(value, "F6").length, 0);
        assert.equal(keys(value, "F8").length, 1);
        assert.equal(keys(value, "F10").length, 0);
        assert.equal(keys(value, "F11").length, 0);
        assert.equal(keys(value, "F12").length, 0);
        assert.equal(keys(value, "KeyG").length, 0);

        assert.equal(downs(value).some((item) =>
            item.stage === "floor" && item.type === "mousedown"
        ), false);

        check_inputs(value);
        await no_more_inputs(500);
    });

    for (const mode of ["slot_wrong", "slot_empty"]) {
        await new_case(mode, {
            buy_home: true, home_min: 5, home_keep: 20, home_clan: false, talk_wait_ms: 1000
        }, async () => {
            case_deadline = Date.now() + 65000;
            await start(mode);
            const result = await stopped(45000);
            assert.match(result.ui.message, /F1 탭 F12 칸/);
            assert.equal((await game()).buy_clicks, mode === "slot_wrong" ? 0 : 1);
            if (mode === "slot_empty") {
                await start(mode);
                assert.match((await stopped(18000)).ui.message, /지난번에 산/);
                await panel.evaluate('chrome.storage.local.remove("empty_purchase_home")');
                assert.equal((await game()).buy_clicks, 0);
            }
        });
    }

    await new_case("kk", {
        buy_home: true,
        home_min: 5,
        home_keep: 20,
        home_clan: false,
        talk_wait_ms: 1000
    }, async () => {
        await start("field_buy");

        const value = await wait_game(
            (item) => item.stage === "combat" && item.ats && item.buy_clicks > 0,
            "귀환 주문서를 산 뒤 사냥 시작",
            38000
        );
        await stop_if_running();

        assert.equal(value.buy_clicks, 1);
        assert.deepEqual(value.buy_qty, [20]);
        assert.equal(value.home_remaining, 20);
        assert.equal(keys(value, "F12").length, 0);
        assert.equal(value.history.some((item) => item.name === "ats_off"), false);
        // 빈 칸 확인은 그림 사이가 1초를 넘어야 끝난다. 몇 ms 모자라면 커서 치우기 클릭이 한 번 나온다.
        assert.deepEqual(value.unexpected.filter((item) =>
            item.type !== "mousedown" || Math.abs(item.x - 942) > 3 || Math.abs(item.y - 1005) > 3), []);

        ordered(value.history.map((item) => item.name), [
            "combat", "talk_key", "talk_town", "oren",
            "bius_click", "buy_missed", "buy_ok", "inn_key", "combat", "ats_on"
        ]);
    });

    await new_case("covered", { buy_tele: true, tele_min: 5, tele_keep: 20 }, async () => {
        await start();
        await page.evaluate(`(() => {
            const rect = document.querySelector("video").getBoundingClientRect();
            const cover = document.createElement("div");
            cover.id = "chat-cover";
            cover.dataset.unreadable = "1";
            Object.assign(cover.style, {
                position: "fixed", zIndex: "9999", width: "16px", height: "16px",
                left: (rect.left + rect.width * 0.655 - 8) + "px",
                top: (rect.top + rect.height * 0.931 - 8) + "px"
            });
            document.body.append(cover);
        })()`);
        try {
            // 출발 전 단축키 검사는 수량을 읽을 수 있게 하고 채팅창은 계속 덮어 둔다.
            await wait_state(value => value.logs.some(item =>
                item.message.includes("순간이동 개수를 확실히 읽지 못해")), "구매 건너뛰기", 30000);
            await page.evaluate('delete document.getElementById("chat-cover").dataset.unreadable');
            await wait_hunting("채팅창 가려짐 뒤 사냥 시작");
            const value = await game();
            const logs = (await state()).logs.map(item => item.message);
            assert.ok(logs.some(message => message.includes("채팅창 자리를 다른 화면이 가려")), JSON.stringify(logs));
            assert.ok(logs.some(message => message.includes("순간이동 개수를 확실히 읽지 못해")));
            assert.equal(value.buy_clicks, 0);
            ordered(value.history.map(item => item.name), ["book", "double", "portal_click", "ats_on"]);
        } finally {
            await page.evaluate('document.getElementById("chat-cover").remove()');
            await stop_if_running();
        }
    });

    for (const [id, mode] of [["u", "buy"], ["u_chat", "buy_chat"], ["v", "buy_wrong"]]) {
        await new_case(id, {
            buy_home: true,
            home_min: 5,
            home_keep: 20,
            home_clan: false,
            talk_wait_ms: 1000
        }, async () => {
            const started = Date.now();

            await start(mode);
            await wait_hunting("비우스 구매 판단 뒤 사냥 시작");

            const current = await state();
            await stop_if_running();

            const value = await game();

            ordered(value.history.map((item) => item.name), [
                "inn",
                "talk_key",
                "talk_town",
                "oren",
                "bius_click",
                "bius_buy",
                "buy_list",
                "buy_scroll",
                "buy_icon",
                "shop_digit",
                "combat",
                "ats_on"
            ]);

            assert.equal(value.price, 132);
            assert.ok(value.typed_qty.includes(16),
                "목표 개수 16을 입력하지 않았습니다.");
            assert.equal(keys(value, "Enter").length, 0);
            assert.equal(keys(value, "NumpadEnter").length, 0);
            assert.equal(value.leaked_digits, 0);

            const digits = downs(value).filter((item) =>
                item.type === "keydown"
                    && (/^(Digit|Numpad)[0-9]$/.test(item.code)
                        || /^[0-9]$/.test(item.key))
            );

            assert.ok(digits.length >= 2);
            assert.ok(digits.every((item) => item.stage === "buy_list"));

            if (mode === "buy_chat") {
                assert.ok(value.chat_steals >= 2, "채팅 입력칸이 포커스를 가져가지 않았습니다.");
                assert.ok(value.chat_closed >= 1 && !value.chat_sent && !value.chat_nonempty);
                assert.equal(await page.evaluate('!!document.getElementById("chat-input")'), false);
            }

            if (mode !== "buy_wrong") {
                assert.equal(value.buy_clicks, 1);
                assert.deepEqual(value.buy_qty, [16]);
                assert.equal(value.shop_total, 2112);
                assert.equal(value.home_remaining, 20);

                ordered(value.history.map((item) => item.name), [
                    "buy_icon", "shop_digit", "buy_ok", "combat"
                ]);
            } else {
                assert.equal(value.buy_clicks, 0);
                assert.deepEqual(value.buy_qty, []);
                assert.equal(value.home_remaining, 4);

                const logs = current.logs.filter((item) =>
                    item.at >= started
                );

                assert.ok(logs.some((item) =>
                    item.message.includes("개수 불일치")
                ));

                assert.ok(logs.some((item) =>
                    item.message.includes("이번 구매를 건너뛰어요")
                ));
            }

            check_inputs(value);
        });
    }

    await new_case("w", {
        sell_nalppa: true,
        sell_mamul: false,
        talk_wait_ms: 1000
    }, async () => {
        await start("sell");
        await wait_hunting("판매 시험 사냥 시작");
        await trigger("mp");

        const value = await wait_game(
            (item) => item.stage === "inn"
                && item.sell_clicks > 0,
            "날빠 판매 뒤 여관 도착",
            25000
        );

        ordered(value.history.map((item) => item.name), [
            "combat",
            "ats_on",
            "mp_low",
            "talk_key",
            "talk_town",
            "bius_click",
            "sell_btn",
            "sell_list",
            "sell_scroll",
            "sell_arrow_0",
            "sell_arrow_1",
            "sell_ok",
            "inn"
        ]);

        await stop_if_running();

        const after = await game();

        assert.deepEqual(after.sell_arrows, [1, 1]);
        assert.equal(after.sell_other, 0);
        assert.equal(after.sell_clicks, 1);
        assert.equal(after.buy_clicks, 0);
        assert.equal(history_count(after, "sell_ok"), 1);

        check_inputs(after);
    });

    await new_case("x", {
        death_resume: true,
        death_wait_min: 0,
        turns: 0
    }, async () => {
        await start("resume");
        await wait_hunting("사망 전 사냥 시작");

        await trigger("death");

        const resumed = await wait_game(
            (item) => item.stage === "combat"
                && item.ats
                && history_count(item, "combat") >= 2,
            "사망 뒤 사냥 재개",
            30000
        );

        ordered(resumed.history.map((item) => item.name), [
            "combat",
            "ats_on",
            "death",
            "restart",
            "town",
            "inn_key",
            "inn",
            "recovered",
            "combat",
            "ats_on"
        ]);

        await stop_if_running();

        const value = await game();

        assert.equal(value.restart_clicks, 1);
        assert.equal(history_count(value, "restart"), 1);
        assert.equal(history_count(value, "combat"), 2);

        const clicks = downs(value).filter((item) =>
            item.type === "mousedown" && item.stage === "death"
        );

        assert.equal(clicks.length, 1);
        assert.ok(clicks[0].x >= 585 && clicks[0].x < 701);
        assert.ok(clicks[0].y >= 355 && clicks[0].y < 397);

        check_inputs(value);
    });

    await new_case("y", {}, async () => {
        await start("pc_only");

        const notice = await wait_for(async () => {
            const value = await game();
            return value.pc_notice_at > 0 ? value : null;
        }, "PC방 전용 새 안내", 30000);

        const left = 3000 - (Date.now() - notice.pc_notice_at);

        assert.ok(left > 0, "안내 감지 전에 3초가 지났습니다.");

        const result = await stopped(left);
        const elapsed = Date.now() - notice.pc_notice_at;
        const value = await game();

        assert.ok(elapsed >= 0 && elapsed <= 3000,
            `PC방 전용 안내 뒤 정지까지 ${elapsed}ms`);
        assert.match(result.ui.message, /PC방 전용 콘텐츠/);
        assert.notEqual(result.halt?.completed, true);
        assert.equal(history_count(value, "oracle_land"), 1);
        assert.equal(history_count(value, "combat"), 0);
        assert.equal(keys(value, "KeyG").length, 0);

        check_inputs(value);
        await no_more_inputs(300);
    });

    await new_case("z", {}, async () => {
        await start("pc_old");

        const value = await wait_hunting("이전 안내를 무시하고 정상 입장");

        assert.equal(value.pc_notice_at, 0);
        assert.equal(history_count(value, "oracle_land"), 1);

        ordered(value.history.map((item) => item.name), [
            "oracle_click", "oracle_land", "combat", "ats_on"
        ]);

        await stop_if_running();
        check_inputs(await game());
    });

    for (const [id, mode, expected] of [
        ["aa", "potion_off", 1],
        ["aa_on", "potion_on", 0]
    ]) {
        await new_case(id, {
            potion_on: true,
            potion_tab: "F3",
            potion: "F5"
        }, async () => {
            await start(mode);
            await wait_hunting("파란물약 확인 뒤 사냥 시작");
            await stop_if_running();

            const value = await game();
            const potion = keys(value, "F5");

            assert.equal(potion.length, expected);
            assert.equal(history_count(value, "potion"), expected);
            assert.equal(value.potion_active, true);

            assert.ok(potion.every((item) =>
                item.tab === 3 && item.stage === "inn"
            ));

            if (expected === 1) {
                ordered(value.history.map((item) => item.name), [
                    "inn", "potion", "book", "combat"
                ]);
            }

            check_inputs(value);
        });
    }

    await new_case("bb", {
        hp_return: 35,
        hp_tele_on: false
    }, async () => {
        await start("live");
        await wait_hunting("실시간 설정 시험 사냥 시작");

        await trigger("live_hp");

        await wait_state(
            (item) => item.hunting
                && item.reading?.hp_bar >= 67
                && item.reading.hp_bar <= 73,
            "귀환 기준 변경 전 HP 70% 판독",
            3000
        );

        // 기존 기준에서는 귀환하지 않는지 먼저 확인한다.
        await delay(500);

        const before = await game();

        assert.equal(before.stage, "combat");
        assert.equal(before.hp, 70);
        assert.equal(keys(before, "F10").length, 0);

        const settings = await read_turn_settings();

        assert.equal(settings.hp_return, 35);

        const at = Date.now();

        const reply = await command({
            action: "live",
            patch: { hp_return: 80 }
        });

        assert.equal(reply?.ok, true, reply?.error);

        const value = await wait_game(
            (item) => keys(item, "F10").some((key) => key.at >= at),
            "귀환 HP 저장 뒤 여관열쇠",
            2000
        );

        const key = keys(value, "F10").find((item) => item.at >= at);

        assert.equal(key.zone, "COMBAT");
        assert.equal(key.tab, 2);
        assert.ok(key.at - at >= 0 && key.at - at <= 1500,
            `실시간 설정 적용에 ${key.at - at}ms 걸렸습니다.`);
        assert.equal(keys(value, "F10").length, 1);
        assert.equal(keys(value, "F12").length, 0);

        ordered(value.history.map((item) => item.name), [
            "combat", "ats_on", "live_hp", "inn_key", "inn"
        ]);

        await stop_if_running();
        check_inputs(await game());
    });

    await new_case("cc", {
        buy_scroll: true,
        scroll_min: 10,
        scroll_keep: 30,
        talk_wait_ms: 1000
    }, async () => {
        await start("market");
        await wait_hunting("트리아 시장 축순 구매 뒤 사냥 시작");
        await stop_if_running();

        const value = await game();

        ordered(value.history.map((item) => item.name), [
            "inn",
            "talk_key",
            "talk_list",
            "talk_tria",
            "tria",
            "market_npc",
            "market_search",
            "search_focus",
            "hangul_mode",
            "search_letter",
            "sug_scroll",
            "filt_bless",
            "filt_opt",
            "market_results",
            "result_double",
            "market_yes",
            "market_list",
            "market_icon",
            "shop_digit",
            "market_buy",
            "market_paid",
            "buy_notice_gone",
            "book",
            "double",
            "portal_click",
            "land_click",
            "step_click",
            "combat",
            "ats_on"
        ]);

        assert.equal(history_count(value, "talk_tria"), 1);
        assert.equal(history_count(value, "market_npc"), 1);
        assert.equal(history_count(value, "search_focus"), 1);
        assert.equal(history_count(value, "hangul_mode"), 1);
        assert.equal(history_count(value, "market_buy"), 1);
        assert.equal(value.market_result_clicks, 2);
        assert.equal(value.market_ime, true);
        assert.equal(value.market_query, "tnsrksdlehd");

        const letters = downs(value).filter((item) =>
            item.type === "keydown"
                && /^Key[A-Z]$/.test(item.code)
                && !item.alt
        );

        assert.equal(
            letters.map((item) => item.code.slice(3).toLowerCase()).join(""),
            "tnsrksdlehd"
        );

        assert.ok(letters.every((item) =>
            item.stage === "market_search"
        ), "검색창 밖에서 글자 키를 눌렀습니다.");

        const hangul = downs(value).filter((item) =>
            item.type === "keydown"
                && (item.code === "Lang1" || item.key === "HangulMode")
        );

        assert.equal(hangul.length, 1);
        assert.equal(hangul[0].stage, "market_search");

        const digits = downs(value).filter((item) =>
            item.type === "keydown"
                && (/^(Digit|Numpad)[0-9]$/.test(item.code)
                    || /^[0-9]$/.test(item.key))
        );

        assert.ok(digits.every((item) =>
            item.stage === "market_list"
        ), "구매창 밖에서 숫자 키를 눌렀습니다.");

        assert.deepEqual(value.typed_qty, [2, 27]);
        assert.equal(value.buy_clicks, 1);
        assert.deepEqual(value.buy_qty, [27]);
        assert.equal(value.shop_total, value.price * 27);

        // 처음 3개에 27개를 더하고 출발할 때 1개를 쓴다.
        assert.equal(value.scroll_remaining, 29);
        assert.equal(keys(value, "F6").length, 1);
        assert.equal(keys(value, "Enter").length, 0);
        assert.equal(keys(value, "NumpadEnter").length, 0);
        assert.equal(value.leaked_letters, 0);
        assert.equal(value.leaked_digits, 0);

        check_inputs(value);
    });

    await new_case("ee", { undead_on: true, undead_ring: 1, undead_spin_ms: 300 }, async () => {
        await start("spin");
        await wait_hunting("턴 언데드 사냥 시작");
        const targets = value => downs(value).filter(i => i.type === "mousedown"
            && i.stage === "combat" && i.y >= 310 && i.y <= 470);
        const value = await wait_game(v => targets(v).length >= 9, "1범위 한 바퀴", 15000);
        await stop_if_running();
        assert.ok(keys(value, "F5").length >= 9);
        check_inputs(value);
        // 화면을 줄여 보여서 좌표가 1픽셀 다를 수 있다.
        const spots = [
            [720, 315], [780, 358], [828, 390], [780, 422], [720, 465],
            [660, 422], [612, 390], [660, 358], [720, 315]
        ];
        targets(value).slice(0, 9).forEach((i, n) => assert.ok(
            Math.abs(i.x - spots[n][0]) <= 1 && Math.abs(i.y - spots[n][1]) <= 1,
            `${n}번째 자리 ${i.x},${i.y}`));
        const at = targets(value).slice(0, 9).map(i => i.at);
        console.log("턴 언데드 0.3초 실제 간격(ms)", at.slice(1).map((t, n) => t - at[n]).join(" "));
    });

    await new_case("ff", {
        urgent_resume: true,
        hp_return: 35,
        turns: 0
    }, async () => {
        await start("urgent");

        const before = await wait_hunting("비상 귀환 전 사냥 시작");

        assert.equal(history_count(before, "combat"), 1);
        assert.equal(keys(before, "F6").length, 1);
        assert.equal(keys(before, "F10").length, 0);

        const at = await trigger("hp");

        const returned = await wait_game(
            (item) => keys(item, "F10").some((key) => key.at >= at),
            "HP 20% 비상 귀환",
            2000
        );

        const inn_key = keys(returned, "F10")[0];

        assert.equal(inn_key.stage, "combat");
        assert.equal(inn_key.zone, "COMBAT");
        assert.equal(inn_key.tab, 2);
        assert.ok(inn_key.at >= at);

        const resumed = await wait_game(
            (item) => item.stage === "combat"
                && item.ats
                && history_count(item, "combat") >= 2,
            "비상 귀환 뒤 회복과 축순 재출발",
            30000
        );

        assert.equal(resumed.hp, 100);
        assert.equal(resumed.mp, 100);
        assert.ok(resumed.recovered_at >= inn_key.at);

        await stop_if_running();

        const value = await game();

        ordered(value.history.map((item) => item.name), [
            "inn",
            "book",
            "double",
            "combat",
            "ats_on",
            "hp_low",
            "inn_key",
            "inn",
            "recovered",
            "book",
            "double",
            "portal",
            "portal_click",
            "dialog",
            "land_click",
            "step",
            "step_click",
            "combat",
            "ats_on"
        ]);

        assert.equal(history_count(value, "hp_low"), 1);
        assert.equal(history_count(value, "inn_key"), 1);
        assert.equal(history_count(value, "recovered"), 1);
        assert.equal(history_count(value, "book"), 2);
        assert.equal(history_count(value, "double"), 2);
        assert.equal(history_count(value, "combat"), 2);
        assert.equal(history_count(value, "ats_on"), 2);
        assert.equal(keys(value, "F10").length, 1);
        assert.equal(keys(value, "F12").length, 0);

        const scroll = keys(value, "F6");

        assert.equal(scroll.length, 2);
        assert.equal(scroll[1].stage, "inn");
        assert.equal(scroll[1].tab, 2);
        assert.ok(scroll[1].at >= value.recovered_at,
            "회복이 끝나기 전에 축순을 사용했습니다.");
        assert.equal(value.scroll_remaining, before.scroll_remaining - 1);

        check_inputs(value);
    });

    await new_case("jj", {
        urgent_resume: true,
        hp_return: 35,
        hp_tele_on: false,
        turns: 0,
        potion_on: true,
        potion_tab: "F3",
        potion: "F5"
    }, async () => {
        const license = await command({ action: "license", op: "check" });
        assert.equal(license.ok, true, license.error);

        await start("hp_only");

        const before = await wait_hunting("HP 급락 전 사냥 시작");

        assert.equal(before.hp, 100);
        assert.equal(before.mp, 100);
        assert.equal(keys(before, "F6").length, 1);
        assert.equal(keys(before, "F10").length, 0);

        const at = await trigger("hp_only");

        const returned = await wait_game(
            (item) => item.stage === "inn"
                && keys(item, "F10").some((key) => key.at >= at),
            "HP 10% 비상 귀환",
            3000
        );

        const inn_key = keys(returned, "F10")[0];

        assert.equal(inn_key.zone, "COMBAT");
        assert.equal(inn_key.hp, 10);
        assert.equal(inn_key.mp, 100);
        assert.equal(returned.mp, 100);
        assert.ok(returned.hp < 90);

        const waiting = await wait_game(
            (item) => item.stage === "inn"
                && item.hp >= 40 && item.hp < 90,
            "여관에서 HP만 회복",
            5000
        );

        assert.equal(waiting.mp, 100);
        assert.equal(keys(waiting, "F6").filter((key) =>
            key.at >= inn_key.at
        ).length, 0);
        assert.equal(keys(waiting, "F7").length, 0);
        assert.equal(keys(waiting, "F5").length, 0);

        const resumed = await wait_game(
            (item) => item.stage === "combat"
                && item.ats
                && history_count(item, "combat") >= 2,
            "HP 90% 회복 뒤 축순 재출발과 사냥 재개",
            30000
        );

        await stop_if_running();

        const value = await game();
        const scroll = keys(value, "F6");
        const after_return = scroll.filter((key) => key.at >= inn_key.at);

        assert.ok(value.hp_ready_at > inn_key.at);
        assert.ok(value.hp_ready_at - inn_key.at >= 4000);
        assert.equal(scroll.length, 2);
        assert.equal(after_return.length, 1);
        assert.equal(after_return[0].stage, "inn");
        assert.equal(after_return[0].tab, 2);
        assert.equal(after_return[0].mp, 100);
        assert.ok(after_return[0].hp >= 90);
        assert.ok(after_return[0].at >= value.hp_ready_at);

        assert.equal(after_return.filter((key) =>
            key.hp < 90 || key.at < value.hp_ready_at
        ).length, 0, "HP 90% 전에 축순을 사용했습니다.");

        assert.equal(keys(value, "F7").length, 0);
        assert.equal(keys(value, "F5").length, 0);
        assert.equal(keys(value, "F9").length, 0);
        assert.equal(keys(value, "F10").length, 1);
        assert.equal(keys(value, "F12").length, 0);
        assert.equal(history_count(value, "hp_only_low"), 1);
        assert.equal(history_count(value, "hp_ready"), 1);
        assert.equal(history_count(value, "combat"), 2);
        assert.equal(history_count(value, "ats_on"), 2);
        assert.ok(resumed.hp >= 90);
        assert.equal(resumed.mp, 100);

        ordered(value.history.map((item) => item.name), [
            "combat",
            "ats_on",
            "hp_only_low",
            "inn_key",
            "inn",
            "hp_ready",
            "book",
            "double",
            "portal",
            "combat",
            "ats_on"
        ]);

        check_inputs(value);
    });

    await dual_case("gg", "left", async () => {
        const initial = await state();

        assert.equal(initial.video_side, "left");
        assert.ok(initial.reading.hp_bar >= 95);

        await combat();

        const hunting = await state();

        assert.equal(hunting.video_count, 2);
        assert.equal(hunting.video_side, "left");
        assert.ok(hunting.reading?.hp_bar >= 95);

        const blocked = await command({
            action: "video_side",
            side: "right"
        });

        assert.equal(blocked.ok, false);
        assert.equal(blocked.state.video_side, "left");
        assert.equal(blocked.state.hunting, true);

        await wait_for(async () => panel.evaluate(`(() => {
            return document.getElementById("video-left").disabled
                && document.getElementById("video-right").disabled;
        })()`), "사냥 중 화면 선택 잠금");

        await trigger("mp");

        const result = await stopped(18000);
        const value = await game();

        assert.equal(result.halt?.completed, true);
        assert.equal(result.hunt_turns, 1);
        assert.equal(value.stage, "inn");
        assert.equal(keys(value, "F10").length, 1);
        assert.deepEqual(value.second_inputs, []);

        check_inputs(value);
        await no_more_inputs(500);
    });

    await dual_case("hh", "right", async () => {
        const selected = await state();

        assert.equal(selected.video_side, "right");
        assert.equal(selected.reading?.source, "video");
        assert.ok(selected.reading.hp_bar >= 37
            && selected.reading.hp_bar <= 43);
        assert.equal(selected.attached, false);

        const stored = await panel.evaluate(`(async () => {
            const value = await chrome.storage.local.get("video_side");
            return value.video_side;
        })()`);

        assert.equal(stored, "right");

        await delay(650);

        const next = await state();

        assert.ok(next.reading.hp_bar >= 37
            && next.reading.hp_bar <= 43);
        assert.deepEqual((await game()).second_inputs, []);
    });

    await dual_case("ii", "left", async () => {
        await combat();

        // 키를 누르는 도중 삭제하는 경우와 구별해 정지 경로를 확인한다.
        await wait_for(async () => {
            const value = await game();
            const last = value.inputs.at(-1);

            return last && (last.type === "keyup" || last.type === "mouseup");
        }, "입력 떼기 완료");

        const at = await page.evaluate("window.hunt_game.remove_first()");
        const result = await stopped(5000);

        assert.equal(result.halt?.kind, "auto");
        assert.notEqual(result.halt?.completed, true);
        assert.equal(result.attached, false);
        assert.match(result.halt.reason, /게임 화면|배치/);

        await delay(800);

        const value = await game();

        assert.equal(value.first_connected, false);
        assert.equal(value.second_ready, true);
        assert.deepEqual(value.second_inputs, []);
        assert.equal(downs(value).some((item) => item.at > at), false,
            "선택한 화면이 사라진 뒤 입력이 발생했습니다.");

        await no_more_inputs(400);
    });

    await run_case("icons", async () => {
        // 다른 탭이 없는 시험 환경에서 탭 변경 이벤트와 캡처 거절을 재현한다.
        await worker.evaluate(`(() => {
            const create = chrome.notifications.create;
            globalThis.icon_notices = [];
            chrome.notifications.create = (options) => {
                globalThis.icon_notices.push(options);
                return create(options);
            };
        })()`);
        await start();
        await worker.evaluate(`chrome.action.onClicked.dispatch({ id: 0, url: "about:blank" })`);
        const first = await stopped(5000);
        assert.equal(first.halt.kind, "emergency");
        assert.match(first.halt.reason, /게임이 아닌 탭/);
        assert.equal(first.halt.ats_off, false);
        await delay(400);
        await worker.evaluate(`chrome.action.onClicked.dispatch({ id: 0, url: "about:blank" })`);
        await delay(500);
        assert.equal(await worker.evaluate("globalThis.icon_notices.length"), 1);
        await worker.evaluate(`(async () => {
            const [tab] = await chrome.tabs.query({ url: "https://purpleon.plaync.com/*" });
            chrome.action.onClicked.dispatch(tab);
        })()`);
        await wait_state((s) => s.capturing && s.video_reader && s.stats.fps > 5,
            "모의 게임 다시 연결", 8000);
        await start();
        await worker.evaluate(`(() => {
            chrome.tabCapture.getMediaStreamId = async () => { throw new Error("시험용 거절"); };
            chrome.action.onClicked.dispatch({ id: 0, url: ${JSON.stringify(GAME_URL)} });
        })()`);
        const second = await stopped(5000);
        assert.equal(second.halt.kind, "emergency");
        assert.match(second.halt.reason, /다른 게임 탭/);
        const notices = await worker.evaluate("globalThis.icon_notices");
        assert.equal(notices.length, 2);
        assert.match(notices[0].message, /게임이 아닌 탭/);
        assert.match(notices[1].message, /다른 게임 탭/);
    });
}

async function print_failure(error) {
    if (remaining() > 500) {
        try {
            await game();
        } catch {
            // 마지막으로 읽은 상태를 사용한다.
        }

        try {
            await state();
        } catch {
            // 마지막으로 읽은 상태를 사용한다.
        }
    }

    console.error(JSON.stringify({
        case: active_case,
        error: error instanceof Error ? error.message : String(error),
        elapsed_ms: Date.now() - STARTED,
        document_count,
        navigation_count,
        passed: [...passed],
        game: last_game,
        extension: last_state ? {
            state: last_state.state,
            attached: last_state.attached,
            hunting: last_state.hunting,
            hunt_status: last_state.hunt_status,
            hunt_turns: last_state.hunt_turns,
            reason: last_state.reason,
            halt: last_state.halt,
            reading: last_state.reading,
            stream: last_state.stream,
            stats: last_state.stats,
            ui: last_state.ui,
            logs: last_state.logs
        } : null
    }, null, 4));

    for (const [id, title] of CASES) {
        if (!passed.has(id) && id !== active_case) {
            console.error(`[미실행] ${id} ${title}`);
        }
    }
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

        if (browser?.pid && browser.exitCode === null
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
                    browser.kill();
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

        if (!profile) {
            return;
        }

        const absolute = resolve(profile);
        const parent = resolve(profile_parent);
        const name = basename(absolute);

        if (dirname(absolute) !== parent
            || !name.startsWith(PROFILE_PREFIX)
            || name.length <= PROFILE_PREFIX.length
            || absolute === parent) {
            throw new Error("임시 시험 폴더 경로 확인 실패");
        }

        const actual = await realpath(absolute).catch(() => null);

        if (actual !== null) {
            if (resolve(actual) !== absolute) {
                throw new Error("임시 시험 폴더 경로가 바뀌었습니다.");
            }

            await rm(absolute, {
                recursive: true,
                force: true,
                maxRetries: 3,
                retryDelay: 100
            });
        }
    })();

    return cleanup_task;
}

const watchdog = setTimeout(() => {
    process.exitCode = 1;

    void print_failure(new Error(`전체 시험 ${TOTAL_MS / 1000}초 제한 초과`))
        .finally(() => cleanup())
        .finally(() => process.exit(1));
}, TOTAL_MS);

const hard_timeout = setTimeout(() => {
    console.error(`[실패] 전체 ${TOTAL_MS / 1000 + 5}초 제한 초과`);
    process.exit(1);
}, TOTAL_MS + 5000);

async function interrupted() {
    try {
        await cleanup();
    } finally {
        process.exit(1);
    }
}

process.once("SIGINT", () => void interrupted());
process.once("SIGTERM", () => void interrupted());

try {
    await run();

    assert.equal(passed.size, ONLY?.length ?? CASES.length);

    console.log(
        `턴사냥 전체 ${passed.size}개 통과 · ${Date.now() - STARTED}ms`
    );
} catch (error) {
    process.exitCode = 1;
    await print_failure(error);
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
