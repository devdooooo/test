import {
    REPORT_STORAGE,
    UNDEAD_STORAGE,
    read_undead,
    read_report,
    report_summary
} from "../core/report.ts";
import { raw_log_text, summary_text } from "./round_store.ts";
import {
    button,
    by_id,
    card,
    el,
    hint,
    modal,
    notice,
    send
} from "./ui.ts";

async function open_report(): Promise<void> {
    const stored = await chrome.storage.local.get([REPORT_STORAGE, UNDEAD_STORAGE]);
    const list = read_report(stored[REPORT_STORAGE]);

    const popup = modal("📊 사냥 기록");
    const text = el("pre", "report-text", report_summary(list, Date.now(), read_undead(stored[UNDEAD_STORAGE])));

    let armed = false;

    popup.dialog.id = "report-dialog";
    popup.body.append(text);

    const clear = button("기록 지우기", async () => {
        if (!armed) {
            armed = true;
            clear.textContent = "한 번 더 누르면 지움";
            return;
        }

        await send({ action: "report_clear" });

        text.textContent = report_summary([]);
        armed = false;
        clear.textContent = "기록 지우기";
        notice("기록을 지웠어요");
    });

    clear.id = "report-clear";
    clear.style.color = "#D93636";

    popup.footer.prepend(clear);
}

function open_problem(): void {
    const popup = modal("문제 신고");
    const note = el("textarea");

    popup.dialog.id = "problem-dialog";
    note.id = "problem-note";
    note.placeholder = "어떤 문제였나요? (선택)";
    note.maxLength = 500;
    note.rows = 4;

    popup.body.append(note);

    popup.actions("취소", "보내기", async () => {
        notice("보내는 중…");

        const reply = await send({
            action: "report_problem",
            note: note.value.trim()
        });

        popup.close();
        notice(reply.message ?? "보냈어요.");
    });

    note.focus();
}

async function save_file(name: string, read: () => Promise<string>): Promise<void> {
    const text = await read();

    if (!text) {
        notice("아직 저장된 로그가 없어요");
        return;
    }

    const url = URL.createObjectURL(new Blob([text], { type: "text/plain;charset=utf-8" }));
    const link = el("a");
    link.href = url;
    link.download = name;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 10_000);
}

export function install_reports(): void {
    const page = by_id("reports");
    const report = card(page, "사냥 기록", true);
    const problem = card(page, "문제 신고", true);

    const open = button("📊 사냥 기록 보기", open_report, "primary");
    const send_problem = button("📤 문제 신고", open_problem, "primary");

    open.id = "report-open";
    send_problem.id = "problem-open";

    report.body.append(
        hint("경험치를 1회·시간·일·주 단위로 보여 줘요."),
        open
    );

    problem.body.append(
        hint("최근 기록(글자)만 관리자에게 보내요. 화면·영상은 보내지 않고, 7일 뒤 지워져요."),
        send_problem
    );

    const log = card(page, "로그 저장", true);
    const summary = button("요약 로그 저장", () => save_file("dudu_summary.jsonl", summary_text));
    const raw = button("원본 로그 저장", () => save_file("dudu_raw_log.txt", raw_log_text));

    summary.id = "summary-save";
    raw.id = "raw-save";
    log.body.append(
        hint("요약 로그는 한 판에 한 줄씩 계속 보관해요.\n원본 로그는 최근 50판만 보관해요."),
        summary,
        raw
    );

    page.append(by_id("copy-card"), by_id("admin-card"));
}
