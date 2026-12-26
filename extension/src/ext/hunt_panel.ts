import {
    DEFAULT_TURN_SETTINGS
} from "../core/turn_settings.ts";
import type { TurnSettings } from "../core/turn_settings.ts";
import type { PanelAction, PanelState } from "./protocol.ts";
import {
    HUNT_STORAGE,
    needs_keys_upgrade,
    read_hunt_settings,
    stored_hunt_settings,
    validate_hunt_settings
} from "./hunt_settings.ts";
import { install_shortcut_panel } from "./shortcut_panel.ts";

function element<T extends HTMLElement>(id: string): T {
    const value = document.getElementById(id);

    if (!value) {
        throw new Error("턴사냥 항목을 찾지 못했습니다.");
    }

    return value as T;
}

export function install_hunt_panel(
    request: (action: PanelAction) => Promise<void>,
    refresh: () => void
): (state: PanelState | null, pending: number) => void {
    const button = element<HTMLButtonElement>("hunt-start");
    const route = element<HTMLSelectElement>("hunt-route");
    const place = element<HTMLSelectElement>("hunt-place");
    const place_labels = Array.from(place.options, (option) => option.text);
    const hp = element<HTMLInputElement>("hunt-hp");
    const mp = element<HTMLInputElement>("hunt-mp");
    const turns = element<HTMLInputElement>("hunt-turns");
    const status = element("hunt-status");
    const notice = element("notice");
    const fields = element<HTMLFieldSetElement>("hunt-fields");

    let base: TurnSettings = { ...DEFAULT_TURN_SETTINGS };
    let ready = false;
    let saving = false;
    let revision = 0;
    let writes: Promise<void> = Promise.resolve();
    let shortcut_error = "";

    const shortcuts = install_shortcut_panel(changed, refresh);

    // PC방은 버림받은 자들의 땅 두 곳만 고를 수 있다.
    function refresh_places(): void {
        const pc = route.value === "PC";

        for (let i = 0; i < place.options.length; i++) {
            const option = place.options[i]!;
            const waiting = pc && Number(option.value) >= 2;

            option.disabled = waiting;
            option.text = `${place_labels[i] ?? ""}${waiting ? " (준비 중)" : ""}`;
        }
    }

    function fill(settings: TurnSettings): void {
        base = { ...settings };
        route.value = settings.route;
        place.value = String(settings.place);
        hp.value = String(settings.hp_return);
        mp.value = String(settings.mp_return);
        turns.value = String(settings.turns);
        refresh_places();
        shortcuts.fill(settings);
        shortcut_error = shortcuts.render(settings);
    }

    function read(): TurnSettings {
        const settings: TurnSettings = {
            ...base,
            route: route.value === "PC" ? "PC" : "SCROLL",
            place: place.value === "" ? NaN : Number(place.value),
            hp_return: hp.valueAsNumber,
            mp_return: mp.valueAsNumber,
            turns: turns.valueAsNumber
        };

        shortcuts.read(settings);
        return settings;
    }

    function save(settings: TurnSettings): Promise<void> {
        const stored = stored_hunt_settings(settings);

        const task = writes.then(() => chrome.storage.local.set({
            [HUNT_STORAGE]: stored
        }));

        writes = task.catch(() => undefined);
        return task;
    }

    function changed(): void {
        if (!ready || saving || shortcuts.scanning()) {
            return;
        }

        refresh_places();

        const current = ++revision;
        const settings = read();

        shortcut_error = shortcuts.render(settings);
        shortcuts.saved("");

        const checked = validate_hunt_settings(settings);

        if (checked.error !== null && !shortcut_error) {
            notice.textContent = checked.error;
            refresh();
            return;
        }

        // 중복 설정도 저장하고 사냥 시작 단계에서 차단한다.
        const numbers = validate_hunt_settings({
            ...DEFAULT_TURN_SETTINGS,
            place: settings.place,
            hp_return: settings.hp_return,
            mp_return: settings.mp_return,
            mp_full: settings.mp_full,
            turns: settings.turns
        });

        if (numbers.error !== null) {
            notice.textContent = numbers.error;
            refresh();
            return;
        }

        notice.textContent = "";
        base = { ...settings };

        shortcuts.saved("저장 중…");

        void save(settings).then(() => {
            if (current === revision) {
                shortcuts.saved("저장했어요");
            }
        }).catch(() => {
            if (current === revision) {
                shortcuts.saved("저장 실패");
                notice.textContent = "턴사냥 설정을 저장하지 못했습니다.";
            }
        });

        refresh();
    }

    fill(base);
    fields.disabled = true;

    void chrome.storage.local.get(HUNT_STORAGE).then(async (stored) => {
        const raw: unknown = stored[HUNT_STORAGE];
        const checked = read_hunt_settings(raw);

        fill(checked.settings);

        if (needs_keys_upgrade(raw)) {
            try {
                await save(checked.settings);
            } catch {
                notice.textContent = "기존 단축키 설정을 옮겨 저장하지 못했습니다.";
                return;
            }
        }

        if (checked.error !== null) {
            notice.textContent = checked.error;
        }
    }).catch(() => {
        notice.textContent = "턴사냥 설정을 읽지 못해 기본값을 사용합니다.";
    }).finally(() => {
        ready = true;
        refresh();
    });

    fields.addEventListener("change", changed);

    button.addEventListener("click", () => {
        if (!ready || saving || button.disabled || shortcuts.scanning()) {
            return;
        }

        const settings = read();

        shortcut_error = shortcuts.render(settings);

        if (shortcut_error) {
            notice.textContent = shortcut_error;
            refresh();
            return;
        }

        const checked = validate_hunt_settings(settings);

        if (checked.error !== null) {
            notice.textContent = checked.error;
            return;
        }

        saving = true;
        refresh();

        void save(checked.settings).then(() => {
            base = { ...checked.settings };
            shortcuts.saved("저장했어요");

            return request({
                action: "hunt",
                settings: checked.settings
            });
        }).catch(() => {
            notice.textContent = "턴사냥 설정을 저장하지 못했습니다.";
        }).finally(() => {
            saving = false;
            refresh();
        });
    });

    return (state, pending) => {
        const hunting = state?.hunting === true;
        const locked = !ready || hunting || saving;

        shortcuts.update(state, pending, locked);

        const scanning = shortcuts.scanning();

        fields.disabled = locked || scanning;
        shortcut_error = shortcuts.render(read());

        button.disabled = locked
            || scanning
            || shortcut_error !== ""
            || pending > 0
            || state?.state !== "running"
            || !state.attached
            || !state.video_reader
            || state.busy
            || state.testing;

        if (hunting) {
            status.textContent = state.hunt_status;
        } else if (scanning) {
            status.textContent = "단축키 칸을 읽고 있습니다.";
        } else if (shortcut_error) {
            status.textContent = shortcut_error;
        } else if (state?.hunt_status && state.hunt_status !== "대기") {
            status.textContent = state.hunt_status;
        } else if (!state?.attached || state.state !== "running") {
            status.textContent = "먼저 입력을 연결해 주세요.";
        } else if (!state.video_reader) {
            status.textContent = "원본 영상 읽기가 필요합니다.";
        } else if (state.testing) {
            status.textContent = "입력 시험 중입니다.";
        } else {
            status.textContent = "시작할 수 있습니다.";
        }
    };
}
