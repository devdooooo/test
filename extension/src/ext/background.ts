import {
    contain_rect,
    FOCUS_POINT,
    fully_visible,
    ratio_to_css,
    valid_ratio,
    valid_rect,
    valid_size
} from "../core/geometry.ts";
import {
    BLOCK,
    Guard,
    InputBlocked,
    SafeInput
} from "../core/guard.ts";
import type {
    GuardFacts,
    InputKind
} from "../core/guard.ts";
import { require_key } from "../core/keys.ts";
import type {
    Clock,
    FrameStats,
    GamePort,
    GameSnapshot,
    InputPort,
    KeyDefinition,
    Point,
    ScreenPort
} from "../core/ports.ts";
import { run_tab_test } from "../core/tabtest.ts";
import type { TestResult } from "../core/tabtest.ts";
import type { ReadingReport } from "../core/reader.ts";
import {
    empty_stats,
    own_sender,
    READER_PORT
} from "./protocol.ts";
import { valid_video_report } from "./reading_validation.ts";
import type {
    Layout,
    LogEntry,
    PanelAction,
    PanelReply,
    PanelState,
    ScreenAction,
    ScreenEvent,
    ScreenReply
} from "./protocol.ts";

const guard = new Guard();

const clock: Clock = {
    now: () => Date.now(),
    wait: (ms) => new Promise((resolve) => setTimeout(resolve, ms))
};

let target_id: number | null = null;
let attached_id: number | null = null;
let panel_id: number | null = null;
let session = Date.now();
let capturing = false;
let busy = false;
let testing = false;
let focus_emulation = false;
let reason = "퍼플온 게임 탭에서 확장 아이콘을 눌러 주세요.";
let stats = empty_stats();
let snapshot: GameSnapshot | null = null;
let last_result: TestResult | null = null;
let capture_started_at = 0;
let last_monitor_at = 0;
let monitor_busy = false;
let launching = false;
let stopping: Promise<void> | null = null;
let operation = 0;
let open_panel_task: Promise<void> | null = null;
let offscreen_task: Promise<void> | null = null;
const logs: LogEntry[] = [];
let reading: ReadingReport | null = null;
const reading_history: ReadingReport[] = [];

type ReaderMode = "off" | "pending" | "video" | "tab";

let reader_mode: ReaderMode = "off";
let page_port: chrome.runtime.Port | null = null;
let reader_revision = 0;
let reader_timeout: ReturnType<typeof setTimeout> | null = null;

function save_reading(value: ReadingReport | null): void {
    reading = value;

    if (value) {
        reading_history.push(value);

        if (reading_history.length > 30) {
            reading_history.shift();
        }
    }
}

function cancel_reader_timeout(): void {
    if (reader_timeout !== null) {
        clearTimeout(reader_timeout);
        reader_timeout = null;
    }
}

function disconnect_reader(): void {
    const old = page_port;
    page_port = null;

    if (old) {
        try {
            old.postMessage({ action: "close" });
        } catch {
            // 페이지가 이미 닫혔다.
        }

        try {
            old.disconnect();
        } catch {
            // 연결이 이미 끊어졌다.
        }
    }
}

function stop_reader(): void {
    reader_revision++;
    reader_mode = "off";
    cancel_reader_timeout();
    disconnect_reader();
    reading = null;

    if (capturing) {
        void screen_message({
            action: "tab_reader",
            session,
            enabled: false
        }).catch(() => undefined);
    }
}

function use_tab_reader(id: number, revision: number, message: string): void {
    if (id !== session || revision !== reader_revision || !capturing
        || reader_mode === "off" || reader_mode === "tab") {
        return;
    }

    reader_mode = "tab";
    cancel_reader_timeout();
    disconnect_reader();
    reading = null;
    log(message);

    void screen_message({
        action: "tab_reader",
        session: id,
        enabled: true
    }).catch(() => {
        if (session === id && revision === reader_revision
            && reader_mode === "tab") {
            reading = null;
            log("탭 화면 읽기를 켜지 못했습니다.");
        }
    });
}

async function start_reader(): Promise<void> {
    const id = session;
    const tab_id = target_id;

    if (!capturing || tab_id === null || reader_mode !== "off") {
        return;
    }

    const revision = ++reader_revision;
    reader_mode = "pending";
    reading = null;

    try {
        await screen_message({
            action: "tab_reader",
            session: id,
            enabled: false
        });

        if (id !== session || revision !== reader_revision || !capturing) {
            return;
        }

        reader_timeout = setTimeout(() => {
            use_tab_reader(id, revision,
                "원본 영상 읽기 응답이 없어 탭 화면으로 전환합니다.");
        }, 4000);

        await chrome.scripting.executeScript({
            target: { tabId: tab_id, frameIds: [0] },
            world: "ISOLATED",
            files: ["page_reader.js"]
        });
    } catch {
        use_tab_reader(id, revision,
            "원본 영상 읽기를 연결하지 못해 탭 화면으로 전환합니다.");
    }
}

chrome.runtime.onConnect.addListener((port) => {
    const sender = port.sender;

    if (port.name !== READER_PORT) {
        return;
    }

    if (!capturing || target_id === null
        || reader_mode !== "pending" || page_port !== null
        || sender?.id !== chrome.runtime.id
        || sender.tab?.id !== target_id
        || sender.frameId !== 0
        || !is_game_url(sender.url)) {
        port.disconnect();
        return;
    }

    const id = session;
    const revision = reader_revision;
    page_port = port;

    function current(): boolean {
        return capturing && session === id && reader_revision === revision
            && page_port === port && sender?.tab?.id === target_id
            && (reader_mode === "pending" || reader_mode === "video");
    }

    port.onMessage.addListener((message: unknown) => {
        if (!current() || typeof message !== "object" || message === null) {
            return;
        }

        const event = message as Record<string, unknown>;

        if (event.session !== id) {
            return;
        }

        if (event.action === "fallback") {
            if (event.cause === "canvas") {
                use_tab_reader(id, revision,
                    "원본 영상 화소 접근이 차단되어 탭 화면으로 전환합니다.");
            } else if (event.cause === "solid") {
                use_tab_reader(id, revision,
                    "원본 영상이 단색으로 들어와 탭 화면으로 전환합니다.");
            } else if (event.cause === "reader") {
                use_tab_reader(id, revision,
                    "원본 영상 읽기 오류로 탭 화면으로 전환합니다.");
            }

            return;
        }

        if (event.action !== "reading") {
            return;
        }

        if (event.reading === null) {
            cancel_reader_timeout();
            reader_mode = "video";
            save_reading(null);
            return;
        }

        if (!valid_video_report(event.reading, Date.now())) {
            return;
        }

        if (reading?.source === "video" && event.reading.at < reading.at) {
            return;
        }

        cancel_reader_timeout();
        reader_mode = "video";
        save_reading(event.reading);
    });

    port.onDisconnect.addListener(() => {
        if (current()) {
            page_port = null;
            reading = null;

            // 새로고침과 정상 종료가 먼저 처리될 시간을 둔다.
            cancel_reader_timeout();
            reader_timeout = setTimeout(() => {
                use_tab_reader(id, revision,
                    "원본 영상 연결이 끊겨 탭 화면으로 전환합니다.");
            }, 500);
        }
    });

    try {
        port.postMessage({ action: "begin", session: id });
    } catch {
        use_tab_reader(id, revision,
            "원본 영상 읽기를 시작하지 못해 탭 화면으로 전환합니다.");
    }
});

function log(message: string): void {
    logs.push({ at: Date.now(), message });

    if (logs.length > 100) {
        logs.splice(0, logs.length - 100);
    }
}

function error_text(error: unknown): string {
    if (error instanceof InputBlocked || error instanceof RangeError) {
        return error.message;
    }

    return "요청을 처리하지 못했습니다. 게임 탭과 확장 권한을 확인해 주세요.";
}

function is_game_url(url?: string): boolean {
    if (!url) {
        return false;
    }

    try {
        const parsed = new URL(url);

        return parsed.origin === "https://purpleon.plaync.com"
            && (parsed.pathname === "/webplay/linclassic"
                || parsed.pathname === "/webplay/linclassic/");
    } catch {
        return false;
    }
}

function panel_state(): PanelState {
    return {
        state: guard.state,
        capturing,
        attached: attached_id !== null,
        busy,
        testing,
        focus_emulation,
        reason,
        stats: { ...stats },
        snapshot,
        result: last_result,
        logs: [...logs],
        reading: capturing && reading && Date.now() - reading.at < 1500
            ? reading : null,
        reading_history: [...reading_history],
        session
    };
}

function notify(message: string): void {
    void chrome.notifications.create({
        type: "basic",
        iconUrl: "icon.png",
        title: "두두 PC 매니저",
        message
    }).catch(() => undefined);
}

async function offscreen_exists(): Promise<boolean> {
    const contexts = await chrome.runtime.getContexts({
        contextTypes: [chrome.runtime.ContextType.OFFSCREEN_DOCUMENT],
        documentUrls: [chrome.runtime.getURL("offscreen.html")]
    });

    return contexts.length > 0;
}

async function ensure_offscreen(): Promise<void> {
    if (!offscreen_task) {
        offscreen_task = (async () => {
            if (!(await offscreen_exists())) {
                await chrome.offscreen.createDocument({
                    url: "offscreen.html",
                    reasons: [chrome.offscreen.Reason.USER_MEDIA],
                    justification: "선택한 퍼플온 탭의 화면 수신과 입력 시험"
                });
            }
        })().finally(() => {
            offscreen_task = null;
        });
    }

    await offscreen_task;
}

async function screen_message(message: ScreenAction): Promise<ScreenReply> {
    const reply = await chrome.runtime.sendMessage({
        to: "offscreen",
        ...message
    }) as ScreenReply | undefined;

    if (!reply?.ok) {
        throw new InputBlocked(reply?.error ?? "화면 받기 창에 연결하지 못했습니다.");
    }

    return reply;
}

async function open_panel(): Promise<void> {
    if (open_panel_task) {
        return open_panel_task;
    }

    open_panel_task = (async () => {
        const url = chrome.runtime.getURL("panel.html");

        if (panel_id !== null) {
            try {
                await chrome.windows.update(panel_id, { focused: true });
                return;
            } catch {
                panel_id = null;
            }
        }

        const contexts = await chrome.runtime.getContexts({
            documentUrls: [url]
        });

        const existing = contexts.find((item) => item.windowId >= 0);

        if (existing) {
            panel_id = existing.windowId;
            await chrome.windows.update(panel_id, { focused: true });
            return;
        }

        const popup = await chrome.windows.create({
            url,
            type: "popup",
            width: 440,
            height: 850,
            focused: true
        });

        panel_id = popup?.id ?? null;
    })().finally(() => {
        open_panel_task = null;
    });

    return open_panel_task;
}

function inspect_page(ratio?: Point): GameSnapshot {
    const viewport = {
        width: window.innerWidth,
        height: window.innerHeight
    };

    const videos = document.querySelectorAll("video");
    const video = videos.length === 1 ? videos[0] : undefined;
    const text = document.body?.innerText ?? "";
    const disconnected = text.replace(/\s+/g, "").includes(
        "스트리밍연결이끊어졌습니다"
    );

    const base: GameSnapshot = {
        video: null,
        source: { width: 0, height: 0 },
        viewport,
        video_focused: false,
        document_focused: document.hasFocus(),
        visibility: document.visibilityState,
        disconnected,
        click_on_video: false,
        device_scale: window.devicePixelRatio || 1,
        reader_visible: false
    };

    if (!video
        || location.origin !== "https://purpleon.plaync.com"
        || !/^\/webplay\/linclassic\/?$/.test(location.pathname)) {
        return base;
    }

    const style = getComputedStyle(video);
    const rect = video.getBoundingClientRect();

    if (style.visibility !== "visible"
        || style.display === "none"
        || Number(style.opacity) === 0
        || video.readyState < 2
        || video.videoWidth <= 0
        || video.videoHeight <= 0) {
        return base;
    }

    base.video = {
        x: rect.x,
        y: rect.y,
        width: rect.width,
        height: rect.height
    };

    base.source = {
        width: video.videoWidth,
        height: video.videoHeight
    };

    base.video_focused = document.activeElement === video;

    const reader_scale = Math.min(
        rect.width / video.videoWidth,
        rect.height / video.videoHeight
    );
    const game_w = video.videoWidth * reader_scale;
    const game_h = video.videoHeight * reader_scale;
    const game_x = rect.x + (rect.width - game_w) / 2;
    const game_y = rect.y + (rect.height - game_h) / 2;

    // 읽는 영역 위에 다른 창이나 페이지 요소가 올라왔는지 확인한다.
    const checks = [
        [108, 826], [350, 878], [565, 865], [610, 878],
        [780, 865], [880, 865], [1010, 879],
        [1156, 854], [1201, 854], [1246, 854]
    ];

    for (let i = 0; i < 8; i++) {
        const x = 1168 + i % 4 * 76;
        const y = 906 + Math.floor(i / 4) * 74;
        checks.push([x, y], [x, y + 20]);
    }

    base.reader_visible = !disconnected
        && document.visibilityState === "visible"
        && checks.every(([x, y]) => document.elementFromPoint(
            game_x + game_w * x! / 1440,
            game_y + game_h * y! / 1080
        ) === video);

    if (ratio) {
        const scale = Math.min(
            rect.width / video.videoWidth,
            rect.height / video.videoHeight
        );
        const width = video.videoWidth * scale;
        const height = video.videoHeight * scale;
        const x = rect.x + (rect.width - width) / 2 + width * ratio.x;
        const y = rect.y + (rect.height - height) / 2 + height * ratio.y;

        base.click_on_video = document.elementFromPoint(x, y) === video;
    }

    return base;
}

const game_port: GamePort = {
    async inspect(point?: Point): Promise<GameSnapshot> {
        const id = target_id;
        const current_session = session;

        if (id === null || !capturing) {
            throw new InputBlocked("먼저 퍼플온 화면을 받아 주세요.");
        }

        const results = await chrome.scripting.executeScript({
            target: { tabId: id, frameIds: [0] },
            func: inspect_page,
            args: point ? [point] : []
        });

        const value = results[0]?.result;

        if (!value
            || current_session !== session
            || id !== target_id
            || !capturing) {
            throw new InputBlocked("게임 화면을 다시 확인해 주세요.");
        }

        snapshot = value;
        return value;
    }
};

function get_layout(value: GameSnapshot): Layout | null {
    if (!value.video
        || !valid_rect(value.video)
        || !valid_size(value.source)
        || !valid_size(value.viewport)) {
        return null;
    }

    return {
        game: contain_rect(value.video, value.source),
        viewport: value.viewport,
        device_scale: value.device_scale ?? 1,
        reader_visible: value.reader_visible ?? true
    };
}

function get_facts(value: GameSnapshot): GuardFacts {
    const layout = get_layout(value);

    return {
        game_found: layout !== null,
        fully_visible: layout !== null
            && fully_visible(layout.game, layout.viewport),
        last_frame_at: stats.last_frame_at,
        video_focused: value.video_focused,
        disconnected: value.disconnected,
        click_on_video: value.click_on_video
    };
}

const screen_port: ScreenPort = {
    async stats() {
        const id = session;
        const reply = await screen_message({
            action: "stats",
            session: id
        });

        if (id !== session || !reply.stats) {
            throw new InputBlocked(BLOCK.frame);
        }

        stats = reply.stats;
        return stats;
    },

    async sample(after_sequence?: number, after_at?: number) {
        const id = session;
        const reply = await screen_message({
            action: "sample",
            session: id,
            after_sequence,
            after_at
        });

        if (id !== session) {
            throw new InputBlocked(BLOCK.cancelled);
        }

        return reply.sample ?? null;
    }
};

async function cdp(
    method: string,
    params: Record<string, unknown>
): Promise<void> {
    const id = attached_id;

    if (id === null || id !== target_id) {
        throw new InputBlocked("입력 연결이 없습니다.");
    }

    await chrome.debugger.sendCommand({ tabId: id }, method, params);
}

function key_params(key: KeyDefinition, down: boolean): Record<string, unknown> {
    return {
        type: down ? "rawKeyDown" : "keyUp",
        code: key.code,
        key: key.key,
        windowsVirtualKeyCode: key.windowsVirtualKeyCode,
        modifiers: !down && key.code === "AltLeft" ? 0 : key.modifiers,
        autoRepeat: false,
        isSystemKey: key.modifiers === 1
    };
}

const input_port: InputPort = {
    key_down: (key) => cdp("Input.dispatchKeyEvent", key_params(key, true)),
    key_up: (key) => cdp("Input.dispatchKeyEvent", key_params(key, false)),

    mouse_move: (point) => cdp("Input.dispatchMouseEvent", {
        type: "mouseMoved",
        x: point.x,
        y: point.y,
        button: "none",
        buttons: 0
    }),

    mouse_down: (point) => cdp("Input.dispatchMouseEvent", {
        type: "mousePressed",
        x: point.x,
        y: point.y,
        button: "left",
        buttons: 1,
        clickCount: 1
    }),

    mouse_up: (point) => cdp("Input.dispatchMouseEvent", {
        type: "mouseReleased",
        x: point.x,
        y: point.y,
        button: "left",
        buttons: 0,
        clickCount: 1
    })
};

let input = new SafeInput(guard, input_port, clock);

async function stop(
    message: string,
    alert = false,
    close_capture = false
): Promise<void> {
    guard.stop();
    stop_reader();
    operation++;
    reason = message;
    busy = false;
    testing = false;

    if (close_capture) {
        capturing = false;
    }

    if (stopping) {
        await stopping;

        if (close_capture && target_id !== null) {
            await close_screen();
        }

        return;
    }

    log(message);

    if (alert) {
        notify(message);
    }

    const old_session = session;
    const old_input = input;

    stopping = (async () => {
        if (capturing) {
            void screen_message({
                action: "testing",
                session: old_session,
                enabled: false
            }).catch(() => undefined);
        }

        try {
            await old_input.release_all();
        } catch {
            log("눌린 키를 떼는 중 연결이 끊겼습니다.");
        }

        const id = attached_id;

        if (id !== null) {
            if (focus_emulation) {
                try {
                    await chrome.debugger.sendCommand(
                        { tabId: id },
                        "Emulation.setFocusEmulationEnabled",
                        { enabled: false }
                    );
                } catch {
                    log("포커스 유지 해제를 확인하지 못했습니다.");
                }
            }

            attached_id = null;

            try {
                await chrome.debugger.detach({ tabId: id });
            } catch {
                log("입력 연결이 이미 해제되었습니다.");
            }
        }

        focus_emulation = false;
        input = new SafeInput(guard, input_port, clock);

        if (close_capture) {
            await close_screen();
        }

        await chrome.storage.session.remove("debugger_tab")
            .catch(() => undefined);
    })().finally(() => {
        stopping = null;
    });

    await stopping;
}

async function close_screen(): Promise<void> {
    stop_reader();
    const old_session = session;
    capturing = false;
    target_id = null;
    snapshot = null;
    reading = null;
    session++;

    await screen_message({
        action: "close",
        session: old_session
    }).catch(() => undefined);

    if (stats.frame_count > 0) {
        await chrome.storage.local.set({ last_stats: stats })
            .catch(() => undefined);
    }
}

async function inspect_for_input(
    token: number,
    kind: InputKind,
    ratio?: Point
): Promise<GameSnapshot> {
    guard.assert_current(token);

    if (attached_id === null || attached_id !== target_id || !capturing) {
        throw new InputBlocked("입력 연결이 없습니다.");
    }

    await screen_port.stats();
    guard.assert_current(token);

    const value = await game_port.inspect(ratio);
    guard.assert_current(token);

    if (value.disconnected) {
        await stop(BLOCK.disconnected, true, true);
        throw new InputBlocked(BLOCK.disconnected);
    }

    guard.check(get_facts(value), Date.now(), kind, token);
    return value;
}

async function press_key(name: string, token: number): Promise<number> {
    const key = require_key(name);

    return input.press(key, token, async () => {
        await inspect_for_input(token, "key");
    });
}

async function click_ratio(
    ratio: Point,
    token: number,
    focus: boolean
): Promise<void> {
    if (!valid_ratio(ratio)) {
        throw new RangeError("좌표는 0% 이상 100% 미만이어야 합니다.");
    }

    await input.click(token, async () => {
        const value = await inspect_for_input(
            token,
            focus ? "focus" : "click",
            ratio
        );
        const layout = get_layout(value);

        if (!layout) {
            throw new InputBlocked(BLOCK.missing);
        }

        return ratio_to_css(layout.game, ratio);
    });
}

async function move_focus(token: number): Promise<void> {
    await click_ratio(FOCUS_POINT, token, true);
    await clock.wait(120);
    guard.assert_current(token);
    await inspect_for_input(token, "key");
}

function focus_video(): boolean {
    if (location.origin !== "https://purpleon.plaync.com"
        || !/^\/webplay\/linclassic\/?$/.test(location.pathname)) {
        return false;
    }

    const videos = document.querySelectorAll("video");
    const video = videos.length === 1 ? videos[0] : undefined;

    if (!video || video.readyState < 2 || !video.isConnected
        || video.videoWidth <= 0 || video.videoHeight <= 0) {
        return false;
    }

    if (document.activeElement !== video) {
        video.focus({ preventScroll: true });
    }

    return document.activeElement === video;
}

async function start(emulate: boolean): Promise<void> {
    if (stopping) {
        await stopping;
    }

    if (guard.state === "running") {
        return;
    }

    if (!capturing || target_id === null) {
        throw new InputBlocked("퍼플온 게임 탭에서 확장 아이콘을 눌러 주세요.");
    }

    const id = target_id;
    const current_session = session;
    const op = operation;

    await screen_port.stats();
    const value = await game_port.inspect();

    if (value.disconnected) {
        await stop(BLOCK.disconnected, true, true);
        return;
    }

    const facts = get_facts(value);

    if (!facts.game_found) {
        throw new InputBlocked(BLOCK.missing);
    }

    if (!facts.fully_visible) {
        throw new InputBlocked(BLOCK.clipped);
    }

    if (facts.last_frame_at <= 0
        || Date.now() - facts.last_frame_at > 2000) {
        throw new InputBlocked(BLOCK.frame);
    }

    if (op !== operation || current_session !== session) {
        throw new InputBlocked(BLOCK.cancelled);
    }

    await chrome.storage.session.set({ debugger_tab: id });

    if (op !== operation || current_session !== session) {
        await chrome.storage.session.remove("debugger_tab");
        throw new InputBlocked(BLOCK.cancelled);
    }

    try {
        await chrome.debugger.attach({ tabId: id }, "1.3");
    } catch {
        await chrome.storage.session.remove("debugger_tab");
        throw new InputBlocked("입력 연결 실패. 개발자 도구나 다른 디버거를 확인해 주세요.");
    }

    if (op !== operation || current_session !== session || !capturing) {
        await chrome.debugger.detach({ tabId: id }).catch(() => undefined);
        await chrome.storage.session.remove("debugger_tab");
        throw new InputBlocked(BLOCK.cancelled);
    }

    attached_id = id;

    try {
        if (emulate) {
            await cdp("Emulation.setFocusEmulationEnabled", {
                enabled: true
            });
        }

        if (op !== operation || current_session !== session) {
            throw new InputBlocked(BLOCK.cancelled);
        }

        let focused = value.video_focused;

        if (!focused) {
            try {
                const results = await chrome.scripting.executeScript({
                    target: { tabId: id, frameIds: [0] },
                    world: "ISOLATED",
                    func: focus_video
                });

                focused = results[0]?.result === true;
            } catch {
                focused = false;
            }
        }

        if (op !== operation || current_session !== session
            || !capturing || attached_id !== id) {
            throw new InputBlocked(BLOCK.cancelled);
        }

        focus_emulation = emulate;
        guard.start();
        reason = focused ? "" : BLOCK.focus;
        log("입력 시험에 연결했습니다.");

        if (reader_mode === "off") {
            void start_reader();
        }
    } catch (error) {
        await stop("입력 연결을 완료하지 못했습니다.");
        throw error;
    }
}

async function run_test(token: number, threshold: number): Promise<void> {
    const current_session = session;
    const value = await game_port.inspect();
    guard.assert_current(token);

    const layout = get_layout(value);

    if (!layout || !fully_visible(layout.game, layout.viewport)) {
        throw new InputBlocked(BLOCK.clipped);
    }

    await screen_message({
        action: "layout",
        session: current_session,
        layout
    });

    guard.assert_current(token);

    await screen_message({
        action: "testing",
        session: current_session,
        enabled: true
    });

    guard.assert_current(token);
    testing = true;
    log("퀵슬롯 입력 시험을 시작했습니다.");

    try {
        const result = await run_tab_test({
            guard,
            token,
            clock,
            threshold,
            current_tab: () => reading && Date.now() - reading.at < 1500
                ? reading.tab : null,
            focus: () => move_focus(token),
            press: (name) => press_key(name, token),
            sample: (after_sequence, after_at) => screen_port.sample(
                after_sequence,
                after_at
            ),
            progress: (step) => {
                if (guard.current(token)) {
                    log(step.changed
                        ? `${step.key} 변화 확인 ${step.latency_ms}ms`
                        : `${step.key} 변화 없음`);
                }
            }
        });

        if (current_session === session || guard.state === "stopped") {
            last_result = result;
            await chrome.storage.local.set({ last_result: result });

            log(result.cancelled
                ? `시험 중단 ${result.total}회 완료`
                : `시험 완료 ${result.success}/${result.total}회 변화 확인`);

            if (result.reason && guard.current(token)) {
                reason = result.reason;
            }
        }
    } finally {
        if (current_session === session) {
            testing = false;

            await screen_message({
                action: "testing",
                session: current_session,
                enabled: false
            }).catch(() => undefined);
        }
    }
}

async function handle_panel(action: PanelAction): Promise<void> {
    if (action.action === "state") {
        return;
    }

    if (action.action === "stop") {
        await stop("사용자가 멈췄습니다.");
        return;
    }

    if (busy || stopping || launching) {
        throw new InputBlocked("앞선 작업이 끝날 때까지 기다려 주세요.");
    }

    const op = ++operation;
    busy = true;

    try {
        if (action.action === "start") {
            await start(action.emulate === true);
            return;
        }

        const token = guard.token;
        guard.assert_current(token);
        reason = "";

        switch (action.action) {
            case "focus":
                await move_focus(token);
                log("게임으로 포커스를 옮겼습니다.");
                break;

            case "key": {
                const key = require_key(action.name);

                if (key.dangerous && action.dangerous !== true) {
                    throw new InputBlocked("위험한 키 사용을 먼저 켜 주세요.");
                }

                await press_key(key.name, token);
                log(`${key.name} 입력`);
                break;
            }

            case "click":
                if (action.dangerous !== true) {
                    throw new InputBlocked("위험한 키와 좌표 클릭 사용을 먼저 켜 주세요.");
                }

                await click_ratio(action.ratio, token, false);
                log("비율 좌표를 클릭했습니다.");
                break;

            case "emulate":
                await cdp("Emulation.setFocusEmulationEnabled", {
                    enabled: action.enabled === true
                });

                guard.assert_current(token);
                focus_emulation = action.enabled === true;
                log(focus_emulation
                    ? "포커스 유지를 켰습니다."
                    : "포커스 유지를 껐습니다.");
                break;

            case "test":
                await run_test(token, action.threshold);
                break;
        }
    } finally {
        if (operation === op) {
            busy = false;
        }
    }
}

async function monitor(): Promise<void> {
    if (!capturing || monitor_busy) {
        return;
    }

    const current_session = session;
    monitor_busy = true;

    try {
        const value = await game_port.inspect();

        if (current_session !== session || !capturing) {
            return;
        }

        if (value.disconnected) {
            await stop(BLOCK.disconnected, true, true);
            return;
        }

        const layout = get_layout(value);

        await screen_message({
            action: "layout",
            session: current_session,
            layout
        });

        if (current_session !== session || !capturing) {
            return;
        }

        if (guard.state === "running" && !busy) {
            reason = guard.reason(
                get_facts(value),
                Date.now(),
                "key"
            ) ?? "";
        }
    } catch {
        if (current_session === session && capturing) {
            await stop("게임 탭을 확인할 수 없어 멈췄습니다.", true, true);
        }
    } finally {
        monitor_busy = false;
    }
}

function check_health(): void {
    if (!capturing) {
        return;
    }

    const now = Date.now();
    const last_frame = stats.last_frame_at || capture_started_at;

    if (last_frame > 0 && now - last_frame >= 3000) {
        void stop("화면이 3초 이상 끊겨 멈췄습니다.", true, true);
        return;
    }

    if (now - last_monitor_at >= 500) {
        last_monitor_at = now;
        void monitor();
    }
}

async function activate(
    tab: chrome.tabs.Tab,
    stream_promise: Promise<string> | null
): Promise<void> {
    let stream_id: string | undefined;

    try {
        if (stream_promise) {
            stream_id = await stream_promise;
        }

        await ready;

        if (!is_game_url(tab.url) || tab.id === undefined) {
            await stop("퍼플온 리니지 클래식 게임 탭에서 눌러 주세요.", false, true);
            return;
        }

        if (capturing && tab.id === target_id) {
            if (reader_mode === "off") {
                await start_reader();
            }

            return;
        }

        if (!stream_id) {
            throw new InputBlocked("화면 받기 권한을 다시 확인해 주세요.");
        }

        await stop("화면을 준비하고 있습니다.", false, true);
        await ensure_offscreen();

        session++;
        const current_session = session;

        target_id = tab.id;
        capturing = true;
        stats = empty_stats();
        snapshot = null;
        capture_started_at = Date.now();
        last_monitor_at = 0;
        reading = null;
        reading_history.length = 0;

        let initial_layout: Layout | null = null;

        try {
            initial_layout = get_layout(await game_port.inspect());
        } catch {
            // 첫 확인이 늦으면 넉넉한 크기로 연결한다.
        }

        if (current_session !== session || !capturing) {
            return;
        }

        await screen_message({
            action: "start",
            stream_id,
            session: current_session,
            layout: initial_layout
        });

        if (current_session !== session || !capturing) {
            return;
        }

        capture_started_at = Date.now();
        reason = "화면 연결됨. 입력 시험을 하려면 연결을 눌러 주세요.";
        log(reason);
        await start_reader();

        if (current_session === session && capturing) {
            await monitor();
        }
    } catch {
        await ready;
        await stop("화면을 받지 못했습니다. 게임 탭에서 다시 눌러 주세요.", true, true);
    } finally {
        launching = false;
        await open_panel().catch(() => undefined);
    }
}

async function recover(): Promise<void> {
    guard.stop();

    const stored = await chrome.storage.local.get([
        "last_stats",
        "last_result"
    ]);

    if (stored.last_stats) {
        stats = stored.last_stats as FrameStats;
    }

    if (stored.last_result) {
        last_result = stored.last_result as TestResult;
    }

    const previous = await chrome.storage.session.get("debugger_tab");
    const id = previous.debugger_tab;

    if (typeof id === "number") {
        await chrome.debugger.sendCommand(
            { tabId: id },
            "Emulation.setFocusEmulationEnabled",
            { enabled: false }
        ).catch(() => undefined);

        await chrome.debugger.detach({ tabId: id }).catch(() => undefined);
        await chrome.storage.session.remove("debugger_tab");

        reason = "입력 연결을 정리했습니다. 확장 아이콘을 다시 눌러 주세요.";
        log(reason);
    }

    if (await offscreen_exists()) {
        await screen_message({ action: "reset" }).catch(() => undefined);
    }
}

const ready = recover().catch(() => {
    guard.stop();
    reason = "이전 상태를 복구하지 못했습니다. 확장 아이콘을 다시 눌러 주세요.";
    log(reason);
});

chrome.action.onClicked.addListener((tab) => {
    if (launching) {
        void open_panel();
        return;
    }

    launching = true;

    const should_capture = tab.id !== undefined
        && is_game_url(tab.url)
        && !(capturing && target_id === tab.id);

    const stream = should_capture
        ? chrome.tabCapture.getMediaStreamId({ targetTabId: tab.id })
        : null;

    void activate(tab, stream);
});

chrome.commands.onCommand.addListener((command) => {
    if (command === "stop-manager") {
        void stop("전역 단축키로 멈췄습니다.");
    }
});

chrome.debugger.onDetach.addListener((source) => {
    if (source.tabId !== undefined && source.tabId === attached_id) {
        attached_id = null;
        focus_emulation = false;
        void stop("입력 연결이 해제되어 멈췄습니다.", true);
    }
});

chrome.tabs.onUpdated.addListener((id, change) => {
    if (id === target_id
        && (change.status === "loading" || change.url !== undefined)) {
        void stop("게임 탭이 이동하거나 새로고침되어 멈췄습니다.", true, true);
    }
});

chrome.tabs.onRemoved.addListener((id) => {
    if (id === target_id) {
        void stop("게임 탭이 닫혀 멈췄습니다.", true, true);
    }
});

chrome.windows.onRemoved.addListener((id) => {
    if (id === panel_id) {
        panel_id = null;
        void stop("조작 창이 닫혀 멈췄습니다.");
    }
});

chrome.runtime.onMessage.addListener((message, sender, respond) => {
    if (message?.to !== "background") {
        return false;
    }

    if (own_sender(sender, "offscreen.html")) {
        const event = message as ScreenEvent;

        if (event.session !== session || !capturing) {
            return false;
        }

        if (event.action === "stats") {
            stats = event.stats;
            check_health();
        }

        if (event.action === "reading" && reader_mode === "tab"
            && (event.reading === null || event.reading.source === "tab")) {
            save_reading(event.reading);
        }

        if (event.action === "reader_log") {
            log(event.message);
        }

        if (event.action === "ended") {
            void stop(event.reason, true, true);
        }

        respond({ ok: true });
        return false;
    }

    if (!own_sender(sender, "panel.html")) {
        return false;
    }

    const action = message as PanelAction;

    void (async () => {
        await ready;

        try {
            await handle_panel(action);

            const reply: PanelReply = {
                ok: true,
                state: panel_state()
            };

            respond(reply);
        } catch (error) {
            const message_text = error_text(error);

            if (guard.state !== "stopped"
                || action.action === "start") {
                reason = message_text;
            }

            if (action.action !== "state") {
                log(message_text);
            }

            if (!(error instanceof InputBlocked)
                && !(error instanceof RangeError)
                && guard.state === "running") {
                await stop("입력 오류가 생겨 멈췄습니다.", true);
            }

            const reply: PanelReply = {
                ok: false,
                error: message_text,
                state: panel_state()
            };

            respond(reply);
        }
    })();

    return true;
});

setInterval(check_health, 250);
