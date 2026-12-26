import { KEYS } from "../core/keys.ts";
import { PREVIEW_CHANNEL } from "./protocol.ts";
import type {
    PanelAction,
    PanelReply,
    PanelState
} from "./protocol.ts";

function element<T extends HTMLElement>(id: string): T {
    const value = document.getElementById(id);

    if (!value) {
        throw new Error("조작 창의 항목을 찾지 못했습니다.");
    }

    return value as T;
}

const start_button = element<HTMLButtonElement>("start");
const stop_button = element<HTMLButtonElement>("stop");
const focus_button = element<HTMLButtonElement>("focus");
const test_button = element<HTMLButtonElement>("test");
const click_button = element<HTMLButtonElement>("click");
const copy_button = element<HTMLButtonElement>("copy");
const danger = element<HTMLInputElement>("danger");
const emulate = element<HTMLInputElement>("emulate");
const threshold = element<HTMLInputElement>("threshold");
const x_input = element<HTMLInputElement>("x");
const y_input = element<HTMLInputElement>("y");
const preview = element<HTMLCanvasElement>("preview");
const preview_context = preview.getContext("2d");
const preview_channel = new BroadcastChannel(PREVIEW_CHANNEL);
const keys = element<HTMLDivElement>("keys");
const key_buttons = new Map<string, HTMLButtonElement>();

let current: PanelState | null = null;
let polling = false;
let pending = 0;
let request_number = 0;
let rendered_request = 0;
let last_log = "";
let last_preview_at = 0;

const state_labels = {
    waiting: "대기",
    running: "동작",
    stopped: "멈춤"
};

function text(id: string, value: string): void {
    element(id).textContent = value;
}

function clear_preview(): void {
    if (!preview_context) {
        return;
    }

    preview_context.fillStyle = "#101820";
    preview_context.fillRect(0, 0, preview.width, preview.height);
    preview_context.fillStyle = "#b6c6cf";
    preview_context.font = "14px sans-serif";
    preview_context.textAlign = "center";
    preview_context.fillText("게임 화면을 기다리고 있습니다", 160, 124);
    last_preview_at = 0;
}

function refresh_buttons(): void {
    const running = current?.state === "running";
    const disabled = !running || current?.busy === true || pending > 0;

    start_button.disabled = !current?.capturing
        || running
        || current.busy
        || pending > 0;

    stop_button.disabled = false;
    focus_button.disabled = disabled;
    test_button.disabled = disabled;
    click_button.disabled = disabled || !danger.checked;
    threshold.disabled = disabled;
    emulate.disabled = current?.busy === true || pending > 0;

    for (const key of KEYS) {
        const button = key_buttons.get(key.name);

        if (button) {
            button.disabled = disabled || (key.dangerous && !danger.checked);
        }
    }
}

function render(state: PanelState): void {
    const previous = current;
    current = state;

    if (previous?.session !== state.session || !state.capturing) {
        clear_preview();
    }

    if (previous?.state === "running" && state.state !== "running") {
        danger.checked = false;
        emulate.checked = false;
    }

    if (state.state === "running" && pending === 0) {
        emulate.checked = state.focus_emulation;
    }

    const status = element("status");
    status.dataset.state = state.state;

    status.textContent = state.testing
        ? "입력 시험 중"
        : state.capturing && !state.attached && state.state !== "running"
            ? "화면 수신 중 · 입력 멈춤"
            : state_labels[state.state];

    text("reason", state.reason || "입력할 수 있습니다.");
    text("fps", `${state.stats.fps.toFixed(1)}장`);
    text("gap", `${Math.round(state.stats.longest_gap_ms)}ms`);
    text("frames", String(state.stats.frame_count));

    text("size", state.stats.width > 0
        ? `${state.stats.width} × ${state.stats.height}`
        : "확인 중");

    text("visibility", state.snapshot?.visibility ?? "확인 중");

    text("document-focus", state.snapshot
        ? state.snapshot.document_focused ? "있음" : "없음"
        : "확인 중");

    text("video-focus", state.snapshot
        ? state.snapshot.video_focused ? "있음" : "없음"
        : "확인 중");

    text("capture", state.capturing ? "받는 중" : "꺼짐");
    text("debugger", state.attached ? "연결됨" : "해제됨");

    const result = state.result;

    if (result) {
        const average = result.average_ms === null
            ? "측정 안 됨"
            : `${result.average_ms}ms`;

        const longest = result.longest_ms === null
            ? "측정 안 됨"
            : `${result.longest_ms}ms`;

        text("result", [
            result.cancelled ? "시험 중단" : "최근 시험",
            `변화 ${result.success}/${result.total}회`,
            `누락 ${result.missed}회`,
            `평균 ${average}`,
            `최장 ${longest}`
        ].join(" · "));
    } else {
        text("result", "아직 시험 기록이 없습니다.");
    }

    const lines = state.logs.map((entry) => {
        const time = new Date(entry.at).toLocaleTimeString("ko-KR", {
            hour12: false
        });

        return `${time}  ${entry.message}`;
    }).join("\n");

    if (lines !== last_log) {
        last_log = lines;
        const log_box = element("logs");
        log_box.textContent = lines || "기록이 없습니다.";
        log_box.scrollTop = log_box.scrollHeight;
    }

    refresh_buttons();
}

async function request(action: PanelAction): Promise<void> {
    const number = ++request_number;
    const interactive = action.action !== "state";
    const stopping = action.action === "stop";

    if (interactive) {
        pending++;
        text("notice", "");

        if (stopping) {
            danger.checked = false;
            emulate.checked = false;
        }

        refresh_buttons();
    }

    try {
        const reply = await chrome.runtime.sendMessage({
            to: "background",
            ...action
        }) as PanelReply | undefined;

        if (!reply?.state) {
            throw new Error("상태를 받지 못했습니다.");
        }

        if (number >= rendered_request) {
            rendered_request = number;
            render(reply.state);
        }

        if (!reply.ok && interactive) {
            text("notice", reply.error ?? "요청에 실패했습니다.");
        }
    } catch {
        text("reason", "확장 연결을 확인하고 게임 탭에서 아이콘을 다시 눌러 주세요.");
    } finally {
        if (interactive) {
            pending--;
            refresh_buttons();
        }
    }
}

async function poll(): Promise<void> {
    if (polling) {
        return;
    }

    polling = true;

    try {
        await request({ action: "state" });

        if (last_preview_at > 0 && Date.now() - last_preview_at > 2500) {
            clear_preview();
        }
    } finally {
        polling = false;
    }
}

for (const key of KEYS) {
    const button = document.createElement("button");
    button.type = "button";
    button.textContent = key.name;
    button.disabled = true;

    if (key.dangerous) {
        button.className = "danger-key";
        button.title = "물건·마법·ATS가 쓰일 수 있습니다.";
    }

    button.addEventListener("click", () => {
        void request({
            action: "key",
            name: key.name,
            dangerous: danger.checked
        });
    });

    keys.append(button);
    key_buttons.set(key.name, button);
}

start_button.addEventListener("click", () => {
    void request({
        action: "start",
        emulate: emulate.checked
    });
});

stop_button.addEventListener("click", () => {
    void request({ action: "stop" });
});

focus_button.addEventListener("click", () => {
    void request({ action: "focus" });
});

test_button.addEventListener("click", () => {
    if (!threshold.checkValidity() || !Number.isFinite(threshold.valueAsNumber)) {
        text("notice", "변화 기준은 0부터 255까지 입력해 주세요.");
        return;
    }

    void request({
        action: "test",
        threshold: threshold.valueAsNumber
    });
});

danger.checked = false;
emulate.checked = false;

danger.addEventListener("change", refresh_buttons);

emulate.addEventListener("change", () => {
    if (current?.state === "running") {
        void request({
            action: "emulate",
            enabled: emulate.checked
        });
    }
});

click_button.addEventListener("click", () => {
    const x = x_input.valueAsNumber;
    const y = y_input.valueAsNumber;

    if (!danger.checked
        || !Number.isFinite(x)
        || !Number.isFinite(y)
        || x < 0
        || x >= 100
        || y < 0
        || y >= 100) {
        text("notice", "좌표는 0% 이상 100% 미만으로 입력해 주세요.");
        return;
    }

    void request({
        action: "click",
        ratio: { x: x / 100, y: y / 100 },
        dangerous: true
    });
});

copy_button.addEventListener("click", async () => {
    if (!current) {
        return;
    }

    const report = {
        version: chrome.runtime.getManifest().version,
        copied_at: new Date().toISOString(),
        state: current.state,
        capturing: current.capturing,
        attached: current.attached,
        focus_emulation: current.focus_emulation,
        reason: current.reason,
        stats: current.stats,
        snapshot: current.snapshot,
        result: current.result,
        logs: current.logs
    };

    try {
        await navigator.clipboard.writeText(JSON.stringify(report, null, 4));
        text("notice", "화면 그림을 뺀 기록을 복사했습니다.");
    } catch {
        text("notice", "복사하지 못했습니다. 조작 창을 앞에 두고 다시 눌러 주세요.");
    }
});

preview_channel.onmessage = (event: MessageEvent) => {
    const data = event.data;

    if (data?.clear) {
        clear_preview();
        return;
    }

    const bitmap = data?.bitmap;

    if (!(bitmap instanceof ImageBitmap)) {
        return;
    }

    try {
        if (current !== null && data.session === current.session && current.capturing) {
            preview_context?.drawImage(bitmap, 0, 0, 320, 240);
            last_preview_at = Date.now();
        }
    } finally {
        bitmap.close();
    }
};

window.addEventListener("pagehide", () => {
    preview_channel.close();
    danger.checked = false;
});

clear_preview();
refresh_buttons();
void poll();
setInterval(() => void poll(), 500);
