import { reload_reason, reload_notice } from "./updates.ts";
import { RAW_LINES, rest_line, stop_line, turn_line } from "../core/round_log.ts";
import { ATS_TITLE, ATS_WARNING } from "../core/ats_off.ts";
import { stop_notice, stop_why } from "../core/stop_why.ts";
import { save_round } from "./round_store.ts";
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
import { PAUSE_MS, STOP_MS, StreamWatch } from "../core/stream_watch.ts";
import { TimeoutError, with_timeout } from "../core/timeout.ts";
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
import type { VideoSide } from "../core/video_selection.ts";
import type { VideoWorld } from "./video_world.ts";
import { HuntRunner } from "./hunt_runner.ts";
import {
    license,
    load_license,
    current_license,
    check_license,
    run_error,
    LicenseRequired,
    profile_call,
    problem_client,
    save_report,
    version
} from "./panel_services.ts";
import {
    change_settings,
    restore_profile,
    undo_profile
} from "./settings_store.ts";
import { check_live_patch } from "./live_patch.ts";
import { validate_hunt_settings } from "./hunt_settings.ts";
import { SlotScanRunner } from "./slot_scan_runner.ts";
import { RemoteEyes } from "./remote_eyes.ts";
import { setup_turn } from "../core/ats_setup.ts";
import { IMAGE_STORAGE, ImageCrop, page_templates } from "./page_images.ts";
import type { SlotBook } from "../core/slot_scan.ts";
import type { TurnSettings } from "../core/turn_settings.ts";
import type {
    Halt,
    Layout,
    LogEntry,
    PanelAction,
    PanelReply,
    PanelState,
    ScreenAction,
    ScreenEvent,
    ScreenReply,
    StoredImage
} from "./protocol.ts";

const guard = new Guard();
const stream_watch = new StreamWatch();
const DEBUGGER_TIMEOUT_MS = 700;
const EMERGENCY_MESSAGE = "단축키로 긴급 정지했습니다.";
const BUTTON_STOP_MESSAGE = "버튼으로 긴급 정지했습니다.";
const PAGE_TIMEOUT_MESSAGE = "게임 페이지가 3초 이상 응답하지 않아 멈췄습니다.";

const VIDEO_LOST = "선택한 게임 화면이 사라지거나 배치가 바뀌어 멈췄어요.";
const VIDEO_MISSING = "게임 화면을 찾지 못했어요.";
const VIDEO_FOCUS_LOST = "선택한 게임 화면의 초점을 잃어 멈췄어요.";

let video_side: VideoSide = "left";
let video_count = 0;
let video_identity = 0;
let video_revision = 0;
let video_locked = false;
let video_multiple = false;
let video_message = "";
let focus_ready = false;
let changing_video = false;

interface VideoSnapshot extends GameSnapshot {
    video_count: number;
    video_identity: number;
    video_lost: boolean;
    selector_ready: boolean;
}

let inspect_sequence = 0;
let applied_inspection = 0;
let capture_recovery_at = 0;
let source_stalled = false;
let page_timeout_session: number | null = null;
let recovering = true;
let emergency_revision = 0;
let pending_cancel: (() => void) | null = null;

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
let hunt: HuntRunner | null = null;
let admin_mode = false;
let applying_profile = false;
let checking_hunt = false;
let slot_scan: SlotScanRunner | null = null;
let setup_eyes: RemoteEyes | null = null;
let hunt_status = "대기";
let hunt_turns = 0;
let focus_emulation = false;
let reason = "퍼플온 게임 탭에서 확장 아이콘을 눌러 주세요.";
let halt: Halt | null = null;
let stats = empty_stats();
let snapshot: GameSnapshot | null = null;
let last_result: TestResult | null = null;
let capture_started_at = 0;
let last_monitor_at = 0;
let monitor_busy = false;
let reloading = false;
let launching = false;
let stopping: Promise<void> | null = null;
let operation = 0;
let open_panel_task: Promise<void> | null = null;
let offscreen_task: Promise<void> | null = null;
const logs: LogEntry[] = [];
// 지금 판의 원본 로그. 판이 끝나거나 멈추면 저장한다.
let round_lines: string[] = [];
let reading: ReadingReport | null = null;
const reading_history: ReadingReport[] = [];

type ReaderMode = "off" | "pending" | "video" | "tab";

let reader_mode: ReaderMode = "off";
let page_port: chrome.runtime.Port | null = null;
let image_crop: ImageCrop | null = null;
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
    if (slot_scan) {
        slot_scan.stop();
        slot_scan = null;
    }

    if (hunt) {
        void stop("원본 영상 읽기 연결이 끊겨 턴사냥을 멈췄습니다.", true);
    }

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

        if (event.action === "video_lost") {
            if (video_locked && event.video_revision === video_revision
                && !stopping) {
                video_message = VIDEO_LOST;
                void stop(VIDEO_LOST, true);
            }

            return;
        }

        if (event.action === "look" || event.action === "answer") {
            if (reader_mode === "video") {
                hunt?.receive(event);
                slot_scan?.receive(event);
                setup_eyes?.receive(event);
                image_crop?.receive(event);
            }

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

        if (event.action !== "reading"
            || event.video_revision !== video_revision
            || event.video_identity !== video_identity) {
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
            slot_scan?.stop();
            slot_scan = null;

            if (hunt) {
                void stop("원본 영상 연결이 끊겨 턴사냥을 멈췄습니다.", true);
            }

            // 새로고침과 정상 종료가 먼저 처리될 시간을 둔다.
            cancel_reader_timeout();
            reader_timeout = setTimeout(() => {
                use_tab_reader(id, revision,
                    "원본 영상 연결이 끊겨 탭 화면으로 전환합니다.");
            }, 500);
        }
    });

    try {
        port.postMessage({
            action: "begin",
            session: id,
            video_side,
            video_revision
        });
        void send_images().catch(() => log("등록 그림을 화면 읽기에 넘기지 못했습니다."));
    } catch {
        use_tab_reader(id, revision,
            "원본 영상 읽기를 시작하지 못해 탭 화면으로 전환합니다.");
    }
});

async function send_images(): Promise<void> {
    const stored = await chrome.storage.local.get(IMAGE_STORAGE);

    page_port?.postMessage({
        action: "templates",
        items: page_templates(stored[IMAGE_STORAGE])
    });
}

async function crop_image(name: string, ratio: Point): Promise<StoredImage> {
    const port = page_port;
    const id = session;

    if (hunt || checking_hunt || slot_scan || image_crop || setup_eyes || busy) {
        throw new InputBlocked("사냥을 멈춘 뒤 등록해 주세요");
    }

    if (!capturing || reader_mode !== "video" || !port) {
        throw new InputBlocked("먼저 [연결]을 눌러 주세요.");
    }

    const crop: ImageCrop = new ImageCrop({
        current: () => image_crop === crop && !hunt
            && page_port === port && session === id,
        post: (message) => port.postMessage(message)
    });

    image_crop = crop;

    try {
        return await crop.run(name, ratio);
    } catch (error) {
        throw new InputBlocked(error instanceof Error
            ? error.message : "그림을 자르지 못했어요.");
    } finally {
        if (image_crop === crop) {
            image_crop = null;
        }
    }
}

function log(message: string): void {
    logs.push({ at: Date.now(), message });

    if (hunt) {
        round_lines.push(`${new Date().toISOString()} ${message}`);

        if (round_lines.length > RAW_LINES) {
            round_lines.splice(0, round_lines.length - RAW_LINES);
        }
    }

    if (logs.length > 300) {
        logs.splice(0, logs.length - 300);
    }
}

function end_round(at: number, turn: number, line: string): void {
    const lines = round_lines;
    round_lines = [];

    void save_round(at, line, { at, turn, lines }).catch(() => {
        logs.push({ at: Date.now(), message: "판별 로그를 저장하지 못했어요." });
    });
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
    const state = current_license();

    if (!state?.admin) {
        admin_mode = false;
    }

    return {
        state: guard.state,
        license: state,
        admin_mode,
        halt: halt ? { ...halt } : null,
        capturing,
        attached: attached_id !== null,
        busy: busy || hunt !== null || checking_hunt || applying_profile
            || changing_video || stopping !== null,
        testing,
        hunting: hunt !== null,
        hunt_status,
        hunt_turns,
        video_reader: reader_mode === "video" && page_port !== null,
        video_count,
        video_side,
        video_message,
        focus_emulation,
        reason,
        stats: { ...stats },
        stream: stream_watch.status(Date.now()),
        snapshot,
        result: last_result,
        logs: [...logs],
        reading: capturing && reading && Date.now() - reading.at < 1500
            ? reading : null,
        reading_history: [...reading_history],
        session,
        connection_id: guard.token
    };
}

function notify(message: string, title = "두두 PC 매니저", stay = false): void {
    void chrome.notifications.create({
        type: "basic",
        iconUrl: "icon.png",
        title,
        message,
        requireInteraction: stay
    }).catch(() => {
        log("윈도우 알림을 보내지 못했습니다.");
    });
}

function show_halt(
    kind: Halt["kind"],
    message: string,
    completed = false,
    ats_off = false
): void {
    halt = {
        ats_off,
        kind,
        reason: message,
        at: Date.now(),
        completed
    };

    const id = panel_id;

    if (id !== null) {
        // 포커스를 옮기지 않고 작업 표시줄에만 주의를 요청한다.
        void chrome.windows.update(id, {
            drawAttention: true
        }).catch(() => undefined);
    }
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

        // 크롬 창을 다 덮으면 게임 화면이 멈출 수 있어, 창이 넉넉할 때만 넓게 연다.
        const browser = await chrome.windows.getLastFocused().catch(() => null);
        const wide = (browser?.width ?? 0) >= 1240 && (browser?.height ?? 0) >= 700;

        const popup = await chrome.windows.create({
            url,
            type: "popup",
            width: wide ? 1000 : 440,
            height: wide ? 780 : 850,
            focused: true
        });

        panel_id = popup?.id ?? null;
    })().finally(() => {
        open_panel_task = null;
    });

    return open_panel_task;
}

function inspect_page(
    session_id: number,
    revision: number,
    side: VideoSide,
    locked: boolean,
    expected: number,
    ratio: Point | null
): VideoSnapshot {
    const viewport = {
        width: window.innerWidth,
        height: window.innerHeight
    };

    const world = globalThis as typeof globalThis & VideoWorld;
    const selector = world.dudu_video_selector;
    const target = selector?.session === session_id
        ? selector.configure(revision, side, locked, expected)
        : null;

    const video = target?.video;
    const text = (document.body?.innerText ?? "").replace(/\s+/g, "");

    // 다른 기기 안내는 실제 퍼플온 문구 확인이 필요하다.
    const other_device = text.includes("다른기기에서퍼플온을이용하고있습니다");
    const disconnected = other_device
        || text.includes("스트리밍연결이끊어졌습니다");

    const base: VideoSnapshot = {
        video_count: target?.count ?? 0,
        video_identity: target?.identity ?? 0,
        video_lost: target?.lost === true || (locked && !target),
        selector_ready: target !== null,
        video: null,
        source: { width: 0, height: 0 },
        viewport,
        video_focused: false,
        document_focused: document.hasFocus(),
        visibility: document.visibilityState,
        disconnected,
        other_device,
        video_frames: null,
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

    try {
        const frames = video.getVideoPlaybackQuality().totalVideoFrames;

        base.video_frames = Number.isSafeInteger(frames) && frames >= 0
            ? frames : null;
    } catch {
        base.video_frames = null;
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

function disconnect_message(value: GameSnapshot): string {
    return value.other_device ? BLOCK.other_device : BLOCK.disconnected;
}

function fresh_capture(now: number): boolean {
    const age = now - stats.last_frame_at;

    return Number.isFinite(age)
        && stats.last_frame_at > 0
        && age >= 0
        && age <= PAUSE_MS;
}

function inspect_health(value: GameSnapshot, now: number): void {
    if (value.disconnected) {
        void stop(disconnect_message(value), true, true);
        return;
    }

    const stream = stream_watch.status(now);
    const last_capture = stats.last_frame_at || capture_started_at;

    // 원본 정지와 캡처 정지가 겹치면 원본 상태를 먼저 처리한다.
    if (stream.stalled) {
        if (value.video === null) {
            const capture_stalled = last_capture > 0
                && now - last_capture >= STOP_MS;
            const running = guard.state === "running";

            source_stalled = false;
            capture_recovery_at = 0;

            if (running || capture_stalled) {
                void stop(
                    running ? BLOCK.missing_stream
                        : "화면이 3초 이상 끊겨 멈췄습니다.",
                    running,
                    capture_stalled
                );
            }

            return;
        }

        source_stalled = true;

        if (guard.state === "running") {
            void stop(BLOCK.stalled, true);
        }

        return;
    }

    if (source_stalled) {
        if (!stream.live) {
            return;
        }

        source_stalled = false;
        // 원본이 돌아온 뒤 첫 캡처 프레임을 기다릴 시간을 준다.
        capture_recovery_at = now;
    }

    if (last_capture <= 0 || now - last_capture < STOP_MS) {
        return;
    }

    if (capture_recovery_at > 0 && now - capture_recovery_at < STOP_MS) {
        return;
    }

    // 마지막 원본 관찰이 캡처보다 조금 늦을 수 있다.
    // 원본까지 쉬고 있으면 다음 관찰에서 3초 여부를 확정한다.
    if (value.video !== null && !stream.live
        && stream.state === "paused") {
        return;
    }

    void stop("화면이 3초 이상 끊겨 멈췄습니다.", true, true);
}

const game_port: GamePort = {
    async inspect(point?: Point): Promise<GameSnapshot> {
        const id = target_id;
        const current_session = session;
        const sequence = ++inspect_sequence;

        if (id === null || !capturing) {
            throw new InputBlocked("먼저 퍼플온 화면을 받아 주세요.");
        }

        const revision = video_revision;

        const request = chrome.scripting.executeScript({
            target: { tabId: id, frameIds: [0] },
            world: "ISOLATED",
            func: inspect_page,
            args: [
                current_session,
                revision,
                video_side,
                video_locked,
                video_identity,
                point ?? null
            ]
        });

        const results = await with_timeout(
            request,
            clock,
            STOP_MS,
            PAGE_TIMEOUT_MESSAGE
        ).catch((error: unknown) => {
            if (error instanceof TimeoutError
                && current_session === session
                && id === target_id
                && capturing
                && sequence > applied_inspection
                && page_timeout_session !== session) {
                page_timeout_session = session;
                applied_inspection = sequence;
                void stop(PAGE_TIMEOUT_MESSAGE, true, true);
            }

            throw error;
        });

        const value = results[0]?.result;

        if (!value
            || current_session !== session
            || revision !== video_revision
            || id !== target_id
            || !capturing
            || sequence <= applied_inspection) {
            throw new InputBlocked(BLOCK.cancelled);
        }

        applied_inspection = sequence;

        if (video_identity !== value.video_identity) {
            reading = null;
            reading_history.length = 0;

            // 화면이 없어진 동안은 멈춤 시간을 계속 센다.
            if (value.video) {
                stream_watch.reset();
                source_stalled = false;
                capture_recovery_at = 0;
            }
        }

        video_identity = value.video_identity;
        video_count = value.video_count;
        snapshot = value;

        if (value.disconnected) {
            video_message = disconnect_message(value);
        } else if (value.video_lost) {
            video_message = VIDEO_LOST;
        } else if (value.selector_ready && !value.video) {
            video_message = VIDEO_MISSING;
        } else {
            video_message = "";
        }

        if (video_locked && value.video_lost && !stopping) {
            reading = null;
            void stop(VIDEO_LOST, true);
            throw new InputBlocked(VIDEO_LOST);
        }

        if (video_locked && video_multiple && focus_ready
            && !value.disconnected && !value.video_focused && !stopping) {
            void stop(VIDEO_FOCUS_LOST, true);
            throw new InputBlocked(VIDEO_FOCUS_LOST);
        }

        const now = Date.now();
        stream_watch.observe(value.video_frames ?? null, now);
        inspect_health(value, now);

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
        video_live: value === snapshot
            && stream_watch.status(Date.now()).live,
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

        if (reply.stats.frame_count >= stats.frame_count) {
            stats = reply.stats;
        }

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

    const hunting = hunt !== null;

    // 두 화면에서는 전송 직전에 대상과 좌표를 검사한다.
    // 떼기까지 막으면 키가 눌린 채 남으므로 떼기는 언제나 보낸다.
    if (video_multiple && method.startsWith("Input.")
        && params.type !== "keyUp" && params.type !== "mouseReleased") {
        const revision = video_revision;
        const session_id = session;
        const is_key = method === "Input.dispatchKeyEvent";
        const x = typeof params.x === "number" ? params.x : null;
        const y = typeof params.y === "number" ? params.y : null;

        const result = await with_timeout(
            chrome.scripting.executeScript({
                target: { tabId: id, frameIds: [0] },
                world: "ISOLATED",
                func: (
                    expected_session: number,
                    expected_revision: number,
                    expected_identity: number,
                    key: boolean,
                    require_focus: boolean,
                    point_x: number | null,
                    point_y: number | null
                ) => {
                    const world = globalThis as typeof globalThis & VideoWorld;
                    const selector = world.dudu_video_selector;

                    if (!selector || selector.session !== expected_session
                        || selector.revision !== expected_revision) {
                        return false;
                    }

                    const target = selector.read();
                    const video = target.video;
                    const text = (document.body?.innerText ?? "").replace(/\s+/g, "");

                    if (!video || target.lost
                        || target.identity !== expected_identity
                        || target.count < 2
                        || text.includes("스트리밍연결이끊어졌습니다")
                        || text.includes("다른기기에서퍼플온을이용하고있습니다")
                        || ((key || require_focus)
                            && document.activeElement !== video)) {
                        return false;
                    }

                    return key || (point_x !== null && point_y !== null
                        && document.elementFromPoint(point_x, point_y) === video);
                },
                args: [
                    session_id,
                    revision,
                    video_identity,
                    is_key,
                    focus_ready,
                    x,
                    y
                ]
            }),
            clock,
            DEBUGGER_TIMEOUT_MS,
            "게임 화면 확인 시간이 지났습니다."
        );

        if (result[0]?.result !== true || revision !== video_revision
            || session_id !== session || attached_id !== id
            || !video_locked || guard.state !== "running") {
            if (!stopping && guard.state === "running") {
                void stop(VIDEO_LOST, true);
            }

            throw new InputBlocked(VIDEO_LOST);
        }
    }

    await chrome.debugger.sendCommand({ tabId: id }, method, params);

    if (hunting) {
        if (method === "Input.dispatchKeyEvent"
            && params.type === "rawKeyDown") {
            log(`키 입력 ${String(params.code)}`);
        }

        if (method === "Input.dispatchMouseEvent"
            && params.type === "mousePressed") {
            log(`클릭 ${String(params.clickCount)}회차`
                + ` (${String(params.x)}, ${String(params.y)})`);
        }
    }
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

    mouse_down: (point, count = 1) => cdp("Input.dispatchMouseEvent", {
        type: "mousePressed",
        x: point.x,
        y: point.y,
        button: "left",
        buttons: 1,
        clickCount: count
    }),

    mouse_up: (point, count = 1) => cdp("Input.dispatchMouseEvent", {
        type: "mouseReleased",
        x: point.x,
        y: point.y,
        button: "left",
        buttons: 0,
        clickCount: count
    })
};

let input = new SafeInput(guard, input_port, clock);

async function disable_focus(id: number): Promise<void> {
    try {
        await with_timeout(
            chrome.debugger.sendCommand(
                { tabId: id },
                "Emulation.setFocusEmulationEnabled",
                { enabled: false }
            ),
            clock,
            DEBUGGER_TIMEOUT_MS,
            "포커스 유지 해제 응답 시간 초과"
        );
    } catch {
        log("포커스 유지 해제를 확인하지 못했습니다.");
    }
}

async function detach_debugger(id: number): Promise<boolean> {
    try {
        await with_timeout(
            chrome.debugger.detach({ tabId: id }),
            clock,
            DEBUGGER_TIMEOUT_MS,
            "디버거 해제 응답 시간 초과"
        );

        return true;
    } catch (error) {
        log(error instanceof TimeoutError
            ? "디버거 해제 응답이 700ms를 넘었습니다. 실제 해제 여부를 확인해 주세요."
            : "디버거 해제 여부를 확인하지 못했습니다.");

        return false;
    }
}

function direct_stop(message: string, idle: string, close_capture = false): Promise<void> {
    return hunt ? stop(message, true, close_capture, "emergency") : stop(idle, false, close_capture);
}

async function stop(
    message: string,
    alert = false,
    close_capture = false,
    halt_kind: Halt["kind"] | null = alert ? "auto" : null,
    completed = false
): Promise<void> {
    const was_running = guard.state === "running";
    const active_hunt = hunt;
    const danger = !completed && active_hunt?.warning.danger === true;
    if (danger) log(ATS_WARNING);

    if (active_hunt) {
        // 판별 로그의 마지막 줄에 멈춘 이유를 남긴다.
        log(message);
    }

    // 정지 시 회복 중인 판을 현재 실행의 토큰으로 먼저 확정한다.
    active_hunt?.stop();
    guard.stop();
    hunt = null;
    slot_scan?.stop();
    slot_scan = null;

    if (active_hunt) {
        const at = Date.now();
        end_round(at, hunt_turns, stop_line(at, version, hunt_turns, message, completed));
        void chrome.storage.session.remove("hunting");
        hunt_status = message;
    }

    operation++;
    pending_cancel?.();
    pending_cancel = null;
    reason = message;
    busy = false;
    testing = false;

    // 입력 중이 아니었으면 새로고침 같은 일로 경고하지 않는다.
    if (halt_kind === "emergency" || (halt_kind === "auto" && was_running)) {
        show_halt(halt_kind, message, completed, danger);
    }

    if (close_capture) {
        // 앞선 정지가 진행 중이어도 화면을 닫을 때는 읽기를 종료한다.
        stop_reader();
        capturing = false;
    }

    if (stopping) {
        await stopping;

        if (close_capture && target_id !== null) {
            await close_screen();
        }

        return;
    }

    if (!active_hunt) {
        log(message);
    }

    if (danger && (alert || message === EMERGENCY_MESSAGE)) {
        notify(ATS_WARNING + "\n" + stop_notice(message), ATS_TITLE, true);
    } else if (message === EMERGENCY_MESSAGE) {
        notify(message);
    } else if (alert) {
        if (completed) {
            notify(message, "턴사냥 완료");
        } else if (was_running) {
            // 놓치지 않게 사용자가 닫을 때까지 남긴다.
            notify(stop_notice(message), `멈춤 · ${stop_why(message).title}`, true);
        } else {
            notify(message);
        }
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
            await old_input.release_for_stop();
        } catch (error) {
            log(error instanceof TimeoutError
                ? error.message
                : "눌린 키나 마우스를 모두 떼지 못했습니다.");
        }

        const id = attached_id;
        let detached = id === null;

        if (id !== null) {
            // 유지 설정 명령 자체가 응답 대기 중일 수도 있다.
            await disable_focus(id);

            if (attached_id === id) {
                attached_id = null;
                detached = await detach_debugger(id);
            } else {
                detached = true;
            }
        }

        focus_emulation = false;
        focus_ready = false;
        video_multiple = false;

        // 떼기와 디버거 해제가 끝난 뒤에만 다른 영상을 허용한다.
        if (video_locked) {
            video_locked = false;
            video_revision++;
            reading = null;
            reading_history.length = 0;
            applied_inspection = inspect_sequence;
        }

        input = new SafeInput(guard, input_port, clock);

        if (close_capture) {
            await close_screen();
        }

        if (detached && !recovering) {
            await chrome.storage.session.remove("debugger_tab")
                .catch(() => undefined);
        }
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
    video_count = 0;
    video_identity = 0;
    video_message = "";
    video_locked = false;
    video_multiple = false;
    focus_ready = false;
    video_revision++;
    reading = null;
    source_stalled = false;
    capture_recovery_at = 0;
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

    if (value.disconnected) {
        throw new InputBlocked(disconnect_message(value));
    }

    guard.assert_current(token);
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
    focus: boolean,
    times: 1 | 2 = 1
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
    }, times);
}

async function move_focus(token: number): Promise<void> {
    await click_ratio(FOCUS_POINT, token, true);
    await clock.wait(120);
    guard.assert_current(token);
    await inspect_for_input(token, "key");
}

function focus_video(session_id: number, revision: number): boolean {
    if (location.origin !== "https://purpleon.plaync.com"
        || !/^\/webplay\/linclassic\/?$/.test(location.pathname)) {
        return false;
    }

    const world = globalThis as typeof globalThis & VideoWorld;
    const selector = world.dudu_video_selector;

    if (!selector || selector.session !== session_id
        || selector.revision !== revision) {
        return false;
    }

    const target = selector.read();
    const video = target.video;

    // 여러 화면은 스크립트 초점만으로 활성 화면을 판단하지 않는다.
    if (target.count !== 1 || target.lost) {
        return false;
    }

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
    const deadline = Date.now() + PAUSE_MS;

    function assert_starting(): void {
        if (op !== operation || current_session !== session
            || target_id !== id || !capturing) {
            throw new InputBlocked(BLOCK.cancelled);
        }
    }

    async function inspect_start(): Promise<GameSnapshot> {
        let value: GameSnapshot;

        for (;;) {
            assert_starting();

            const remaining = deadline - Date.now();

            if (remaining <= 0) {
                throw new InputBlocked(BLOCK.stream);
            }

            try {
                value = await with_timeout(
                    game_port.inspect(),
                    clock,
                    remaining,
                    BLOCK.stream
                );
            } catch (error) {
                assert_starting();

                if (error instanceof TimeoutError) {
                    throw new InputBlocked(BLOCK.stream);
                }

                if (error instanceof InputBlocked
                    && error.message === BLOCK.cancelled
                    && Date.now() < deadline) {
                    continue;
                }

                throw error;
            }

            if (value.disconnected) {
                throw new InputBlocked(disconnect_message(value));
            }

            assert_starting();

            if (!value.video || stream_watch.status(Date.now()).live) {
                return value;
            }

            const wait_ms = Math.min(100, deadline - Date.now());

            if (wait_ms <= 0) {
                throw new InputBlocked(BLOCK.stream);
            }

            await clock.wait(wait_ms);
        }
    }

    const value = await inspect_start();
    const selected_identity = video_identity;
    const selected_count = video_count;
    await screen_port.stats();
    assert_starting();

    const facts = get_facts(value);

    if (!facts.game_found) {
        throw new InputBlocked(BLOCK.missing);
    }

    if (!facts.fully_visible) {
        throw new InputBlocked(BLOCK.clipped);
    }

    if (!stream_watch.status(Date.now()).live) {
        throw new InputBlocked(BLOCK.stream);
    }

    if (!fresh_capture(Date.now())) {
        throw new InputBlocked(BLOCK.frame);
    }

    if (op !== operation || current_session !== session) {
        throw new InputBlocked(BLOCK.cancelled);
    }

    if (selected_identity !== video_identity
        || selected_count !== video_count
        || !selected_identity || selected_count < 1) {
        throw new InputBlocked("게임 화면이 바뀌었어요. 다시 연결해 주세요.");
    }

    // 디버거 연결을 기다리는 동안에도 읽는 요소를 바꾸지 않는다.
    video_locked = true;
    video_multiple = selected_count >= 2;
    focus_ready = false;
    video_revision++;
    applied_inspection = inspect_sequence;

    try {
        const pinned = await game_port.inspect();
        assert_starting();

        if (!pinned.video || pinned.disconnected
            || selected_identity !== video_identity
            || selected_count !== video_count) {
            throw new InputBlocked(VIDEO_LOST);
        }

        await chrome.storage.session.set({ debugger_tab: id });
    } catch (error) {
        if (op === operation && current_session === session) {
            await stop(error instanceof InputBlocked
                ? error.message : VIDEO_LOST);
        }

        throw error;
    }

    if (op !== operation || current_session !== session) {
        await chrome.storage.session.remove("debugger_tab");
        throw new InputBlocked(BLOCK.cancelled);
    }

    try {
        await chrome.debugger.attach({ tabId: id }, "1.3");
    } catch {
        await chrome.storage.session.remove("debugger_tab");

        const message = "입력 연결 실패. 개발자 도구나 다른 디버거를 확인해 주세요.";

        if (op === operation && current_session === session) {
            await stop(message);
        }

        throw new InputBlocked(message);
    }

    if (op !== operation || current_session !== session || !capturing) {
        if (await detach_debugger(id)) {
            await chrome.storage.session.remove("debugger_tab");
        }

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

        if (!focused && !video_multiple) {
            try {
                const results = await with_timeout(
                    chrome.scripting.executeScript({
                        target: { tabId: id, frameIds: [0] },
                        world: "ISOLATED",
                        func: focus_video,
                        args: [current_session, video_revision]
                    }),
                    clock,
                    STOP_MS,
                    PAGE_TIMEOUT_MESSAGE
                );

                focused = results[0]?.result === true;
            } catch {
                focused = false;
            }
        }

        if (op !== operation || current_session !== session
            || !capturing || attached_id !== id) {
            throw new InputBlocked(BLOCK.cancelled);
        }

        const checked = await game_port.inspect();
        assert_starting();

        if (checked.disconnected) {
            throw new InputBlocked(disconnect_message(checked));
        }

        const checked_facts = get_facts(checked);

        if (!checked_facts.game_found) {
            throw new InputBlocked(BLOCK.missing);
        }

        if (!checked_facts.fully_visible) {
            throw new InputBlocked(BLOCK.clipped);
        }

        if (!checked_facts.video_live) {
            throw new InputBlocked(BLOCK.stream);
        }

        if (!fresh_capture(Date.now())) {
            throw new InputBlocked(BLOCK.frame);
        }

        focus_emulation = emulate;
        const token = guard.start();

        if (video_multiple) {
            // 기존 초점이 있어도 실제 클릭으로 활성 화면을 지정한다.
            await move_focus(token);
            assert_starting();
            guard.assert_current(token);
            focus_ready = true;
            reason = "";
        } else {
            reason = focused && checked.video_focused ? "" : BLOCK.focus;
        }

        halt = null;
        log("입력 시험에 연결했습니다.");

        if (reader_mode === "off") {
            void start_reader();
        }
    } catch (error) {
        if (op === operation && current_session === session) {
            await stop(error instanceof InputBlocked
                ? error.message : "입력 연결을 완료하지 못했습니다.");
        }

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

        if (current_session === session
            && (guard.current(token) || guard.state === "stopped")) {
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
        if (current_session === session
            && (guard.current(token) || guard.state === "stopped")) {
            testing = false;

            await screen_message({
                action: "testing",
                session: current_session,
                enabled: false
            }).catch(() => undefined);
        }
    }
}

async function restore_hunt_focus(token: number): Promise<boolean> {
    guard.assert_current(token);

    const id = target_id;

    if (id === null || id !== attached_id || !capturing) {
        return false;
    }

    if (video_multiple) {
        try {
            await inspect_for_input(token, "key");
            return true;
        } catch {
            if (guard.current(token)) {
                void stop(VIDEO_FOCUS_LOST, true);
            }

            return false;
        }
    }

    try {
        const result = await with_timeout(
            chrome.scripting.executeScript({
                target: { tabId: id, frameIds: [0] },
                world: "ISOLATED",
                func: focus_video,
                args: [session, video_revision]
            }),
            clock,
            DEBUGGER_TIMEOUT_MS,
            "게임 포커스 확인 시간이 지났습니다."
        );

        guard.assert_current(token);

        return target_id === id && attached_id === id
            && result[0]?.result === true;
    } catch {
        return false;
    }
}

function start_hunt(raw: TurnSettings): void {
    const token = guard.token;

    guard.assert_current(token);

    if (testing || hunt) {
        throw new InputBlocked("입력 시험이나 턴사냥이 진행 중입니다.");
    }

    if (!capturing || target_id === null
        || attached_id === null || attached_id !== target_id) {
        throw new InputBlocked("먼저 입력을 연결해 주세요.");
    }

    const port = page_port;

    if (reader_mode !== "video" || !port) {
        throw new InputBlocked("원본 영상 읽기에서만 턴사냥을 시작할 수 있습니다.");
    }

    const checked = validate_hunt_settings(raw);

    if (checked.error !== null) {
        throw new InputBlocked(checked.error);
    }

    const current_session = session;
    const old_input = input;
    const runner: HuntRunner = new HuntRunner({
        warn: message => notify(message),
        clock,
        settings: checked.settings,

        events: {
            pickup_done: row => {
                void save_report(row).catch(() => log("획득 기록을 저장하지 못했어요."));
            },
            undead_done: (total) => {
                log(`턴 쿨타임 ${total.tries}회 · 성공 ${total.hit} 실패 ${total.miss} 미판정 ${total.tries-total.hit-total.miss}`);
                void save_report(total).catch(() => log("턴 언데드 기록을 저장하지 못했어요."));
            },
            turn_done: ({ turn, report }) => {
                if (hunt !== runner || !guard.current(token)) {
                    return;
                }

                hunt_turns = turn;

                const at = Date.now();
                end_round(at, turn, turn_line(at, version, turn, report ?? null));

                void license.turn().then((ok) => {
                    if (!ok) {
                        log("이번 턴의 인증 서버 확인에 실패했어요.");
                    }
                }).catch(() => {
                    log("턴 사용 기록을 저장하지 못했어요.");
                });
            },
            rest_done: ({ turn, report, restMs, turnMs }) => {
                if (hunt !== runner || !guard.current(token)) return;
                const at = Date.now();
                void save_round(at, rest_line(at, version, turn, restMs, turnMs), null)
                    .catch(() => log("회복 로그를 저장하지 못했어요."));
                if (report) {
                    void save_report(report).catch(() => {
                        log("사냥 기록을 저장하지 못했어요.");
                    });
                }
            },

            level: (value) => {
                if (hunt !== runner || !guard.current(token)
                    || !Number.isSafeInteger(value) || value < 1 || value > 200) {
                    return;
                }

                void change_settings((settings) => {
                    settings.last_level = value;
                }, false).catch(() => {
                    log("레벨을 저장하지 못했어요.");
                });
            },

            can_run: () => run_error()
        },

        current: () => hunt === runner
            && guard.current(token)
            && session === current_session
            && page_port === port
            && reader_mode === "video"
            && input === old_input
            && attached_id !== null
            && attached_id === target_id
            && capturing,

        sent: () => old_input.sent,

        post: (message) => {
            if (page_port !== port || session !== current_session) {
                throw new InputBlocked("원본 영상 연결이 끊어졌습니다.");
            }

            port.postMessage(message);
        },

        press: (name) => press_key(name, token),

        click: (ratio, times) => click_ratio(ratio, token, false, times),

        focus: () => restore_hunt_focus(token),

        report: (message, kind) => {
            if (kind === "status") {
                if (hunt_status === message) {
                    return;
                }

                hunt_status = message;
            }

            log(message);
        },

        finish: (result) => {
            if (hunt !== runner || !guard.current(token)) {
                return;
            }

            hunt_turns = result.turns;
            if (result.scheduled_at !== undefined) {
                void change_settings((s) => {
                    if (s.stop_at === result.scheduled_at) s.stop_on = false;
                }).catch(() => notify("종료 예약을 해제하지 못했어요. 다음 시작 전에 확인하세요."));
            }

            const message = result.ok
                ? `턴사냥 완료 · ${result.turns}바퀴`
                    + (result.message ? ` · ${result.message}` : "")
                : result.message || "턴사냥을 멈췄습니다.";

            void stop(message, true, false, "auto", result.ok);
        }
    });

    hunt = runner;
    round_lines = [];
    hunt_turns = 0;
    hunt_status = "첫 사냥 화면을 기다리고 있습니다.";
    halt = null;
    reason = "";

    try {
        runner.start();
        void chrome.storage.session.set({ hunting: true });
        log(`턴사냥 시작 · ${checked.settings.turns}바퀴`);
    } catch {
        hunt = null;
        runner.stop();
        hunt_status = "사냥 화면 읽기를 시작하지 못했습니다.";
        throw new InputBlocked(hunt_status);
    }
}

async function read_slot_book(token: number): Promise<SlotBook> {
    guard.assert_current(token);

    const port = page_port;
    const id = session;
    const old_input = input;

    if (testing || hunt || slot_scan || image_crop) {
        throw new InputBlocked("다른 입력 작업이 진행 중입니다.");
    }

    if (!capturing || target_id === null || attached_id !== target_id) {
        throw new InputBlocked("먼저 입력을 연결해 주세요.");
    }

    if (reader_mode !== "video" || !port) {
        throw new InputBlocked("원본 영상 읽기가 필요합니다.");
    }

    const runner: SlotScanRunner = new SlotScanRunner({
        session: id,
        current: () => slot_scan === runner
            && guard.current(token)
            && session === id
            && page_port === port
            && reader_mode === "video"
            && input === old_input
            && capturing
            && attached_id !== null
            && attached_id === target_id,
        post: (message) => {
            if (page_port !== port || session !== id || slot_scan !== runner) {
                throw new InputBlocked("원본 영상 연결이 끊어졌습니다.");
            }
            port.postMessage(message);
        },
        focus: () => move_focus(token),
        press: async (tab) => {
            await press_key(tab, token);
        }
    });

    slot_scan = runner;

    try {
        return await runner.run();
    } finally {
        if (slot_scan === runner) {
            slot_scan = null;
        }
    }
}

type ExtraReply = Pick<PanelReply, "profile" | "message" | "image" | "live">;

async function handle_service(
    action: PanelAction
): Promise<ExtraReply | null> {
    switch (action.action) {
        case "license": {
            await load_license();

            if (action.op === "register") {
                const error = await license.register(action.key ?? "");

                if (error) {
                    throw new InputBlocked(error);
                }

                return {
                    message: `인증됐어요! ${license.state().days_left}일 사용할 수 있어요`
                };
            }

            if (action.op === "check") {
                const ok = await check_license(true);

                if (!ok) {
                    throw new InputBlocked("인터넷 연결을 확인해 주세요");
                }
            }

            return {};
        }

        case "admin":
            if (action.op === "off") {
                admin_mode = false;
            } else {
                await check_license(true);

                if (!current_license()?.admin) {
                    admin_mode = false;
                    return {};
                }

                admin_mode = !admin_mode;
            }

            return {
                message: admin_mode ? "관리자 모드 켜짐" : "관리자 모드 꺼짐"
            };

        case "profile":
            if ((action.op === "profileGet" || action.op === "profileRead")
                && (hunt || checking_hunt || applying_profile)) {
                throw new InputBlocked("사냥을 멈춘 뒤 불러와 주세요");
            }

            return { profile: await profile_call(action) };

        case "profile_apply":
        case "profile_undo": {
            if (hunt || checking_hunt || applying_profile || slot_scan || busy) {
                throw new InputBlocked("사냥을 멈춘 뒤 불러와 주세요");
            }

            applying_profile = true;

            try {
                const allowed = () => !hunt && !checking_hunt && !slot_scan;

                if (action.action === "profile_undo") {
                    await undo_profile(allowed);
                    return { message: "이전 설정으로 돌아왔어요" };
                }

                await restore_profile(action.before, action.settings, allowed);
                return { message: "설정을 불러왔어요" };
            } finally {
                applying_profile = false;
            }
        }

        case "live": {
            if (checking_hunt || applying_profile || slot_scan) {
                throw new InputBlocked("앞선 작업이 끝날 때까지 기다려 주세요.");
            }

            const target: { runner: HuntRunner | null } = { runner: null };

            const saved = await change_settings((now) => {
                // 저장 순서를 기다리는 동안 작업 상태가 바뀔 수 있다.
                if (checking_hunt || applying_profile || slot_scan) {
                    throw new InputBlocked("앞선 작업이 끝날 때까지 기다려 주세요.");
                }

                target.runner = hunt ?? null;

                const checked = check_live_patch(
                    now,
                    action.patch,
                    target.runner !== null
                );

                if (checked.error !== null) {
                    throw new RangeError(checked.error);
                }

                Object.assign(now, checked.settings);
            }, () => target.runner !== null);

            const runner = target.runner;

            if (runner !== null && hunt === runner) {
                runner.update(saved);
            }

            return { message: "저장했어요" };
        }

        case "report_problem": {
            const state = await load_license();

            const result = await problem_client.send(action.note, {
                version,
                code: state.code,
                events: [hunt_status, reason].filter(Boolean),
                logs: logs.map((entry) =>
                    `${new Date(entry.at).toISOString()} ${entry.message}`
                ),
                stream: stats.fps,
                reading: reading ? {
                    hp: reading.hp?.current ?? null,
                    mp: reading.mp?.current ?? null,
                    hp_pct: reading.hp_bar,
                    mp_pct: reading.mp_bar,
                    place: reading.place,
                    status: hunt_status
                } : null
            });

            if (!result.ok) {
                throw new InputBlocked(result.msg);
            }

            return { message: result.msg };
        }

        case "report_live":
            return { live: hunt?.live() ?? null };

        case "report_clear":
            hunt?.clear_pickups();
            await save_report(null);
            return { message: "기록을 지웠어요" };

        case "crop_image":
            return { image: await crop_image(action.name, action.ratio) };

        case "images":
            await send_images();
            return {};

        default:
            return null;
    }
}

async function prepare_ats(token: number): Promise<void> {
    const port = page_port;
    const id = session;
    const device = input;
    if (!port || reader_mode !== "video" || slot_scan || image_crop || hunt || testing || setup_eyes) {
        throw new InputBlocked("원본 영상 연결과 사냥 정지 상태를 확인하세요");
    }
    function check() {
        guard.assert_current(token);
        if (session !== id || page_port !== port || device !== input || reader_mode !== "video"
            || hunt || testing || stopping || !capturing || !attached_id || target_id !== attached_id) {
            throw new InputBlocked(BLOCK.cancelled);
        }
    }
    check();
    await check_license();
    check();
    const error = run_error();
    if (error) throw new LicenseRequired(error);
    if (!await restore_hunt_focus(token)) throw new InputBlocked(BLOCK.focus);
    check();
    const eyes = new RemoteEyes(message => { check(); port.postMessage(message); });
    setup_eyes = eyes;
    async function position(x: number, y: number) {
        check();
        const ratio = { x: x/1440, y: y/1080 };
        const layout = get_layout(await inspect_for_input(token, "click", ratio));
        check();
        if (!layout) throw new InputBlocked(BLOCK.missing);
        return ratio_to_css(layout.game, ratio);
    }
    async function park() {
        const point = await position(350, 58);
        await input_port.mouse_move(point);
    }
    try {
        port.postMessage({ action: "scene", enabled: true });
        await park();
        await setup_turn({
            read: async () => {
                check();
                const view = await eyes.ats_setup();
                check();
                if (Math.abs(Date.now()-view.at) > 1000) throw new InputBlocked(BLOCK.frame);
                return view;
            },
            wait: async ms => { await clock.wait(ms); check(); },
            tap: async (x,y,twice) => {
                check();
                await click_ratio({ x: x/1440, y: y/1080 }, token, false, twice ? 2 : 1);
                await park();
            },
            drag: async (x,y,sx,sy) => {
                await device.drag(token, async () => [await position(sx,sy), await position(x,y)],
                    point => cdp("Input.dispatchMouseEvent", {
                        type: "mouseMoved", x: point.x, y: point.y, button: "left", buttons: 1
                    }));
                await park();
            },
            number: async () => {
                for (const key of ["Backspace", "Backspace", "1"]) {
                    check();
                    await press_key(key, token);
                    await clock.wait(100);
                }
                await click_ratio({ x: 185/1440, y: 350/1080 }, token, false);
                await park();
            }
        });
        log("ATS 저장 요청 · 시간 1초와 조건을 직접 확인한 후 사냥을 시작하세요");
    } finally {
        eyes.disconnect();
        if (setup_eyes === eyes) {
            setup_eyes = null;
            if (session === id && page_port === port && !hunt && !slot_scan && !image_crop) {
                port.postMessage({ action: "scene", enabled: false });
            }
        }
    }
}

async function handle_panel(action: PanelAction): Promise<SlotBook | void> {
    if (action.action === "state") {
        return;
    }

    if (action.action === "stop") {
        const already_stopping = stopping !== null;

        await stop(BUTTON_STOP_MESSAGE, false, false, "emergency");

        if (already_stopping) {
            log(BUTTON_STOP_MESSAGE);
        }

        return;
    }

    if (action.action === "disconnect") {
        await direct_stop("[연결 해제]를 눌러 사냥을 멈췄어요.", "입력 연결을 해제했어요.");
        return;
    }

    if (hunt) {
        throw new InputBlocked("턴사냥 중에는 다른 입력을 사용할 수 없습니다.");
    }

    if (action.action === "hunt" && testing) {
        throw new InputBlocked("입력 시험이 끝난 뒤 시작해 주세요.");
    }

    if (reloading || busy || stopping || launching || checking_hunt || applying_profile
        || changing_video) {
        throw new InputBlocked("앞선 작업이 끝날 때까지 기다려 주세요.");
    }

    if (action.action === "video_side") {
        if (action.side !== "left" && action.side !== "right") {
            throw new InputBlocked("게임 화면 선택을 확인해 주세요.");
        }

        if (!capturing || video_count < 2) {
            throw new InputBlocked("게임 화면이 두 개 이상일 때 고를 수 있어요.");
        }

        if (attached_id !== null || video_locked || testing
            || slot_scan || image_crop || guard.state === "running") {
            throw new InputBlocked("입력 연결을 해제한 뒤 화면을 바꿔 주세요.");
        }

        if (action.side === video_side) {
            return;
        }

        const id = session;
        const op = operation;
        changing_video = true;

        try {
            await chrome.storage.local.set({ video_side: action.side });

            if (id !== session || op !== operation || !capturing
                || video_locked || attached_id !== null) {
                throw new InputBlocked(BLOCK.cancelled);
            }

            video_side = action.side;
            video_revision++;
            applied_inspection = inspect_sequence;
            reading = null;
            reading_history.length = 0;
            snapshot = null;
            stream_watch.reset();
            source_stalled = false;
            capture_recovery_at = 0;

            const selected = await game_port.inspect();

            if (selected.video && video_count >= 2) {
                video_message = "";
                reason = video_side === "left"
                    ? "왼쪽 게임 화면을 선택했어요."
                    : "오른쪽 게임 화면을 선택했어요.";
            } else {
                video_message = VIDEO_MISSING;
            }

            last_monitor_at = 0;
        } finally {
            changing_video = false;
        }

        return;
    }

    if (action.action === "hunt") {
        const token = guard.token;
        const revision = emergency_revision;
        const connection = session;
        const op = operation;

        guard.assert_current(token);

        if (image_crop) {
            throw new InputBlocked("이미지 등록이 끝난 뒤 시작해 주세요.");
        }

        checking_hunt = true;

        try {
            try {
                await check_license();
            } catch {
                throw new LicenseRequired("인증 정보를 확인하지 못했어요.");
            }

            // 서버 응답을 기다리는 동안 정지하거나 다시 연결했으면 취소한다.
            if (revision !== emergency_revision || op !== operation
                || connection !== session || stopping || launching) {
                throw new InputBlocked(BLOCK.cancelled);
            }

            guard.assert_current(token);

            const error = run_error();

            if (error) {
                throw new LicenseRequired(error);
            }

            start_hunt(action.settings);
        } finally {
            checking_hunt = false;
        }

        return;
    }

    const op = ++operation;
    busy = true;

    const cancelled = new Promise<void>((_, reject) => {
        pending_cancel = () => reject(new InputBlocked(BLOCK.cancelled));
    });

    async function execute(): Promise<SlotBook | void> {
        if (action.action === "start") {
            await start(action.emulate === true);
            return;
        }

        const token = guard.token;
        guard.assert_current(token);
        reason = "";

        switch (action.action) {
            case "ats_setup":
                if (action.confirmed !== true) throw new InputBlocked("설정 변경 확인이 필요합니다.");
                return prepare_ats(token);
            case "read_slots":
                return read_slot_book(token);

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
    }

    try {
        return await Promise.race([execute(), cancelled]);
    } finally {
        if (operation === op) {
            pending_cancel = null;
            busy = false;
        }
    }
}

async function monitor(): Promise<void> {
    if (!capturing || monitor_busy || changing_video) {
        return;
    }

    const current_session = session;
    monitor_busy = true;

    try {
        const value = await game_port.inspect();

        if (current_session !== session || !capturing) {
            return;
        }

        if (value.disconnected || value !== snapshot) {
            return;
        }

        const layout = get_layout(value);

        await with_timeout(
            screen_message({
                action: "layout",
                session: current_session,
                layout
            }),
            clock,
            STOP_MS,
            "화면 받기 창이 응답하지 않습니다."
        );

        if (current_session !== session || !capturing) {
            return;
        }

        if (guard.state === "running" && !busy && !hunt && value === snapshot) {
            reason = guard.reason(
                get_facts(value),
                Date.now(),
                "key"
            ) ?? "";
        }
    } catch (error) {
        // 선택한 화면을 잃은 경우는 inspect에서 이미 멈췄다. 화면 받기는 끊지 않는다.
        if (error instanceof InputBlocked && (error.message === BLOCK.cancelled
            || error.message === VIDEO_LOST
            || error.message === VIDEO_FOCUS_LOST)) {
            return;
        }

        if (current_session === session && capturing) {
            if (error instanceof TimeoutError
                && error.message === PAGE_TIMEOUT_MESSAGE) {
                // inspect에서 최신 요청의 시간 초과를 처리한다.
                return;
            }

            void stop(error instanceof TimeoutError
                ? error.message
                : "게임 탭을 확인할 수 없어 멈췄습니다.", true, true);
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

    // 캡처 종료 여부는 최신 페이지 확인이 끝난 뒤에만 결정한다.
    if (now < last_monitor_at || now - last_monitor_at >= 500) {
        last_monitor_at = now;
        void monitor();
    }
}

const OTHER_GAME_STOP = "다른 게임 탭에서 확장 아이콘을 눌러 사냥을 멈췄어요.";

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
            await direct_stop("게임이 아닌 탭에서 확장 아이콘을 눌러 사냥을 멈췄어요.",
                "퍼플온 리니지 클래식 게임 탭에서 눌러 주세요.", true);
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

        await direct_stop(OTHER_GAME_STOP, "화면을 준비하고 있습니다.", true);
        await ensure_offscreen();

        session++;
        const current_session = session;

        target_id = tab.id;
        capturing = true;
        video_revision++;
        video_identity = 0;
        video_count = 0;
        video_message = "";
        video_locked = false;
        video_multiple = false;
        focus_ready = false;
        stats = empty_stats();
        snapshot = null;
        stream_watch.reset();
        source_stalled = false;
        capture_recovery_at = 0;
        page_timeout_session = null;
        applied_inspection = inspect_sequence;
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
        if (hunt && stream_promise && tab.id !== target_id) {
            // 다른 탭의 캡처 권한을 받지 못해도 직접 정지한 이유를 남긴다.
            await stop(OTHER_GAME_STOP, true, true, "emergency");
        } else {
            await stop("화면을 받지 못했습니다. 게임 탭에서 다시 눌러 주세요.", true, true);
        }
    } finally {
        launching = false;
        await open_panel().catch(() => undefined);
    }
}

async function recover(): Promise<void> {
    guard.stop();

    const stored = await chrome.storage.local.get([
        "last_stats",
        "last_result",
        "video_side"
    ]);

    video_side = stored.video_side === "right" ? "right" : "left";

    if (stored.last_stats) {
        stats = stored.last_stats as FrameStats;
    }

    if (stored.last_result) {
        last_result = stored.last_result as TestResult;
    }

    const previous = await chrome.storage.session.get(["debugger_tab", "hunting"]);
    const id = previous.debugger_tab;

    // 사냥 중에 크롬이 확장 프로그램을 껐다 켜면 아무 말 없이 멈춘 것처럼 보인다.
    if (previous.hunting === true) {
        await chrome.storage.session.remove("hunting");

        const message = "크롬이 확장 프로그램을 다시 시작해서 사냥이 멈췄어요. ATS가 켜져 있는지 확인해 주세요. 화면 연결을 다시 해 주세요.";

        show_halt("auto", message);
        log(message);
        notify(stop_notice(message), `멈춤 · ${stop_why(message).title}`, true);
    }

    if (typeof id === "number") {
        await disable_focus(id);

        if (await detach_debugger(id)) {
            await chrome.storage.session.remove("debugger_tab");
        }

        if (emergency_revision === 0) {
            reason = "입력 연결을 정리했습니다. 확장 아이콘을 다시 눌러 주세요.";
            log(reason);
        }
    }

    if (await offscreen_exists()) {
        await screen_message({ action: "reset" }).catch(() => undefined);
    }
}

const ready = recover().catch(() => {
    guard.stop();

    if (emergency_revision === 0) {
        reason = "이전 상태를 복구하지 못했습니다. 확장 아이콘을 다시 눌러 주세요.";
        log(reason);
    }
}).finally(() => {
    recovering = false;
});

// 확장 다시 로드 때만 복원한다. 브라우저 시작이나 작업자 재기동에는 열지 않는다.
chrome.runtime.onStartup.addListener(() => { void chrome.storage.local.remove("pc_reload"); });
chrome.runtime.onInstalled.addListener(() => {
    void (async () => {
        const { pc_reload } = await chrome.storage.local.get("pc_reload");
        if (!pc_reload) return;
        await chrome.storage.local.remove("pc_reload");
        const notice = reload_notice(pc_reload, version, Date.now());
        if (!notice) return;
        await ready;
        const games = (await chrome.tabs.query({})).filter(tab => is_game_url(tab.url));
        const game = games.find(t => t.id === (pc_reload as { tab?: number }).tab)
            ?? games.find(t => t.active) ?? games[0];
        if (!capturing && !launching) {
            target_id = game?.id ?? null;
            if (game?.id) await chrome.tabs.update(game.id, { active: true }).catch(() => undefined);
            reason = notice + " · 게임 탭에서 두두 아이콘을 한 번 눌러 화면을 연결해 주세요.";
            log(reason);
        }
        await open_panel();
    })().catch(() => log("다시 불러온 창을 열지 못했어요."));
});

chrome.action.onClicked.addListener((tab) => {
    if (reloading) return;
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
        emergency_revision++;
        const already_stopping = stopping !== null;

        // 복구 완료나 앞선 정지 작업을 기다리지 않는다.
        void stop(EMERGENCY_MESSAGE, false, false, "emergency");

        if (already_stopping) {
            log(EMERGENCY_MESSAGE);
        }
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

        if (!hunt && !stopping) {
            void stop("조작 창이 닫혀 멈췄습니다.", false, false, "auto");
        }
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
            if (event.stats.frame_count >= stats.frame_count) {
                stats = event.stats;
            }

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
        const revision = emergency_revision;
        const received_token = guard.token;

        if (action.action !== "stop") {
            await ready;
        }

        try {
            if (action.action !== "stop" && action.action !== "state"
                && (revision !== emergency_revision
                    || received_token !== guard.token)) {
                throw new InputBlocked(BLOCK.cancelled);
            }

            if (action.action === "reload") {
                const state = panel_state();
                const error = reload_reason(state, launching || reloading);

                if (error) {
                    respond({ ok: false, state, error });
                } else {
                    // 검사와 시작 차단 사이에 비동기 작업을 두지 않는다.
                    reloading = true;
                    const tab = target_id;
                    try {
                        await with_timeout(stop("다시 불러오는 중입니다.", false, true), clock, 3000,
                            "연결 정리 시간 초과").catch(() => undefined);
                        if (hunt || checking_hunt) throw new InputBlocked("사냥 중입니다.");
                        await chrome.storage.local.set({ pc_reload: { at: Date.now(), version, tab } });
                        respond({ ok: true, state });
                        chrome.runtime.reload();
                    } catch (error) {
                        reloading = false;
                        throw error;
                    }
                }
                return;
            }

            let extra: ExtraReply | null;

            try {
                extra = await handle_service(action);
            } catch (error) {
                // 프로필·인증·기록 통신 오류로 실행 중인 사냥을 정지하지 않는다.
                const reply: PanelReply = {
                    ok: false,
                    state: panel_state(),
                    error: error instanceof Error
                        ? error.message : "요청을 처리하지 못했어요."
                };

                respond(reply);
                return;
            }

            const slot_book = extra === null
                ? await handle_panel(action)
                : undefined;

            const reply: PanelReply = {
                ok: true,
                state: panel_state(),
                ...extra
            };

            if (action.action === "read_slots" && slot_book) {
                guard.assert_current(received_token);
                reply.slot_book = slot_book;
            }

            respond(reply);
        } catch (error) {
            const message_text = error_text(error);

            const cancelled = error instanceof InputBlocked
                && error.message === BLOCK.cancelled;
            const obsolete = revision !== emergency_revision
                || (received_token !== guard.token
                    && action.action !== "start");

            if (!cancelled && !obsolete) {
                if (guard.state !== "stopped"
                    || (action.action === "start" && received_token === guard.token)) {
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
            }

            const reply: PanelReply = {
                ok: false,
                error: message_text,
                license_required: error instanceof LicenseRequired,
                state: panel_state()
            };

            respond(reply);
        }
    })();

    return true;
});

setInterval(check_health, 250);
