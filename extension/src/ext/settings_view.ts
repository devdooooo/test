import { schedule_label } from "../core/scheduled_stop.ts";
import {
    DEFAULT_TURN_SETTINGS,
    LIMITS,
    NONE,
    TURN_TABS,
    set_turn_route,
    set_route_place
} from "../core/turn_settings.ts";
import type {
    BooleanSetting,
    NumberSetting,
    TurnSettings
} from "../core/turn_settings.ts";
import {
    PORTAL_PLACES,
    PC_PLACES,
    place_blocked
} from "../core/hunt_loop.ts";
import { live_buy_hint } from "../core/live_items.ts";
import { validate_hunt_settings } from "./hunt_settings.ts";
import { install_shortcut_panel } from "./shortcut_panel.ts";
import {
    change_settings,
    load_settings,
    settings_idle,
    settings_value,
    watch_settings
} from "./settings_store.ts";
import {
    by_id,
    card,
    choice,
    el,
    failed,
    hint,
    notice,
    number_row,
    switch_row
} from "./ui.ts";
import type { PanelAction, PanelState } from "./protocol.ts";

type Draw = (settings: TurnSettings) => void;
type Edit = (settings: TurnSettings) => void;

function on_off(value: boolean): string {
    return value ? "켜짐" : "꺼짐";
}

export function install_settings_view(
    request: (action: PanelAction) => Promise<void>,
    refresh: () => void
) {
    const page = by_id("settings");
    const fields = by_id<HTMLFieldSetElement>("hunt-fields");
    const route = by_id<HTMLSelectElement>("hunt-route");
    const place = by_id<HTMLSelectElement>("hunt-place");
    const start = by_id<HTMLButtonElement>("hunt-start");
    const status = by_id("hunt-status");
    const sound = by_id<HTMLInputElement>("sound-enabled");
    const quick = by_id<HTMLButtonElement>("quick");

    const draws: Draw[] = [];
    const numbers = new Map<NumberSetting, ReturnType<typeof number_row>>();
    const shortcuts = install_shortcut_panel(shortcut_changed, refresh);

    let draft: TurnSettings = { ...DEFAULT_TURN_SETTINGS };
    let ready = false;
    let starting = false;
    let writing = 0;
    let save_failed = false;
    let hunting = false;
    let shortcut_error = "";

    by_id("shortcuts").append(by_id("shortcut-settings"));

    // 기존 시험에서 사용하는 선택 상자는 같은 요소를 유지한다.
    route.hidden = true;
    place.hidden = true;

    const old_numbers = new Map<NumberSetting, HTMLInputElement>([
        ["hp_return", by_id<HTMLInputElement>("hunt-hp")],
        ["mp_return", by_id<HTMLInputElement>("hunt-mp")],
        ["turns", by_id<HTMLInputElement>("hunt-turns")]
    ]);

    fields.replaceChildren(route, place);
    fields.className = "stack";
    fields.style.border = "0";
    fields.style.margin = "0";
    fields.style.padding = "0";
    fields.style.minWidth = "0";
    page.append(fields);

    function draw(): void {
        for (const update of draws) {
            update(draft);
        }

        shortcuts.fill(draft);
        shortcut_error = shortcuts.render(draft);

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
    }

    function edit(change: Edit): void {
        if (!ready || starting || hunting || shortcuts.scanning()) {
            return;
        }

        const before = { ...draft };
        change(draft);

        const keys = (Object.keys(draft) as (keyof TurnSettings)[])
            .filter((key) => before[key] !== draft[key]);

        if (!keys.length) {
            refresh();
            return;
        }

        const patch = Object.fromEntries(keys.map((key) => [key, draft[key]]));

        draw();
        writing++;
        shortcuts.saved("저장 중…");

        void change_settings((settings) => {
            Object.assign(settings, patch);
        }, false).then(() => {
            save_failed = false;

            if (writing === 1) {
                shortcuts.saved("저장했어요");
            }
        }).catch(() => {
            save_failed = true;
            shortcuts.saved("저장 실패");
            notice("ATS 사냥 설정을 저장하지 못했어요.");
        }).finally(() => {
            writing--;

            if (!writing) {
                draft = settings_value();
                draw();
            }

            refresh();
        });

        refresh();
    }

    function shortcut_changed(): void {
        edit((settings) => shortcuts.read(settings));
    }

    function fold(
        name: string,
        summary: (settings: TurnSettings) => string,
        open = false
    ): HTMLElement {
        const view = card(fields, name, open);

        draws.push((s) => view.summary(summary(s)));
        return view.body;
    }

    function toggle(
        parent: HTMLElement,
        key: BooleanSetting,
        label: string
    ): void {
        const input = switch_row(parent, label, (value) => {
            edit((settings) => {
                settings[key] = value;
            });
        }, `setting-${key}`);

        draws.push((s) => {
            input.checked = s[key];
        });
    }

    function num(
        parent: HTMLElement,
        key: NumberSetting,
        label: string,
        unit = ""
    ): void {
        const [min, max] = LIMITS[key];
        const old = old_numbers.get(key);
        const id = old?.id ?? `setting-${key}`;

        const field = number_row(parent, label, id, min, max, (value) => {
            if ((key === "mp_return" && value >= draft.mp_full)
                || (key === "mp_full" && value <= draft.mp_return)) {
                field.error.textContent = "MP 귀환은 MP 회복 목표보다 낮게 입력해 주세요.";
                field.input.setAttribute("aria-invalid", "true");
                refresh();
                return;
            }

            edit((settings) => {
                settings[key] = value;
            });
        }, unit);

        numbers.set(key, field);
        if (key === "stop_min") field.input.step = "10";

        field.input.addEventListener("input", refresh);
        field.input.addEventListener("change", refresh);

        draws.push((s) => {
            if (document.activeElement !== field.input
                && field.input.getAttribute("aria-invalid") !== "true") {
                field.input.value = String(s[key]);
            }
        });
    }

    function binary_choice(
        parent: HTMLElement,
        key: BooleanSetting,
        names: readonly string[]
    ): void {
        const render = choice(parent, names, (index) => {
            edit((s) => {
                s[key] = index === 1;
            });
        });

        draws.push((s) => render(s[key] ? 1 : 0));
    }

    const turns = fold("목표 횟수", (s) =>
        s.turns === 0 ? "무제한" : `${s.turns}회 후 종료`, true);
    num(turns, "turns", "반복 횟수 (0 = 무제한)");

    const areas = ["일반 · 축순", "PC방 · 오라클"];
    const place_card = fold("사냥터", (s) => {
        const name = s.route === "PC"
            ? PC_PLACES[s.place]?.name : PORTAL_PLACES[s.place];

        return `${areas[s.route === "PC" ? 1 : 0]} · ${name ?? ""}`;
    }, true);

    const draw_route = choice(place_card, areas, (index) => {
        edit((s) => set_turn_route(s, index === 1 ? "PC" : "SCROLL"));
    });

    place_card.append(el("p", "small-title", "ATS 장소"));

    const locations = el("div");
    place_card.append(locations);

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
                        edit((next) => set_route_place(next, next.route, index));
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

    function legacy_place_change(): void {
        const target = route.value === "PC" ? "PC" : "SCROLL";
        const destination = Number(place.value);

        edit((s) => {
            set_turn_route(s, target);
            set_route_place(s, target, destination);
            shortcuts.read(s);
        });
    }

    route.addEventListener("change", legacy_place_change);
    place.addEventListener("change", legacy_place_change);

    function short_keep(name: string, on: boolean, less: number, keep: number) {
        return `${name} ${on && less > 0 ? keep : "꺼짐"}`;
    }

    const stock = fold("자동 구매", (s) => [
        short_keep("축순", s.buy_scroll, s.scroll_min, s.scroll_keep),
        s.tele_magic ? "순간이동 마법"
            : short_keep("순간이동", s.buy_tele, s.tele_min, s.tele_keep),
        short_keep("귀환", s.buy_home, s.home_min, s.home_keep)
    ].join(" · "));

    stock.append(hint("출발 전에 개수를 확인하고 부족한 만큼 구매해요."));

    function stock_item(
        name: string,
        on: "buy_scroll" | "buy_tele" | "buy_home",
        less: "scroll_min" | "tele_min" | "home_min",
        keep: "scroll_keep" | "tele_keep" | "home_keep"
    ): void {
        const item = card(stock, name, false, "", true);
        const inner = el("div");
        const values = el("div");
        const example = hint("");

        if (on === "buy_tele") {
            binary_choice(item.body, "tele_magic", ["주문서", "마법"]);
        }
        toggle(on === "buy_tele" ? inner : item.body, on, "자동 구매");
        item.body.append(inner);

        if (on === "buy_home") {
            binary_choice(inner, "home_clan", ["귀환", "혈맹 귀환"]);
        }

        inner.append(values);

        num(values, less, "구매 기준", "개 미만");
        num(values, keep, "채울 개수", "개");
        values.append(example);

        if (on === "buy_scroll") {
            values.append(hint("트리아 시장 최저가로 구매해요."));
        }

        draws.push((s) => {
            const magic = on === "buy_tele" && s.tele_magic;
            const a = s[less];
            const b = s[keep];

            inner.hidden = on === "buy_tele" ? magic : !s[on];

            const message = live_buy_hint(a, b);
            example.classList.toggle("bad", Boolean(message));
            example.textContent = on === "buy_tele" && !s[on] ? "자동 구매가 꺼져 있어요." : message
                ?? `${a - 1}개 남으면 ${b - a + 1}개 구매`;

            const prefix = on === "buy_home" && s.home_clan ? "혈맹 귀환 " : "";

            item.summary(magic ? "마법 사용"
                : prefix + (s[on] && a > 0 ? `${a} 미만 → ${b}` : "꺼짐"));
        });
    }

    stock_item("축순", "buy_scroll", "scroll_min", "scroll_keep");
    stock_item("순간이동", "buy_tele", "tele_min", "tele_keep");
    stock_item("귀환", "buy_home", "home_min", "home_keep");

    const back = fold("귀환 · MP 회복", (s) =>
        (s.loop_on ? `${s.loop_min}분마다 귀환 · ` : "")
        + `MP ${s.mp_return}% · HP ${s.hp_return}% 이하면 귀환`
    );

    toggle(back, "loop_on", "시간마다 귀환해서 다시 준비");
    num(back, "loop_min", "사냥 시간 (분)");
    toggle(back, "stop_on", "예약 종료");
    num(back, "stop_min", "종료까지 (분, 10분 단위)");
    const schedule = document.createElement("p");
    schedule.setAttribute("role", "status");
    back.append(schedule);
    draws.push((s) => {
        schedule.textContent = schedule_label(s) + " · 단축키에서 귀환 키를 지정하세요. 재시작해도 예약은 유지됩니다.";
    });
    num(back, "mp_return", "귀환 MP (% 이하)");
    num(back, "hp_return", "귀환 HP (% 이하)");
    num(back, "move_hp", "오렌 설벽 귀환 HP (% 이하)");
    num(back, "mp_full", "출발 MP (% 이상)");
    num(back, "rest_max_min", "MP 회복 제한 시간 (분)");
    toggle(back, "death_resume", "사망 후 사냥 재개");
    num(back, "death_wait_min", "사망 후 대기 (분)");
    toggle(back, "urgent_resume", "비상 귀환 후 사냥 재개");
    toggle(back, "trouble_resume", "문제 생기면 귀환 후 재개");

    back.append(hint(
        "마을에서 HP·MP, 물품, 단축키를 확인한 뒤 다시 사냥해요.\n"
        + "10분 안에 2번 재개하고 또 문제가 생기면 멈춰요."
    ));

    const danger = fold("위험할 때 텔레포트", (s) =>
        `HP ${s.hp_tele_on ? `${s.tele_hp}% 이하` : "꺼짐"}`
        + (s.tele_drop > 0 ? ` · 1초에 ${s.tele_drop}%` : "")
    );

    toggle(danger, "hp_tele_on", "HP가 낮으면 텔레포트");
    num(danger, "tele_hp", "텔레포트 HP (% 이하)");

    danger.append(hint(
        "한 번 이동한 뒤에는 HP가 10% 넘게 회복하거나 10% 더 줄면 다시 이동해요."
    ));

    num(danger, "tele_drop", "1초 안에 HP가 줄면 텔레포트\n(%, 0 = 끔)");
    danger.append(hint("귀환 HP 이하면 텔레포트하지 않고 귀환해요."));

    const tele = fold("텔레포트", (s) =>
        `화살 유지 ${s.tele_idle_sec}초 · 최대 ${s.tele_max_sec}초`
    );

    num(tele, "tele_idle_sec", "화살이 줄지 않을 때 (초, 잔량 확인 시)");
    num(tele, "tele_max_sec", "최대 간격 (초, 0 = 끔)");

    const elf = fold("소울 · 힐", (s) => on_off(s.soul_on || s.heal_on));
    elf.append(hint("단축키에서 소울과 힐을 먼저 지정하세요. 익힐 사용 시 힐 칸에 익힐을 지정하세요."));
    toggle(elf, "soul_on", "소울 후 힐 사용");
    num(elf, "soul_hp", "소울 최소 HP", "%");
    num(elf, "soul_sec", "기본 간격", "초");
    num(elf, "soul_low", "MP 50% 이하 간격", "초");
    num(elf, "soul_high", "MP 80% 이상 간격", "초");
    num(elf, "heal_delay", "소울 후 힐 대기", "초");
    toggle(elf, "greater", "익힐 1회 (끄면 일반 힐 2회)");
    toggle(elf, "heal_on", "주기 힐 사용");
    num(elf, "heal_hp", "힐 사용 HP 이하", "%");
    num(elf, "heal_mp", "힐 최소 MP", "%");
    num(elf, "heal_sec", "주기 힐 간격", "초");
    const arrow_card = fold("화살", (s) => on_off(s.arrow_on));
    arrow_card.append(hint("화살 칸은 누르지 않고 3초마다 읽어요. 부족 2회면 귀환하고 자동 구매가 꺼져 있으면 멈춰요. 판독 실패 3회면 귀환 후 멈춰요."));
    toggle(arrow_card, "arrow_on", "화살 잔량 확인");
    toggle(arrow_card, "buy_arrow", "하이네 시반 · 은 화살 자동 구매");
    num(arrow_card, "arrow_keep", "보충 목표", "발");
    arrow_card.append(hint("말하는 두루마리 즐겨찾기에 [하이네] 무기 방어구 상인을 등록하세요. 5발 단위로 구매해요."));
    num(arrow_card, "arrow_min", "귀환 화살 잔량 이하", "발");


    const sell = fold("자동 판매", (s) => !s.sell_nalppa
        ? "꺼짐" : s.sell_mamul ? "날빠 · 마물의 기운" : "날빠");

    toggle(sell, "sell_nalppa", "날빠 판매");

    sell.append(hint(
        "사냥 후 무게가 50% 이상이면 오렌 비우스에게 판매해요.\n"
        + "말하는 두루마리 즐겨찾기에 '[오렌] 텔레포터'가 필요해요."
    ));

    toggle(sell, "sell_mamul", "마물의 기운도 판매");

    const gear = fold("장비 세트 · 버프", (s) => s.set_swap
        ? "지능 2번 · MP 회복 1번" : "지능 1번 · MP 회복 2번");

    gear.append(el("p", "small-title", "지능 세트 번호"));
    binary_choice(gear, "set_swap", ["1번", "2번"]);
    gear.append(hint("MP 회복 세트는 나머지 번호를 써요."));
    num(gear, "buff_gap_ms", "세트·버프 간격 (1000 = 1초)");

    const potion = fold("파란물약", (s) => s.potion_on
        ? `${s.potion_tab} 탭 · ${s.potion === NONE ? "안 씀" : s.potion}`
        : "꺼짐");

    toggle(potion, "potion_on", "여관에서 자동 사용");
    potion.append(hint("여관에서 MP를 채울 때 효과가 꺼져 있으면 마셔요."));
    potion.append(el("p", "small-title", "퀵슬롯 탭"));

    const draw_potion = choice(potion, TURN_TABS, (index) => {
        edit((s) => {
            s.potion_tab = TURN_TABS[index]!;
        });
    });

    const potion_key = el("select");
    const potion_line = el("label", "setting-line");

    potion_key.id = "setting-potion-key";
    potion_key.add(new Option("안 씀", NONE));

    for (let index = 5; index <= 12; index++) {
        potion_key.add(new Option(`F${index}`, `F${index}`));
    }

    potion_key.addEventListener("change", () => {
        edit((s) => {
            s.potion = potion_key.value;
        });
    });

    potion_line.append(el("span", "", "파란물약"), potion_key);
    potion.append(potion_line);

    draws.push((s) => {
        draw_potion(TURN_TABS.indexOf(s.potion_tab));
        potion_key.value = s.potion;
    });

    const etc = fold("실행 · 알림", (s) =>
        `소리 ${on_off(sound.checked)} · 두루마리 대기 ${s.talk_wait_ms}ms`
    );

    num(etc, "talk_wait_ms", "말하는 두루마리 이동 대기\n(1000 = 1초)");
    etc.append(by_id("sound-row"));

    sound.addEventListener("change", draw);
    sound.addEventListener("sound-loaded", draw);

    function invalid(): boolean {
        return [...numbers.values()].some(({ input }) =>
            input.getAttribute("aria-invalid") === "true"
        );
    }

    watch_settings((settings) => {
        if (!writing) {
            draft = settings;
            draw();
            refresh();
        }
    });

    void load_settings().then((settings) => {
        draft = settings;
        ready = true;
        quick.disabled = false;
        draw();
        refresh();
    }).catch(failed);

    start.addEventListener("click", () => {
        if (hunting) {
            void request({ action: "stop" });
            return;
        }

        if (!ready || starting || start.disabled || invalid()) {
            return;
        }

        starting = true;
        refresh();

        void (async () => {
            await settings_idle();

            if (save_failed) {
                throw new Error("설정을 저장하지 못했어요. 다시 확인해 주세요.");
            }

            const latest = settings_value();
            const checked = validate_hunt_settings(latest);
            const error = shortcuts.render(latest) || checked.error;

            if (error) {
                throw new Error(error);
            }

            if (latest.route === "SCROLL"
                && place_blocked(latest.place, latest.last_level)) {
                throw new Error("선택할 수 없는 사냥터예요");
            }

            await request({ action: "hunt", settings: checked.settings });
        })().catch(failed).finally(() => {
            starting = false;
            refresh();
        });
    });

    return (state: PanelState | null, pending: number) => {
        hunting = state?.hunting === true;

        const locked = !ready || hunting || starting;

        shortcuts.update(state, pending, locked);

        const scanning = shortcuts.scanning();

        fields.disabled = locked || scanning;
        shortcut_error = shortcuts.render(draft);

        const error = shortcut_error || validate_hunt_settings(draft).error;

        start.textContent = hunting ? "■ 정지" : "▶ 사냥 시작";
        start.className = hunting ? "stop" : "primary";

        start.disabled = !hunting && (
            locked || scanning || Boolean(error) || invalid()
            || pending > 0 || save_failed
            || state?.state !== "running"
            || !state.attached || !state.video_reader
            || state.busy || state.testing
        );

        quick.disabled = !ready || scanning || starting;

        status.textContent = hunting
            ? `${Math.max(1, state!.hunt_turns + 1)}턴 · ${state!.hunt_status}`
            : starting ? "인증 확인 중…"
                : scanning ? "단축키 칸을 읽고 있습니다."
                    : error || (invalid() ? "입력한 설정을 확인해 주세요."
                        : state?.hunt_status && state.hunt_status !== "대기"
                            ? state.hunt_status
                            : state?.state !== "running" || !state.attached
                                ? "먼저 입력을 연결해 주세요."
                                : !state.video_reader ? "원본 영상 읽기가 필요합니다."
                                    : state.testing ? "입력 시험 중입니다."
                                        : "시작할 수 있습니다.");

        status.title = status.textContent;
    };
}
