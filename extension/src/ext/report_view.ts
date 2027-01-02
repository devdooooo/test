import {
    REPORT_STORAGE,
    UNDEAD_STORAGE,
    read_undead,
    read_report,
    pct,
    hourly_text,
    loot_text,
    report_duration,
    report_places,
    type LiveTurn,
    type ReportRange,
    report_summary
} from "../core/report.ts";
import { settings_value, watch_settings } from "./settings_store.ts";
import { open_attacks } from "./attack_view.ts";
import type { Product } from "../core/turn_settings.ts";
import { raw_log_text, summary_text } from "./round_store.ts";
import { page_lane, product_key } from "./lane_id.ts";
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

const page_product = () => settings_value().product;

const PHASES = {
    ready: "출발 준비 중",
    hunt: "사냥 중",
    back: "귀환 중",
    rest: "회복 중"
} as const;

function live_card(live: LiveTurn, product: Product): HTMLElement[] {
    const name = el("strong", "", "지금 판");
    name.append(el("span", "live-phase", PHASES[live.phase]));
    const place = el("small", "", live.place ?? "사냥터 확인 중");

    if (live.phase === "ready") return [name, place];

    const metrics = el("div", "report-metrics");
    const gain = el("div");
    const rate = el("div");
    const judged = live.hit + live.miss;
    gain.append(el("small", "", "경험치"),
        el("b", "", live.gain === null ? "—" : pct(live.gain)));
    rate.append(el("small", "", "턴성공률"),
        el("b", "", judged ? Math.round(100 * live.hit / judged) + "%" : "판정 없음"),
        el("small", "", "성공 " + live.hit + " · 실패 " + live.miss));
    metrics.append(gain);

    if (product === "turn") {
        metrics.append(rate);
    }

    return [name, place, el("small", "", loot_text(live)), metrics, el("div", "report-rate", "사냥 " + report_duration(live.hunt_ms)
        + (live.phase === "rest" ? " + 회복 " + report_duration(live.rest_ms) : ""))];
}

/** 두 화면 조작 창에서는 한 사냥터를 두세 줄로 줄여 탭 안에 바로 보여 준다 */
function compact_place(row: ReturnType<typeof report_places>[number], product: Product, best: boolean, width: number): HTMLElement {
    const item = el("div", "report-place");
    const head = el("div", "place-head");
    const name = el("strong", "", row.place ?? "");
    const parts = [];

    if (best) name.append(el("span", "best", "최고"));
    head.append(name, el("b", "", row.count ? "시간당 " + hourly_text(row) : "—"));

    if (row.count) {
        parts.push("경험치 " + pct(row.gain), row.count + "회");
        if (row.count > 1) parts.push("1회 평균 " + pct(row.average_gain));
    }

    if (product === "turn") {
        const { percent, hit, miss } = row.rate;
        parts.push("턴성공률 " + (percent === null ? "판정 없음" : percent + "% (" + hit + "/" + (hit + miss) + ")"));
    }

    const { count, hunt, rest, corrected } = row.hourly;

    if (count) {
        parts.push("사냥 " + report_duration(Math.floor(hunt / count))
            + " + 회복 " + report_duration(Math.floor(rest / count)));
    }

    if (corrected) parts.push("회복 시간 " + corrected + "판 보정");
    parts.push(loot_text(row));
    item.append(head);

    if (row.count) {
        const track = el("div", "report-track");
        const bar = el("div", "report-bar");

        bar.style.width = width + "%";
        track.append(bar);
        item.append(track);
    }

    item.append(el("small", "", parts.join(" · ")));
    return item;
}

interface ReportView {
    current: HTMLElement;
    places: HTMLElement;
    text: HTMLElement;
    clear: HTMLButtonElement;
    close(): void;
}

/** [visible]이 false인 동안에는 실시간 값을 묻지 않는다 */
async function report_view(product: Product, compact: boolean, visible: () => boolean): Promise<ReportView> {
    const REPORT_KEY = product_key(REPORT_STORAGE, product, page_lane);
    const UNDEAD_KEY = product_key(UNDEAD_STORAGE, product, page_lane);
    let list: ReturnType<typeof read_report> = [];
    let undead: ReturnType<typeof read_undead> = [];

    async function load(): Promise<void> {
        const stored = await chrome.storage.local.get([REPORT_KEY, UNDEAD_KEY]);
        list = read_report(stored[REPORT_KEY]);
        undead = read_undead(stored[UNDEAD_KEY]);
    }

    await load();
    const text = el("pre", "report-text");
    const current = el("section", "report-place report-live");
    current.hidden = true;

    let armed = false;

    const places = el("section", "report-places");
    const filters = el("div", "report-filters");
    const rows = el("div");
    let range: ReportRange = "week";
    let drawn = 0;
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
        const now = Date.now();
        drawn = Math.floor(now / 60_000);
        const summary = report_summary(list, now, undead, product);
        // 같은 글이면 그대로 두어 드래그한 선택이 풀리지 않게 한다.
        if (text.textContent !== summary) text.textContent = summary;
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
            if (compact) {
                rows.append(compact_place(row, product, ranked.length > 1 && row === ranked[0],
                    best > 0 && ranked.includes(row) ? 100 * row.per_hour / best : 0));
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
            metrics.append(gain);

            if (product === "turn") {
                metrics.append(rate);
            }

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
            item.append(el("small", "", loot_text(row)));
            rows.append(item);
        }
    }

    places.append(el("h3", "", "사냥터별 효율"), filters, rows,
        hint("레벨이 다르면 %만으로 비교하기 어려워요"),
        hint("시간당은 사냥 + 회복 시간 기준이에요. 회복 시간이 평균에서 크게 벗어난 판은 평균으로 계산해요."));
    render();

    // 판이 저장되면 고른 기간, 스크롤, 지우기 확인 상태를 둔 채 숫자만 다시 그린다.
    const changed = (changes: Record<string, chrome.storage.StorageChange>, area: string) => {
        if (area === "local" && (REPORT_KEY in changes || UNDEAD_KEY in changes)) {
            void load().then(render).catch(() => undefined);
        }
    };
    let asking = false;

    async function tick(): Promise<void> {
        // 날짜와 최근 60분 기준이 넘어가도 맞게 1분마다 다시 계산한다.
        if (!visible()) return;
        if (Math.floor(Date.now() / 60_000) !== drawn) render();
        if (asking) return;
        asking = true;

        try {
            const { live } = await send({ action: "report_live" });
            current.hidden = !live;
            current.replaceChildren(...(live ? live_card(live, product) : []));
        } catch {
            current.hidden = true;
        } finally {
            asking = false;
        }
    }

    chrome.storage.onChanged.addListener(changed);
    const timer = setInterval(() => void tick(), 1000);
    void tick();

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
        armed = false;
        clear.textContent = "기록 지우기";
        notice("기록을 지웠어요");
    });

    clear.id = "report-clear";
    clear.style.color = "#D93636";

    return {
        current, places, text, clear,
        close() {
            clearInterval(timer);
            chrome.storage.onChanged.removeListener(changed);
        }
    };
}

async function open_report(): Promise<void> {
    // 창을 연 동안에는 처음 고른 프로그램의 기록만 보여 준다.
    const view = await report_view(page_product(), false, () => true);
    const popup = modal("📊 사냥 기록");

    popup.dialog.id = "report-dialog";
    popup.body.append(view.current, view.places, view.text);
    popup.dialog.addEventListener("close", view.close, { once: true });
    popup.footer.prepend(view.clear);
}

/** 기록 탭 맨 위에 사냥 효율을 바로 보여 준다. 프로그램을 바꾸면 다시 그린다. */
function inline_report(page: HTMLElement): void {
    const box = el("section", "report-inline");
    let product: Product | null = null;
    let view: ReportView | null = null;

    box.id = "report-inline";
    page.prepend(box);

    watch_settings((value) => {
        if (value.product === product) return;
        product = value.product;

        const wanted = value.product;

        void report_view(wanted, true, () => !page.hidden).then((next) => {
            if (wanted !== product) {
                next.close();
                return;
            }

            view?.close();
            view = next;
            box.replaceChildren(next.places, next.current, next.text, next.clear);
        }).catch(() => {
            if (wanted === product) product = null;
        });
    });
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
    const split = document.body.classList.contains("split");
    const report = card(page, "사냥 기록", true);
    const problem = card(split ? by_id("home") : page, "문제 신고", true);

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

    const attack = card(page, "공격 리포트", true);
    const open_attack = button("🛡 공격 리포트 보기", open_attacks, "primary");
    open_attack.id = "attack-open";
    attack.box.dataset.only = "ats";
    attack.body.append(
        hint("공격받은 횟수, 디버프, 위험한 시간대를 30일 동안 보관해요.\n[사냥 기록]의 기록 지우기를 누르면 함께 지워져요."),
        open_attack
    );
    report.box.after(attack.box);

    page.append(by_id("copy-card"), by_id("admin-card"));

    if (split) {
        report.box.remove();
        inline_report(page);
    }
}
