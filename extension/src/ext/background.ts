import { InputBlocked } from "../core/guard.ts";
import { InputArbiter } from "../core/input_arbiter.ts";
import { TimeoutError, with_timeout } from "../core/timeout.ts";
import { version } from "./panel_services.ts";
import {
    BUTTON_STOP_MESSAGE,
    clock,
    create_lane,
    DEBUGGER_TIMEOUT_MS,
    EMERGENCY_MESSAGE,
    is_game_url
} from "./lane.ts";
import type { Hub, Lane } from "./lane.ts";
import type { LaneId } from "./lane_id.ts";
import { own_sender, panel_lane, READER_PORT } from "./protocol.ts";
import type {
    PanelAction,
    PanelReply,
    ScreenAction,
    ScreenEvent,
    ScreenReply
} from "./protocol.ts";
import { reload_notice, reload_reason } from "./updates.ts";

type Log = (message: string) => void;

const OTHER_TAB_STOP = "다른 탭에서 확장 아이콘을 눌러 사냥을 멈췄어요.";

let panel_id: number | null = null;
let recovering = true;
let reloading = false;
let launching = false;
let open_panel_task: Promise<void> | null = null;
let offscreen_task: Promise<void> | null = null;

// 화면 받기는 탭 하나를 두 번호가 함께 쓴다.
let capture: { session: number; tab: number | null } | null = null;
const joined = new Set<LaneId>();

// 입력 연결도 탭마다 하나뿐이라 마지막 번호가 놓을 때만 끊는다.
const attached = new Set<LaneId>();
let debugger_queue: Promise<void> = Promise.resolve();

const notified = new Map<string, number>();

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

async function send_screen(message: ScreenAction): Promise<ScreenReply> {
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
            documentUrls: [url, chrome.runtime.getURL("screens.html")]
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

async function disable_focus(id: number, log: Log): Promise<void> {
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

async function detach_debugger(id: number, log: Log): Promise<boolean> {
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

function serial_debugger<T>(work: () => Promise<T>): Promise<T> {
    const task = debugger_queue.then(work);
    debugger_queue = task.then(() => undefined, () => undefined);
    return task;
}

function other_lane(lane: LaneId): Lane {
    return lane === 1 ? lanes[1] : lanes[0];
}

const hub: Hub = {
    arbiter: new InputArbiter((ms, action) => {
        const id = setTimeout(action, ms);
        return () => clearTimeout(id);
    }),

    get ready() {
        return ready;
    },

    other: other_lane,

    async screen(lane, message) {
        if (message.action === "reset") {
            return send_screen(message);
        }

        if (message.action === "start") {
            capture = {
                session: message.session,
                tab: lanes[lane - 1]!.target()
            };
            joined.clear();
            joined.add(lane);
            return send_screen(message);
        }

        // 이미 다른 연결로 바뀐 뒤의 늦은 요청은 새 연결을 건드리지 않는다.
        if (!capture || !joined.has(lane)) {
            if (message.action === "close") {
                return { ok: true };
            }

            throw new InputBlocked("화면 연결이 바뀌었습니다.");
        }

        const session = capture.session;

        if (message.action === "close") {
            joined.delete(lane);

            if (joined.size > 0) {
                return { ok: true };
            }

            capture = null;
        }

        return send_screen(message.action === "layout"
            || message.action === "testing"
            ? { ...message, session, lane }
            : { ...message, session });
    },

    captured: (tab_id) => capture !== null && capture.tab === tab_id
        && joined.size > 0,

    join: (lane) => {
        if (capture) {
            joined.add(lane);
        }
    },

    capture_session: () => capture?.session ?? 0,
    ensure_offscreen,

    attach: (lane, tab_id) => serial_debugger(async () => {
        if (attached.size === 0) {
            await chrome.storage.session.set({ debugger_tab: tab_id });

            try {
                await chrome.debugger.attach({ tabId: tab_id }, "1.3");
            } catch (error) {
                await chrome.storage.session.remove("debugger_tab");
                throw error;
            }
        }

        attached.add(lane);
    }),

    detach: (lane, tab_id, log) => serial_debugger(async () => {
        if (!attached.delete(lane) || attached.size > 0) {
            return;
        }

        await disable_focus(tab_id, log);

        if (await detach_debugger(tab_id, log) && !recovering) {
            await chrome.storage.session.remove("debugger_tab")
                .catch(() => undefined);
        }
    }),

    async notify(title, message, stay) {
        const now = Date.now();
        const key = `${title}\n${message}`;

        // 같은 일로 같은 알림을 겹쳐 띄우지 않는다.
        if (now - (notified.get(key) ?? -Infinity) < 1000) {
            return;
        }

        notified.set(key, now);

        for (const [old, at] of notified) {
            if (now - at > 60000) {
                notified.delete(old);
            }
        }

        await chrome.notifications.create({
            type: "basic",
            iconUrl: "icon.png",
            title,
            message,
            requireInteraction: stay
        });
    },

    attention: () => {
        if (panel_id !== null) {
            // 포커스를 옮기지 않고 작업 표시줄에만 주의를 요청한다.
            void chrome.windows.update(panel_id, {
                drawAttention: true
            }).catch(() => undefined);
        }
    },

    reloading: () => reloading,
    launching: () => launching,

    stop_all: () => {
        for (const lane of lanes) {
            lane.emergency(BUTTON_STOP_MESSAGE);
        }
    },

    async reload(lane, respond) {
        const own = lanes[lane - 1]!;
        const state = own.panel_state();
        const error = reload_reason(state, launching || reloading)
            || reload_reason(other_lane(lane).panel_state(), false);

        if (error) {
            respond({ ok: false, state, error });
            return;
        }

        // 검사와 시작 차단 사이에 비동기 작업을 두지 않는다.
        reloading = true;
        const tab = own.target();

        try {
            await with_timeout(
                Promise.all(lanes.map((item) => item.lane === 1 || item.capturing()
                    ? item.stop("다시 불러오는 중입니다.", false, true)
                    : undefined)),
                clock,
                3000,
                "연결 정리 시간 초과"
            ).catch(() => undefined);

            if (lanes.some((item) => item.hunting())) {
                throw new InputBlocked("사냥 중입니다.");
            }

            await chrome.storage.local.set({ pc_reload: { at: Date.now(), version, tab } });
            respond({ ok: true, state });
            chrome.runtime.reload();
        } catch (error) {
            reloading = false;
            throw error;
        }
    }
};

const lanes: [Lane, Lane] = [create_lane(1, hub), create_lane(2, hub)];

async function recover(): Promise<void> {
    const previous = await chrome.storage.session.get("debugger_tab");
    const id = previous.debugger_tab;

    if (typeof id === "number") {
        await disable_focus(id, lanes[0].log);

        if (await detach_debugger(id, lanes[0].log)) {
            await chrome.storage.session.remove("debugger_tab");
        }
    }

    await lanes[0].recover(typeof id === "number");
    await lanes[1].recover(false);

    if (await offscreen_exists()) {
        await send_screen({ action: "reset" }).catch(() => undefined);
    }
}

const ready: Promise<void> = recover().catch(() => {
    for (const lane of lanes) {
        lane.recover_failed();
    }
}).finally(() => {
    recovering = false;
});

async function activate(
    tab: chrome.tabs.Tab,
    stream: Promise<string> | null
): Promise<void> {
    const [first, second] = lanes;

    // 기다리는 동안 거절돼도 첫 번째 화면이 이유를 처리한다.
    stream?.catch(() => undefined);

    try {
        await ready;

        // 다른 탭으로 옮길 때는 두 화면을 모두 정리한 뒤 새로 받는다.
        if (second.capturing() && second.target() !== tab.id) {
            await second.stop(OTHER_TAB_STOP, second.hunting(), true);
        }

        await first.activate(tab, stream);

        if (first.capturing() && first.target() === tab.id) {
            await second.activate(tab, null);
        } else if (second.capturing()) {
            await second.stop("화면 받기가 끝나 멈췄습니다.", second.hunting(), true);
        }
    } finally {
        launching = false;
        await open_panel().catch(() => undefined);
    }
}

chrome.runtime.onConnect.addListener((port) => {
    if (port.name !== READER_PORT) {
        return;
    }

    const sender = port.sender;
    const lane = sender?.id === chrome.runtime.id && sender.frameId === 0
        && is_game_url(sender.url)
        ? lanes.find((item) => item.wants_reader(sender.tab?.id))
        : undefined;

    if (lane) {
        lane.connect_reader(port);
    } else {
        port.disconnect();
    }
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
        if (!lanes[0].capturing() && !launching) {
            if (game?.id) await chrome.tabs.update(game.id, { active: true }).catch(() => undefined);
            lanes[0].wait_connect(game?.id ?? null,
                notice + " · 게임 탭에서 두두 아이콘을 한 번 눌러 화면을 연결해 주세요.");
        }
        await open_panel();
    })().catch(() => lanes[0].log("다시 불러온 창을 열지 못했어요."));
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
        && !hub.captured(tab.id);

    const stream = should_capture
        ? chrome.tabCapture.getMediaStreamId({ targetTabId: tab.id })
        : null;

    void activate(tab, stream);
});

chrome.commands.onCommand.addListener((command) => {
    if (command === "stop-manager") {
        for (const lane of lanes) {
            lane.emergency(EMERGENCY_MESSAGE);
        }
    }
});

chrome.debugger.onDetach.addListener((source) => {
    if (source.tabId !== undefined) {
        // 크롬이 이미 끊었으므로 남은 번호가 다시 끊지 않게 한다.
        attached.clear();

        for (const lane of lanes) {
            lane.on_detach(source.tabId);
        }
    }
});

chrome.tabs.onUpdated.addListener((id, change) => {
    if (change.status === "loading" || change.url !== undefined) {
        for (const lane of lanes) {
            lane.on_tab(id, "게임 탭이 이동하거나 새로고침되어 멈췄습니다.");
        }
    }
});

chrome.tabs.onRemoved.addListener((id) => {
    for (const lane of lanes) {
        lane.on_tab(id, "게임 탭이 닫혀 멈췄습니다.");
    }
});

chrome.windows.onRemoved.addListener((id) => {
    if (id === panel_id) {
        panel_id = null;

        for (const lane of lanes) {
            lane.on_panel_closed();
        }
    }
});

chrome.runtime.onMessage.addListener((message, sender, respond) => {
    if (message?.to !== "background") {
        return false;
    }

    if (own_sender(sender, "offscreen.html")) {
        const event = message as ScreenEvent;

        if (!capture || event.session !== capture.session) {
            return false;
        }

        for (const lane of lanes) {
            if (joined.has(lane.lane)) {
                lane.on_screen(event);
            }
        }

        respond({ ok: true });
        return false;
    }

    if (own_sender(sender, "screens.html")) {
        if (message.action === "stop_all") {
            hub.stop_all();
        }

        return false;
    }

    const number = panel_lane(sender);

    if (number === null) {
        return false;
    }

    void lanes[number - 1]!.on_panel(
        message as PanelAction,
        respond as (reply: PanelReply) => void
    );

    return true;
});

setInterval(() => {
    for (const lane of lanes) {
        lane.check_health();
    }
}, 250);
