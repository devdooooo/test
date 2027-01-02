import {
    ATTACK_STORAGE, attack_summary, debuff_action, debuff_result
} from "../core/attack_report.ts";
import type { AttackCount } from "../core/attack_report.ts";
import { DEBUFF_NAMES } from "../core/debuff.ts";
import { page_lane, product_key } from "./lane_id.ts";
import { button, el, hint, modal } from "./ui.ts";

const DAY = 86_400_000;
const LOG_ROWS = 50;

function stamp(at: number): string {
    const d = new Date(at);
    const two = (n: number) => String(n).padStart(2, "0");
    return `${d.getMonth() + 1}/${d.getDate()} ${two(d.getHours())}:${two(d.getMinutes())}:${two(d.getSeconds())}`;
}

function table(head: readonly string[], rows: readonly (readonly string[])[]): HTMLElement {
    const box = el("table", "attack-table");
    const top = el("tr");
    top.append(...head.map((name) => el("th", "", name)));
    box.append(top, ...rows.map((row) => {
        const line = el("tr");
        line.append(...row.map((value) => el("td", "", value)));
        return line;
    }));
    return box;
}

const low = (n: AttackCount) => n.low === null ? "–" : `${n.low}%`;

/** ATS 매니저의 공격·디버프 기록 창 */
export async function open_attacks(): Promise<void> {
    const key = product_key(ATTACK_STORAGE, "ats", page_lane);
    let raw: unknown;
    let week = false;

    async function load(): Promise<void> {
        raw = (await chrome.storage.local.get(key))[key];
    }

    await load();
    const popup = modal("🛡 공격 리포트");
    popup.dialog.id = "attack-dialog";
    const filters = el("div", "report-filters");
    const body = el("div", "report-places");

    for (const [name, value] of [["오늘", false], ["7일", true]] as const) {
        const control = button(name, () => {
            week = value;
            render();
        });
        control.value = String(value);
        filters.append(control);
    }

    function render(): void {
        for (const control of filters.querySelectorAll("button")) {
            control.setAttribute("aria-pressed", String(control.value === String(week)));
        }

        const today = new Date().setHours(0, 0, 0, 0);
        const a = attack_summary(raw, week ? today - 6 * DAY : today);
        body.replaceChildren();

        if (!a.log.length && !a.debuffs.length) {
            body.append(hint("아직 공격·디버프 기록이 없어요. 이 버전부터 기록해요."));
            return;
        }

        const n = a.total;
        body.append(el("p", "attack-total",
            `공격 ${n.groups}회 · 텔레포트 ${n.tele}회 · 위험 귀환 ${n.home}회 · 최저 HP ${low(n)}`));
        if (a.souls) body.append(hint(`소울로 보이는 텔레포트 ${a.souls}번은 빼고 셌어요.`));

        if (a.debuffs.length) {
            const count = new Map(a.debuff_counts.map((item) => [item.name, item.count]));
            const names = Object.values(DEBUFF_NAMES);
            body.append(el("h3", "", "디버프"),
                table(names, [names.map((name) => `${count.get(name) ?? 0}번`)]));
        }

        if (a.peak !== null) {
            body.append(el("p", "attack-total", `가장 위험한 시간대 ${a.peak}시 ~ ${(a.peak + 1) % 24}시`));
        }

        const cells = (c: AttackCount) => [String(c.groups), String(c.tele), String(c.home)];
        body.append(el("h3", "", "시간대별"), table(
            ["시간", "공격", "텔레포트", "귀환", "디버프", "최저 HP"],
            a.hours.map((row) => [`${row.hour}시`, ...cells(row.count), String(row.debuffs), low(row.count)])
        ));

        if (a.places.length) {
            body.append(el("h3", "", "사냥터별"), table(
                ["사냥터", "공격", "텔레포트", "귀환", "최저 HP"],
                a.places.map((row) => [row.place, ...cells(row.count), low(row.count)])
            ));
        }

        const log = [
            ...a.log.map((row) => ({ at: row.at, text: `${row.why} · HP ${row.before}% → ${row.hp}% · `
                + `${row.home ? "귀환" : "텔레포트"} · ${row.place}${row.soul ? " · 소울로 보임" : ""}` })),
            ...a.debuffs.map((row) => ({ at: row.at, text: [
                row.names.join(" · "), debuff_action(row), debuff_result(row), row.place
            ].filter(Boolean).join(" · ") }))
        ].sort((x, y) => y.at - x.at);

        body.append(el("h3", "", `기록 ${log.length}건`));
        for (const row of log.slice(0, LOG_ROWS)) {
            body.append(el("p", "attack-log", `${stamp(row.at)}  ${row.text}`));
        }
        if (log.length > LOG_ROWS) body.append(hint(`이전 기록 ${log.length - LOG_ROWS}건이 더 있어요.`));
    }

    popup.body.append(filters, body);
    render();

    const changed = (changes: Record<string, chrome.storage.StorageChange>, area: string) => {
        if (area === "local" && key in changes) void load().then(render).catch(() => undefined);
    };
    chrome.storage.onChanged.addListener(changed);
    popup.dialog.addEventListener("close", () => {
        chrome.storage.onChanged.removeListener(changed);
    }, { once: true });
}
