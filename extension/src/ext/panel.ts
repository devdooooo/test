import { install_dashboard } from "./split_view.ts";
import { install_updates, reload_reason } from "./updates.ts";
import { KEYS } from "../core/keys.ts";
import { halt_beeps } from "../core/halt_sound.ts";
import { ATS_TITLE } from "../core/ats_off.ts";
import { stop_why } from "../core/stop_why.ts";
import type { SoundState } from "../core/halt_sound.ts";
import { place_label } from "../core/place.ts";
import type { Amount } from "../core/font.ts";
import type { ReadingReport } from "../core/reader.ts";
import type { SlotValue } from "../core/slots.ts";
import { lane_key, ONE_SCREEN, page_lane, TWO_SCREENS } from "./lane_id.ts";
import { PREVIEW_CHANNEL } from "./protocol.ts";
import { install_settings_view } from "./settings_view.ts";
import { install_profiles } from "./profile_view.ts";

import {
    install_license,
    open_license,
    render_license
} from "./license_view.ts";
import { install_reports } from "./report_view.ts";
import { IMAGE_ENTRIES, install_images } from "./images_view.ts";
import { card, failed, hint, notice, send } from "./ui.ts";
import { settings_idle } from "./settings_store.ts";
import { PRODUCT_NAMES, is_product } from "../core/turn_settings.ts";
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

const video_selector = element("video-selector");
const video_left = element<HTMLButtonElement>("video-left");
const video_right = element<HTMLButtonElement>("video-right");
const video_message = element("video-message");
const start_button = element<HTMLButtonElement>("start");
const stop_button = element<HTMLButtonElement>("stop");
const disconnect_button = element<HTMLButtonElement>("disconnect");
let state_unknown = true;
const focus_button = element<HTMLButtonElement>("focus");
const test_button = element<HTMLButtonElement>("test");
const click_button = element<HTMLButtonElement>("click");
const copy_button = element<HTMLButtonElement>("copy");
const danger = element<HTMLInputElement>("danger");
const emulate = element<HTMLInputElement>("emulate");
const sound_enabled = element<HTMLInputElement>("sound-enabled");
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

let audio_context: AudioContext | null = null;
let sound_state: SoundState = "blocked";
let sound_count = 0;
let sound_revision = 0;
let sound_setting_revision = 0;
let last_halt_at: number | null | undefined;
const active_tones = new Set<OscillatorNode>();

const state_labels = {
    waiting: "대기",
    running: "연결됨",
    stopped: "멈춤"
};

function text(id: string, value: string): void {
    if (id === "notice") {
        notice(value);
        return;
    }

    element(id).textContent = value;
}

// 두 화면 창에서는 바깥 창이 두 로그를 모아서 보여 준다.
const split = window.parent !== window;
let last_product = "";
let last_side = "";

if (split) {
    document.body.classList.add("split");
    document.body.classList.toggle("lane-two", page_lane === 2);
    document.querySelector(".brand h1")!.textContent = `${page_lane}번 화면`;
    text("lane-log-title", `${page_lane}번 화면 로그`);
}

// 화면을 받기 전이라고 옛 한 화면 모양을 보이지 않는다. 마지막에 쓴 모양으로 연다.
if (!split && localStorage.getItem(TWO_SCREENS) !== null
    && sessionStorage.getItem(ONE_SCREEN) === null) {
    location.replace("screens.html");
}

element("two-screens").addEventListener("click", () => {
    sessionStorage.removeItem(ONE_SCREEN);
    location.replace("screens.html");
});

// 게임이 둘이 되면 나란히 보는 창으로 바꾼다. 쓰던 입력은 모두 저장돼 있다.
function show_screens(state: PanelState): void {
    const two = !split && state.capturing && state.video_count >= 2;

    element("two-screens").style.display = two ? "block" : "none";

    if (two && pending === 0 && sessionStorage.getItem(ONE_SCREEN) === null) {
        location.replace("screens.html");
    }
}

// 시험판은 몇 번째 시험인지까지 보여 준다.
const shown_version = chrome.runtime.getManifest().version_name ?? chrome.runtime.getManifest().version;
text("version", `v${shown_version}`);

let shortcut_request = 0;

async function refresh_shortcut(): Promise<void> {
    const number = ++shortcut_request;
    const line = element("shortcut");

    try {
        const commands = await chrome.commands.getAll();

        if (number !== shortcut_request) {
            return;
        }

        const shortcut = commands.find(
            (command) => command.name === "stop-manager"
        )?.shortcut?.trim();

        line.dataset.warning = String(!shortcut);
        line.textContent = shortcut
            ? `긴급 정지 ${shortcut}`
            : "긴급 정지 단축키가 없습니다. chrome://extensions/shortcuts에서 정해 주세요.";
    } catch {
        if (number === shortcut_request) {
            line.dataset.warning = "true";
            line.textContent = "긴급 정지 단축키를 확인하지 못했습니다.";
        }
    }
}

window.addEventListener("focus", () => void refresh_shortcut());
void refresh_shortcut();

function set_sound_state(value: SoundState): void {
    sound_state = value;
    element("halt").dataset.sound = value;
}

function stop_tones(): void {
    for (const tone of active_tones) {
        try {
            tone.stop();
        } catch {
            // 재생이 이미 끝난 음이다.
        }
    }

    active_tones.clear();
}

function prepare_audio(): void {
    if (!sound_enabled.checked) {
        set_sound_state("off");
        return;
    }

    try {
        if (!audio_context || audio_context.state === "closed") {
            audio_context = new AudioContext();
        }

        const context = audio_context;
        const revision = sound_revision;

        if (context.state === "running") {
            set_sound_state("ok");
            return;
        }

        set_sound_state("blocked");

        void context.resume().then(() => {
            if (revision === sound_revision
                && context === audio_context
                && sound_enabled.checked) {
                set_sound_state(context.state === "running"
                    ? "ok" : "blocked");
            }
        }).catch(() => {
            if (revision === sound_revision && sound_enabled.checked) {
                set_sound_state("blocked");
            }
        });
    } catch {
        set_sound_state("blocked");
    }
}

// 사용자 동작 안에서 직접 AudioContext를 만들거나 재개한다.
document.addEventListener("click", (event) => {
    if (event.target instanceof Element
        && event.target.closest("button")) {
        prepare_audio();
    }
}, true);

const sound_ready = (async () => {
    const revision = sound_setting_revision;

    try {
        const stored = await chrome.storage.local.get("halt_sound_enabled");

        if (revision !== sound_setting_revision) {
            return;
        }

        sound_enabled.checked = stored.halt_sound_enabled !== false;
        sound_enabled.dispatchEvent(new Event("sound-loaded"));
    } catch {
        // 저장값을 읽지 못하면 기본값인 켬을 유지한다.
    }

    if (revision === sound_setting_revision) {
        set_sound_state(!sound_enabled.checked ? "off"
            : (audio_context as AudioContext | null)?.state === "running" ? "ok" : "blocked");
    }
})();

sound_enabled.addEventListener("change", () => {
    sound_setting_revision++;
    sound_revision++;

    if (sound_enabled.checked) {
        prepare_audio();
    } else {
        stop_tones();
        set_sound_state("off");
    }

    void chrome.storage.local.set({
        halt_sound_enabled: sound_enabled.checked
    }).catch(() => {
        text("notice", "소리 설정을 저장하지 못했습니다.");
    });
});

function play_halt_sound(beeps: 1 | 3): void {
    const context = audio_context;

    if (!sound_enabled.checked) {
        set_sound_state("off");
        return;
    }

    if (!context || context.state !== "running") {
        set_sound_state("blocked");
        return;
    }

    try {
        stop_tones();

        const start = context.currentTime + 0.02;

        for (let index = 0; index < beeps; index++) {
            const tone = context.createOscillator();
            const volume = context.createGain();
            const at = start + index * 0.32;

            tone.type = "sine";
            tone.frequency.setValueAtTime(880, at);

            // 시작과 끝에서 음량을 완만하게 바꿔 클릭음을 줄인다.
            volume.gain.setValueAtTime(0, at);
            volume.gain.linearRampToValueAtTime(0.2, at + 0.012);
            volume.gain.setValueAtTime(0.2, at + 0.15);
            volume.gain.linearRampToValueAtTime(0, at + 0.21);

            tone.connect(volume);
            volume.connect(context.destination);

            active_tones.add(tone);

            tone.onended = () => {
                active_tones.delete(tone);
                tone.disconnect();
                volume.disconnect();
            };

            tone.start(at);
            tone.stop(at + 0.22);
        }

        // 재생 예약 성공 여부다. 기기의 실제 음량은 확인할 수 없다.
        set_sound_state("ok");
    } catch {
        stop_tones();
        set_sound_state("blocked");
    }
}

function update_halt_sound(halt: PanelState["halt"]): void {
    const previous = last_halt_at;

    if (previous === undefined) {
        last_halt_at = halt?.at ?? null;
        return;
    }

    if (!halt || (previous !== null && halt.at <= previous)) {
        return;
    }

    // 설정 조회나 재생보다 먼저 처리한 시각을 기록한다.
    last_halt_at = halt.at;
    const revision = ++sound_revision;

    void sound_ready.then(() => {
        if (revision !== sound_revision
            || current?.halt?.at !== halt.at
            || current.state === "running") {
            return;
        }

        const beeps = halt_beeps(previous, halt, sound_enabled.checked);

        if (beeps === 0) {
            set_sound_state(sound_enabled.checked ? "blocked" : "off");
            return;
        }

        // 한 정지에 대한 경고음 묶음의 재생 시도 횟수다.
        // 자동 정지의 세 음도 한 번으로 센다.
        sound_count++;
        element("halt").dataset.soundCount = String(sound_count);
        element("halt").dataset.soundBeeps = String(beeps);

        play_halt_sound(beeps);
    });
}

element("halt").dataset.soundCount = "0";
element("halt").dataset.soundBeeps = "0";
set_sound_state("blocked");

const slot_labels = Array.from({ length: 8 }, (_, i) => {
    const row = document.createElement("div");
    const key = document.createElement("dt");
    const value = document.createElement("dd");
    key.textContent = `F${i + 5}`;
    value.textContent = "못 읽음";
    row.append(key, value);
    element("read-slots").append(row);
    return value;
});

function amount_text(amount: Amount | null, bar: number | null): string {
    const number = amount ? `${amount.current}/${amount.maximum}` : "못 읽음";
    return `${number} · 막대 ${bar === null ? "못 읽음" : `${bar}%`}`;
}

function slot_text(value: SlotValue): string {
    return value === "empty" ? "빈 칸"
        : value === "none" ? "숫자 없음"
        : value === null ? "못 읽음" : String(value);
}

function source_label(value: ReadingReport): string {
    return value.source === "video" ? "원본 영상" : "탭 화면";
}

function render_reading(value: ReadingReport | null): void {
    text("reading-warning", value?.source === "tab" ? value.warning : "");
    text("read-source", value
        ? `${source_label(value)} · ${value.width}×${value.height}`
        : "못 읽음");
    text("read-hp", amount_text(value?.hp ?? null, value?.hp_bar ?? null));
    text("read-mp", amount_text(value?.mp ?? null, value?.mp_bar ?? null));
    text("read-place", value?.place ? place_label(value.place) : "못 읽음");
    text("read-tab", value?.tab ? `F${value.tab}` : "못 읽음");

    for (let i = 0; i < slot_labels.length; i++) {
        slot_labels[i]!.textContent = slot_text(value?.slots[i] ?? null);
    }

    text("read-time", value && value.game_height > 0
        ? `읽는 시간 · 평균 ${value.average_ms.toFixed(1)}ms`
            + ` · 최대 ${value.maximum_ms.toFixed(1)}ms`
        : "읽는 시간 · 못 읽음");
}

function reading_line(value: ReadingReport): string {
    const slots = value.slots.map((v, i) =>
        `F${i + 5}=${slot_text(v)}`).join(" ");

    return [
        new Date(value.at).toISOString(),
        source_label(value),
        `HP ${amount_text(value.hp, value.hp_bar)}`,
        `MP ${amount_text(value.mp, value.mp_bar)}`,
        value.place ? place_label(value.place) : "못 읽음",
        value.tab ? `탭 F${value.tab}` : "탭 못 읽음",
        slots,
        `${value.width}×${value.height}`,
        `게임 높이 ${value.game_height}`,
        `평균 ${value.average_ms}ms`,
        `최대 ${value.maximum_ms}ms`,
        value.warning
    ].filter(Boolean).join(" | ");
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

let switching = false;

function install_pages(): void {
    install_product();
    const tabs = document.querySelectorAll<HTMLButtonElement>("#tabs button");
    const pages = document.querySelectorAll<HTMLElement>("main > .page");

    function select_page(id: string): void {
        for (const page of pages) {
            page.hidden = page.id !== id;
        }

        for (const tab of tabs) {
            const selected = tab.dataset.page === id;

            tab.setAttribute("aria-selected", String(selected));
            tab.setAttribute("aria-current", selected ? "page" : "false");
        }

        try {
            localStorage.setItem(lane_key("last-page", page_lane), id);
        } catch {
            // 화면 전환에는 저장 권한이 필요하지 않다.
        }
    }

    for (const tab of tabs) {
        tab.addEventListener("click", () => select_page(tab.dataset.page!));
    }

    let saved = split ? "settings" : "home";

    try {
        saved = localStorage.getItem(lane_key("last-page", page_lane)) ?? saved;
    } catch {
        // 처음에는 홈을 연다.
    }

    select_page([...pages].some((page) => page.id === saved) ? saved : "home");

    const home = element("home-cards");
    const guide = card(home, "사용 순서");

    guide.body.append(hint(
        "1. 퍼플온 리니지 클래식 게임 탭에서 확장 아이콘을 눌러요.\n"
        + "2. [연결]을 누르고 단축키 탭에서 기능마다 탭과 키를 정해요.\n"
        + "3. 축순 기억 목록 첫 줄에 사냥터를 저장해요.\n"
        + "4. 사냥 설정을 확인하고 [▶ 사냥 시작]을 눌러요. ATS 매니저의 소울·힐과 화살 확인은 단축키를 정한 뒤 사냥 설정에서 켜요.\n"
        + "5. 사냥 중에도 사냥 설정에서 바로 바꿀 수 있어요.\n"
        + "6. 멈출 때는 [■ 긴급 정지] 또는 긴급 정지 단축키를 눌러요.\n\n"
        + "턴사냥 순서\nMP 회복 → 축순 이동 → 입장 → ATS 사냥 → 여관 귀환 → 반복\n\n"
        + "ATS 매니저 순서\n말하는 두루마리로 오렌 → 회복과 구매 → 축순 이동 → 입장 → ATS 사냥 → 오렌 귀환 → 반복\n"
        + "위험할 때는 귀환 주문서를 먼저 써요."
    ));

    install_profiles(home, () => current?.hunting === true);
    install_license(home);

    const tools = card(home, "도구", false,
        "화면 읽기 · 입력 시험 · 직접 입력 · 게임 화면");

    tools.box.id = "tools";
    tools.body.append(element("tool-source"));

    install_reports();

    install_images(IMAGE_ENTRIES);

    text("current-version", `현재 버전 v${shown_version}`);


}

install_pages();

const refresh_hunt = install_settings_view(request, refresh_buttons);
const dashboard = split ? install_dashboard() : null;

function refresh_buttons(): void {
    const activity = refresh_hunt(current, pending);

    const running = current?.state === "running";
    const disabled = !running || current?.busy === true || pending > 0;
    const working = Boolean(
        current?.hunting || current?.testing || current?.busy
        || pending > 0 || activity.starting || activity.scanning
        || activity.setting_up
    );

    start_button.textContent = running ? "연결됨" : "연결";
    disconnect_button.hidden = !running || working || state_unknown;
    disconnect_button.disabled = disconnect_button.hidden;

    const multiple = current?.capturing === true
        && current.video_count >= 2;
    const selection_disabled = !multiple || running
        || current?.attached === true
        || current?.testing === true
        || current?.hunting === true
        || current?.busy === true
        || pending > 0;

    video_selector.hidden = !multiple;

    for (const [button, side] of [
        [video_left, "left"],
        [video_right, "right"]
    ] as const) {
        const selected = current?.video_side === side;

        button.disabled = selection_disabled;
        button.setAttribute("aria-pressed", String(selected));
        button.classList.toggle("primary", selected);
        button.title = running
            ? "[연결 해제]를 누른 뒤 화면을 바꿀 수 있어요."
            : "";
    }

    video_message.textContent = current?.video_message ?? "";
    video_message.hidden = !current?.capturing || !current.video_message;

    start_button.disabled = running || !current?.capturing
        || current.busy || pending > 0 || activity.starting || activity.scanning;

    const reason = reload_reason(current, pending > 0);
    element<HTMLButtonElement>("reload-extension").disabled = Boolean(reason);
    text("reload-info", reason);
    stop_button.disabled = current !== null && !state_unknown && !working;
    focus_button.disabled = disabled;
    test_button.disabled = disabled;
    click_button.disabled = disabled || !danger.checked;
    threshold.disabled = disabled;
    emulate.disabled = current?.busy === true || pending > 0;

    for (const key of KEYS.filter((item) => item.name !== "Escape")) {
        const button = key_buttons.get(key.name);

        if (button) {
            button.disabled = disabled || (key.dangerous && !danger.checked);
        }
    }
}

function hunt_name(state: PanelState): string {
    return state.product === "ats" ? "ATS 사냥" : "턴사냥";
}

function render_product(state: PanelState): void {
    const name = PRODUCT_NAMES[state.product];
    const locked = state.busy || state.testing || switching;

    document.body.dataset.product = state.product;
    text("brand-title", `두두 ${name}`);
    text("brand-name", state.product === "ats" ? "요정 ATS 사냥" : "ATS 턴사냥");

    for (const control of document.querySelectorAll<HTMLButtonElement>("#product button")) {
        control.setAttribute("aria-pressed", String(control.value === state.product));
        control.disabled = locked;
    }
}

function install_product(): void {
    for (const control of document.querySelectorAll<HTMLButtonElement>("#product button")) {
        control.addEventListener("click", () => {
            const product = control.value;

            if (switching || !is_product(product) || product === current?.product) {
                return;
            }

            switching = true;
            render_product(current!);

            // 저장 중인 설정이 다른 프로그램으로 넘어가지 않게 먼저 기다린다.
            void settings_idle().then(() => send({ action: "product", product })).then((reply) => {
                switching = false;
                render(reply.state);
                notice(reply.message ?? "프로그램을 바꿨어요");
                return send({ action: "license", op: "check" });
            }).then((reply) => render(reply.state)).catch(failed).finally(() => {
                switching = false;

                if (current) {
                    render_product(current);
                }
            });
        });
    }
}

function render_halt(state: PanelState): void {
    const box = element("halt");
    const halt = state.halt;

    if (!halt || state.state === "running") {
        box.hidden = true;
        return;
    }

    const title = halt.ats_off ? ATS_TITLE
        : halt.completed ? `${hunt_name(state)} 완료`
        : halt.kind === "emergency" ? "긴급 정지됨" : "자동으로 멈춤";

    box.dataset.completed = String(halt.completed === true);

    const guide = state.capturing
        ? "다시 하려면 [연결]을 눌러 주세요."
        : "퍼플온 탭에서 확장 아이콘을 다시 눌러 주세요.";

    const date = new Date(halt.at);
    const time = [
        date.getHours(),
        date.getMinutes(),
        date.getSeconds()
    ].map((value) => String(value).padStart(2, "0")).join(":");

    // 같은 정지 상태를 주기적으로 다시 읽을 때 알림을 반복하지 않는다.
    if (box.hidden
        || box.dataset.at !== String(halt.at)
        || box.dataset.kind !== halt.kind
        || element("halt-reason").textContent !== halt.reason
        || element("halt-guide").textContent !== guide) {
        if (split) box.setAttribute("aria-expanded", "false");
        box.dataset.at = String(halt.at);
        box.dataset.kind = halt.kind;
        text("halt-title", title);
        text("halt-reason", halt.reason);
        const why = halt.kind === "auto" && !halt.completed ? stop_why(halt.reason) : null;
        text("halt-why", why ? `원인: ${why.title}\n할 일: ${why.todo}` : "");
        element("halt-why").hidden = why === null;
        text("halt-time", time);
        element<HTMLTimeElement>("halt-time").dateTime = date.toISOString();
        text("halt-guide", guide);
        box.hidden = false;
    }
}

function render(state: PanelState): void {
    const previous = current;
    current = state;
    show_screens(state);
    render_product(state);
    render_license(state);
    render_halt(state);
    update_halt_sound(state.halt);

    if (previous?.session !== state.session || !state.capturing
        || previous?.video_side !== state.video_side) {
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

    status.textContent = state.hunting
        ? `${hunt_name(state)} 중`
        : state.testing
            ? "입력 시험 중"
            : state.capturing && !state.attached && state.state !== "running"
                ? "화면 연결됨 · 입력 멈춤"
                : state_labels[state.state];

    text("reason", state.hunting
        ? state.hunt_status
        : page_lane === 2 && state.video_count < 2 && !state.halt
            ? "퍼플온에서 게임을 하나 더 켜면 여기서 따로 사냥할 수 있어요."
            : state.reason || "연결됨. 직접 입력과 입력 시험을 사용할 수 있습니다.");
    render_reading(state.reading ?? null);

    // 영상은 있는데 못 읽으면 크기를 보여서 원인을 알 수 있게 한다.
    if (!state.reading && state.snapshot) {
        const { width, height } = state.snapshot.source;
        text("read-source", `못 읽음 · 영상 ${width}×${height}`);
    }

    const reading = state.reading;

    function vital(
        amount: Amount | null | undefined,
        bar: number | null | undefined
    ): string {
        if (amount && amount.maximum > 0) {
            return `${Math.round(amount.current * 100 / amount.maximum)}%`;
        }

        return bar == null ? "—" : `${bar}%`;
    }

    text("vitals",
        `HP ${vital(reading?.hp, reading?.hp_bar)} · MP ${vital(reading?.mp, reading?.mp_bar)}`
    );

    dashboard?.(state, vital(reading?.hp, reading?.hp_bar), vital(reading?.mp, reading?.mp_bar));

    text("fps", `${state.stats.fps.toFixed(1)}장`);
    text("gap", `${Math.round(state.stats.longest_gap_ms)}ms`);
    text("frames", String(state.stats.frame_count));

    const stream = state.stream;
    const stream_label = !state.capturing ? "꺼짐"
        : stream?.live ? "정상"
        : stream?.state === "paused" || stream?.state === "stalled"
            ? "화면 멈춤"
            : "확인 중";

    const stream_gap = stream && stream.last_change_at !== null
        ? `최장 약 ${Math.round(stream.longest_gap_ms)}ms`
        : "최장 간격 미확인";

    text("stream", `${stream_label} · ${stream_gap}`);
    element("stream").dataset.warning = String(
        state.capturing && stream_label === "화면 멈춤"
    );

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

    if (lines !== last_log || (split && (last_product !== state.product || last_side !== state.video_side))) {
        last_product = state.product;
        last_side = state.video_side;
        last_log = lines;

        if (split) {
            window.parent.postMessage({
                kind: "lane-log", video_side: state.video_side,
                product: PRODUCT_NAMES[state.product], lines: lines || "기록이 없습니다."
            }, location.origin);
        }

        const log_box = element("logs");
        log_box.textContent = lines || "기록이 없습니다.";
        log_box.scrollTop = log_box.scrollHeight;
    }

    refresh_buttons();
}

async function request(action: PanelAction): Promise<PanelReply | undefined> {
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
            state_unknown = !reply.ok;
            render(reply.state);
        }

        if (!reply.ok && interactive) {
            if (action.action === "hunt" && reply.license_required) {
                render_license(reply.state);
                open_license();
            }

            text("notice", reply.error ?? "요청에 실패했어요.");
        }

        return reply;
    } catch (error) {
        if (number >= rendered_request) {
            rendered_request = number;
            state_unknown = true;
            render_reading(null);
            text("reason", "확장 연결을 확인하고 게임 탭에서 아이콘을 다시 눌러 주세요.");
        }

        if (interactive) {
            failed(error);
        }

        return undefined;
    } finally {
        if (interactive) {
            pending--;
        }

        refresh_buttons();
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

for (const key of KEYS.filter((item) => item.name !== "Escape")) {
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

video_left.addEventListener("click", () => {
    void request({ action: "video_side", side: "left" });
});

video_right.addEventListener("click", () => {
    void request({ action: "video_side", side: "right" });
});

start_button.addEventListener("click", () => {
    if (!start_button.disabled && current?.state !== "running") {
        void request({
            action: "start",
            emulate: emulate.checked
        });
    }
});

disconnect_button.addEventListener("click", () => {
    if (!disconnect_button.disabled && !disconnect_button.hidden) {
        void request({ action: "disconnect" });
    }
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
        version: shown_version,
        copied_at: new Date().toISOString(),
        state: current.state,
        halt: current.halt,
        sound: sound_state,
        capturing: current.capturing,
        attached: current.attached,
        focus_emulation: current.focus_emulation,
        reason: current.reason,
        stats: current.stats,
        stream: current.stream,
        stream_gap_note: "원본 영상 프레임 수 변화 관찰 기준 추정값",
        snapshot: current.snapshot,
        result: current.result,
        hunting: current.hunting,
        hunt_status: current.hunt_status,
        hunt_turns: current.hunt_turns,
        video_reader: current.video_reader,
        logs: current.logs.slice(-300),
        readings: (current.reading_history ?? []).slice(-30).map(reading_line)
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
        if ((data.lane ?? 1) === page_lane) {
            clear_preview();
        }

        return;
    }

    const bitmap = data?.bitmap;

    if (!(bitmap instanceof ImageBitmap)) {
        return;
    }

    try {
        if (current !== null && data.session === current.capture_session
            && (data.lane ?? 1) === page_lane && current.capturing) {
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
    sound_revision++;
    stop_tones();

    if (audio_context) {
        void audio_context.close().catch(() => undefined);
        audio_context = null;
    }
});

clear_preview();
refresh_buttons();
void poll();
setInterval(() => void poll(), 500);

if (page_lane === 1) {
    install_updates();
}

element("reload-extension").addEventListener("click", (event) => {
    if (event.isTrusted && !reload_reason(current, pending > 0)) {
        void request({ action: "reload" });
    }
});
