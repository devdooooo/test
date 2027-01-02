import { hourly_text, pct, report_duration, report_groups, read_report, REPORT_STORAGE } from "../core/report.ts";
import { action_enabled, action_label, uses_tab } from "../core/turn_settings.ts";
import { arrow_threshold, stock_enabled } from "../core/supply.ts";
import { slot_cell } from "../core/slot_check.ts";
import { page_lane, product_key } from "./lane_id.ts";
import { watch_settings } from "./settings_store.ts";
import type { TurnSettings } from "../core/turn_settings.ts";
import type { PanelState } from "./protocol.ts";
import { by_id, el, send } from "./ui.ts";

export function install_dashboard() {
    const style = el("link");
    style.rel = "stylesheet";
    style.href = "split.css";
    document.head.append(style);
    const header = document.querySelector("header")!;
    const top = el("div", "lane-top");
    const side = el("span");
    const auth = el("button");
    auth.onclick = () => by_id("license-open").click();
    top.append(by_id("product"), side, by_id("video-selector"), auth);
    const controls = document.querySelector(".controls")!;
    const setup = by_id("ats-setup");
    const info = by_id("ats-setup-info");
    setup.title = info.textContent;
    controls.append(by_id("disconnect"), setup);
    by_id("stop").textContent = "■ 멈춤";
    const halt = by_id("halt");
    halt.tabIndex = 0;
    halt.setAttribute("role", "button");
    halt.setAttribute("aria-expanded", "false");
    halt.onclick = () => halt.setAttribute("aria-expanded", String(halt.getAttribute("aria-expanded") !== "true"));
    halt.onkeydown = event => {
        if (event.key === " " || event.key === "Enter") {
            event.preventDefault();
            halt.click();
        }
    };

    const bars = el("div", "bars");
    const meters = ["HP", "MP"].map(label => {
        const bar = el("div", "bar " + label.toLowerCase());
        const fill = el("u");
        const value = el("em", "", "—");
        bar.append(fill, value);
        bars.append(el("span", "", label), bar);
        return (amount: string) => {
            fill.style.width = amount === "—" ? "0%" : amount;
            value.textContent = amount;
        };
    });
    const stats = el("div", "metrics");
    const [turn, duration, gain, rate] = ["턴", "사냥 시간", "경험치", "시간당"].map(label => {
        const box = el("div");
        const value = el("b", "", "—");
        box.append(el("span", "", label), value);
        stats.append(box);
        return value;
    }) as [HTMLElement, HTMLElement, HTMLElement, HTMLElement];
    rate.title = "오늘 기록 기준";
    const items = el("div", "items");
    const tabs = by_id("tabs");
    for (const id of ["reports", "settings", "shortcuts", "images", "home"]) {
        const tab = tabs.querySelector<HTMLElement>('[data-page="' + id + '"]')!;
        tab.textContent = id === "home" ? "더보기" : tab.lastChild!.textContent;
        tabs.append(tab);
    }
    header.append(top, controls, by_id("video-message"), halt, by_id("hunt-status"), bars, stats,
        el("h3", "", "물품"), items, tabs);
    by_id("home").prepend(info, by_id("shortcut"));
    let current: PanelState | undefined;
    let asking = false;
    let report_key = "";
    let drawn_minute = -1;
    chrome.storage.onChanged.addListener((changes, area) => {
        if (area === "local" && report_key in changes) drawn_minute = -1;
    });
    async function tick() {
        if (!current || asking) return;
        asking = true;
        const product = current.product;
        const key = product_key(REPORT_STORAGE, product, page_lane);
        try {
            // 시간당은 기록 창의 오늘 집계다. 저장되거나 분이 바뀔 때만 갱신한다.
            const minute = Math.floor(Date.now() / 60000);
            if (report_key !== key || minute !== drawn_minute) {
                report_key = key;
                drawn_minute = minute;
                const stored = await chrome.storage.local.get(key);
                if (product !== current.product) return;
                rate.textContent = hourly_text(report_groups(read_report(stored[key])).today);
            }
            const { live } = await send({ action: "report_live" });
            if (product !== current.product) return;
            duration.textContent = live && live.phase !== "ready" ? report_duration(live.hunt_ms) : "—";
            gain.textContent = live?.gain == null ? "—" : pct(live.gain);
        } catch {
            drawn_minute = -1;
            duration.textContent = gain.textContent = rate.textContent = "—";
        } finally {
            asking = false;
        }
    }
    setInterval(() => void tick(), 1000);

    let settings: TurnSettings | undefined;
    function draw_items() {
        const state = current;
        const s = settings;
        if (!state || !s || state.product !== s.product) {
            items.replaceChildren();
            return;
        }
        const rows = [];
        for (const action of ["arrow", "red", "home", "tele", "scroll", "whet", "inn", "potion", "ware1", "ware2"] as const) {
            if (!uses_tab(s, action) || !action_enabled(s, action) || (action === "tele" && s.tele_magic)) continue;
            const count = state.slot_counts?.[slot_cell(s, action)];
            const min = action === "arrow" ? (s.buy_arrow ? arrow_threshold(s) : s.arrow_on ? s.arrow_min : 1)
                : action === "whet" ? s.dmg_min : action === "inn" || action === "potion" ? 1
                    : action === "ware1" ? s.ware1_less : action === "ware2" ? s.ware2_less
                        : stock_enabled(s, action) ? s[`${action}_min`] : 1;
            const row = el("div", count !== undefined && (count === 0 || count < min) ? "bad" : "");
            row.append(el("span", "", action_label(s.product, action)), el("b", "", count?.toLocaleString() ?? "—"));
            rows.push(row);
        }
        items.replaceChildren(...rows);
    }
    watch_settings(value => {
        settings = value;
        draw_items();
    });

    return (state: PanelState, hp: string, mp: string) => {
        const changed = current?.product !== state.product;
        current = state;
        if (changed) {
            duration.textContent = gain.textContent = rate.textContent = "—";
            void tick();
        }
        side.textContent = state.video_side === "right" ? "오른쪽 화면" : "왼쪽 화면";
        auth.textContent = state.license?.licensed ? "인증 " + state.license.days_left + "일" : "인증 —";
        meters[0]!(hp);
        meters[1]!(mp);
        turn.previousElementSibling!.textContent = state.product === "ats" ? "사냥 횟수" : "턴";
        turn.textContent = String(state.hunt_turns);
        draw_items();
    };
}
