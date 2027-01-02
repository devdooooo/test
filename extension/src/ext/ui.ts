import type { PanelAction, PanelReply } from "./protocol.ts";

export function el<K extends keyof HTMLElementTagNameMap>(
    tag: K,
    class_name = "",
    value = ""
): HTMLElementTagNameMap[K] {
    const node = document.createElement(tag);

    node.className = class_name;
    node.textContent = value;
    return node;
}

export function by_id<T extends HTMLElement = HTMLElement>(id: string): T {
    const node = document.getElementById(id);

    if (!node) {
        throw new Error(`화면 항목을 찾지 못했어요. ${id}`);
    }

    return node as T;
}

export function error_message(error: unknown): string {
    return error instanceof Error ? error.message : "처리하지 못했어요.";
}

let notice_timer = 0;

export function notice(message: string): void {
    const box = by_id("notice");
    const dialog = document.querySelector("dialog[open]");

    (dialog ?? document.body).append(box);
    box.textContent = message;

    window.clearTimeout(notice_timer);

    notice_timer = window.setTimeout(() => {
        box.textContent = "";
    }, 3500);
}

export function failed(error: unknown): void {
    notice(error_message(error));
}

export async function send(action: PanelAction): Promise<PanelReply> {
    const reply = await chrome.runtime.sendMessage({
        to: "background",
        ...action
    }) as PanelReply | undefined;

    if (!reply?.ok) {
        throw new Error(reply?.error ?? "확장 연결을 확인해 주세요.");
    }

    return reply;
}

export function button(
    label: string,
    action: () => unknown,
    class_name = ""
): HTMLButtonElement {
    const node = el("button", class_name, label);

    node.type = "button";

    node.addEventListener("click", () => {
        try {
            const result = action();

            if (result instanceof Promise) {
                node.disabled = true;

                void result.catch(failed).finally(() => {
                    node.disabled = false;
                });
            }
        } catch (error) {
            failed(error);
        }
    });

    return node;
}

export function hint(text: string): HTMLParagraphElement {
    return el("p", "hint", text);
}

export function row(...children: HTMLElement[]): HTMLDivElement {
    const box = el("div", "row");
    box.append(...children);
    return box;
}

export function card(
    parent: HTMLElement,
    title: string,
    initial = false,
    summary = "",
    nested = false
) {
    const box = el("section", nested ? "stock-card" : "card");
    const body = el("div", "card-body");
    const arrow = el("span", "fold-arrow");
    const line = el("p", "fold-summary", summary);
    const origin = parent.id || parent.closest("[id]")?.id || "공통";
    const key = `fold:${origin}:${title}`;

    let open = initial;

    try {
        const stored = localStorage.getItem(key);

        if (stored !== null) {
            open = stored === "1";
        }
    } catch {
        // 브라우저가 화면 상태 저장을 막아도 설정은 사용할 수 있다.
    }

    const head = button("", () => show(!open), "fold-head");

    // 두 화면 조작 창에서는 제목 옆에 요약을 적어 한 줄로 만든다.
    const inline = document.body.classList.contains("split");

    head.append(el("strong", "", title));
    if (inline) head.append(line);
    head.append(arrow);
    box.append(head);
    if (!inline) box.append(line);
    box.append(body);
    parent.append(box);

    function show(next: boolean, remember = true): void {
        open = next;
        body.hidden = !open;
        line.hidden = open || !line.textContent;
        arrow.textContent = open ? "접기 ▲" : "펼치기 ▼";
        head.setAttribute("aria-expanded", String(open));

        if (remember) {
            try {
                localStorage.setItem(key, open ? "1" : "0");
            } catch {
                // 접힘 상태를 저장하지 못해도 현재 화면은 그대로 유지한다.
            }
        }
    }

    if (!inline) line.addEventListener("click", () => show(true));
    show(open, false);

    return {
        box,
        body,
        head,
        show,
        summary: (text: string) => {
            line.textContent = text;
            line.hidden = open || !text;
        }
    };
}

export function switch_row(
    parent: HTMLElement,
    label: string,
    change: (value: boolean) => void,
    id = ""
): HTMLInputElement {
    const line = el("label", "setting-line");
    const input = el("input", "switch");

    input.type = "checkbox";
    input.setAttribute("role", "switch");

    if (id) {
        input.id = id;
    }

    input.addEventListener("change", () => change(input.checked));
    line.append(el("span", "", label), input);
    parent.append(line);

    return input;
}

export function number_row(
    parent: HTMLElement,
    label: string,
    id: string,
    min: number,
    max: number,
    change: (value: number) => void,
    unit = ""
) {
    const box = el("div", "number-box");
    const line = el("label", "setting-line");
    const input = el("input", unit ? "number stock-number" : "number");
    const error = el("p", "field-error");

    input.id = id;
    input.type = "number";
    input.min = String(min);
    input.max = String(max);
    input.step = "1";
    input.required = true;
    input.inputMode = "numeric";
    input.setAttribute("aria-label", label);

    error.id = `${id}-error`;
    error.setAttribute("role", "alert");
    input.setAttribute("aria-describedby", error.id);

    line.append(el("span", "", label), input);

    if (unit) {
        line.append(el("span", "unit", unit));
    }

    box.append(line, error);
    parent.append(box);

    function validate(): boolean {
        const valid = input.checkValidity()
            && Number.isSafeInteger(input.valueAsNumber);

        error.textContent = valid ? "" : `${min}부터 ${max}까지 입력해 주세요.`;
        input.setAttribute("aria-invalid", String(!valid));
        return valid;
    }

    input.addEventListener("input", () => {
        if (validate()) {
            change(input.valueAsNumber);
        }
    });

    input.addEventListener("change", () => {
        if (validate()) {
            change(input.valueAsNumber);
        }
    });

    return { input, error, validate };
}

export function choice(
    parent: HTMLElement,
    names: readonly string[],
    pick: (index: number) => void
) {
    const box = el("div", "segment");

    const buttons = names.map((name, index) => {
        const item = button(name, () => pick(index));

        item.setAttribute("aria-label", name);
        box.append(item);
        return item;
    });

    parent.append(box);

    return (selected: number) => {
        buttons.forEach((item, index) => {
            const on = index === selected;

            item.textContent = `${on ? "✓ " : ""}${names[index]}`;
            item.setAttribute("aria-pressed", String(on));
        });
    };
}

export function modal(title: string, description = "") {
    const previous = document.querySelector<HTMLDialogElement>("dialog[open]");

    previous?.close();

    const dialog = el("dialog", "popup");
    const header = el("div", "popup-header");
    const body = el("div", "popup-body");
    const footer = el("div", "popup-footer");
    const heading = el("h2", "", title);

    dialog.setAttribute("aria-label", title);
    header.append(heading);

    if (description) {
        header.append(el("p", "", description));
    }

    dialog.append(header, body, footer);
    document.body.append(dialog);

    dialog.addEventListener("close", () => {
        const message = dialog.querySelector("#notice");

        if (message) {
            document.body.append(message);
        }

        dialog.remove();
    }, { once: true });

    dialog.showModal();

    const close = () => dialog.close();

    function actions(
        left = "닫기",
        right = "",
        action?: () => unknown,
        danger = false
    ): HTMLButtonElement | null {
        footer.replaceChildren();

        if (left) {
            footer.append(button(left, close));
        }

        if (right && action) {
            const ok = button(right, action, danger ? "stop" : "primary");

            footer.append(ok);
            return ok;
        }

        return null;
    }

    actions();

    return { dialog, header, heading, body, footer, actions, close };
}

export function confirm_window(
    title: string,
    message: string,
    label: string,
    action: () => unknown,
    danger = false
): void {
    const view = modal(title);

    view.body.append(hint(message));

    view.actions("취소", label, async () => {
        await action();
        view.close();
    }, danger);
}

export async function copy_text(value: string, message: string): Promise<void> {
    try {
        await navigator.clipboard.writeText(value);
        notice(message);
    } catch {
        notice("복사하지 못했어요. 창을 앞에 두고 다시 눌러 주세요.");
    }
}
