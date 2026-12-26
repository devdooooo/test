import { KEYS } from "../core/keys.ts";
import {
    DEFAULT_TURN_SETTINGS,
    NONE,
    TURN_TABS,
    allowed_turn_key,
    is_turn_tab
} from "../core/turn_settings.ts";
import type {
    TurnAction,
    TurnSettings
} from "../core/turn_settings.ts";
import type { PanelAction, PanelState } from "./protocol.ts";
import {
    HUNT_STORAGE,
    read_hunt_settings,
    validate_hunt_settings
} from "./hunt_settings.ts";

const ACTIONS: readonly [TurnAction, string][] = [
    ["scroll", "축순"],
    ["talk", "말하는 두루마리"],
    ["ats", "ATS"],
    ["tele", "순간이동"],
    ["home", "귀환"],
    ["inn", "여관열쇠"],
    ["set", "장비 세트"],
    ["medi", "메디테이션"]
];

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
    const place = element<HTMLSelectElement>("hunt-place");
    const hp = element<HTMLInputElement>("hunt-hp");
    const mp = element<HTMLInputElement>("hunt-mp");
    const turns = element<HTMLInputElement>("hunt-turns");
    const keys = element<HTMLDivElement>("hunt-keys");
    const status = element("hunt-status");
    const notice = element("notice");
    const fields = element<HTMLFieldSetElement>("hunt-fields");
    const selects = new Map<TurnAction, HTMLSelectElement>();
    const tabs = new Map<TurnAction, HTMLSelectElement>();

    const route_row = document.createElement("label");
    const route_label = document.createElement("span");
    const route = document.createElement("select");

    route_row.className = "hunt-place";
    route_row.style.marginBottom = "10px";
    route_label.textContent = "이동";
    route.id = "hunt-route";
    route.add(new Option("일반 · 축순", "SCROLL"));
    route.add(new Option("PC방 · 오라클", "PC"));

    route_row.append(route_label, route);
    fields.prepend(route_row);

    const place_labels = Array.from(place.options, (option) => option.text);

    function refresh_route(): void {
        const pc = route.value === "PC";

        for (let i = 0; i < place.options.length; i++) {
            const option = place.options[i]!;
            const unavailable = pc && Number(option.value) >= 2;

            option.disabled = unavailable;
            option.text = `${place_labels[i] ?? ""}${unavailable ? " (준비 중)" : ""}`;
        }

        for (const [action, select] of selects) {
            const tab = tabs.get(action)!;

            select.disabled = pc && action === "scroll";
            tab.disabled = select.disabled || select.value === NONE
                || (action === "ats" && select.value === "Alt+G");
        }
    }

    let base: TurnSettings = { ...DEFAULT_TURN_SETTINGS };
    let ready = false;
    let saving = false;
    let revision = 0;
    let writes: Promise<void> = Promise.resolve();
    let setting_error: string | null = null;

    for (const [name, label] of ACTIONS) {
        const row = document.createElement("label");
        const title = document.createElement("span");
        const select = document.createElement("select");
        const tab = document.createElement("select");

        title.textContent = label;

        if (name === "talk") {
            const note = document.createElement("small");
            note.textContent = "PC방에서 사용";
            note.className = "hunt-unused";
            title.append(note);
        }

        select.id = `hunt-key-${name}`;
        select.setAttribute("aria-label", `${label} 키`);

        tab.id = `hunt-tab-${name}`;
        tab.setAttribute("aria-label", `${label} 탭`);

        for (const value of TURN_TABS) {
            tab.add(new Option(value, value));
        }

        tabs.set(name, tab);

        if (name === "talk") {
            select.add(new Option("안 씀", NONE));
        } else if (name === "tele" || name === "medi" || name === "set") {
            select.add(new Option(NONE, NONE));
        }

        for (const key of KEYS) {
            if (allowed_turn_key(name, key.name) && key.name !== NONE) {
                select.add(new Option(key.name, key.name));
            }
        }

        selects.set(name, select);
        row.append(title, tab, select);
        keys.append(row);
    }

    function fill(settings: TurnSettings): void {
        base = { ...settings };
        route.value = settings.route;
        place.value = String(settings.place);
        hp.value = String(settings.hp_return);
        mp.value = String(settings.mp_return);
        turns.value = String(settings.turns);

        for (const [name, select] of selects) {
            select.value = settings[name];
            tabs.get(name)!.value = settings[`${name}_tab`];
        }

        refresh_route();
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

        for (const [name, select] of selects) {
            settings[name] = select.value;

            const tab = tabs.get(name)!.value;

            if (is_turn_tab(tab)) {
                settings[`${name}_tab`] = tab;
            }
        }

        return settings;
    }

    function save(settings: TurnSettings): Promise<void> {
        const task = writes.then(() => chrome.storage.local.set({
            [HUNT_STORAGE]: settings
        }));

        writes = task.catch(() => undefined);
        return task;
    }

    fill(base);
    fields.disabled = true;

    void chrome.storage.local.get(HUNT_STORAGE).then((stored) => {
        const checked = read_hunt_settings(stored[HUNT_STORAGE]);

        fill(checked.settings);
        setting_error = checked.error;

        if (checked.error !== null) {
            notice.textContent = checked.error;
        }
    }).catch(() => {
        notice.textContent = "턴사냥 설정을 읽지 못해 기본값을 사용합니다.";
    }).finally(() => {
        ready = true;
        refresh();
    });

    fields.addEventListener("change", () => {
        if (!ready || saving) {
            return;
        }

        refresh_route();

        const current = ++revision;
        const checked = validate_hunt_settings(read());

        setting_error = checked.error;
        refresh();

        if (checked.error !== null) {
            notice.textContent = checked.error;
            return;
        }

        notice.textContent = "";
        base = { ...checked.settings };

        void save(checked.settings).catch(() => {
            if (current === revision) {
                notice.textContent = "턴사냥 설정을 저장하지 못했습니다.";
            }
        });
    });

    button.addEventListener("click", () => {
        if (!ready || saving || button.disabled) {
            return;
        }

        const checked = validate_hunt_settings(read());

        if (checked.error !== null) {
            setting_error = checked.error;
            notice.textContent = checked.error;
            refresh();
            return;
        }

        saving = true;
        refresh();

        void save(checked.settings).then(() => {
            base = { ...checked.settings };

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

        fields.disabled = !ready || hunting || saving;
        button.disabled = !ready || saving || pending > 0
            || setting_error !== null
            || state?.state !== "running"
            || !state.attached
            || !state.video_reader
            || state.busy
            || state.testing
            || hunting;

        if (hunting) {
            status.textContent = state.hunt_status;
        } else if (setting_error !== null) {
            status.textContent = setting_error;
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
