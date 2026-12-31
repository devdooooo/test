import {
    REPORT_STORAGE,
    UNDEAD_STORAGE,
    read_undead,
    read_report,
    pct,
    hourly_text,
    report_duration,
    report_places,
    type ReportRange,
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
    let list = read_report(stored[REPORT_STORAGE]);

    let undead = read_undead(stored[UNDEAD_STORAGE]);
    const popup = modal("📊 사냥 기록");
    const text = el("pre", "report-text", report_summary(list, Date.now(), undead));

    let armed = false;

    popup.dialog.id = "report-dialog";
    const places = el("section", "report-places");
    const filters = el("div", "report-filters");
    const rows = el("div");
    const now = Date.now();
    let range: ReportRange = "week";
    for (const [key, label] of [["today", "오늘"], ["week", "7일"], ["all", "전체"]] as const) {
        const control = button(label, () => {
            range = key;
            render();
        });
        control.value = key;
        filters.append(control);
    }

    function render(): void {
        for (const control of filters.querySelectorAll("button")) {
            control.setAttribute("aria-pressed", String(control.value === range));
        }
        rows.replaceChildren();
        const groups = report_places(list, range, now, undead);
        const modern = groups.some(row => row.place && row.modern);
        const ranked = groups.filter(row => row.place && row.count && row.modern === modern
            && (!modern || row.hourly.count));
        const best = ranked[0]?.per_hour ?? 0;
        if (!groups[0]?.place) rows.append(hint("다음 사냥부터 사냥터별로 기록돼요"));
        for (const row of groups) {
            if (!row.place) {
                rows.append(hint("이전 기록 (사냥터 정보 없음) · " + row.count + "회"));
                continue;
            }
            const item = el("div", "report-place");
            const name = el("strong", "", row.place);
            if (ranked.length > 1 && row === ranked[0]) name.append(el("span", "best", "최고"));
            const metrics = el("div", "report-metrics");
            const gain = el("div");
            gain.append(el("small", "", "경험치"), el("b", "", row.count ? pct(row.gain) : "—"));
            const rate = el("div");
            const { percent, hit, miss } = row.rate;
            rate.append(el("small", "", "턴성공률"),
                el("b", "", percent === null ? "판정 없음" : percent + "%"),
                el("small", "", "성공 " + hit + " · 실패 " + miss));
            metrics.append(gain, rate);
            item.append(name, metrics);
            if (row.count) {
                const track = el("div", "report-track");
                const bar = el("div", "report-bar");
                bar.style.width = (best > 0 ? 100 * row.per_hour / best : 0) + "%";
                track.append(bar);
                item.append(el("div", "report-rate", "시간당 " + hourly_text(row)));
                if (ranked.includes(row)) item.append(track);
                item.append(el("small", "", "1회 평균 " + pct(row.average_gain) + " · " + row.count + "회"));
                const { count, hunt, rest, corrected } = row.hourly;
                if (count) item.append(el("small", "", "사냥 " + report_duration(Math.floor(hunt / count))
                    + " + 회복 " + report_duration(Math.floor(rest / count))));
                if (corrected) item.append(el("small", "report-adjust", "회복 시간 " + corrected + "판 보정"));
            }
            rows.append(item);
        }
    }

    places.append(el("h3", "", "사냥터별 효율"), filters, rows,
        hint("레벨이 다르면 %만으로 비교하기 어려워요"),
        hint("시간당은 사냥 + 회복 시간 기준이에요. 회복 시간이 평균에서 크게 벗어난 판은 평균으로 계산해요."));
    popup.body.append(places, text);
    render();

    const clear = button("기록 지우기", async () => {
        if (!armed) {
            armed = true;
            clear.textContent = "한 번 더 누르면 지움";
            return;
        }

        await send({ action: "report_clear" });

        list = [];
        undead = [];
        render();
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
