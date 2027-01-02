import { valid_icon } from "../core/slot_check.ts";
import type {
    Eyes,
    Hit,
    ImageName,
    Look,
    MenuLine,
    PortalView
} from "../core/eyes.ts";
import { DEBUFF_IDS } from "../core/eyes.ts";
import type { Point } from "../core/ports.ts";
import type {
    DamageView, DebuffId,
    SlotView, ExpView, PotionState,
    UserTemplate, UserTemplateName
} from "../core/eyes.ts";
import { valid_template } from "../core/user_templates.ts";
import { LIST_SIZE } from "../core/shop_reading.ts";
import { valid_scene_ask } from "./protocol.ts";
import type { SlotValue } from "../core/slots.ts";
import type { SceneAsk } from "./protocol.ts";

const REQUEST_MS = 3000;

// 동시 요청마다 양보한 시간이 다르므로 요청 단위로 바깥 재시도 한도에도 돌려준다.
const delays = new WeakMap<Promise<unknown>, { ms: number }>();

export function deferred_ms(request: Promise<unknown>): number {
    return delays.get(request)?.ms ?? 0;
}
const WIDTH = 1440;
const HEIGHT = 1080;
const THUMB_SIZE = 72 * 42;

const PLACES = new Set([
    "OREN", "TALK", "TRIA", "KENT", "HEINE", "GIRAN",
    "SILVER", "WALL", "INN", "LAND", "SHADOW"
]);

const ZONES = new Set(["SAFE", "NORMAL", "COMBAT", "UNKNOWN"]);

const LOOK_FIELDS = [
    "at", "sequence", "hp", "mp", "zone", "zone_seen",
    "town_combat", "place", "other_place", "ats", "ats_time", "black"
];

type Timer = ReturnType<typeof setTimeout>;

interface Pending {
    defer(paused: boolean): void;
    timer: Timer;
    answer: (value: unknown) => void;
    fail: (error: Error) => void;
}

interface Waiting {
    after: number;
    timer: Timer;
    resolve: (look: Look | null) => void;
    reject: (error: Error) => void;
}

type Sender = (message: SceneAsk) => void;

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object"
        && value !== null
        && !Array.isArray(value);
}

function fields(value: Record<string, unknown>, names: readonly string[]): boolean {
    return Object.keys(value).length === names.length
        && names.every((name) => Object.hasOwn(value, name));
}

function finite(value: unknown, low: number, high: number): value is number {
    return typeof value === "number"
        && Number.isFinite(value)
        && value >= low
        && value <= high;
}

function integer(value: unknown, low: number, high: number): value is number {
    return finite(value, low, high) && Number.isSafeInteger(value);
}

function percent(value: unknown): boolean {
    return value === null || finite(value, 0, 100);
}

function coordinates(value: Record<string, unknown>): boolean {
    return finite(value.x, 0, WIDTH) && value.x < WIDTH
        && finite(value.y, 0, HEIGHT) && value.y < HEIGHT;
}

function point(value: unknown): value is Point {
    return record(value)
        && fields(value, ["x", "y"])
        && coordinates(value);
}

function mp_amount(value: unknown): boolean {
    return value === undefined || value === null
        || (record(value)
            && fields(value, ["current", "maximum"])
            && integer(value.maximum, 1, 99999)
            && integer(value.current, 0, value.maximum));
}

export function valid_look(value: unknown, now: number): value is Look {
    return record(value)
        && fields(value, Object.hasOwn(value, "mp_count")
            ? [...LOOK_FIELDS, "mp_count"] : LOOK_FIELDS)
        && mp_amount(value.mp_count)
        && integer(value.at, now - 1500, now + 100)
        && integer(value.sequence, 1, Number.MAX_SAFE_INTEGER)
        && percent(value.hp)
        && percent(value.mp)
        && typeof value.zone === "string"
        && ZONES.has(value.zone)
        && typeof value.zone_seen === "boolean"
        && typeof value.town_combat === "boolean"
        && (!value.town_combat || value.zone === "SAFE")
        && (value.place === null
            || (typeof value.place === "string" && PLACES.has(value.place)))
        && typeof value.other_place === "boolean"
        && typeof value.ats === "boolean"
        && typeof value.ats_time === "boolean"
        && finite(value.black, 0, 1);
}

function hit(value: unknown): value is Hit {
    return record(value)
        && fields(value, [
            "x", "y", "left", "top", "width", "height", "score", "yellow"
        ])
        && coordinates(value)
        && integer(value.left, 0, WIDTH - 1)
        && integer(value.top, 0, HEIGHT - 1)
        && integer(value.width, 1, WIDTH)
        && integer(value.height, 1, HEIGHT)
        && value.left + value.width <= WIDTH
        && value.top + value.height <= HEIGHT
        && finite(value.x, value.left, value.left + value.width)
        && finite(value.y, value.top, value.top + value.height)
        && finite(value.score, -1.001, 1.001)
        && typeof value.yellow === "boolean";
}

function portal_view(value: unknown): value is PortalView | null {
    if (value === null) {
        return true;
    }

    const now = Date.now();

    if (!record(value)
        || !fields(value, ["at", "label", "clear", "pick"])
        || !integer(value.at, now - REQUEST_MS - 1500, now + 100)
        || !point(value.label)
        || typeof value.clear !== "boolean") {
        return false;
    }

    const pick = value.pick;

    return pick === null || (record(pick)
        && fields(pick, ["x", "y", "free", "visible"])
        && coordinates(pick)
        && finite(pick.free, 0, WIDTH * HEIGHT)
        && finite(pick.visible, 0, WIDTH * HEIGHT));
}

function menu_line(value: unknown): value is MenuLine {
    return record(value)
        && fields(value, ["y", "yellow"])
        && integer(value.y, 0, HEIGHT - 1)
        && typeof value.yellow === "boolean";
}

function list<T>(
    value: unknown,
    limit: number,
    valid: (item: unknown) => item is T
): value is T[] {
    if (!Array.isArray(value) || value.length > limit) {
        return false;
    }

    for (let i = 0; i < value.length; i++) {
        if (!valid(value[i])) {
            return false;
        }
    }

    return true;
}

export function valid_slot_view(value: unknown): value is SlotView {
    if (!record(value)
        || !fields(value, ["tab", "slots", ...["ranges", "travel", "icon"].filter(k => Object.hasOwn(value, k))])
        || (Object.hasOwn(value, "icon") && !valid_icon(value.icon, value.tab))
        || (Object.hasOwn(value, "travel") && (!Array.isArray(value.travel)
            || value.travel.length !== 8 || !Array.from(value.travel).every(k =>
                k === null || (value.tab !== null && ["home", "scroll", "spell"].includes(k)))))
        || (Object.hasOwn(value, "ranges")
            && (!Array.isArray(value.ranges) || value.ranges.length !== 8))
        || !(value.tab === null || integer(value.tab, 1, 3))
        || !Array.isArray(value.slots)
        || value.slots.length !== 8) {
        return false;
    }

    for (let i = 0; i < 8; i++) {
        const slot: unknown = value.slots[i];

        if (value.tab === null && slot !== null) {
            return false;
        }

        if (slot !== null && slot !== "empty" && slot !== "none"
            && !integer(slot, 0, 99999)) {
            return false;
        }

        if (Array.isArray(value.ranges)) {
            const range: unknown = value.ranges[i];

            if (range === null) {
                if (typeof slot === "number" || slot === "empty") {
                    return false;
                }

                continue;
            }

            if (value.tab === null || slot === "none"
                || !record(range) || !fields(range, ["lo", "hi"])
                || !integer(range.lo, 0, 99999)
                || !integer(range.hi, range.lo, 99999)) {
                return false;
            }

            if (typeof slot === "number"
                && (range.lo !== slot || range.hi !== slot)) {
                return false;
            }

            if (slot === "empty" && (range.lo !== 0 || range.hi !== 0)) {
                return false;
            }

            if (slot === null && range.lo === range.hi) {
                return false;
            }
        }
    }

    return true;
}

function invalid(): Error {
    return new Error("화면 판독 응답이 올바르지 않습니다.");
}

function read_number(value: unknown, maximum: number): number | null {
    if (value === null || integer(value, 0, maximum)) {
        return value;
    }

    // 범위를 넘는 숫자는 잘못 읽은 것이다. 응답 오류로 멈추지 않고 못 읽은 것으로 본다.
    if (integer(value, 0, Number.MAX_SAFE_INTEGER)) {
        return null;
    }

    throw invalid();
}

function read_bytes(value: unknown, length: number): Uint8Array | null {
    if (value === null) {
        return null;
    }

    if (!Array.isArray(value) || value.length !== length
        || Object.keys(value).length !== length) {
        throw invalid();
    }

    const bytes = new Uint8Array(length);

    for (let i = 0; i < length; i++) {
        const v: unknown = value[i];

        if (!integer(v, 0, 255)) {
            throw invalid();
        }

        bytes[i] = v;
    }

    return bytes;
}

// 사냥을 다시 시작해도 지난 요청 번호를 재사용하지 않는다.
let request_id = 0;

export class RemoteEyes implements Eyes {
    observed?: (view: SlotView) => void;
    private readonly send: Sender;
    private readonly pending = new Map<number, Pending>();
    private readonly waiting = new Set<Waiting>();
    private latest: Look | null = null;
    private closed = false;

    constructor(send: Sender) {
        this.send = send;
    }

    look(): Look | null {
        if (this.closed || !this.latest) {
            return null;
        }

        const age = Date.now() - this.latest.at;

        return age >= -100 && age <= 1500 ? this.latest : null;
    }

    next(after: number, timeout: number): Promise<Look | null> {
        if (this.closed) {
            return Promise.reject(new Error("화면 읽기 연결이 끊어졌습니다."));
        }

        const latest = this.look();

        if (latest && latest.sequence > after) {
            return Promise.resolve(latest);
        }

        if (!Number.isFinite(timeout) || timeout <= 0) {
            return Promise.resolve(null);
        }

        return new Promise((resolve, reject) => {
            const waiter: Waiting = {
                after,
                resolve,
                reject,
                timer: setTimeout(() => {
                    this.waiting.delete(waiter);
                    resolve(null);
                }, timeout)
            };

            this.waiting.add(waiter);
        });
    }

    receive(message: unknown): void {
        if (this.closed || !record(message)) {
            return;
        }

        if (message.action === "look") {
            const value = message.look;

            if (!valid_look(value, Date.now())) {
                return;
            }

            if (this.latest && (value.sequence <= this.latest.sequence
                || value.at < this.latest.at)) {
                return;
            }

            this.latest = { ...value };

            for (const waiter of this.waiting) {
                if (value.sequence > waiter.after) {
                    clearTimeout(waiter.timer);
                    this.waiting.delete(waiter);
                    waiter.resolve(this.latest);
                }
            }

            return;
        }

        if (message.action === "defer" && integer(message.id, 1, Number.MAX_SAFE_INTEGER)
            && typeof message.paused === "boolean") {
            this.pending.get(message.id)?.defer(message.paused);
            return;
        }

        if (message.action !== "answer"
            || !integer(message.id, 1, Number.MAX_SAFE_INTEGER)) {
            return;
        }

        const pending = this.pending.get(message.id);

        if (!pending) {
            return;
        }

        this.pending.delete(message.id);
        clearTimeout(pending.timer);

        const has_error = Object.hasOwn(message, "error");
        const has_value = Object.hasOwn(message, "value");

        if (has_error === has_value) {
            pending.fail(invalid());
            return;
        }

        if (has_error) {
            pending.fail(typeof message.error === "string"
                && message.error.length > 0
                && message.error.length <= 200
                ? new Error(message.error)
                : invalid());
            return;
        }

        pending.answer(message.value);
    }

    disconnect(): void {
        if (this.closed) {
            return;
        }

        this.closed = true;
        this.latest = null;

        const error = new Error("화면 읽기 연결이 끊어졌습니다.");

        for (const pending of this.pending.values()) {
            clearTimeout(pending.timer);
            pending.fail(error);
        }

        this.pending.clear();

        for (const waiter of this.waiting) {
            clearTimeout(waiter.timer);
            waiter.reject(error);
        }

        this.waiting.clear();
    }

    private ask<T>(
        make: (id: number) => SceneAsk,
        decode: (value: unknown) => T,
        timeout = REQUEST_MS
    ): Promise<T> {
        if (this.closed) {
            return Promise.reject(new Error("화면 읽기 연결이 끊어졌습니다."));
        }

        if (!Number.isFinite(timeout) || timeout <= 0) {
            return Promise.reject(new Error("화면 판독 시간이 지났습니다."));
        }

        const id = ++request_id;
        const limit = Math.min(REQUEST_MS, timeout);

        const delay = { ms: 0 };
        const request = new Promise<T>((resolve, reject) => {
            let end = Date.now() + limit;
            let since = 0;
            const expire = () => {
                this.pending.delete(id);
                reject(new Error(limit === REQUEST_MS
                    ? "화면 판독 응답이 3초를 넘었습니다."
                    : "사냥 화면 판독 시간이 지났습니다."));
            };
            const timer = setTimeout(expire, limit);

            let kind = "?";

            this.pending.set(id, {
                timer,
                defer(paused) {
                    const now = Date.now();
                    if (paused === Boolean(since)) return;
                    clearTimeout(this.timer);
                    if (paused) {
                        since = now;
                        this.timer = setTimeout(expire, REQUEST_MS);
                    } else {
                        delay.ms += now - since;
                        end += now - since;
                        since = 0;
                        this.timer = setTimeout(expire, Math.max(0, end - now));
                    }
                },
                fail: reject,
                answer(value) {
                    try {
                        resolve(decode(value));
                    } catch (error) {
                        // 어떤 판독이 거절됐는지 기록에 남긴다. 화면 값은 적지 않는다.
                        reject(error instanceof Error
                            ? new Error(`${error.message} (${kind})`) : error);
                    }
                }
            });

            try {
                const message = make(id);

                if (!valid_scene_ask(message)) {
                    throw new Error("화면 판독 요청이 올바르지 않습니다.");
                }

                kind = message.kind === "find" ? `find ${message.name}` : message.kind;
                this.send(message);
            } catch (error) {
                clearTimeout(timer);
                this.pending.delete(id);
                reject(error);
            }
        });
        delays.set(request, delay);
        return request;
    }

    find(name: ImageName, timeout = REQUEST_MS): Promise<Hit[]> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "find", name }),
            (value) => {
                if (!list(value, 4096, hit)) {
                    throw invalid();
                }

                return value;
            },
            timeout
        );
    }

    portal(
        previous: boolean,
        avoid: readonly Point[],
        timeout = REQUEST_MS
    ): Promise<PortalView | null> {
        return this.ask(
            (id) => ({
                action: "ask",
                id,
                kind: "portal",
                previous,
                avoid: avoid.map(({ x, y }) => ({ x, y }))
            }),
            (value) => {
                if (!portal_view(value)) {
                    throw invalid();
                }

                return value;
            },
            timeout
        );
    }

    slots(timeout = REQUEST_MS, spellCell?: number, iconCell?: number): Promise<SlotView> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "slots", ...(iconCell === undefined ? {} : { iconCell }), ...(spellCell === undefined ? {} : { spellCell }) }),
            (value) => {
                if (!valid_slot_view(value)) {
                    throw invalid();
                }

                const result: SlotView = {
                    tab: value.tab,
                    slots: Array.from<SlotValue>(value.slots)
                };

                if (value.icon) result.icon = { ...value.icon };
                if (value.travel) result.travel = [...value.travel];
                if (value.ranges) {
                    result.ranges = value.ranges.map((range) =>
                        range ? { lo: range.lo, hi: range.hi } : null);
                }

                this.observed?.(result);
                return result;
            },
            timeout
        );
    }

    equip(timeout = REQUEST_MS): Promise<1 | 2 | null> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "equip" }),
            (value) => {
                if (value !== 1 && value !== 2 && value !== null) {
                    throw invalid();
                }

                return value;
            },
            timeout
        );
    }

    lines(timeout = REQUEST_MS): Promise<MenuLine[]> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "lines" }),
            (value) => {
                if (!list(value, HEIGHT, menu_line)) {
                    throw invalid();
                }

                return value;
            },
            timeout
        );
    }

    shop_qty(point: Point, timeout = REQUEST_MS): Promise<number | null> {
        return this.ask(
            (id) => ({
                action: "ask", id, kind: "shop_qty",
                point: { x: point.x, y: point.y }
            }),
            (value) => read_number(value, 9999),
            timeout
        );
    }

    unit_price(point: Point, timeout = REQUEST_MS): Promise<number | null> {
        return this.ask(
            (id) => ({
                action: "ask", id, kind: "unit_price",
                point: { x: point.x, y: point.y }
            }),
            (value) => read_number(value, 9999999),
            timeout
        );
    }

    buy_total(timeout = REQUEST_MS): Promise<number | null> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "buy_total" }),
            (value) => read_number(value, 2147483647),
            timeout
        );
    }

    exp(timeout = REQUEST_MS): Promise<ExpView | null> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "exp" }),
            (value) => {
                if (value === null) {
                    return null;
                }

                if (!record(value) || !fields(value, ["level", "pct"])
                    || !(value.level === null || integer(value.level, 1, 99))
                    || !finite(value.pct, 0, 100)) {
                    throw invalid();
                }

                return { level: value.level, pct: value.pct };
            },
            timeout
        );
    }

    entry_scan(enabled: boolean): Promise<void> {
        return this.ask(
            id => ({ action: "ask", id, kind: enabled ? "entry_fast" : "entry_normal" }),
            value => { if (value !== true) throw invalid(); }, REQUEST_MS
        );
    }

    pickup(fresh: boolean) {
        return this.ask(id => ({ action: "ask", id, kind: fresh ? "pickup_start" : "pickup" }), value => {
            if (!record(value) || !integer(value.nalppa, 0, 792) || !integer(value.mamul, 0, 792)
                || typeof value.strange !== "boolean") throw invalid();
            return { nalppa: value.nalppa, mamul: value.mamul, strange: value.strange };
        });
    }

    meat(timeout = REQUEST_MS): Promise<import("../core/meat_reading.ts").MeatView> {
        return this.ask(id => ({ action: "ask", id, kind: "meat" }), value => {
            if (!record(value) || !integer(value.sequence, 0, Number.MAX_SAFE_INTEGER)
                || !percent(value.pct) || typeof value.bag !== "boolean"
                || typeof value.label !== "boolean" || !integer(value.count, 0, 99999)
                || !(value.scroll === null || integer(value.scroll, 0, 600))
                || !(value.row === null || point(value.row))
                || !Array.isArray(value.items) || value.items.length > 32
                || !value.items.every(p => point(p) && p.x >= 1125 && p.x <= 1345
                    && p.y >= 70 && p.y <= 565)) throw invalid();
            return { sequence: value.sequence, bag: value.bag, label: value.label,
                count: value.count, pct: read_number(value.pct, 100), items: value.items,
                scroll: value.scroll, row: value.row };
        }, timeout);
    }

    debuffs(only?: DebuffId, timeout = REQUEST_MS): Promise<DebuffId[]> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "debuffs", ...(only ? { only } : {}) }),
            (value) => {
                if (!Array.isArray(value) || value.length > DEBUFF_IDS.length) throw invalid();
                const found = DEBUFF_IDS.filter((name) => value.includes(name));
                if (found.length !== value.length) throw invalid();
                return found;
            },
            timeout
        );
    }

    damage(timeout = REQUEST_MS): Promise<DamageView> {
        return this.ask((id) => ({ action: "ask", id, kind: "damage" }), (value) => {
            if (!record(value) || typeof value.label !== "boolean") throw invalid();
            return { label: value.label, value: read_number(value.value, 9999) };
        }, timeout);
    }

    weight(timeout = REQUEST_MS): Promise<number | null> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "weight" }),
            (value) => read_number(value, 100),
            timeout
        );
    }

    shop_list(timeout = REQUEST_MS): Promise<Uint8Array | null> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "shop_list" }),
            (value) => read_bytes(value, LIST_SIZE),
            timeout
        );
    }

    blue_potion(timeout = REQUEST_MS): Promise<PotionState> {
        return this.ask<PotionState>(
            (id) => ({ action: "ask", id, kind: "blue_potion" }),
            (value) => {
                if (value !== "ON" && value !== "OFF" && value !== "UNKNOWN") {
                    throw invalid();
                }

                return value;
            },
            timeout
        );
    }

    exp_recover(timeout = REQUEST_MS): Promise<boolean | null> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "exp_recover" }),
            (value) => {
                if (value !== null && typeof value !== "boolean") {
                    throw invalid();
                }

                return value;
            },
            timeout
        );
    }

    ats_setup() {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "ats_setup" }),
            value => {
                if (!record(value) || !Array.isArray(value.flags)
                    || !value.flags.every(f => typeof f === "string")
                    || typeof value.at !== "number" || !Number.isFinite(value.at)
                    || typeof value.slots !== "string" || !/^(?:[TX-]{16}|[SAHX-]{18})?$/.test(value.slots)) throw invalid();
                return { at: value.at, flags: value.flags as string[], slots: value.slots };
            }
        );
    }

    bookmark_top(timeout = REQUEST_MS): Promise<Point | null> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "bookmark_top" }),
            (value) => {
                if (value === null) return null;
                if (!point(value) || !integer(value.x, 421, 461) || value.y !== 84) throw invalid();
                return value;
            },
            timeout
        );
    }

    ats_sample(timeout = 100) {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "ats_sample" }),
            (value) => {
                if (record(value) && fields(value, ["exp", "cooldown"]) && "cooldown" in value) {
                    const { exp, cooldown } = value;
                    if (cooldown !== null && typeof cooldown !== "boolean") throw invalid();
                    if (exp === null) return { exp, cooldown, light: [] };
                    if (!record(exp) || !fields(exp, ["level", "pct"])
                        || !(exp.level === null || integer(exp.level, 1, 99))
                        || !finite(exp.pct, 0, 100)) throw invalid();
                    return { cooldown, light: [], exp: { level: exp.level, pct: exp.pct } };
                }
                if (!record(value) || !fields(value, ["exp", "light"])
                    || !Array.isArray(value.light) || value.light.length !== 32
                    || !value.light.every(v => integer(v, 0, 1520))) throw invalid();
                const exp = value.exp;
                const light: number[] = value.light;
                if (exp === null) return { exp: null, light };
                if (!record(exp) || !fields(exp, ["level", "pct"])
                    || !(exp.level === null || integer(exp.level, 1, 99))
                    || !finite(exp.pct, 0, 100)) throw invalid();
                return { light, exp: { level: exp.level, pct: exp.pct } };
            },
            timeout
        );
    }

    undead_sample(point: Point, timeout = 150) {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "undead_sample", point: { x: point.x, y: point.y } }),
            (value) => {
                if (!record(value) || !fields(value, ["glow", "exp"])
                    || !(value.glow === null || integer(value.glow, 0, 24000))) throw invalid();
                const exp = value.exp;
                if (exp === null) return { glow: value.glow, exp: null };
                if (!record(exp) || !fields(exp, ["level", "pct"])
                    || !(exp.level === null || integer(exp.level, 1, 99))
                    || !finite(exp.pct, 0, 100)) throw invalid();
                return { glow: value.glow, exp: { level: exp.level, pct: exp.pct } };
            },
            timeout
        );
    }

    crop_template(
        name: UserTemplateName,
        point: Point,
        timeout = REQUEST_MS
    ): Promise<UserTemplate | null> {
        return this.ask(
            (id) => ({
                action: "ask", id, kind: "crop_template", name,
                point: { x: point.x, y: point.y }
            }),
            (value) => {
                if (value === null) {
                    return null;
                }

                if (!valid_template(value)) {
                    throw invalid();
                }

                const left = Math.round(point.x) - Math.floor(value.w / 2);
                const top = Math.round(point.y) - Math.floor(value.h / 2);

                if (left < 0 || top < 0
                    || left + value.w > WIDTH || top + value.h > HEIGHT) {
                    throw invalid();
                }

                return { w: value.w, h: value.h, v: value.v.slice() };
            },
            timeout
        );
    }

    thumb(timeout = REQUEST_MS): Promise<Uint8Array | null> {
        return this.ask(
            (id) => ({ action: "ask", id, kind: "thumb" }),
            (value) => {
                if (value === null) {
                    return null;
                }

                if (!Array.isArray(value) || value.length !== THUMB_SIZE) {
                    throw invalid();
                }

                const result = new Uint8Array(THUMB_SIZE);

                for (let i = 0; i < THUMB_SIZE; i++) {
                    const pixel: unknown = value[i];

                    if (!integer(pixel, 0, 255)) {
                        throw invalid();
                    }

                    result[i] = pixel;
                }

                return result;
            },
            timeout
        );
    }
}
