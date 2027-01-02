import { schedule_label } from "../core/scheduled_stop.ts";
import {
    DEFAULT_TURN_SETTINGS,
    LIMITS,
    NONE,
    TURN_TABS,
    set_turn_route,
    set_route_place,
    WARE_ACTIONS,
    WARE_ITEMS,
    LABELS
} from "../core/turn_settings.ts";
import {
    COMBO_GOALS, COMBO_KINDS, COMBO_POLYS,
    combo_gheal, combo_guide, combo_need_arrows, combo_triple
} from "../core/combo.ts";
import type {
    BooleanSetting,
    NumberSetting,
    Product,
    TurnSettings
} from "../core/turn_settings.ts";
import {
    PORTAL_PLACES,
    PC_PLACES,
    place_blocked
} from "../core/hunt_loop.ts";
import { live_buy_hint } from "../core/live_items.ts";
import { validate_hunt_settings } from "./hunt_settings.ts";
import { setting_timing } from "./live_patch.ts";
import {
    ms_text,
    range_text,
    read_integer,
    read_seconds
} from "./setting_format.ts";
import { install_shortcut_panel } from "./shortcut_panel.ts";
import {
    change_settings,
    load_settings,
    settings_idle,
    watch_settings
} from "./settings_store.ts";
import {
    by_id,
    button,
    card,
    choice,
    el,
    error_message,
    failed,
    hint,
    notice,
    send,
    switch_row
} from "./ui.ts";
import type { PanelAction, PanelReply, PanelState } from "./protocol.ts";

type Key = keyof TurnSettings;
type Draw = (settings: TurnSettings) => void;
type Edit = (settings: TurnSettings) => void;
type Summary = (settings: TurnSettings) => string;

interface Save {
    patch: Partial<TurnSettings>;
    key: Key;
    message: string;
    shortcut: boolean;
    revision: number;
}

interface NumberField {
    input: HTMLInputElement;
    error: HTMLElement;
    editing: boolean;
    format: (value: number) => string;
}

function remember(key: string, value: string): void {
    try {
        localStorage.setItem(key, value);
    } catch {
        // 화면 상태 저장을 막아도 설정은 쓸 수 있다.
    }
}

function recall(key: string): string | null {
    try {
        return localStorage.getItem(key);
    } catch {
        return null;
    }
}

function join_summary(...parts: (string | false)[]): string {
    return parts.filter(Boolean).join(" · ");
}

function on_off(value: boolean): string {
    return value ? "켜짐" : "꺼짐";
}

export function install_settings_view(
    request: (action: PanelAction) => Promise<PanelReply | undefined>,
    refresh: () => void
) {
    const fields = by_id<HTMLFieldSetElement>("hunt-fields");
    const route = by_id<HTMLSelectElement>("hunt-route");
    const place = by_id<HTMLSelectElement>("hunt-place");
    const start = by_id<HTMLButtonElement>("hunt-start");
    const stop = by_id<HTMLButtonElement>("stop");
    const setup = by_id<HTMLButtonElement>("ats-setup");
    const setup_info = by_id("ats-setup-info");
    const setup_guide = setup_info.textContent ?? "";
    const status = by_id("hunt-status");
    const sound = by_id<HTMLInputElement>("sound-enabled");
    const shortcuts = install_shortcut_panel(shortcut_changed, refresh);
    by_id("shortcuts").append(by_id("shortcut-settings"));

    const old_numbers = new Map<NumberSetting, HTMLInputElement>([
        ["hp_return", by_id<HTMLInputElement>("hunt-hp")],
        ["mp_return", by_id<HTMLInputElement>("hunt-mp")],
        ["turns", by_id<HTMLInputElement>("hunt-turns")]
    ]);

    const draws: Draw[] = [];
    const numbers = new Map<NumberSetting, NumberField>();
    const messages = new Map<Key, HTMLElement>();
    const timers = new Map<Key, number>();
    const revisions = new Map<Key, number>();
    const queue: Save[] = [];
    const groups = new Map<string, {
        head: HTMLButtonElement;
        body: HTMLElement;
        warning: HTMLElement;
    }>();

    let saved: TurnSettings = { ...DEFAULT_TURN_SETTINGS };
    let draft: TurnSettings = { ...saved };
    let ready = false;
    let hunting = false;
    let starting = false;
    let setting_up = false;
    let save_failed = false;
    let draining = false;
    let sequence = 0;
    let start_revision = 0;
    let setup_revision = 0;
    let setup_halt: number | undefined;
    let current_state: PanelState | null = null;
    let idle: Promise<void> = Promise.resolve();

    route.hidden = true;
    place.hidden = true;
    fields.replaceChildren(route, place);
    fields.className = "settings-groups";
    by_id("settings").append(fields);

    const split = document.body.classList.contains("split");
    const wide = window.matchMedia("(min-width: 760px)");
    let selected = recall("hunt-group") ?? "hunt";

    function show_group(id: string, save = true): void {
        selected = groups.has(id) ? id : "hunt";

        for (const [name, group] of groups) {
            const open = name === selected;
            group.head.setAttribute("aria-expanded", String(open));
            group.body.hidden = !open;
        }

        if (save) {
            remember("hunt-group", selected);
        }
    }

    function group(
        id: string,
        number: string,
        title: string,
        badge: string,
        summary: Summary
    ): HTMLElement {
        const box = el("div", "setting-group");
        const body = el("div", "group-body");
        const heading = el("div", "group-heading");
        const head = button("", () => {
            if (selected === id && !wide.matches && !body.hidden) {
                body.hidden = true;
                head.setAttribute("aria-expanded", "false");
                return;
            }

            show_group(id);

            if (wide.matches) {
                body.scrollTop = 0;
            } else {
                head.scrollIntoView({ block: "nearest" });
            }
        }, "group-head");

        const labels = el("span", "group-labels");
        const line = el("span", "group-summary");
        const warning = el("span", "group-warning", "확인 필요");

        warning.hidden = true;
        box.dataset.group = id;
        body.id = `group-${id}`;
        head.setAttribute("aria-controls", body.id);

        if (number) {
            head.append(el("span", "group-number", number));
        }

        labels.append(el("strong", "", title), line, warning);
        head.append(labels, el("span", "group-arrow", "▼"));
        heading.append(el("h2", "", title), el("span", "timing-badge", badge));
        body.append(heading);
        box.append(head, body);
        fields.append(box);
        groups.set(id, { head, body, warning });

        draws.push((s) => {
            line.textContent = summary(s);
        });

        return body;
    }

    function mark_errors(): void {
        for (const group of groups.values()) {
            group.warning.hidden = !group.body.querySelector(
                '[aria-invalid="true"], .save-message.bad:not(:empty)'
            );
        }
    }

    function invalid(): boolean {
        return [...numbers.values()].some(({ input }) =>
            input.getAttribute("aria-invalid") === "true"
        );
    }

    function draw(): void {
        for (const update of draws) {
            update(draft);
        }

        shortcuts.fill(draft);
        const shortcut_error = shortcuts.render(draft);
        const checked = validate_hunt_settings(draft);
        const missing: string[] = [];

        if (draft.potion_on && draft.potion === NONE) {
            missing.push("파란물약");
        }

        if (draft.undead_on && draft.undead === NONE) {
            missing.push("턴 언데드");
        }

        if (draft.route === "PC" && draft.talk === NONE) {
            missing.push("말하는 두루마리");
        }

        const error = shortcut_error || checked.error
            || (missing.length ? `단축키 설정 필요 · ${missing.join(", ")}` : "");

        const key_status = by_id("key-status");
        key_status.textContent = error ? `✗ ${error}` : "✓ 단축키 설정 완료";
        key_status.classList.toggle("bad", Boolean(error));
        mark_errors();
    }

    // 저장된 값 위에 아직 답을 받지 못한 변경만 순서대로 올린다.
    function rebuild(): void {
        draft = { ...saved };

        for (const job of queue) {
            Object.assign(draft, job.patch);
        }

        draw();
    }

    function message_line(parent: HTMLElement, key: Key): HTMLElement {
        const line = el("p", "save-message");
        line.setAttribute("role", "status");
        line.setAttribute("aria-live", "polite");
        line.dataset.setting = key;
        parent.append(line);
        messages.set(key, line);
        return line;
    }

    function show_message(key: Key, text: string, bad = false): void {
        const line = messages.get(key);

        if (!line) {
            return;
        }

        window.clearTimeout(timers.get(key));
        timers.delete(key);
        line.textContent = text;
        line.classList.toggle("bad", bad);

        if (text && !bad) {
            timers.set(key, window.setTimeout(() => {
                line.textContent = "";
                timers.delete(key);
            }, 5000));
        }

        mark_errors();
    }

    function timing(key: Key): string {
        if (!hunting) {
            return "";
        }

        switch (setting_timing(key)) {
            case "depart":
                return " 다음 준비나 출발부터 적용돼요.";
            case "start":
                return " 다음 사냥 시작부터 적용돼요.";
            default:
                return " 지금 사냥부터 적용돼요.";
        }
    }

    async function drain(): Promise<void> {
        draining = true;

        try {
            while (queue.length) {
                const job = queue[0]!;

                try {
                    if (job.shortcut) {
                        saved = await change_settings((settings) => {
                            Object.assign(settings, job.patch);
                        }, false);
                    } else {
                        await send({ action: "live", patch: job.patch });

                        // 예약 시각 등 엔진이 계산한 값도 저장소에서 다시 읽는다.
                        saved = await load_settings();
                    }

                    save_failed = false;

                    if (job.shortcut) {
                        if (!queue.slice(1).some((item) => item.shortcut)) {
                            shortcuts.saved("저장했어요");
                        }
                    } else if (revisions.get(job.key) === job.revision) {
                        show_message(job.key, job.message + timing(job.key));
                    }
                } catch (error) {
                    save_failed = true;

                    try {
                        saved = await load_settings();
                    } catch {
                        // 마지막으로 확인한 저장값을 유지한다.
                    }

                    const reason = error_message(error);

                    if (job.shortcut) {
                        shortcuts.saved("저장 실패");
                    } else if (revisions.get(job.key) === job.revision) {
                        show_message(job.key, `저장 안 됨 · ${reason}`, true);
                    }

                    notice(`설정을 저장하지 못했어요. ${reason}`);
                } finally {
                    queue.shift();
                    rebuild();
                    refresh();
                }
            }
        } finally {
            draining = false;
            refresh();
        }
    }

    function edit(
        key: Key,
        change: Edit,
        message = "✓ 저장했어요.",
        shortcut = false
    ): void {
        if (!ready || starting || shortcuts.scanning() || (shortcut && hunting)) {
            draw();
            return;
        }

        const next = { ...draft };
        change(next);

        const keys = (Object.keys(next) as Key[])
            .filter((name) => next[name] !== draft[name]);

        if (!keys.length) {
            if (!shortcut) {
                show_message(key, "");
            }

            draw();
            refresh();
            return;
        }

        const patch: Partial<TurnSettings> = Object.fromEntries(
            keys.map((name) => [name, next[name]])
        );

        const revision = ++sequence;
        revisions.set(key, revision);

        if (shortcut) {
            shortcuts.saved("저장 중…");
        } else {
            show_message(key, "");
        }

        queue.push({ patch, key, message, shortcut, revision });
        rebuild();

        if (!draining) {
            idle = drain();
        }

        refresh();
    }

    function shortcut_changed(): void {
        edit("ats", (settings) => shortcuts.read(settings), "", true);
    }

    function toggle(
        parent: HTMLElement,
        key: BooleanSetting,
        label: string,
        message_parent = parent
    ): HTMLInputElement {
        const input = switch_row(parent, label, (value) => {
            edit(key, (settings) => {
                settings[key] = value;
            }, value ? "✓ 켰어요." : "✓ 껐어요.");
        }, `setting-${key}`);

        input.setAttribute("aria-label", label);
        message_line(message_parent, key);

        draws.push((s) => {
            input.checked = s[key];
        });

        return input;
    }

    function fold(
        parent: HTMLElement,
        id: string,
        title: string,
        summary: Summary,
        key?: BooleanSetting,
        open = false
    ): HTMLElement {
        const view = card(parent, title, open);
        view.box.dataset.card = id;

        if (key) {
            const header = el("div", "card-heading");
            view.box.insertBefore(header, view.head);
            header.append(view.head);

            const switch_box = el("div", "card-switch");
            header.append(switch_box);

            toggle(switch_box, key, title, view.box);
            const message = messages.get(key);

            if (message) {
                header.after(message);
            }
        }

        draws.push((s) => {
            const off = key !== undefined && !s[key];
            view.box.classList.toggle("card-off", off);
            view.summary(off ? "꺼짐" : summary(s));
        });

        return view.body;
    }

    function num(
        parent: HTMLElement,
        key: NumberSetting,
        before: string,
        after: string,
        unit: string
    ): void {
        const [min, max] = LIMITS[key];
        const seconds = key.endsWith("_ms");
        const format = seconds ? ms_text : (value: number) => String(value);
        const box = el("div", "number-box");
        const line = el("label", "sentence");
        const input = old_numbers.get(key) ?? el("input");
        const error = el("p", "field-error");

        input.id ||= `setting-${key}`;
        input.className = "number";
        input.type = "number";
        input.required = true;
        input.min = String(seconds ? min / 1000 : min);
        input.max = String(seconds ? max / 1000 : max);
        input.step = seconds ? "0.001" : key === "stop_min" ? "10" : "1";
        input.inputMode = seconds ? "decimal" : "numeric";
        input.setAttribute("aria-label", `${before} ${after}`.trim());
        input.setAttribute("aria-invalid", "false");

        error.id = `${input.id}-error`;
        error.setAttribute("role", "alert");
        input.setAttribute("aria-describedby", error.id);

        if (before) {
            line.append(el("span", "", before));
        }

        line.append(input, el("span", "", after));
        box.append(line, error);
        parent.append(box);
        message_line(box, key);

        const field: NumberField = { input, error, editing: false, format };
        numbers.set(key, field);

        function clear_error(): void {
            error.textContent = "";
            input.setAttribute("aria-invalid", "false");
            mark_errors();
        }

        function reject(reason: string): void {
            input.setAttribute("aria-invalid", "true");
            error.textContent = `저장 안 됨 · ${reason} 지금은 ${format(saved[key])}${unit}${unit === "분" ? "이에요" : "예요"}.`;
            show_message(key, "");
            mark_errors();
            refresh();
        }

        function commit(): void {
            field.editing = false;
            const value = seconds ? read_seconds(input.value) : read_integer(input.value);

            if (value === null || value < min || value > max) {
                reject(range_text(min, max, seconds));
                return;
            }

            if (key === "stop_min" && value % 10 !== 0) {
                reject("10분 단위로 입력해 주세요.");
                return;
            }

            if ((key === "mp_return" && value >= draft.mp_full)
                || (key === "mp_full" && value <= draft.mp_return)) {
                reject("귀환 MP는 출발 MP보다 낮게 입력해 주세요.");
                return;
            }

            clear_error();
            input.value = format(value);

            if (draft[key] === value) {
                show_message(key, "");
                refresh();
                return;
            }

            edit(key, (settings) => {
                settings[key] = value;
            }, `✓ ${format(value)}${unit}${unit === "분" ? "으로" : "로"} 저장했어요.`);
        }

        input.addEventListener("input", () => {
            field.editing = true;
            show_message(key, "");
        });

        input.addEventListener("change", commit);

        input.addEventListener("keydown", (event) => {
            if (event.isComposing) {
                return;
            }

            if (event.key === "Enter") {
                event.preventDefault();
                commit();
                input.blur();
            }

            if (event.key === "Escape") {
                event.preventDefault();
                field.editing = false;
                clear_error();
                show_message(key, "");
                input.value = format(saved[key]);
                input.blur();
                refresh();
            }
        });

        input.addEventListener("blur", () => {
            if (field.editing) {
                commit();
            }
        });

        draws.push((s) => {
            if (!field.editing && input.getAttribute("aria-invalid") !== "true") {
                input.value = format(s[key]);
            }
        });
    }

    function binary_choice(
        parent: HTMLElement,
        key: BooleanSetting,
        names: readonly string[]
    ): void {
        const render = choice(parent, names, (index) => {
            edit(key, (s) => {
                s[key] = index === 1;
            });
        });

        message_line(parent, key);
        draws.push((s) => render(s[key] ? 1 : 0));
    }

    // 한 프로그램에만 있는 설정은 다른 프로그램을 고르면 숨긴다.
    function only(body: HTMLElement, product: Product): void {
        body.closest<HTMLElement>("[data-card]")!.dataset.only = product;
    }

    const area = group("place", "1", "사냥터 선택", "다음 출발부터", (s) => {
        const name = s.route === "PC"
            ? PC_PLACES[s.place]?.name : PORTAL_PLACES[s.place];

        return `${s.route === "PC" ? "PC방" : "일반"} · ${name ?? ""}`;
    });

    area.append(el("p", "small-title", "이동 방법"));

    function change_route(target: "PC" | "SCROLL", destination?: number): void {
        let changed = "";

        edit("route", (s) => {
            set_turn_route(s, target);

            if (destination !== undefined) {
                set_route_place(s, target, destination);
            }

            if (hunting && target === "SCROLL" && place_blocked(s.place, s.last_level)) {
                const first = PORTAL_PLACES.findIndex(
                    (_, index) => !place_blocked(index, s.last_level)
                );

                if (first >= 0) {
                    set_route_place(s, target, first);
                    changed = PORTAL_PLACES[first] ?? "";
                }
            }
        });

        if (changed) {
            notice(`현재 레벨로 들어갈 수 없어 ${changed}을 선택했어요.`);
        }
    }

    const draw_route = choice(area, ["일반 · 축순", "PC방 · 오라클"], (index) => {
        change_route(index === 1 ? "PC" : "SCROLL");
    });

    message_line(area, "route");
    area.append(el("p", "small-title", "사냥터 목록"));

    const locations = el("div", "place-list");
    area.append(locations);
    message_line(area, "place");

    let location_signature = "";

    draws.push((s) => {
        const pc = s.route === "PC";
        const names = pc ? PC_PLACES.map((item) => item.name) : PORTAL_PLACES;

        draw_route(pc ? 1 : 0);
        route.value = s.route;

        const signature = `${s.route}/${s.last_level}`;

        if (signature !== location_signature) {
            location_signature = signature;
            locations.replaceChildren();
            place.replaceChildren();

            names.forEach((name, index) => {
                const blocked = !pc && place_blocked(index, s.last_level);
                const label = el("label", "place-option");
                const radio = el("input");

                radio.type = "radio";
                radio.name = "ats-place";
                radio.value = String(index);
                radio.disabled = blocked;

                radio.addEventListener("change", () => {
                    if (radio.checked && !radio.disabled) {
                        edit("place", (next) => set_route_place(next, next.route, index));
                    }
                });

                label.append(radio, el("span", "",
                    blocked ? `${name} (현재 레벨로 들어갈 수 없어요)` : name));
                locations.append(label);

                const option = new Option(name, String(index));
                option.disabled = blocked;
                place.add(option);
            });
        }

        place.value = String(s.place);

        locations.querySelectorAll<HTMLInputElement>("input").forEach((radio) => {
            radio.checked = Number(radio.value) === s.place;
        });
    });

    route.addEventListener("change", () => {
        change_route(route.value === "PC" ? "PC" : "SCROLL");
    });

    place.addEventListener("change", () => {
        const index = Number(place.value);

        if (draft.route === "SCROLL" && place_blocked(index, draft.last_level)) {
            draw();
            notice("현재 레벨로 들어갈 수 없는 사냥터예요.");
            return;
        }

        edit("place", (s) => set_route_place(s, s.route, index));
    });

    const prepare = group("prepare", "2", "사냥 준비", "다음 준비·출발부터",
        (s) => join_summary(
            `MP ${s.mp_full}% 출발`,
            (s.eat_meat || (s.buy_scroll && s.scroll_min > 0)
                || (s.buy_tele && !s.tele_magic && s.tele_min > 0)
                || (s.buy_red && s.red_min > 0)
                || (s.buy_home && s.home_min > 0)) && "구매",
            (s.ware1_on || s.ware2_on || s.scroll_ware) && "창고",
            s.party_on && "어스",
            s.sell_nalppa && "판매"
        ));

    prepare.append(hint("마을에서 쓰는 설정이라 사냥 중에 바꾸면 다음 준비나 출발부터 적용돼요."));

    const recovery = fold(prepare, "recovery", "출발 전 회복",
        (s) => s.product === "ats"
            ? s.refill_on ? `HP ${s.refill_hp}% · MP ${s.mp_full}% · 최대 ${s.rest_max_min}분` : "HP 90%만 확인"
            : `MP ${s.mp_full}% · 최대 ${s.rest_max_min}분`);

    const refill = el("div");
    refill.dataset.only = "ats";
    recovery.append(refill);
    toggle(refill, "refill_on", "출발 전에 소울·힐로 회복");
    num(refill, "refill_hp", "HP", "% 이상이면 출발", "%");

    num(recovery, "mp_full", "MP", "% 이상이면 출발", "%");
    num(recovery, "rest_max_min", "회복은 최대", "분까지", "분");
    recovery.append(hint("HP가 90% 이상일 때만 출발해요."));

    const refill_hint = hint("끄면 소울과 힐을 쓰지 않고 HP 90%만 기다려요. 시간이 지나면 MP는 그만 기다려요.");
    refill_hint.dataset.only = "ats";
    recovery.append(refill_hint);

    function stock_item(
        title: string,
        on: "buy_scroll" | "buy_tele" | "buy_home" | "buy_red",
        less: "scroll_min" | "tele_min" | "home_min" | "red_min",
        keep: "scroll_keep" | "tele_keep" | "home_keep" | "red_keep"
    ): HTMLElement {
        const body = fold(prepare, on, title, (s) => {
            if (on === "buy_tele" && s.tele_magic) {
                return "순간이동 마법";
            }

            const prefix = on === "buy_home" && s.home_clan ? "혈맹 귀환 · " : "";
            return prefix + (s[less] > 0 ? `${s[less]}개 미만 → ${s[keep]}개` : "구매 안 함");
        }, on);

        body.append(hint("출발 전에 개수를 확인하고 부족한 만큼 구매해요."));

        if (on === "buy_tele") {
            binary_choice(body, "tele_magic", ["주문서", "마법"]);
        }

        if (on === "buy_scroll") {
            const from = el("div");
            from.dataset.only = "ats";
            from.append(el("p", "small-title", "사는 곳"));
            body.append(from);
            binary_choice(from, "scroll_ware", ["경매장", "창고"]);
        }

        if (on === "buy_home") {
            binary_choice(body, "home_clan", ["귀환", "혈맹 귀환"]);
        }

        const values = el("div");
        const example = hint("");
        body.append(values);

        num(values, less, "", "개보다 적으면", "개");
        num(values, keep, "", "개까지 채우기", "개");
        values.append(example);

        if (on === "buy_scroll") {
            const place = hint("");
            values.append(place);
            draws.push((s) => {
                place.textContent = s.scroll_ware
                    ? "오렌 창고에서 꺼내요. 0개인데 못 꺼내면 마을에서 멈춰요."
                    : "트리아 시장 최저가로 구매해요.";
            });
        }

        const magic_guide = hint("마법을 쓰면 순간이동 주문서를 구매하지 않아요.");

        if (on === "buy_tele") {
            body.append(magic_guide);
        }

        draws.push((s) => {
            const magic = on === "buy_tele" && s.tele_magic;
            const a = s[less];
            const b = s[keep];
            const warning = live_buy_hint(a, b);

            magic_guide.hidden = !magic;
            values.hidden = magic && !values.querySelector('[aria-invalid="true"]');
            example.classList.toggle("bad", Boolean(warning) && s[on]);
            example.textContent = !s[on] ? "자동 구매가 꺼져 있어요."
                : warning ?? `${a - 1}개 남으면 ${b - a + 1}개 ${on === "buy_scroll" && s.scroll_ware ? "꺼내요" : "구매해요"}.`;
        });

        return body;
    }

    stock_item("축순 주문서 구매", "buy_scroll", "scroll_min", "scroll_keep");
    stock_item("순간이동 주문서 구매", "buy_tele", "tele_min", "tele_keep");
    stock_item("귀환 주문서 구매", "buy_home", "home_min", "home_keep");

    const red = stock_item("체력 회복제 구매", "buy_red", "red_min", "red_keep");
    only(red, "ats");
    key_warning(red, (s) => s.buy_red && s.red === NONE ? "체력 회복제" : "");

    const arrow_buy = fold(prepare, "buy_arrow", "은 화살 구매",
        (s) => {
            const need = combo_need_arrows(s);
            return need === null ? `${s.arrow_less}발 미만 → ${s.arrow_keep}발` : `자동 조합 계산 ${need}발`;
        }, "buy_arrow");

    only(arrow_buy, "ats");
    num(arrow_buy, "arrow_less", "", "발보다 적으면", "발");
    num(arrow_buy, "arrow_keep", "", "발까지 채우기 (5발 단위)", "발");
    arrow_buy.append(hint("말하는 두루마리 즐겨찾기에 '[하이네] 무기 방어구 상인'이 필요해요."));

    const ware = fold(prepare, "ware", "창고에서 꺼내기", (s) => join_summary(
        s.ware1_on && WARE_ITEMS.ware1[s.ware1_item]!,
        s.ware2_on && WARE_ITEMS.ware2[s.ware2_item]!
    ) || "꺼짐");

    only(ware, "ats");
    ware.append(hint("마을에서 개수를 보고 모자라면 오렌 창고에서 꺼내요. 물약은 마시지 않아요."));

    for (const action of WARE_ACTIONS) {
        const more = el("div");
        toggle(ware, `${action}_on`, LABELS[action]);
        ware.append(more);
        more.append(el("p", "small-title", "꺼낼 물건"));
        pick(more, `${action}_item`, WARE_ITEMS[action]);
        more.append(el("p", "small-title", "퀵슬롯 탭과 칸"), el("span", "timing-badge", "다음 사냥 시작부터"));

        const draw_tab = choice(more, TURN_TABS, (index) => {
            const tab = TURN_TABS[index];
            if (tab) edit(`${action}_tab`, (s) => { s[`${action}_tab`] = tab; });
        });
        message_line(more, `${action}_tab`);

        const key = el("select");
        const line = el("label", "setting-line");
        const missing = hint(`${LABELS[action]} 물약이 있는 칸을 선택해 주세요.`);
        key.id = `setting-${action}-key`;
        key.add(new Option("없음", NONE));
        for (let index = 5; index <= 12; index++) key.add(new Option(`F${index}`, `F${index}`));
        key.addEventListener("change", () => {
            const value = key.value;
            edit(action, (s) => { s[action] = value; });
        });
        missing.classList.add("bad");
        line.append(el("span", "", `${LABELS[action]} 칸`), key);
        more.append(line);
        message_line(more, action);
        more.append(missing);
        num(more, `${action}_less`, "", "개보다 적으면", "개");
        num(more, `${action}_keep`, "", "개까지 채우기", "개");

        draws.push((s) => {
            more.hidden = !s[`${action}_on`];
            draw_tab(TURN_TABS.indexOf(s[`${action}_tab`]));
            key.value = s[action];
            missing.hidden = s[action] !== NONE;
        });
    }

    const party = fold(prepare, "party", "어스 받기",
        (s) => `최대 ${s.party_wait_sec}초 대기`, "party_on");

    only(party, "ats");
    key_warning(party, (s) => s.party_on && s.party === NONE ? "파티 초대" : "");
    party.append(hint("출발 전 켄트에서 파티를 맺고 어스를 받아요. 초대가 3번 안 되면 건너뛰어요."));
    num(party, "party_wait_sec", "최대", "초 대기", "초");

    const event = fold(prepare, "new_year", "새해 버프 (이벤트)", () => "켜짐", "new_year_on");
    only(event, "ats");
    event.append(hint("마을 준비 때 어스 다음에 기란 마을로 가서 새해 깃발을 눌러 버프를 받아요. 말하는 두루마리를 한 장 더 써요. 버프를 못 받아도 사냥은 계속해요."));

    const meat = fold(prepare, "eat_meat", "배고프면 고기 먹기",
        s => s.eat_meat ? "19개" : "꺼짐", "eat_meat");
    only(meat, "turn");
    meat.append(hint("배고픔이 100%가 아니면 출발 전에 고기 19개를 사서 다 먹어요."));

    const sell = fold(prepare, "sell", "자동 판매",
        (s) => s.sell_mamul ? "날빠 · 마물의 기운" : "날빠", "sell_nalppa");

    toggle(sell, "sell_mamul", "마물의 기운도 판매");
    sell.append(hint(
        "사냥 후 무게가 50% 이상이면 오렌 비우스에게 판매해요.\n"
        + "말하는 두루마리 즐겨찾기에 '[오렌] 텔레포터'가 필요해요."
    ));

    const potion = fold(prepare, "potion", "파란물약",
        (s) => `${s.potion_tab} 탭 · ${s.potion}`, "potion_on");

    only(potion, "turn");

    potion.append(hint("마을이나 여관에서 MP를 채울 때 효과가 꺼져 있으면 마셔요."));
    potion.append(el("p", "small-title", "퀵슬롯 탭과 칸"));
    potion.append(el("span", "timing-badge", "다음 사냥 시작부터"));

    const draw_potion = choice(potion, TURN_TABS, (index) => {
        const tab = TURN_TABS[index];

        if (tab !== undefined) {
            edit("potion_tab", (s) => {
                s.potion_tab = tab;
            });
        }
    });

    message_line(potion, "potion_tab");

    const potion_key = el("select");
    const potion_line = el("label", "setting-line");
    const potion_hint = hint("파란물약을 쓸 칸을 선택해 주세요.");

    potion_key.id = "setting-potion-key";
    potion_key.add(new Option("없음", NONE));

    for (let index = 5; index <= 12; index++) {
        potion_key.add(new Option(`F${index}`, `F${index}`));
    }

    potion_key.addEventListener("change", () => {
        const value = potion_key.value;

        edit("potion", (s) => {
            s.potion = value;
        });
    });

    potion_line.append(el("span", "", "파란물약 칸"), potion_key);
    potion.append(potion_line);
    message_line(potion, "potion");
    potion.append(potion_hint);

    draws.push((s) => {
        draw_potion(TURN_TABS.indexOf(s.potion_tab));
        potion_key.value = s.potion;
        potion_hint.hidden = s.potion !== NONE;
    });

    const hunt = group("hunt", "3", "사냥 중", "바꾸면 바로 적용",
        (s) => join_summary(
            s.combo_on && "자동 조합",
            !s.combo_on && s.soul_on && "소울",
            !s.combo_on && s.heal_on && "힐",
            (s.hp_tele_on || s.tele_drop > 0
                || (s.product === "ats" ? s.arrow_idle_sec > 0
                    : s.tele_idle_sec > 0 || s.tele_max_sec > 0)) && "텔레포트",
            s.undead_on && "턴 언데드"
        ) || "꺼짐");

    function pick(
        parent: HTMLElement,
        key: NumberSetting,
        names: readonly string[],
        from = 0
    ): void {
        const render = choice(parent, names, (index) => {
            edit(key, (s) => {
                s[key] = index + from;

                // 소진형은 트리플이 있는 조합에서만 쓴다.
                if (s.combo_kind < 2 && s.combo_goal === 2) {
                    s.combo_goal = 1;
                }
            });
        });

        if (from === 0) {
            message_line(parent, key);
        }

        draws.push((s) => render(s[key] - from));
    }

    function key_warning(body: HTMLElement, missing: (s: TurnSettings) => string): void {
        const line = hint("");
        line.classList.add("bad");
        body.prepend(line);

        draws.push((s) => {
            const name = s.product === "ats" ? missing(s) : "";
            line.hidden = !name;
            line.textContent = `${name} 키가 없어서 쉬고 있어요. 단축키 설정에서 칸을 정해 주세요.`;
        });
    }

    const combo = fold(hunt, "combo", "자동 조합",
        (s) => `${COMBO_GOALS[s.combo_goal]} · ${COMBO_KINDS[s.combo_kind]}`, "combo_on");

    only(combo, "ats");
    key_warning(combo, (s) => s.combo_on ? [
        s.soul === NONE && "소울",
        combo_gheal(s) ? s.gheal === NONE && "익힐" : s.heal === NONE && "힐"
    ].filter(Boolean).join("·") : "");
    combo.append(hint("켜면 아래 소울·힐 설정은 쉬고 프로그램이 HP·MP를 보고 써요. 끄면 원래 설정대로 돌아가요."));
    combo.append(el("p", "small-title", "조합"));
    pick(combo, "combo_kind", COMBO_KINDS.slice(0, 2));
    pick(combo, "combo_kind", COMBO_KINDS.slice(2), 2);

    const combo_more = el("div");
    combo.append(combo_more);
    combo_more.append(el("p", "small-title", "목표"));
    pick(combo_more, "combo_goal", COMBO_GOALS);

    const combo_goal_hint = hint("");
    const combo_triple_hint = hint("");
    const combo_triple_box = el("div");
    combo_more.append(combo_goal_hint, combo_triple_hint, combo_triple_box);
    num(combo_triple_box, "combo_triple_sec", "게임에 넣은 트리플 간격", "초 (0 = 안 적음)", "초");
    combo_more.append(el("p", "small-title", "변신"));
    pick(combo_more, "combo_poly", COMBO_POLYS.slice(0, 3));
    pick(combo_more, "combo_poly", COMBO_POLYS.slice(3), 3);

    const combo_rate_box = el("div");
    const combo_arrow_hint = hint("");
    combo_more.append(combo_rate_box, combo_arrow_hint);
    num(combo_rate_box, "combo_rate", "공속 × 1000", "", "");
    combo_more.append(el("p", "small-title", "내 캐릭터 수치"));
    num(combo_more, "combo_max_hp", "최대 HP", "", "");
    num(combo_more, "combo_max_mp", "최대 MP", "", "");
    num(combo_more, "combo_soul_hp", "소울로 쓰는 HP", "", "");
    num(combo_more, "combo_soul_mp", "소울로 얻는 MP", "", "");
    num(combo_more, "combo_heal_mp", "힐 MP", "", "");
    num(combo_more, "combo_gheal_mp", "익힐 MP", "", "");
    num(combo_more, "combo_triple_mp", "트리플 MP", "", "");

    draws.push((s) => {
        combo_more.hidden = !s.combo_on;
        combo_triple_box.hidden = !combo_triple(s);
        combo_rate_box.hidden = s.combo_poly !== 5;
        combo_goal_hint.textContent = [
            "MP를 95%까지 채워요.",
            "출발할 때의 MP를 50~90% 안에서 유지해요.",
            `${s.loop_min}분 뒤 MP 5%로 귀환해요. 만피·만엠으로 다시 출발해요.`
        ][s.combo_goal] + (combo_triple(s) ? "" : " 소진형은 트리플이 있는 조합에서만 고를 수 있어요.");
        combo_triple_hint.textContent = combo_guide(s);

        const need = combo_need_arrows(s);
        combo_arrow_hint.textContent = s.combo_poly === 0 ? "변신을 고르면 출발 화살을 계산해요."
            : need === null ? "사냥 시간이 꺼져 있어 출발 화살을 계산할 수 없어요."
                : `출발할 때 화살 ${need.toLocaleString("ko-KR")}발이 필요해요. 촐기·와퍼를 쓸 때 기준이에요.`;
    });

    const soul = fold(hunt, "soul", "소울 (MP 회복)",
        (s) => s.combo_on ? "자동 조합이 켜져 있어 쉬는 중"
            : `MP ${s.soul_low_mp}% 이하 ${s.soul_low}초 · ${s.soul_high_mp}% 이상 ${s.soul_high}초`,
        "soul_on", true);

    only(soul, "ats");
    key_warning(soul, (s) => !s.combo_on && s.soul_on && s.soul === NONE ? "소울" : "");
    soul.append(hint("소울과 그 뒤의 힐은 한 세트라, 힐을 꺼도 함께 나가요."));
    soul.append(el("p", "small-title", "MP에 따른 간격"));
    num(soul, "soul_low_mp", "MP 부족 기준", "% 이하", "%");
    num(soul, "soul_low", "MP가 부족하면", "초마다 소울", "초");
    num(soul, "soul_high_mp", "MP 여유 기준", "% 이상", "%");
    num(soul, "soul_high", "MP가 넉넉하면", "초마다 소울", "초");
    num(soul, "soul_sec", "그 사이면", "초마다 소울", "초");
    soul.append(el("p", "small-title", "사용 조건"));
    num(soul, "soul_hp", "HP", "% 이상일 때만 사용", "%");
    soul.append(el("p", "small-title", "소울 뒤에 쓸 힐"));
    binary_choice(soul, "greater", ["일반 힐 2번", "익힐 1번"]);

    const normal_delay = el("div");
    const greater_delay = el("div");
    soul.append(normal_delay, greater_delay);
    num(normal_delay, "heal_delay", "소울", "초 뒤에 사용", "초");
    num(greater_delay, "gheal_delay", "소울", "초 뒤에 사용", "초");

    draws.push((s) => {
        normal_delay.hidden = s.greater;
        greater_delay.hidden = !s.greater;
    });

    const heal = fold(hunt, "heal", "힐",
        (s) => s.combo_on ? "자동 조합이 켜져 있어 쉬는 중"
            : `MP ${s.heal_mp}% 이상 · HP ${s.heal_hp}% 미만 · ${s.heal_sec}초 간격`,
        "heal_on", true);

    only(heal, "ats");
    key_warning(heal, (s) => !s.combo_on && s.heal_on && s.heal === NONE ? "힐" : "");
    heal.append(hint("MP가 넉넉하고 HP가 낮을 때 써요. 소울 뒤에 나가는 힐과는 따로예요."));
    num(heal, "heal_mp", "MP", "% 이상", "%");
    num(heal, "heal_hp", "HP", "% 미만일 때 힐", "%");
    num(heal, "heal_sec", "", "초 간격", "초");

    const debuff = fold(hunt, "debuff", "디버프",
        (s) => s.debuff_mode === 1 && s.remove !== NONE ? "텔레포트 후 리무브" : "귀환", "debuff_on");

    only(debuff, "ats");
    debuff.append(hint("사일런스 · 커스 패럴라이즈 · 디케이 포션\n리무브로 풀리지 않으면 귀환해요."));
    pick(debuff, "debuff_mode", ["귀환", "텔레포트 후 리무브"]);

    const no_remove = hint("리무브 키가 없어서 지금은 귀환해요.");
    no_remove.classList.add("bad");
    debuff.append(no_remove);
    draws.push((s) => { no_remove.hidden = s.debuff_mode !== 1 || s.remove !== NONE; });
    num(debuff, "debuff_wait_min", "마을에서 최대", "분 기다리기", "분");

    const danger = fold(hunt, "danger", "위험할 때 텔레포트",
        (s) => join_summary(
            s.hp_tele_on && `HP ${s.tele_hp}% 이하`,
            s.tele_drop > 0 && `1초에 ${s.tele_drop}% 초과`
        ) || "꺼짐", undefined, true);

    toggle(danger, "hp_tele_on", "HP가 낮으면 텔레포트");
    num(danger, "tele_hp", "HP", "% 이하일 때 이동", "%");

    danger.append(hint(
        "한 번 이동한 뒤에는 HP가 10% 넘게 회복하거나 10% 더 줄면 다시 이동해요. "
        + "이동하고 1.5초가 지나도 HP가 3% 넘게 이어서 줄면 한 번 더 이동해요."
    ));

    num(danger, "tele_drop", "1초에 HP가", "% 넘게 줄면 이동 (0 = 끔)", "%");
    danger.append(hint("귀환 HP 이하면 텔레포트하지 않고 귀환해요."));

    const tele = fold(hunt, "tele", "MP가 안 줄면 텔레포트",
        (s) => join_summary(
            `MP 유지 ${s.tele_idle_sec}초`,
            s.tele_max_sec > 0 && `최대 ${s.tele_max_sec}초`
        ) || "꺼짐", undefined, true);

    num(tele, "tele_idle_sec", "MP가", "초 동안 안 줄면 이동", "초");
    num(tele, "tele_max_sec", "길어도", "초마다 이동 (0 = 끔)", "초");

    only(tele, "turn");

    const arrow_idle = fold(hunt, "arrow_idle", "화살이 안 줄면 텔레포트",
        (s) => s.arrow_idle_sec === 0 ? "꺼짐" : `${s.arrow_idle_sec}초`);

    only(arrow_idle, "ats");
    num(arrow_idle, "arrow_idle_sec", "화살이", "초 동안 안 줄면 텔레포트 (0 = 끔)", "초");
    arrow_idle.append(hint("화살이 F1 탭에 있으면 1초마다, 다른 탭에 있으면 3초마다 개수를 읽어요."));

    const undead = fold(hunt, "undead", "턴 언데드",
        (s) => `${s.undead_ring}범위 · ${ms_text(s.undead_spin_ms)}초`, "undead_on", true);

    only(undead, "turn");
    undead.append(hint("내 주위를 돌아가며 턴 언데드를 써요."));

    const range_group = el("div");
    const options = el("div", "range-options");
    options.setAttribute("role", "radiogroup");
    options.setAttribute("aria-label", "범위");
    const radios = [1, 2].map((value) => {
        const label = el("label");
        const radio = el("input");
        radio.type = "radio";
        radio.name = "undead-range";
        radio.value = String(value);
        radio.addEventListener("change", () => {
            if (radio.checked) {
                edit("undead_ring", (next) => { next.undead_ring = value; });
            }
        });
        label.append(radio, el("span", "", `${value}범위`));
        options.append(label);
        return radio;
    });
    const detail = hint("");
    range_group.append(el("strong", "", "범위"), options, detail);
    undead.append(range_group);
    num(undead, "undead_spin_ms", "", "초마다 한 자리씩", "초");

    const undead_hint = hint("단축키 탭에서 턴 언데드 칸을 지정해 주세요.");
    undead.append(undead_hint);

    draws.push((s) => {
        range_group.hidden = !s.undead_on;
        for (const radio of radios) {
            radio.checked = Number(radio.value) === s.undead_ring;
        }
        detail.textContent = s.undead_ring === 1 ? "바로 옆 8방향" : "바로 옆과 한 칸 바깥까지";
        undead_hint.hidden = s.undead !== NONE;
    });

    const back = group("return", "4", "귀환 조건", "바꾸면 바로 적용",
        (s) => join_summary(
            s.loop_on && `${s.loop_min}분`,
            !(s.product === "ats" && s.mp_return === 0) && `MP ${s.mp_return}%`,
            `HP ${s.hp_return}% 이하`
        ));

    const loop = fold(back, "loop", "사냥 시간",
        (s) => `${s.loop_min}분마다 귀환`, "loop_on");

    num(loop, "loop_min", "", "분마다 귀환해서 다시 준비", "분");

    const return_hp = fold(back, "return_hp", "귀환 MP · HP",
        (s) => s.product === "ats" && s.mp_return === 0
            ? `HP ${s.hp_return}% 이하` : `MP ${s.mp_return}% · HP ${s.hp_return}% 이하`);

    num(return_hp, "mp_return", "MP", "% 이하면 귀환", "%");

    const mp_off = hint("MP를 0%로 두면 MP로는 귀환하지 않아요.");
    mp_off.dataset.only = "ats";
    return_hp.append(mp_off);
    num(return_hp, "hp_return", "HP", "% 이하면 귀환", "%");
    num(return_hp, "move_hp", "오렌 설벽에서는 HP", "% 이하면 귀환", "%");

    const arrow = fold(back, "arrow", "귀환 화살",
        (s) => `${s.arrow_min}발 이하면 귀환`, "arrow_on");

    only(arrow, "ats");
    num(arrow, "arrow_min", "화살이", "발 이하면 귀환", "발");
    arrow.append(hint("은 화살 구매가 꺼져 있으면 귀환하고 멈춰요."));

    const weapon = fold(back, "weapon", "무기 수리",
        (s) => `손상도 ${s.dmg_min} 이상 · ${s.dmg_sec}초마다`, "dmg_on");

    only(weapon, "ats");
    key_warning(weapon, (s) => s.dmg_on && s.whet === NONE ? "숫돌" : "");
    weapon.append(hint("사냥 중 Tab으로 인벤토리를 열어 첫 칸의 무기를 확인하고 숫돌로 수리해요. 무기는 맨 첫 칸에 두세요."));
    num(weapon, "dmg_sec", "", "초마다 확인 (최소 30)", "초");
    num(weapon, "dmg_min", "손상도", "이상이면 수리", "");

    const trouble = group("trouble", "5", "문제 생겼을 때", "바꾸면 바로 적용",
        (s) => {
            const names = join_summary(
                s.death_resume && "사망",
                s.urgent_resume && "비상 귀환",
                s.trouble_resume && "문제 발생"
            );

            return names ? `${names} 후 재개` : "재개 안 함";
        });

    const death = fold(trouble, "death", "사망 후 사냥 재개",
        (s) => `${s.death_wait_min}분 뒤 재개`, "death_resume");

    num(death, "death_wait_min", "사망하면", "분 기다린 뒤 재개", "분");

    const resume = fold(trouble, "resume", "귀환 후 사냥 재개",
        (s) => join_summary(
            s.urgent_resume && "비상 귀환",
            s.trouble_resume && "문제 발생"
        ) || "재개 안 함");

    toggle(resume, "urgent_resume", "비상 귀환 후 사냥 재개");
    toggle(resume, "trouble_resume", "문제 생기면 귀환 후 재개");
    resume.append(hint(
        "마을에서 HP·MP, 물품, 단축키를 확인한 뒤 다시 사냥해요.\n"
        + "10분 안에 2번 재개하고 또 문제가 생기면 멈춰요."
    ));

    const finish = group("finish", "6", "종료 · 알림", "바꾸면 바로 적용",
        (s) => `예약 종료 ${s.stop_on ? `${s.stop_min}분` : "꺼짐"}`
            + ` · 반복 ${s.turns === 0 ? "무제한" : `${s.turns}바퀴`}`);

    const turns = fold(finish, "turns", "반복 횟수",
        (s) => s.turns === 0 ? "무제한" : `${s.turns}바퀴 후 종료`);

    num(turns, "turns", "", "바퀴 돌고 종료 (0 = 무제한)", "바퀴");

    const longest = fold(finish, "hunt_max", "사냥 최대 시간",
        (s) => s.hunt_max_min === 0 ? "꺼짐" : `${s.hunt_max_min}분`);

    only(longest, "ats");
    num(longest, "hunt_max_min", "", "분 지나면 멈춤 (0 = 끔)", "분");
    longest.append(hint("사냥 시간이 되어 돌아온 사냥은 이어서 세요. 시간이 지나면 귀환하고 멈춰요."));

    const reservation = fold(finish, "schedule", "예약 종료",
        (s) => `${s.stop_min}분 뒤 종료`, "stop_on");

    num(reservation, "stop_min", "", "분 뒤 종료 (10분 단위)", "분");

    const schedule = hint("");
    schedule.setAttribute("role", "status");
    reservation.append(schedule);

    draws.push((s) => {
        schedule.textContent = schedule_label(s)
            + " · 단축키에서 귀환 키를 지정해 주세요. 재시작해도 예약은 유지돼요.";
    });

    const alarm = fold(finish, "sound", "정지 알림음", () => on_off(sound.checked));
    alarm.append(by_id("sound-row"));
    sound.addEventListener("change", draw);
    sound.addEventListener("sound-loaded", draw);

    const advanced_summary: Summary = s => s.product === "ats" ? "이동 대기" : "세트 · 버프 간격 · 이동 대기";
    const advanced = split ? fold(prepare, "advanced", "고급", advanced_summary)
        : group("advanced", "", "고급", "바꾸면 바로 적용", advanced_summary);

    const gear = fold(advanced, "gear", "장비 세트",
        (s) => s.set_swap ? "지능 2번 · MP 회복 1번" : "지능 1번 · MP 회복 2번");

    only(gear, "turn");
    gear.append(el("p", "small-title", "지능 세트 번호"));
    binary_choice(gear, "set_swap", ["1번", "2번"]);
    gear.append(hint("MP 회복 세트는 나머지 번호를 써요."));

    const intervals = fold(advanced, "intervals", "간격과 이동 대기",
        (s) => (s.product === "ats" ? "" : `${ms_text(s.buff_gap_ms)}초 · `)
            + `${ms_text(s.talk_wait_ms)}초`);

    const buff_gap = el("div");
    buff_gap.dataset.only = "turn";
    intervals.append(buff_gap);
    num(buff_gap, "buff_gap_ms", "세트·버프 간격", "초", "초");
    num(intervals, "talk_wait_ms", "말하는 두루마리 이동 대기", "초", "초");

    if (split) {
        for (const group of groups.values()) {
            group.head.setAttribute("aria-expanded", "false");
            group.body.hidden = true;
        }
    } else {
        show_group(selected, false);
    }

    wide.addEventListener("change", () => {
        show_group(selected, false);
    });

    function setup_result(text: string, bad = false): void {
        setup_info.textContent = text;
        if (split) setup.title = text;
        setup_info.classList.toggle("bad", bad);
    }

    function cancel_setup(reason: string): void {
        if (setting_up) {
            setup_revision++;
            setting_up = false;
            setup_result(`✗ 못 했어요 · ${reason}`, true);
        }
    }

    stop.addEventListener("click", () => {
        start_revision++;
        cancel_setup("긴급 정지로 중단했어요.");
        refresh();
    });

    setup.addEventListener("click", () => {
        if (setup.disabled || setting_up) {
            return;
        }

        const revision = ++setup_revision;
        setup_halt = current_state?.halt?.at;
        setting_up = true;
        setup_result("턴스킬을 초기화하고 있어요. 멈추려면 [긴급 정지]");
        refresh();

        void request({ action: "ats_setup", confirmed: true }).then((reply) => {
            if (revision !== setup_revision) {
                return;
            }

            if (!reply?.ok) {
                setup_result(`✗ 못 했어요 · ${reply?.error ?? "확장 연결을 확인해 주세요."}`, true);
            } else if (reply.state?.halt?.kind === "emergency"
                && reply.state.halt.at !== setup_halt) {
                setup_result("✗ 못 했어요 · 긴급 정지로 중단했어요.", true);
            } else {
                setup_result("✓ 턴스킬 초기화를 저장했어요. 시간 1초와 마법 조건을 게임에서 확인해 주세요. 사냥은 시작하지 않았어요.");
            }
        }).catch((error: unknown) => {
            if (revision === setup_revision) {
                setup_result(`✗ 못 했어요 · ${error_message(error)}`, true);
            }
        }).finally(() => {
            if (revision === setup_revision) {
                setting_up = false;
                refresh();
            }
        });
    });

    watch_settings((settings) => {
        if (settings.product !== saved.product) {
            // 고치다 만 숫자를 다른 프로그램 설정으로 넘기지 않는다.
            for (const field of numbers.values()) {
                field.editing = false;
                field.error.textContent = "";
                field.input.setAttribute("aria-invalid", "false");
            }
        }

        saved = { ...settings };
        rebuild();

        if (ready) {
            refresh();
        }
    });

    void load_settings().then((settings) => {
        saved = { ...settings };
        ready = true;
        rebuild();
        refresh();
    }).catch(failed);

    start.addEventListener("click", () => {
        if (!ready || hunting || starting || start.disabled || invalid()) {
            return;
        }

        const revision = ++start_revision;
        starting = true;
        refresh();

        void (async () => {
            await idle;
            await settings_idle();

            if (revision !== start_revision) {
                return;
            }

            if (save_failed) {
                throw new Error("마지막 설정을 저장하지 못했어요. 다시 변경해 주세요.");
            }

            if (invalid()) {
                throw new Error("입력한 설정을 확인해 주세요.");
            }

            const latest = await load_settings();

            if (revision !== start_revision) {
                return;
            }

            const checked = validate_hunt_settings(latest);
            const error = shortcuts.render(latest) || checked.error;

            if (error) {
                throw new Error(error);
            }

            if (latest.route === "SCROLL"
                && place_blocked(latest.place, latest.last_level)) {
                throw new Error("선택할 수 없는 사냥터예요.");
            }

            if (current_state?.state !== "running" || !current_state.attached
                || !current_state.video_reader || current_state.hunting
                || current_state.busy || current_state.testing || shortcuts.scanning()) {
                throw new Error("연결과 작업 상태를 다시 확인해 주세요.");
            }

            setup_result(setup_guide);
            await request({ action: "hunt", settings: checked.settings });
        })().catch(failed).finally(() => {
            starting = false;
            refresh();
        });
    });

    return (state: PanelState | null, pending: number) => {
        current_state = state;
        const was_hunting = hunting;
        hunting = state?.hunting === true;

        if (hunting && !was_hunting) {
            setup_revision++;
            setting_up = false;
            setup_result(setup_guide);
        }

        if (setting_up && state?.halt?.kind === "emergency"
            && state.halt.at !== setup_halt) {
            cancel_setup("긴급 정지로 중단했어요.");
        }

        const locked = !ready || hunting || starting;
        shortcuts.update(state, pending, locked);

        const scanning = shortcuts.scanning();

        setup.disabled = locked || scanning || setting_up || pending > 0
            || state?.state !== "running" || !state.attached
            || !state.video_reader || state.busy || state.testing;

        setup.hidden = false;
        setup_info.hidden = hunting;
        fields.disabled = !ready || starting || scanning;

        const error = shortcuts.render(draft) || validate_hunt_settings(draft).error;

        start.textContent = split ? "▶ 시작" : "▶ 사냥 시작";
        start.className = "primary";
        start.disabled = locked || scanning || setting_up || Boolean(error)
            || invalid() || pending > 0 || (save_failed && !queue.length)
            || state?.state !== "running"
            || !state.attached || !state.video_reader
            || state.busy || state.testing;

        status.textContent = hunting && state
            ? /^\d+턴/.test(state.hunt_status) ? state.hunt_status
                : `${Math.max(1, state.hunt_turns + 1)}턴 · ${state.hunt_status}`
            : setting_up ? "턴스킬을 초기화하고 있어요."
            : starting ? queue.length ? "설정을 저장하고 있어요." : "시작을 확인하고 있어요."
                : scanning ? "단축키 칸을 읽고 있어요."
                    : save_failed && !queue.length ? "저장 실패 · 설정을 다시 변경해 주세요."
                        : error || (invalid() ? "입력한 설정을 확인해 주세요."
                            : state?.hunt_status && state.hunt_status !== "대기"
                                ? state.hunt_status
                                : state?.state !== "running" || !state.attached
                                    ? "먼저 입력을 연결해 주세요."
                                    : !state.video_reader ? "원본 영상 읽기가 필요해요."
                                        : state.testing ? "입력 시험 중이에요."
                                            : "시작할 수 있어요.");

        status.title = status.textContent;

        return {
            starting,
            scanning,
            setting_up
        };
    };
}
