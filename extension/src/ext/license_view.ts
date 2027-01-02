import type { LicenseState } from "./license.ts";
import type { PanelState } from "./protocol.ts";
import {
    button,
    by_id,
    card,
    copy_text,
    el,
    failed,
    hint,
    modal,
    notice,
    row,
    send
} from "./ui.ts";

let app_name = "턴사냥";
let latest: LicenseState | null = null;
let update_card: (() => void) | null = null;
let update_dialog: (() => void) | null = null;

export function render_license(state: PanelState): void {
    latest = state.license;
    app_name = state.product === "ats" ? "PC ATS 매니저" : "턴사냥";

    by_id("admin-card").hidden = !state.admin_mode;

    update_card?.();
    update_dialog?.();
}

export function install_license(parent: HTMLElement): void {
    const view = card(parent, "인증");
    const line = hint("");
    const banner = by_id<HTMLButtonElement>("license-banner");
    const title = by_id("brand-title");

    const open = button("🔑 인증하기", open_license, "primary");
    open.id = "license-open";
    view.body.append(line, open);

    update_card = () => {
        const status = latest?.status_text ?? "인증 상태 확인 중…";

        line.textContent = latest ? `${status}\n기기코드 ${latest.code}` : status;
        line.classList.toggle("bad", latest !== null && !latest.can_run);
        view.summary(status);

        banner.hidden = latest?.licensed === true;
        banner.textContent = `${status}\n인증하러 가기 ▼`;
        banner.classList.toggle("bad", latest !== null && !latest.can_run);
    };

    banner.addEventListener("click", () => {
        view.show(true);

        view.box.scrollIntoView({
            behavior: "smooth",
            block: "center"
        });
    });

    let taps = 0;
    let last_tap = 0;
    let checking = false;

    title.addEventListener("click", () => {
        const now = performance.now();

        taps = now - last_tap < 600 ? taps + 1 : 1;
        last_tap = now;

        if (taps < 7 || checking) {
            return;
        }

        taps = 0;
        checking = true;

        void send({ action: "admin", op: "toggle" }).then((reply) => {
            render_license(reply.state);

            if (reply.message) {
                notice(reply.message);
            }
        }).catch(failed).finally(() => {
            checking = false;
        });
    });

    by_id("admin-off").addEventListener("click", () => {
        void send({ action: "admin", op: "off" }).then((reply) => {
            render_license(reply.state);
            notice("관리자 모드 꺼짐");
        }).catch(failed);
    });

    update_card();

    void send({ action: "license", op: "load" }).then(async (reply) => {
        render_license(reply.state);

        const checked = await send({ action: "license", op: "check" });
        render_license(checked.state);
    }).catch((error: unknown) => {
        if (!latest) {
            failed(error);
        }
    });
}

export function open_license(): void {
    if (document.getElementById("license-dialog")?.hasAttribute("open")) {
        return;
    }

    const view = modal("🔑 인증");
    const status = el("p");
    const code = el("div", "code-box");
    const input = el("textarea");
    const key_box = el("div");
    const error = el("p", "field-error");

    let checking = false;

    view.dialog.id = "license-dialog";
    status.id = "license-status";
    code.id = "license-code";
    input.id = "license-key";
    input.placeholder = "인증키 붙여넣기";
    input.autocomplete = "off";
    input.rows = 3;
    input.spellcheck = false;
    key_box.hidden = true;

    const key_button = button("인증키 입력 ▼", () => {
        show_key(key_box.hidden === true);
    });

    function show_key(open: boolean): void {
        key_box.hidden = !open;
        key_button.textContent = open ? "인증키 입력 ▲" : "인증키 입력 ▼";
        key_button.setAttribute("aria-expanded", String(open));

        if (open) {
            input.focus();
        }
    }

    const register = button("등록", async () => {
        error.textContent = "";

        try {
            const reply = await send({
                action: "license",
                op: "register",
                key: input.value.trim()
            });

            render_license(reply.state);
            input.value = "";
            show_key(false);
            notice(reply.message ?? "인증됐어요!");
        } catch (reason) {
            error.textContent = reason instanceof Error
                ? reason.message : "인증키를 확인해 주세요.";
        }
    }, "primary");

    register.id = "license-register";
    register.style.width = "100%";
    key_box.append(input, error, register);

    const copy = button("코드 복사", () => {
        if (latest) {
            return copy_text(latest.code, "기기코드를 복사했어요");
        }
    });

    const share = button("코드 보내기", () => {
        if (latest) {
            return copy_text(
                `두두 ${app_name} 인증 요청\n기기코드: ${latest.code}`,
                "인증 요청 글을 복사했어요"
            );
        }
    });

    async function check(): Promise<void> {
        if (checking) {
            return;
        }

        checking = true;
        status.textContent = "확인 중…";

        try {
            const reply = await send({ action: "license", op: "check" });

            render_license(reply.state);
        } catch (reason) {
            failed(reason);
        } finally {
            checking = false;
            draw();
        }
    }

    const retry = button("다시 확인", check, "primary");
    retry.id = "license-check";

    function draw(): void {
        if (!checking) {
            status.textContent = latest?.status_text ?? "인증 상태 확인 중…";
        }

        status.classList.toggle("bad", Boolean(latest && !latest.can_run));
        code.textContent = latest?.code ?? "확인 중…";
        copy.disabled = !latest;
        share.disabled = !latest;
    }

    view.body.append(
        status,
        hint("기기코드를 관리자에게 보내 주세요.\n등록되면 [다시 확인]을 눌러 주세요."),
        code,
        row(copy, share),
        retry,
        key_button,
        key_box
    );

    update_dialog = draw;

    view.dialog.addEventListener("close", () => {
        if (update_dialog === draw) {
            update_dialog = null;
        }

        input.value = "";
    });

    draw();
    void check();
}
