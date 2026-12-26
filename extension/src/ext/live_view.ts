import {
    LIVE_GROUPS,
    live_items,
    live_blocked_item,
    live_display_name
} from "../core/live_items.ts";
import type { LiveItem } from "../core/live_items.ts";
import {
    settings_idle,
    settings_value,
    load_settings
} from "./settings_store.ts";
import { validate_hunt_settings } from "./hunt_settings.ts";
import { button, el, modal, notice, send } from "./ui.ts";

export async function open_live(): Promise<void> {
    await settings_idle();

    let original = settings_value();
    let draft = { ...original };
    let saving = false;
    let saved_timer = 0;

    const view = modal("실시간 설정");
    const items = live_items(draft);
    const renderers: (() => void)[] = [];

    view.dialog.classList.add("live");
    view.dialog.id = "live-dialog";

    const cancel = button("닫기", view.close);
    const save = button("저장", save_live, "primary");

    save.id = "live-save";
    view.header.append(cancel, save);

    function dirty(): boolean {
        return items.some((item) => item.get(original) !== item.get(draft));
    }

    function refresh(): void {
        for (const render of renderers) {
            render();
        }

        cancel.textContent = dirty() ? "취소" : "닫기";
        save.disabled = saving || !dirty();
    }

    function edit(item: LiveItem, next: number): void {
        if (saving) {
            return;
        }

        item.set(draft, next);
        draft.stop_at = draft.stop_on && original.stop_on && draft.stop_min === original.stop_min
            ? original.stop_at : 0;
        window.clearTimeout(saved_timer);
        view.heading.textContent = "실시간 설정";
        view.heading.style.color = "";
        refresh();
    }

    function step(item: LiveItem, direction: number, multiplier = 1): void {
        const value = item.get(draft);

        if (item.kind === "pick") {
            const count = item.names.length;

            for (let n = 1; n <= count; n++) {
                const next = (value + direction * n + count) % count;

                if (!item.blocked(draft, next)) {
                    edit(item, next);
                    return;
                }
            }

            return;
        }

        edit(item, value + direction * item.step * multiplier);
    }

    function repeat(
        target: HTMLButtonElement,
        item: LiveItem,
        direction: number
    ): void {
        let timer = 0;
        let started = 0;
        let repeated = false;

        function stop(): void {
            window.clearTimeout(timer);
        }

        function run(): void {
            if (!view.dialog.open || saving || !target.getClientRects().length) {
                return;
            }

            repeated = true;

            const elapsed = performance.now() - started;
            const wide = (item.max - item.min) / item.step > 150;
            const multiplier = wide && elapsed >= 2000 ? 10
                : wide && elapsed >= 1000 ? 3 : 1;

            step(item, direction, multiplier);
            timer = window.setTimeout(run, 80);
        }

        target.addEventListener("pointerdown", (event) => {
            if (event.button !== 0) {
                return;
            }

            stop();
            repeated = false;
            started = performance.now();
            timer = window.setTimeout(run, 400);
        });

        target.addEventListener("pointerup", stop);
        target.addEventListener("pointerleave", stop);
        target.addEventListener("pointercancel", stop);
        view.dialog.addEventListener("close", stop);

        target.addEventListener("click", (event) => {
            if (repeated && event.detail > 0) {
                event.stopImmediatePropagation();
                repeated = false;
            }
        }, true);
    }

    for (const [group, meta] of Object.entries(LIVE_GROUPS)) {
        const members = items.filter((item) => item.group === group);

        if (!members.length) {
            continue;
        }

        view.body.append(el("h3", "live-group", `${meta.title} · ${meta.timing}`));

        for (const item of members) {
            const line = el("div", `live-line ${item.kind}`);
            const label = el("span", "", live_display_name(item));
            const warning = el("p", "field-error");

            line.dataset.item = item.id;
            line.append(label);

            let render_value: () => void;

            if (item.kind === "toggle") {
                const toggle = button("", () => edit(item, 1 - item.get(draft)));

                toggle.setAttribute("role", "switch");
                toggle.setAttribute("aria-label", item.name);
                line.append(toggle);

                render_value = () => {
                    const on = item.get(draft) === 1;

                    toggle.textContent = on ? "켜짐" : "꺼짐";
                    toggle.className = on ? "toggle-on" : "toggle-off";
                    toggle.setAttribute("aria-checked", String(on));
                };
            } else {
                const pick = item.kind === "pick";
                const minus = button(pick ? "◀" : "−", () => step(item, -1));
                const plus = button(pick ? "▶" : "+", () => step(item, 1));
                const output = el("output");

                minus.setAttribute("aria-label", `${item.name} 이전`);
                plus.setAttribute("aria-label", `${item.name} 다음`);

                if (!pick) {
                    repeat(minus, item, -1);
                    repeat(plus, item, 1);
                }

                line.append(minus, output, plus);

                render_value = () => {
                    const value = item.get(draft);

                    output.textContent = pick ? item.names[value] ?? ""
                        : item.zero_off && value === 0 ? "끔"
                            : `${value}${item.unit}`;
                };
            }

            renderers.push(() => {
                line.hidden = !item.visible(draft);
                warning.textContent = line.hidden ? "" : item.hint(draft) ?? "";
                line.classList.toggle("changed",
                    item.get(original) !== item.get(draft));

                render_value();
            });

            view.body.append(line, warning);
        }
    }

    async function save_live(): Promise<void> {
        if (saving || !dirty()) {
            return;
        }

        if (live_blocked_item(original, draft)) {
            notice("선택할 수 없는 사냥터예요");
            return;
        }

        const checked = validate_hunt_settings(draft);

        if (checked.error) {
            notice(checked.error);
            return;
        }

        saving = true;
        refresh();

        try {
            await send({ action: "live", settings: checked.settings });

            original = await load_settings();
            draft = { ...original };

            view.heading.textContent = "저장했어요";
            view.heading.style.color = "#8ce99a";

            saved_timer = window.setTimeout(() => {
                view.heading.textContent = "실시간 설정";
                view.heading.style.color = "";
            }, 2000);
        } finally {
            saving = false;
            refresh();
            // 공통 버튼의 비동기 처리 뒤에도 변경 여부를 다시 반영한다.
            window.setTimeout(refresh, 0);
        }
    }

    view.dialog.addEventListener("close", () => {
        window.clearTimeout(saved_timer);
    });

    refresh();
}
