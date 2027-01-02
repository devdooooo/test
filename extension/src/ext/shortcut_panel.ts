import sheet from "../../static/reader/slot_icons.ppm";
import { names } from "../core/slot_identity.ts";
import { ELF_ICONS } from "../core/slot_check.ts";
import { pnm } from "../core/pixels.ts";
import {
    ACTIONS,
    ATS_ACTIONS,
    ATS_HELP,
    NONE,
    action_label,
    TURN_TABS,
    allowed_turn_key,
    action_tab,
    is_turn_tab,
    is_ware,
    product_action,
    uses_tab
} from "../core/turn_settings.ts";
import type {
    Product,
    TurnAction,
    TurnSettings,
    TurnTab
} from "../core/turn_settings.ts";
import {
    judge_slot,
    valid_slot_book
} from "../core/slot_scan.ts";
import type { SlotBook } from "../core/slot_scan.ts";
import type { PanelReply, PanelState } from "./protocol.ts";

interface ShortcutRow {
    row: HTMLDivElement;
    title: HTMLButtonElement;
    name: HTMLSpanElement;
    tab: HTMLSelectElement;
    key: HTMLSelectElement;
    image: HTMLImageElement;
    count: HTMLSpanElement;
    verdict: HTMLSpanElement;
}

interface ShortcutCell {
    tab: TurnTab;
    index: number;
    button: HTMLButtonElement;
    image: HTMLImageElement;
    count: HTMLSpanElement;
}

export interface ShortcutPanel {
    fields: HTMLFieldSetElement;
    fill(settings: TurnSettings): void;
    read(settings: TurnSettings): void;
    render(settings: TurnSettings): string;
    update(state: PanelState | null, pending: number, locked: boolean): void;
    saved(message: string): void;
    scanning(): boolean;
}

function make<K extends keyof HTMLElementTagNameMap>(
    tag: K,
    class_name = "",
    text = ""
): HTMLElementTagNameMap[K] {
    const node = document.createElement(tag);

    if (class_name) {
        node.className = class_name;
    }

    node.textContent = text;
    return node;
}

function show_image(
    image: HTMLImageElement,
    source: string | null
): void {
    if (source) {
        if (image.getAttribute("src") !== source) {
            image.src = source;
        }

        image.hidden = false;
    } else {
        image.removeAttribute("src");
        image.hidden = true;
    }
}

function install_style(): void {
    const style = make("style");

    style.textContent = `
        #shortcut-settings {
            min-width: 0;
        }

        #shortcut-settings .shortcut-heading {
            display: flex;
            align-items: center;
            justify-content: space-between;
            gap: 6px;
            margin-bottom: 10px;
        }

        #shortcut-settings h2 {
            margin: 0;
        }

        #shortcut-saved {
            color: #12634f;
            font-size: 12px;
        }

        #slot-scan {
            width: 100%;
        }

        #slot-scan-status,
        #slot-selection {
            font-size: 12px;
            line-height: 1.5;
            margin-top: 7px;
            color: #34515e;
        }

        #slot-scan-status[data-error="true"],
        #shortcut-error {
            color: #a5222e;
            font-size: 12px;
            font-weight: 650;
            line-height: 1.5;
        }

        #shortcut-error:not(:empty) {
            margin-top: 10px;
        }

        #hunt-keys {
            gap: 5px;
        }

        .shortcut-item {
            display: grid;
            grid-template-columns: minmax(0, 1fr) 50px 64px 38px 42px;
            align-items: center;
            gap: 4px;
            padding: 6px;
            border: 1px solid #dce6e9;
            border-radius: 8px;
            cursor: pointer;
            min-width: 0;
            font-size: 12px;
        }

        .shortcut-item[data-selected="true"] {
            background: #edf9f6;
            border-color: #167c66;
            box-shadow: inset 3px 0 #167c66;
        }

        .shortcut-item[data-level="error"] {
            background: #fff0f1;
            border-color: #cf5360;
        }

        .shortcut-item[data-level="warning"] .shortcut-verdict {
            color: #835300;
            background: #fff1bb;
        }

        .shortcut-item[data-level="error"] .shortcut-verdict {
            color: #a5222e;
            background: #ffe1e4;
        }

        #shortcut-settings .shortcut-item select {
            padding: 5px 1px;
            font-size: 12px;
            min-height: 32px;
        }

        .shortcut-title {
            text-align: left;
            font-size: 12px;
            padding: 2px;
            min-height: 30px;
            background: transparent;
            border-color: transparent;
            min-width: 0;
        }

        .shortcut-title[aria-pressed="true"] {
            color: #12634f;
            font-weight: 750;
        }

        .shortcut-picture {
            width: 36px;
            height: 36px;
            border-radius: 5px;
            display: grid;
            place-items: center;
            background: #e9eff2;
            color: #71818a;
        }

        .shortcut-picture img {
            width: 36px;
            height: 36px;
            border-radius: 5px;
        }

        .shortcut-picture:has(img[hidden])::after {
            content: "—";
        }

        .shortcut-count {
            text-align: center;
            font-size: 11px;
            font-variant-numeric: tabular-nums;
        }

        .shortcut-verdict {
            grid-column: 1 / -1;
            justify-self: end;
            color: #45616b;
            padding: 2px 6px;
            border-radius: 5px;
            font-size: 11px;
        }

        .shortcut-grid {
            display: grid;
            grid-template-columns: repeat(8, minmax(0, 1fr));
            gap: 3px;
        }

        .shortcut-tab-title {
            margin: 11px 0 4px;
            font-size: 12px;
            font-weight: 700;
            color: #34515e;
        }

        .shortcut-cell {
            display: grid;
            justify-items: center;
            align-content: start;
            gap: 3px;
            padding: 4px 1px;
            min-width: 0;
            font-size: 10px;
            font-weight: 600;
        }

        .shortcut-cell img {
            display: block;
            width: 100%;
            max-width: 42px;
            aspect-ratio: 1;
            border-radius: 3px;
        }

        .shortcut-cell img[hidden] {
            display: none;
        }

        .shortcut-cell[data-selected="true"] {
            background: #dbf4ea;
            border-color: #167c66;
            box-shadow: inset 0 0 0 1px #167c66;
        }

        .shortcut-cell:disabled {
            opacity: 0.65;
        }

        .shortcut-cell-count {
            font-size: 10px;
            font-variant-numeric: tabular-nums;
        }

        @media (max-width: 370px) {
            .shortcut-item {
                grid-template-columns: minmax(0, 1fr) 45px 58px 34px 34px;
                gap: 3px;
                padding: 4px;
            }

            .shortcut-picture,
            .shortcut-picture img {
                width: 32px;
                height: 32px;
            }

            .shortcut-grid {
                grid-template-columns: repeat(4, minmax(0, 1fr));
            }
        }
    `;

    document.head.append(style);
}

export function install_shortcut_panel(
    changed: () => void,
    refresh: () => void
): ShortcutPanel {
    const keys = document.getElementById("hunt-keys");
    const hunt = document.getElementById("hunt-fields")?.closest("section");
    const details = keys?.closest("details");

    if (!keys || !hunt || !details) {
        throw new Error("단축키 설정 영역을 찾지 못했습니다.");
    }

    install_style();

    const section = make("section", "hunt");
    section.id = "shortcut-settings";

    const heading = make("div", "shortcut-heading");
    const title = make("h2", "", "단축키 설정");
    const saved = make("span");

    saved.id = "shortcut-saved";
    saved.setAttribute("role", "status");
    heading.append(title, saved);

    const fields = make("fieldset");
    fields.id = "shortcut-fields";
    fields.disabled = true;

    const scan = make("button", "primary", "게임에서 칸 읽기");
    scan.id = "slot-scan";
    scan.type = "button";
    scan.disabled = true;

    const hint = make(
        "p",
        "hint",
        "탭(F1~F3)만 바꾸고 물건은 쓰지 않아요"
    );

    const scan_status = make("p", "", "아직 안 읽음");
    scan_status.id = "slot-scan-status";
    scan_status.setAttribute("role", "status");

    const error = make("p");
    error.id = "shortcut-error";
    error.setAttribute("role", "alert");

    const guide = make(
        "p",
        "hint",
        "물건 줄을 먼저 고른 뒤 아래 그림을 누르면 탭과 키가 정해져요."
    );

    const selection = make("p", "", "물건을 먼저 골라 주세요.");
    selection.id = "slot-selection";
    selection.setAttribute("role", "status");

    const grid = make("div");
    grid.id = "slot-grid";

    fields.append(scan, hint, scan_status, keys, error, guide, selection, grid);
    const split = document.body.classList.contains("split");
    const picker = make("div");
    const choices = make("div");
    let chosen: HTMLButtonElement | null = null;
    let signature = "";
    if (split) {
        scan.textContent = "게임에서 아이콘 불러오기";
        scan.title = hint.textContent;
        picker.id = "slot-picker";
        picker.hidden = true;
        picker.append(selection, choices);
        const more = make("details");
        more.append(make("summary", "", "전체 키 설정 · Alt+G"), keys);
        const labels = make("div", "key-labels");
        for (let i = 5; i <= 12; i++) labels.append(make("small", "", "F" + i));
        grid.append(make("span"), labels);
        const bar = make("div", "scan-bar");
        bar.append(scan_status, scan);
        fields.replaceChildren(bar, grid, picker, error, more);
    }
    section.append(heading, fields);
    details.remove();
    hunt.before(section);

    const rows = new Map<TurnAction, ShortcutRow>();
    const cells: ShortcutCell[] = [];

    let shown: Product | null = null;
    let selected: TurnAction | null = null;
    let book: SlotBook | null = null;
    let current: PanelState | null = null;
    let settings_value: TurnSettings | null = null;
    let scanning = false;
    let revision = 0;
    let session: number | null = null;
    let connection: number | null = null;

    function select_action(action: TurnAction): void {
        if (fields.disabled) {
            return;
        }

        selected = action;
        selection.textContent = `선택한 물건 · ${action_label(settings_value?.product ?? "turn", action)}`;

        if (settings_value) {
            render(settings_value);
        }
    }

    for (const action of ACTIONS) {
        // 창고 물약 칸은 창고 설정에서 고른다.
        if (is_ware(action)) continue;
        const label = action_label(product_action("turn", action) ? "turn" : "ats", action);
        const row = make("div", "shortcut-item");
        const name = make("button", "shortcut-title");
        const name_text = make("span", "", label);
        name.append(name_text);
        const tab = make("select");
        const key = make("select");
        const picture = make("span", "shortcut-picture");
        const image = make("img");
        const count = make("span", "shortcut-count", "—");
        const verdict = make("span", "shortcut-verdict", "아직 안 읽음");

        row.dataset.action = action;

        if (!product_action("ats", action)) {
            row.dataset.only = "turn";
        } else if (!product_action("turn", action)) {
            row.dataset.only = "ats";
        }

        name.type = "button";
        name.setAttribute("aria-pressed", "false");

        if (action === "talk") {
            const note = make("small", "hunt-unused", "PC방 이동과 마을·여관 갈 때");
            note.dataset.only = "turn";
            name.append(note);
        }

        if (ATS_HELP[action]) {
            const note = make("small", "hunt-unused", ATS_HELP[action]);
            note.dataset.only = "ats";
            name.append(note);
        }

        tab.id = `hunt-tab-${action}`;
        key.id = `hunt-key-${action}`;
        tab.setAttribute("aria-label", `${label} 탭`);
        key.setAttribute("aria-label", `${label} 키`);

        for (const value of TURN_TABS) {
            tab.add(new Option(value, value));
        }

        if (allowed_turn_key(action, NONE)) {
            key.add(new Option("안 씀", NONE));
        }

        for (let i = 5; i <= 12; i++) {
            const value = `F${i}`;

            if (allowed_turn_key(action, value)) {
                key.add(new Option(value, value));
            }
        }

        if (allowed_turn_key(action, "Alt+G")) {
            key.add(new Option("Alt+G", "Alt+G"));
        }

        image.hidden = true;
        image.alt = `${label} 단축키 그림`;
        image.draggable = false;
        picture.append(image);

        count.setAttribute("aria-label", `${label} 개수`);
        verdict.id = `hunt-verdict-${action}`;
        key.setAttribute("aria-describedby", verdict.id);

        row.append(name, tab, key, picture, count, verdict);

        row.addEventListener("click", () => select_action(action));
        tab.addEventListener("focus", () => select_action(action));
        key.addEventListener("focus", () => select_action(action));

        rows.set(action, {
            row,
            title: name,
            name: name_text,
            tab,
            key,
            image,
            count,
            verdict
        });

        keys.append(row);
    }

    for (const tab of TURN_TABS) {
        const group = make("div", "shortcut-grid");
        group.setAttribute("role", "group");
        group.setAttribute("aria-label", `${tab} 단축키`);

        grid.append(make("p", "shortcut-tab-title", split ? tab + " 탭" : tab), group);

        for (let index = 0; index < 8; index++) {
            const key = `F${index + 5}`;
            const button = make("button", "shortcut-cell");
            const image = make("img");
            const count = make("span", "shortcut-cell-count", "—");

            button.type = "button";
            button.disabled = true;
            button.dataset.tab = tab;
            button.dataset.key = key;
            button.setAttribute("aria-label", `${tab} ${key}`);
            image.alt = "";
            image.hidden = true;
            image.draggable = false;
            button.append(make("span", "", key), image, count);

            button.addEventListener("click", () => {
                if (split && settings_value && !fields.disabled && !scanning) {
                    chosen = button;
                    signature = "";
                    render(settings_value);
                    picker.scrollIntoView({ block: "nearest" });
                    return;
                }
                if (!selected || !book || fields.disabled || scanning) {
                    return;
                }

                const row = rows.get(selected)!;

                row.tab.value = tab;
                row.key.value = key;
                changed();
            });

            cells.push({ tab, index, button, image, count });
            group.append(button);
        }
    }

    fields.addEventListener("change", (event) => {
        if (event.target instanceof HTMLSelectElement && !fields.disabled) {
            changed();
        }
    });

    function fill(settings: TurnSettings): void {
        for (const [action, row] of rows) {
            row.key.value = settings[action];
            row.tab.value = settings[`${action}_tab`];
        }

        render(settings);
    }

    function read(settings: TurnSettings): void {
        for (const [action, row] of rows) {
            if (!product_action(settings.product, action)) {
                continue;
            }

            settings[action] = row.key.value;

            if (is_turn_tab(row.tab.value)) {
                settings[`${action}_tab`] = row.tab.value;
            }
        }
    }

    function render(settings: TurnSettings): string {
        settings_value = settings;
        const errors: string[] = [];

        if (shown !== settings.product) {
            shown = settings.product;
            chosen = null;
            picker.hidden = true;
            selected = null;
            selection.textContent = "물건을 먼저 골라 주세요.";

            // ATS 매니저는 폰 앱과 같은 순서로 보여 준다.
            for (const action of shown === "ats" ? ATS_ACTIONS : ACTIONS) {
                const row = rows.get(action);
                if (!row) continue;
                row.name.textContent = action_label(shown, action);
                keys!.append(row.row);

                // 폰에서 [안 씀]이 없는 물건은 여기서도 고를 수 없다.
                for (const option of row.key.options) {
                    option.hidden = option.disabled = shown === "ats" && option.value === NONE
                        && action === "talk";
                }
            }
        }

        for (const [action, row] of rows) {
            if (!product_action(settings.product, action)) {
                continue;
            }

            const result = judge_slot(settings, action, book);
            const active = selected === action;

            row.row.dataset.selected = String(active);
            row.title.setAttribute("aria-pressed", String(active));
            row.row.dataset.level = result.level;
            row.tab.disabled = !uses_tab(settings, action);
            row.verdict.textContent = result.message;
            row.count.textContent = result.count === null
                ? "—" : String(result.count);

            show_image(row.image, result.icon);

            if (result.level === "error") {
                errors.push(`${action_label(settings.product, action)} ${result.message}`);
            }
        }

        for (const cell of cells) {
            const page = book?.[cell.tab];
            const raw = page?.slots[cell.index];
            const id = page?.ids?.[cell.index];
            const value = raw === "none" && (id === "TP" || id === "RET" || id === "TELE") ? 1 : raw;
            const key = `F${cell.index + 5}`;

            show_image(cell.image, page?.icons[cell.index] ?? null);

            if (split) {
                const actions = occupants(settings, cell.tab, key);
                const first = actions[0];
                const label = actions.map(action => short_name(settings, action)).join("/");
                const result = first && judge_slot(settings, first, book);
                cell.button.disabled = scanning;
                cell.button.dataset.selected = String(chosen === cell.button);
                if (first) cell.button.dataset.action = first;
                else delete cell.button.dataset.action;
                if (page && result) cell.button.dataset.level = result.level;
                else delete cell.button.dataset.level;
                cell.count.textContent = label || "—";
                const reason = actions.map(action => action_label(settings.product, action)
                    + " · " + judge_slot(settings, action, book).message).join(", ");
                cell.button.title = [cell.tab, key, reason || "미지정",
                    typeof value === "number" ? value + "개" : ""].join(" ");
                cell.button.setAttribute("aria-label", cell.button.title);
                if (chosen === cell.button) show_picker(settings, cell.tab, key, actions);
                continue;
            }

            cell.button.disabled = !page || !selected || scanning;
            cell.button.dataset.selected = String(
                selected !== null
                && uses_tab(settings, selected)
                && settings[`${selected}_tab`] === cell.tab
                && settings[selected] === key
            );

            cell.count.textContent = typeof value === "number"
                ? String(value)
                : value === "empty" ? "빈 칸"
                    : value === null ? "?" : "—";

            cell.button.setAttribute(
                "aria-label",
                `${cell.tab} ${key} · ${cell.count.textContent}`
            );
        }

        const message = errors.length > 0
            ? `단축키를 확인해 주세요. ${errors.join(" · ")}`
            : "";

        error.textContent = message;
        return message;
    }

    function occupants(s: TurnSettings, tab: TurnTab, key: string): TurnAction[] {
        return ACTIONS.filter(action => product_action(s.product, action)
            && uses_tab(s, action) && s[action] === key && action_tab(s, action) === tab);
    }

    function short_name(s: TurnSettings, action: TurnAction): string {
        const short: Partial<Record<TurnAction, string>> = {
            talk: "말두", home: "귀환", red: "회복제", medi: "메디", set: "세트",
            party: "파티", undead: "턴", potion: "파물"
        };
        return short[action] ?? action_label(s.product, action).replaceAll(" ", "");
    }

    const icons = new Map<string, string>();
    function default_icon(s: TurnSettings, action: TurnAction): string | null {
        const ids: Partial<Record<TurnAction, string>> = {
            home: "RET", talk: "TALK", tele: s.tele_magic ? "TELEPORT" : "TP",
            inn: "KEY", set: "EQUIP", medi: "MEDI", undead: "TURN"
        };
        const id = ELF_ICONS[action]?.[0] ?? ids[action];
        if (!id || !names.includes(id)) return null;
        if (!icons.has(id)) {
            const pixels = pnm(sheet);
            if (!("data" in pixels)) return null;
            const canvas = make("canvas");
            canvas.width = 28;
            canvas.height = 20;
            const ctx = canvas.getContext("2d")!;
            const image = ctx.createImageData(28, 20);
            const offset = names.indexOf(id) * 560;
            for (let i = 0; i < 560; i++) {
                const p = (offset + i) * 3;
                image.data.set([pixels.data[p]!, pixels.data[p+1]!, pixels.data[p+2]!, 255], i * 4);
            }
            ctx.putImageData(image, 0, 0);
            icons.set(id, canvas.toDataURL());
        }
        return icons.get(id)!;
    }

    function show_picker(s: TurnSettings, tab: TurnTab, key: string, used: TurnAction[]): void {
        const next = JSON.stringify([revision, Boolean(book), tab, key, s]);
        if (signature === next) return;
        signature = next;
        picker.hidden = false;
        selection.textContent = chosen!.title;
        choices.replaceChildren();
        function option(action: TurnAction, clear: boolean) {
            const row = rows.get(action)!;
            const control = make("button");
            control.type = "button";
            control.dataset.action = clear ? "clear" : action;
            const name = action_label(s.product, action);
            control.title = clear ? name + " 비우기" : name;
            control.setAttribute("aria-pressed", String(!clear && used.includes(action)));
            if (!clear) {
                const icon = judge_slot(s, action, book).icon ?? default_icon(s, action);
                if (icon) {
                    const image = make("img");
                    image.src = icon;
                    image.alt = "";
                    control.append(image);
                }
            }
            control.append(clear ? (used.length > 1 ? name + " 비우기" : "비우기") : short_name(s, action));
            control.onclick = () => {
                if (fields.disabled || scanning) return;
                if (!clear && used.some(other => other !== action)) {
                    selection.textContent = chosen!.title + " · 이미 쓰는 칸입니다. 먼저 옮겨 주세요.";
                    return;
                }
                row.key.value = clear ? NONE : key;
                if (!clear) row.tab.value = tab;
                changed();
            };
            choices.append(control);
        }
        for (const action of s.product === "ats" ? ATS_ACTIONS : ACTIONS) {
            if (!rows.has(action) || !product_action(s.product, action)) continue;
            if (allowed_turn_key(action, key)) option(action, false);
            if (used.includes(action) && allowed_turn_key(action, NONE)
                && !(s.product === "ats" && action === "talk")) option(action, true);
        }
    }

    function clear_book(): void {
        revision++;
        book = null;
        scanning = false;
        scan_status.textContent = "아직 안 읽음";
        scan_status.dataset.error = "false";

        if (settings_value) {
            render(settings_value);
        }
    }

    function connected(state: PanelState | null): boolean {
        return state?.state === "running"
            && state.attached
            && state.capturing
            && state.video_reader;
    }

    scan.addEventListener("click", () => {
        if (!current || scan.disabled || scanning || !connected(current)) {
            return;
        }

        const id = ++revision;
        const expected_session = current.session;
        const expected_connection = current.connection_id;

        scanning = true;
        scan_status.textContent = "세 탭의 칸을 읽고 있어요.";
        scan_status.dataset.error = "false";
        refresh();

        void chrome.runtime.sendMessage({
            to: "background",
            action: "read_slots"
        }).then((value: unknown) => {
            if (id !== revision || !connected(current)
                || current?.session !== expected_session
                || current.connection_id !== expected_connection) {
                return;
            }

            const reply = value as PanelReply | undefined;

            if (!reply?.ok) {
                throw new Error(reply?.error ?? "칸을 읽지 못했습니다.");
            }

            if (!reply.state
                || !connected(reply.state)
                || reply.state.session !== expected_session
                || reply.state.connection_id !== expected_connection
                || !valid_slot_book(reply.slot_book)) {
                throw new Error("칸 그림 응답을 확인하지 못했습니다.");
            }

            book = reply.slot_book;
            scan_status.textContent = "세 탭 24칸을 읽었어요. 그림을 확인해 주세요.";
        }).catch((error: unknown) => {
            if (id !== revision) {
                return;
            }

            scan_status.dataset.error = "true";
            scan_status.textContent = error instanceof Error
                ? error.message : "칸을 읽지 못했습니다.";
        }).finally(() => {
            if (id === revision) {
                scanning = false;

                if (settings_value) {
                    render(settings_value);
                }

                refresh();
            }
        });
    });

    window.addEventListener("pagehide", clear_book);

    function update(
        state: PanelState | null,
        pending: number,
        locked: boolean
    ): void {
        current = state;

        const next_session = state?.session ?? null;
        const next_connection = state?.connection_id ?? null;

        if (next_session !== session
            || next_connection !== connection
            || (!connected(state) && (book !== null || scanning))) {
            session = next_session;
            connection = next_connection;
            clear_book();
        }

        fields.disabled = locked || scanning;

        scan.disabled = fields.disabled
            || pending > 0
            || !connected(state)
            || state?.busy === true
            || state?.testing === true
            || state?.hunting === true;
    }

    return {
        fields,
        fill,
        read,
        render,
        update,
        saved: (message) => {
            saved.textContent = message;
        },
        scanning: () => scanning
    };
}
