import { combo_drain } from "./combo.ts";
import { REFILL_MISS, Refill } from "./refill.ts";
import { ArrowGuard, ArrowPace, ElfSkills } from "./elf.ts";
import type { Clock, Point } from "./ports.ts";
import { CHAT_POINT } from "./geometry.ts";
import { ats_off_outside, OREN_RESULT } from "./ats_off.ts";
import { TOWNS } from "./place.ts";
import type { Eyes, Hit, ImageName, Look, MenuLine } from "./eyes.ts";
import { BLOCK, InputBlocked } from "./guard.ts";
import { DangerTele, HuntGuard } from "./danger.ts";
import type { Urgent } from "./danger.ts";
import { DeathWatch, death_window } from "./death.ts";
import {
    NormalStay, StrayNormal, TownFight, TeleGate, town_fight
} from "./zone_rules.ts";
import {
    ACTIONS, LABELS, check_turn_settings, NONE, turn_status
} from "./turn_settings.ts";
import type { TurnAction, TurnSettings } from "./turn_settings.ts";
import type { Priority } from "./input_arbiter.ts";
import { HomeEmpty, NO_TELE, SlotFailure, TurnSlots } from "./turn_slots.ts";
import {
    PcRoute, PcRouteFailure, PcFloorFailure, PcOnlyFailure, PcNormalArrival,
    PC_NORMAL_START, PC_NORMAL_ARRIVAL
} from "./pc_route.ts";
import type { TalkRouteOptions } from "./pc_route.ts";
import { MEDI_MP, MpReserve, can_medi, mp_count } from "./mp_reserve.ts";
import { InnRoute, RentBlocked } from "./inn_route.ts";
import { Meat, MeatFailure } from "./meat.ts";
import { Shop } from "./shop.ts";
import type { ShopIo } from "./shop.ts";
import { Supply, stock_enabled } from "./supply.ts";
import { UndeadHunt } from "./undead_hunt.ts";
import type { AttackEvent } from "./attack_report.ts";
import { DebuffTrack, DebuffWatch, SoulCheck, debuff_names } from "./debuff.ts";
import { earth_party, new_year } from "./town_trip.ts";
import type { TripIo } from "./town_trip.ts";
import { Warehouse } from "./warehouse.ts";
import { Weapon } from "./weapon.ts";
import {
    ResumeLimit, hunt_loop_due, place_blocked,
    refill_enough, resume_hp_goal, PORTAL_PLACES,
    EntryTries, ENTRY_AGAIN_MS, ENTRY_LIMIT, ENTRY_REST_MS
} from "./hunt_loop.ts";
import { exp_gain, exp_lost, exp_vote } from "./report.ts";
import type { Exp, LiveTurn, Turn, UndeadTotal } from "./report.ts";

// 폰의 비우스 자리(1753, 468)와 같다. PC 화면 캡처에서도 이름표 바로 아래다.
const BIUS_POINT: Point = { x: 1303, y: 468 };

export interface HuntEvents {
    pickup_done?(row: Turn): void;
    attack?(event: AttackEvent): void;
    undead_done?(total: UndeadTotal): void;
    rest_done?(info: { turn: number; report: Turn | null; restMs: number; turnMs: number }): void;
    turn_done(info: { turn: number; report: Turn | null }): void;
    level(value: number): void;
    can_run(): string | null;
}

export interface Hands {
    finish_purchase?(): Promise<void>;
    press(key_name: string, still_open?: () => Promise<boolean>): Promise<void>;
    click(point: Point, times?: 1 | 2, cursor?: boolean): Promise<void>;
}

export interface CycleOptions {
    priority?(level: Priority, remaining: number): void;
    stock?: Pick<import("./supply.ts").SupplyIo, "memory" | "warn" | "icons">;
    eyes: Eyes;
    hands: Hands;
    clock: Clock;
    settings: Partial<TurnSettings>;
    events?: HuntEvents;
    bius_point?: Point;
    report(status: string, kind: "status" | "log"): void;
}

export interface CycleResult {
    scheduled_at?: number;
    ok: boolean;
    message: string;
    turns: number;
}

type Phase = "START" | "REST" | "GO" | "ENTER" | "HUNT" | "BACK";
type Route = "urgent" | "move" | "normal" | "town" | "portal"
    | "fatal" | "time" | "frozen" | "depleted" | "slot" | "trouble";

// 멈추기 전 마지막 귀환 횟수와 한 번에 기다리는 시간
const LAST_RETURNS = 4;
const LAST_RETURN_MS = 4000;

class Finish extends Error {}
class StartChanged extends Error {}
class ScheduledReturn extends Error {}

class ReturnRequest extends Error {
    readonly route: Route;

    constructor(route: Route, message: string) {
        super(message);
        this.route = route;
    }
}

class TeleRequest extends Error {}

class Died extends Error {}

interface ResumeReason {
    urgent: boolean;
    at: number;
    why: string;
}

interface Scene {
    at: number;
    sequence: number;
    hp: number | null;
    mp: number | null;
    zone: Look["zone"];
    thumb: Uint8Array;
}

const FROZEN = "키를 눌렀는데 화면이 바뀌지 않아 멈췄어요";
const NO_INN = "여관 열쇠를 확인해 주세요";
const TIME_OVER = "오늘 ATS 이용 시간을 다 썼어요";
const NO_HP = "HP를 계속 읽지 못했어요";
const REST_HP = 90;

function in_room(r: Look): boolean {
    if (r.zone !== "SAFE" || r.town_combat) {
        return false;
    }

    if (r.place !== null) {
        return r.place === "INN";
    }

    return !r.other_place && r.black >= 0.32 && r.black <= 0.90
        && r.hp !== null && r.hp > 0;
}

function on_field(r: Look): boolean {
    return r.zone !== "SAFE" && !r.town_combat
        && (r.zone === "COMBAT" || r.zone === "UNKNOWN" || (r.ats && r.ats_time));
}

/** 입장 직후 ATS 사냥터 확인: 전투존 글자가 직접 보이면 아이콘만으로, 존을 모르면 남은시간까지 본다. */
function entry_field(r: Look): boolean {
    return r.ats && r.zone !== "NORMAL" && on_field(r)
        && (r.ats_time || (r.zone === "COMBAT" && r.zone_seen));
}

function difference(a: Uint8Array, b: Uint8Array): number {
    if (a.length === 0 || a.length !== b.length) {
        return Infinity;
    }

    let total = 0;

    for (let i = 0; i < a.length; i++) {
        total += Math.abs((a[i] ?? 0) - (b[i] ?? 0));
    }

    return total / a.length;
}

function shadow_rows(lines: MenuLine[]): MenuLine[] | null {
    const rows = lines.filter((line) => line.y <= 610)
        .sort((a, b) => a.y - b.y);

    function step(a: MenuLine | undefined, b: MenuLine | undefined): boolean {
        return a !== undefined && b !== undefined && Math.abs(b.y - a.y - 26) <= 5;
    }

    for (let i = rows.length - 4; i >= 0; i--) {
        const first = rows[i];

        if (!first || first.yellow || step(rows[i - 1], first)
            || step(rows[i + 3], rows[i + 4])) {
            continue;
        }

        if (step(first, rows[i + 1]) && step(rows[i + 1], rows[i + 2])
            && step(rows[i + 2], rows[i + 3])) {
            return rows.slice(i, i + 4);
        }
    }

    return null;
}

export class TurnCycle {
    private readonly eyes: Eyes;
    private readonly hands: Hands;
    private readonly clock: Clock;
    private readonly settings: TurnSettings;
    private readonly settings_error: string | null;
    private readonly report: CycleOptions["report"];
    private readonly slots: TurnSlots;
    private readonly events: HuntEvents | undefined;
    private readonly meat = new Meat();
    private eating = false;
    private readonly shop: Shop;
    private readonly supply: Supply;
    private readonly undead: UndeadHunt;
    private readonly resume_limit = new ResumeLimit();
    private readonly weapon: Weapon;
    private readonly debuffs = new DebuffTrack(
        () => Date.now(), (row) => this.events?.attack?.({ kind: "debuff", row })
    );
    /** 디버프 때문에 돌아왔으니 풀릴 때까지 출발하지 않는다 */
    private debuff_back = false;
    /** 수리해야 할 무기 손상도 */
    private damage = 0;
    /** 시간이 되어 돌아온 사냥까지 더한 사냥 시간 */
    private hunt_ms = 0;
    private noted_at = 0;
    private hp_log: { at: number; hp: number }[] = [];
    private soul_at = -Infinity;
    private soul_delay: number | null = null;
    private soul_set = false;
    private soul_checks: { check: SoulCheck; done(soul: boolean): void }[] = [];

    private pending_settings: TurnSettings | null = null;
    private scheduled = false;
    private resume_reason: ResumeReason | null = null;
    private shopping = false;
    private restarting = false;
    private deaths = 0;
    private potion_next = 0;
    private turn_started = 0;
    private pending_turn: { report: Turn | null; rest_ms: number; since: number | null } | null = null;
    private before_departure = true;
    private elf: ElfSkills | null = null;
    private refilling = false;
    // 화면 표시용. 사냥 판단에는 쓰지 않는다.
    private live_exp: Exp | null = null;
    private live_seen: Exp | null = null;
    private live_rate = { hit: 0, miss: 0 };
    private loot = { nalppa: 0, mamul: 0 };
    private pickup_id = 0;
    private pickup_busy = false;
    private pickup_fresh = true;
    private pickup_warned = false;
    private pickup_next = 0;
    private live_done: LiveTurn | null = null;
    private hunt_started = 0;
    // undefined는 시작 전, null은 여러 사냥터를 거친 판이다.
    private hunt_place: string | null | undefined;
    private hunt_ended = 0;
    private exp_start: Exp | null = null;
    /** 마을에서 마지막으로 읽은 경험치 */
    private exp_town: Exp | null = null;
    private turn_allowed = false;
    private checked_level: number | null = null;
    private danger_tele = false;
    private pc_travel = false;
    private inn_travel = false;

    private readonly normal = new NormalStay();
    private readonly stray = new StrayNormal();
    private readonly town = new TownFight();
    private readonly gate = new TeleGate();
    private readonly death = new DeathWatch();

    private phase: Phase = "START";
    private stopped = false;
    private rescue_used = false;
    private talk_checked = false;
    private recovery: "start" | "rescue" | null = null;
    // 존 글자도 없고 ATS 표시도 깜빡이면 마을 장식을 ATS로 잘못 본 것이다.
    private false_ats = false;
    private started = false;
    private turns = 0;
    private away_ms = 0;
    private last_sequence = -1;
    private death_sequence = -1;
    private death_menu = false;
    private unread_since: number | null = null;
    private blind_home = false;
    private starting_escape = false;
    private close_times: number[] = [];
    private skipping = false;
    private get skip_thumb(): boolean { return this.skipping; }
    private set skip_thumb(value: boolean) {
        this.skipping = value;
        this._notify_priority();
    }
    private rest_outside: number | null = null;

    private guard: HuntGuard | null = null;
    private moving_hp: number | null = null;
    private ready = false;
    private teleporting = false;
    private returning = false;
    private get homing(): boolean { return this.returning; }
    private set homing(value: boolean) {
        this.returning = value;
        this._notify_priority();
    }

    private readonly notify?: CycleOptions["priority"];
    private travel: { start: number; last: number; parts: string[] } | null = null;

    get priority(): Priority {
        if (this.stopped) return 3;
        if (this.homing && this.skip_thumb) return 0;
        if (this.travel && this.clock.now() - this.travel.start < 20_000) return 1;
        return this.danger_tele ? 2 : 3;
    }

    private _notify_priority(): void {
        this.notify?.(this.priority, this.travel
            ? Math.max(0, this.travel.start + 20_000 - this.clock.now()) : 0);
    }

    private _stage(name: string, finish = false): void {
        const trip = this.travel;
        if (!trip) return;
        const now = this.clock.now();
        trip.parts.push(name + " " + ((now - trip.last) / 1000).toFixed(2));
        trip.last = now;
        if (finish) {
            this._cancel_trip();
            this.report("포탈 이동 " + ((now - trip.start) / 1000).toFixed(2)
                + "초 · " + trip.parts.join(" · "), "log");
        }
    }

    private _cancel_trip(): void {
        if (!this.travel) return;
        this.travel = null;
        this._notify_priority();
    }

    // 위험 순간이동이나 위험해서 여관으로 돌아가는 중
    get urgent(): boolean {
        return this.danger_tele || this.homing && this.skip_thumb;
    }

    private entry_scan: { at: number | null; blocked: number; sequence: number } | null = null;
    private entry_done = false;
    /** 시작할 때 이미 사냥터에서 ATS가 돌고 있었다 */
    private resume_hunt = false;
    private entry_attempt: { at: number; retries: number } | null = null;
    private last_tele = -Infinity;
    private last_drop = 0;
    private last_mp: number | null = null;
    private last_town_home = -Infinity;
    private step_at: number | null = null;
    private equipment: 1 | 2 | null = null;
    private readonly entry_tries = new EntryTries();
    private scenes: Scene[] = [];
    private unchanged = 0;

    constructor(options: CycleOptions) {
        this.notify = options.priority;
        this.eyes = options.eyes;
        this.hands = options.hands;
        this.clock = options.clock;
        this.report = options.report;

        const checked = check_turn_settings(options.settings);
        this.settings = checked.settings;
        this.settings_error = checked.error;
        this.events = options.events;

        this.slots = new TurnSlots({
            eyes: this.eyes,
            clock: this.clock,
            settings: this.settings,
            read: () => this._read(),
            pause: (ms) => this._pause(ms),
            key: (name) => this._key(name),
            check: () => this._check_stop(),
            log: (message) => this.report(message, "log"),
            clear: () => this._click(CHAT_POINT, 1, true)
        });

        const shop_io: ShopIo = {
            finish_purchase: async () => this.hands.finish_purchase?.(),
            eyes: this.eyes,
            now: () => this._now(),
            read: () => this._read(),
            pause: (ms) => this._pause(ms),
            key: (key, still_open) => this._key(key, still_open),
            click: (point, times) => this._click(point, times),
            talk: () => this._slot("talk"),
            status: (message) => this._status(message),
            log: (message) => this.report(message, "log"),
            talk_wait: () => this.settings.talk_wait_ms,
            bius_point: () => options.bius_point ?? BIUS_POINT
        };

        this.shop = new Shop(shop_io);

        this.supply = new Supply({
            settings: () => this.settings,
            prepare: (action) => this._prepare_slot(action),
            ...options.stock,
            slots: cell => this.slots.read_view(1000, cell),
            read: () => this._read(),
            pause: (ms) => this._pause(ms),
            status: (message) => this._status(message),
            log: (message) => this.report(message, "log"),
            clear: () => this._click(CHAT_POINT, 1, true),
            shop: this.shop,
            ware: new Warehouse(shop_io, this.shop)
        });

        this.weapon = new Weapon({
            eyes: this.eyes,
            now: () => this._now(),
            pause: (ms) => this._pause(ms),
            key: (key) => this._key(key),
            click: (point) => this._click(point),
            status: (message) => this._status(message),
            log: (message) => this.report(message, "log")
        });

        this.undead = new UndeadHunt({
            now: () => this._now(),
            gap: () => this.settings.undead_spin_ms,
            range: () => this.settings.undead_ring,
            enabled: () => this.settings.undead_on
                && this.settings.undead !== NONE,
            due: () => this._loop_due(),
            read: async () => {
                const r = await this._read();
                this._check_recovery(r);
                return r;
            },
            pause: (ms) => this._pause(ms),
            useCooldown: true,
            passive: async () => {
                const sample = await this.eyes.ats_sample?.(100) ?? null;
                this._note_live_exp(sample?.exp ?? null);
                return sample;
            },
            sample: (point) => this.eyes.undead_sample?.(point, 150) ?? Promise.resolve(null),
            prepare: () => this._prepare_slot("undead"),
            press: async () => {
                this._check_stop();
                await this.hands.press(this.settings.undead);
                this._check_stop();
            },
            click: async (point) => {
                this._check_stop();
                await this.hands.click(point, 1);
                this._check_stop();
            }
        });
    }

    update(settings: Partial<TurnSettings>): void {
        const raw = {
            ...(this.pending_settings ?? this.settings),
            ...settings
        };

        // 실행 도중에는 키와 탭을 바꾸지 않는다.
        for (const action of ACTIONS) {
            raw[action] = this.settings[action];
            raw[`${action}_tab`] = this.settings[`${action}_tab`];
        }

        const checked = check_turn_settings(raw);

        if (checked.error) {
            this.report(checked.error, "log");
            return;
        }

        const next = checked.settings;
        const refresh_guard = next.hp_return !== this.settings.hp_return
            || next.tele_hp !== this.settings.tele_hp
            || next.tele_drop !== this.settings.tele_drop
            || next.hp_tele_on !== this.settings.hp_tele_on;

        this.pending_settings = next;

        // 실제 장비는 그대로이고 세트 번호의 뜻만 바뀐다.
        if (next.set_swap !== this.settings.set_swap
            && this.equipment !== null) {
            this.equipment = this.equipment === 1 ? 2 : 1;
        }

        // 이동 경로와 순간이동 방식은 출발 전에 함께 적용한다.
        const route = this.settings.route;
        const place = this.settings.place;
        const other_place = this.settings.other_place;
        const tele_magic = this.settings.tele_magic;

        Object.assign(this.settings, next, {
            route,
            place,
            other_place,
            tele_magic
        });

        if (refresh_guard && this.guard !== null) {
            const old = this.guard;
            this.guard = null;
            this._start_guard();
            this._hunt_guard()?.take_soul(old);
            this.last_sequence = -1;
        }
    }

    private _apply_route(): void {
        const next = this.pending_settings;

        if (next) {
            this.settings.route = next.route;
            this.settings.place = next.place;
            this.settings.other_place = next.other_place;

            if (this.settings.tele_magic !== next.tele_magic) {
                this.settings.tele_magic = next.tele_magic;
                this.slots.reset_tele_supply();
            }

            this.pending_settings = null;
        }
    }

    private _allow_turn(): void {
        if (this.turn_allowed) {
            return;
        }

        const reason = this.events?.can_run();

        if (reason) {
            throw new Finish(reason);
        }

        this._check_stop();
        this.turn_allowed = true;
    }

    private _loop_due(): boolean {
        const due = (at: number) => hunt_loop_due(
            this.settings.loop_on || combo_drain(this.settings),
            this.settings.loop_min,
            Math.max(1, Math.floor(this.hunt_started)),
            Math.floor(at)
        );

        // 소울 뒤의 힐이 남아 있으면 10초까지만 기다렸다가 귀환한다.
        return due(this._now())
            && !(this.elf?.waiting === true && !due(this._now() - 10_000));
    }

    stop(): void {
        this.stopped = true;
        this._cancel_trip();
        this._close_turn();
        this.slots.reset();
    }

    // 한 번 잘못 읽은 값이 보이지 않게, 연달아 같은 값일 때만 쓴다.
    private _note_live_exp(value: Exp | null): void {
        if (value && this.live_seen && value.pct === this.live_seen.pct
            && value.level === this.live_seen.level) {
            this.live_exp = value;
        }
        this.live_seen = value;
    }

    /** 진행 중인 판. 이미 읽은 값만 돌려주고 화면을 새로 읽지 않는다. */
    live(): LiveTurn | null {
        if (!this.started || this.stopped) return null;

        const now = this._now();
        const pending = this.pending_turn;

        if (pending && this.live_done) {
            return {
                ...this.live_done,
                rest_ms: Math.max(0, Math.floor(pending.rest_ms
                    + (pending.since === null ? 0 : now - pending.since)))
            };
        }

        const place = PORTAL_PLACES[this.settings.place] ?? null;

        if (this.hunt_started === 0) {
            return { phase: "ready", place, hunt_ms: 0, rest_ms: 0, gain: null, hit: 0, miss: 0 };
        }

        const ended = this.hunt_ended >= this.hunt_started;

        return {
            ...this.loot,
            phase: ended ? "back" : "hunt",
            place,
            hunt_ms: Math.max(0, Math.floor((ended ? this.hunt_ended : now) - this.hunt_started)),
            rest_ms: 0,
            gain: this.exp_start && this.live_exp
                ? exp_gain(this.exp_start, this.live_exp) : null,
            ...(ended ? this.live_rate : this.undead.live())
        };
    }

    private _now(): number {
        return this.clock.now() - this.away_ms;
    }

    private _check_stop(): void {
        if (this.stopped) {
            throw new Finish("정지했어요");
        }
        if (!this.scheduled && this.settings.stop_on && this.settings.stop_at > 0
            && Date.now() >= this.settings.stop_at) {
            throw new ScheduledReturn();
        }
    }

    private _status(message: string): void {
        this.report(turn_status(this.settings.product, this.turns + 1, message), "status");
        this._check_stop();
    }

    private _fresh(r: Look | null): r is Look {
        return r !== null && this.clock.now() - r.at <= 1000
            && r.sequence >= this.last_sequence;
    }

    // 화면이 끊긴 시간은 단계 제한 시간에서 뺀다.
    private async _screen(): Promise<Look> {
        this._check_stop();
        let r = this.eyes.look();

        if (this._fresh(r)) {
            return r;
        }

        const start = this.clock.now();

        this.normal.reset();
        this.stray.reset();
        this.town.reset();
        this.guard?.reset_samples();
        this.scenes = [];
        this.unchanged = 0;
        this.death.reset();
        this.death_sequence = -1;
        this.unread_since = null;

        this._status("새 화면을 기다리는 중");

        while (!this._fresh(r)) {
            this._check_stop();
            await this.clock.wait(50);
            this._check_stop();
            r = this.eyes.look();
        }

        this.away_ms += this.clock.now() - start;
        return r;
    }

    private _can_tele(r: Look): boolean {
        return this.settings.tele !== NONE && r.ats && r.zone !== "NORMAL" && on_field(r)
            && r.hp !== null && r.hp > Math.max(3, this.settings.hp_return)
            && this.gate.allow(r, this._now());
    }

    private _note_hp(r: Look): void {
        const t = this._now();

        if (r.hp !== null && r.hp > 0) {
            this.hp_log = this.hp_log.filter((item) => t - item.at <= 1000);
            this.hp_log.push({ at: t, hp: r.hp });
        }

        this.soul_checks = this.soul_checks.filter((item) => {
            const soul = item.check.sample(t, r.hp);
            if (soul !== null) item.done(soul);
            return soul === null;
        });
    }

    // 공격 리포트용 기록이다. 사냥 판단에는 쓰지 않는다.
    private _note_attack(urgent: Urgent, r: Look): void {
        if (this.settings.product !== "ats" || !this.events?.attack || r.hp === null) {
            return;
        }

        const before = Math.max(r.hp, ...this.hp_log.map((item) => item.hp));
        const row = {
            at: Date.now(),
            why: urgent.home ? "위험 귀환" : urgent.why.startsWith("1초") ? "HP 급감" : "HP 기준",
            before, hp: r.hp, home: urgent.home,
            place: this.hunt_place || "이동 중", pc: this.settings.route === "PC", soul: false
        };
        const done = (soul: boolean) => this.events?.attack?.({ kind: "attack", row: { ...row, soul } });

        // 소울 직후 조금 깎인 것은 3초 더 보고 공격인지 정한다.
        if (!urgent.home && this._now() - this.soul_at <= 4000 && before > r.hp && before - r.hp < 20) {
            this.soul_checks.push({ check: new SoulCheck(r.hp, this._now()), done });
        } else {
            done(false);
        }
    }

    private _hunt_guard(): HuntGuard | null {
        return this.guard;
    }

    private _start_guard(): void {
        if (this.guard !== null) {
            return;
        }

        this.guard = new HuntGuard(
            this.settings.hp_return,
            2,
            new DangerTele(this.settings.tele_hp, this.settings.tele_drop)
        );
    }

    private async _close_alive_menu(): Promise<void> {
        this._check_stop();

        const latest = this.eyes.look();

        if (!this._fresh(latest) || latest.hp === null || latest.hp < 4) {
            return;
        }

        // _key를 부르면 사망 확인에 다시 들어간다.
        await this.hands.press("Escape");
        this._check_stop();

        this.death_menu = false;
        this.death.reset();

        const t = this._now();

        this.close_times = this.close_times.filter((at) => t - at <= 10_000);
        this.close_times.push(t);

        if (this.close_times.length >= 3) {
            this.close_times = [];

            const message = "리스타트 창이 10초 안에 3번 열렸어요";

            if (!this.homing && this.guard !== null) {
                throw new ReturnRequest("fatal", message);
            }

            throw new Finish(message);
        }
    }

    private async _watch_death(r: Look): Promise<boolean> {
        const t = this._now();
        const unread = r.hp === 0 || r.hp === null;
        const first_unread = unread && this.unread_since === null;

        if (unread) {
            this.unread_since ??= t;
        } else {
            this.unread_since = null;
            this.blind_home = false;
        }

        if (this.starting_escape && r.hp !== null && r.hp >= 4) {
            this.death_menu = false;
            this.death.reset();
            return false;
        }

        if (r.sequence !== this.death_sequence
            && (first_unread || this.death.due(t, r.hp))) {
            this.death_sequence = r.sequence;
            this.death_menu = await death_window(this.eyes);
            this._check_stop();

            const act = this.death.feed(
                t, r.hp, r.mp, this.death_menu,
                r.zone_seen || (r.ats && r.ats_time)
            );

            if (act === "DEAD") {
                throw new Died("캐릭터가 죽었어요");
            }

            if (act === "CLOSE" && r.hp !== null && r.hp >= 4) {
                await this._close_alive_menu();
                return true;
            }

            if (act === "NO_WINDOW" && !this.homing) {
                if (this.guard !== null && on_field(r)) {
                    this.blind_home = true;
                    throw new ReturnRequest("fatal", NO_HP);
                }

                throw new Finish(NO_HP);
            }
        }

        if (unread && this.unread_since !== null && t - this.unread_since > 20_000) {
            if (!this.death_menu && !this.homing && this.guard !== null && on_field(r)) {
                this.blind_home = true;
                throw new ReturnRequest("fatal", NO_HP);
            }

            throw new Finish(NO_HP);
        }

        return this.death_menu || (unread && !this.homing);
    }

    private async _watch_scenes(r: Look): Promise<void> {
        if (this.scenes.length === 0 || this.skip_thumb) {
            return;
        }

        const t = this._now();
        const thumb = await this.eyes.thumb();
        this._check_stop();

        if (thumb === null) {
            this.scenes = [];
            this.unchanged = 0;
            return;
        }

        const pending: Scene[] = [];

        for (const scene of this.scenes) {
            if (r.sequence === scene.sequence) {
                pending.push(scene);
                continue;
            }

            if (r.hp !== scene.hp || r.mp !== scene.mp || r.zone !== scene.zone
                || difference(scene.thumb, thumb) > 2) {
                this.unchanged = 0;
                continue;
            }

            if (t - scene.at < 3000) {
                pending.push(scene);
                continue;
            }

            this.unchanged++;

            if (this.unchanged >= 2) {
                this.scenes = [];
                this.unchanged = 0;

                if (!this.homing && this.guard !== null && r.zone !== "SAFE") {
                    throw new ReturnRequest("frozen", FROZEN);
                }

                throw new Finish(FROZEN);
            }
        }

        this.scenes = pending;
    }

    private async _watch_zone(r: Look): Promise<void> {
        if (this.homing || this.pc_travel) {
            return;
        }

        if (this.settings.route === "PC" && this.phase === "ENTER"
            && r.zone === "NORMAL") {
            throw new ReturnRequest("fatal", PC_NORMAL_ARRIVAL);
        }

        const t = this._now();

        if (this.phase === "REST") {
            if (r.zone === "SAFE") {
                this.rest_outside = null;
            } else {
                this.rest_outside ??= t;

                if (t - this.rest_outside > 3000) {
                    throw new ReturnRequest("fatal", "회복 중 안전존을 벗어났어요");
                }
            }

            // 회복 중 존 흔들림은 별도로 확인한다.
            this.normal.reset();
            this.stray.reset();
            return;
        }

        if (this.phase === "GO" || this.phase === "ENTER") {
            if (r.zone === "NORMAL" && r.hp !== null && r.hp > 0) {
                this.moving_hp = Math.max(this.moving_hp ?? r.hp, r.hp);

                if (r.hp < this.moving_hp && r.hp <= this.settings.move_hp) {
                    throw new ReturnRequest("move", `이동 중 피격 HP ${r.hp}%`);
                }
            }
        }

        if (this.guard !== null && this.town.feed(r, t)
            && t - this.last_town_home >= 30_000) {
            throw new ReturnRequest("town", "마을 안 전투존");
        }

        const stray = this.stray.feed(r, t);
        const stayed = this.normal.feed(r, t);

        if (!stray && !stayed) {
            return;
        }

        if ((await this.eyes.find("portal_title")).length > 0
            || (await this.eyes.find("opt_step")).length > 0) {
            this.normal.reset();
            this.stray.reset();
            return;
        }

        this._check_stop();
        const latest = this.eyes.look();

        if (!this._fresh(latest) || latest.zone !== "NORMAL" || !latest.zone_seen) {
            return;
        }

        if (this.stray.feed(latest, this._now())) {
            throw new ReturnRequest(
                this.settings.trouble_resume ? "trouble" : "fatal",
                "오렌 설벽이 아닌 노멀존이에요"
            );
        }

        if (this.normal.feed(latest, this._now())) {
            throw new ReturnRequest("normal", "노멀존에 3초 이상 머물렀어요");
        }
    }

    // 모든 입력과 기다림이 이 확인을 거친다.
    private async _read(on_unread?: () => void, allow_missing = false): Promise<Look> {
        while (true) {
            const r = await this._screen();
            this._check_stop();

            // 탭 확인 대기 중에 먼저 보인 ATS 화면도 측정에 넣는다.
            const scan = this.entry_scan;
            if (scan && scan.sequence !== r.sequence && entry_field(r)) {
                scan.at ??= r.at;
                scan.sequence = r.sequence;
                if (r.hp === null) scan.blocked++;
            }

            if (r.sequence !== this.last_sequence) {
                this.last_sequence = r.sequence;
                if (this.settings.product === "ats") this._note_hp(r);

                if (!this.homing && this.guard !== null) {
                    const urgent = this.guard.check(
                        this._now(),
                        r,
                        this.settings.hp_tele_on && this.ready
                            && !this.teleporting && this._can_tele(r)
                            && this._now() - this.last_tele >= 1500
                    );

                    if (urgent !== null) this._note_attack(urgent, r);

                    if (urgent?.home) {
                        throw new ReturnRequest("urgent", urgent.why);
                    }

                    if (urgent !== null) {
                        throw new TeleRequest(urgent.why);
                    }
                }

                const blocked = this.restarting
                    ? false
                    : await this._watch_death(r);

                if (!blocked) {
                    if (!this.homing && this.guard !== null) {
                        this.slots.observe(r);

                        if (this.slots.depleted()) {
                            throw new ReturnRequest("depleted", NO_TELE);
                        }
                    }

                    if (!this.restarting) {
                        await this._watch_zone(r);
                        await this._watch_scenes(r);
                    }
                }
            }

            this._check_stop();

            const latest = this.eyes.look();

            if (!this._fresh(latest) || latest.sequence !== r.sequence) {
                continue;
            }

            if (!this.restarting && (this.death_menu
                || ((r.hp === 0 || (!allow_missing && r.hp === null))
                    && (!this.homing || this.inn_travel)))) {
                on_unread?.();
                await this.clock.wait(50);
                continue;
            }

            return r;
        }
    }

    private async _pause(ms: number): Promise<Look> {
        const end = this._now() + Math.max(0, ms);

        while (true) {
            const r = await this._read();
            const left = end - this._now();

            if (left <= 0) {
                return r;
            }

            await this.clock.wait(Math.min(50, left));
        }
    }

    private async _wait_for(
        ms: number,
        condition: (r: Look) => boolean,
        hold = 400
    ): Promise<boolean> {
        const end = this._now() + ms;
        let since: number | null = null;

        while (true) {
            const r = await this._read();
            const t = this._now();

            if (condition(r)) {
                since ??= t;

                if (t - since >= hold) {
                    return true;
                }
            } else {
                since = null;
            }

            if (t >= end) {
                return false;
            }

            await this._pause(Math.min(hold < 400 ? 80 : 150, end - t));
        }
    }

    private async _hit(name: ImageName, ms = 0): Promise<Hit | null> {
        const end = this._now() + ms;

        while (true) {
            await this._read();
            const hit = (await this.eyes.find(name))[0];
            this._check_stop();

            if (hit) {
                return hit;
            }

            const left = end - this._now();

            if (left <= 0) {
                return null;
            }

            await this._pause(Math.min(150, left));
        }
    }

    private async _image(name: ImageName, ms: number): Promise<boolean> {
        const end = this._now() + ms;

        while (true) {
            if (await this._hit(name)) {
                return true;
            }

            const left = end - this._now();

            if (left <= 0) {
                return false;
            }

            await this._pause(Math.min(50, left));
        }
    }

    // 탭 준비나 목록 탐색 중에도 위치와 ATS가 달라질 수 있다.
    private _check_recovery(r: Look): void {
        if (this.eating && (r.zone !== "SAFE" || r.town_combat || !r.zone_seen)) {
            throw new MeatFailure("마을 안전존 확인 실패");
        }
        if (!this.recovery) return;
        if (this.recovery === "start" && (r.zone !== "UNKNOWN" || (r.ats && !this.false_ats))) {
            throw new StartChanged();
        }
        if ((r.hp ?? 0) <= 3 || (this.recovery === "rescue" && !ats_off_outside(r))) {
            throw new Finish("복구 입력 직전 화면이 달라졌어요");
        }
    }

    private async _key(key: string, still_open?: () => Promise<boolean>): Promise<void> {
        this._check_recovery(await this._read());
        this._check_stop();
        await this.hands.press(key, still_open);
        this._check_stop();
    }

    private async _click(point: Point, times: 1 | 2 = 1, cursor = false): Promise<void> {
        this._check_recovery(await this._read());
        this._check_stop();
        await this.hands.click(point, times, cursor);
        this._check_stop();
    }

    private async _prepare_slot(
        action: TurnAction,
        urgent = false
    ): Promise<void> {
        try {
            if (action === "scroll") {
                await this.slots.scroll();
            } else if (action === "talk") {
                await this.slots.talk();
            } else {
                await this.slots.prepare(action, urgent);
            }
        } catch (error) {
            if (!(error instanceof SlotFailure)) {
                throw error;
            }

            const look = this.eyes.look();

            if (!this.homing && !this.pc_travel && look && look.zone !== "SAFE") {
                throw new ReturnRequest("slot", error.message);
            }

            throw error;
        }
    }

    /** 다른 탭을 쓴 뒤에는 순간이동 탭으로 돌아와 위험할 때 바로 누른다 */
    private async _back_to_tele(action: TurnAction): Promise<void> {
        if (this.settings.tele !== NONE
            && this.settings[`${action}_tab`] !== this.settings.tele_tab) {
            await this._prepare_slot("tele", true);
        }
    }

    private async _danger_tele(): Promise<void> {
        this.danger_tele = true;
        this._notify_priority();

        try {
            await this._tele(300);
        } finally {
            this.danger_tele = false;
            this._notify_priority();
        }
    }

    private async _slot(action: TurnAction, after = 0): Promise<boolean> {
        const key = this.settings[action];

        if (key === NONE) {
            return false;
        }

        if (action === "scroll" && this.settings.route === "PC") {
            throw new Finish("PC방 이동에서는 축순을 쓰지 않아요");
        }

        if (action === "talk" && !this.pc_travel && !this.inn_travel
            && !this.shopping) {
            throw new Finish("말하는 두루마리를 쓸 단계가 아니에요");
        }

        if (action === "ats" && key === "Alt+G") {
            await this._key(key);
        } else {
            // 여관열쇠는 안 들어도 화면이 그대로라 멈춤으로 세지 않는다. 귀환과 방 대여로 넘어간다.
            const scene_change = action === "home" || action === "tele";

            if (action === "tele" && !this.entry_attempt && !this._can_tele(await this._read())) {
                return false;
            }

            const urgent = (this.homing && this.skip_thumb)
                || (action === "tele" && this.danger_tele);

            // 첫 텔은 ATS를 기다리는 동안 이미 탭을 선택하고 확인했다.
            const entry = action === "tele" ? this.entry_attempt : null;
            if (!entry) await this._prepare_slot(action, urgent);

            if (action === "talk" && !this.talk_checked) {
                await this.slots.check_talk();
                this.talk_checked = true;
            }

            if (action === "scroll") {
                await this._check_exp_recover("축순 사용 직전");
            } else if (action === "talk" && this.pc_travel) {
                await this._check_exp_recover("PC방 이동 직전");
            }

            // 첫 텔은 누르기 전 화면을 요청만 해 두고, 비교 그림은 누른 뒤에 받는다.
            const shot = scene_change && !this.skip_thumb && !urgent
                ? this.eyes.thumb()
                : null;
            shot?.catch(() => {});
            if (!entry) await shot;
            const r = await this._read(undefined, !!entry);
            this._check_stop();
            if (entry && (!entry_field(r) || this._now() - entry.at > 2000)) return false;

            if (action === "tele" && !this._can_tele(r)) {
                return false;
            }

            // 탭을 준비하는 동안 MP가 다 찼으면 메디테이션을 취소한다.
            if (action === "medi" && (r.zone !== "SAFE"
                || r.mp === null || r.mp >= this.settings.mp_full)) {
                return false;
            }

            this._check_recovery(r);

            // 탭을 준비하는 동안 위험해졌거나 사냥 시간이 끝났으면 마법을 쓰지 않는다.
            const skill = action === "soul" || action === "heal" || action === "gheal";

            if (action === "remove" && (r.hp === null || r.hp <= this.settings.hp_return
                || r.town_combat || r.zone === "SAFE")) {
                return false;
            }

            if (skill && (r.hp === null || r.mp === null || r.hp <= 3 || r.town_combat
                || (this.refilling ? r.zone !== "SAFE"
                    : r.zone !== "COMBAT" || !r.ats || this._loop_due()
                        || r.hp <= this.settings.hp_return
                        || (this.settings.mp_return > 0 && r.mp <= this.settings.mp_return)
                        || (action === "soul" && !this.settings.combo_on
                            && (r.hp < this.settings.soul_hp || r.mp >= 100))))) {
                return false;
            }

            const time = this._now();

            if (action === "home" || action === "inn") {
                this.gate.home(time);
            }

            if (action === "tele" && this.slots.depleted()) {
                throw new ReturnRequest("depleted", NO_TELE);
            }


            // 소울은 HP를 깎는다. 그만큼은 위험으로 보지 않는다.
            if (action === "soul") {
                this.guard?.begin_soul(this._now(), this.soul_delay,
                    (message) => this.report(message, "log"));
            } else if (skill && this.soul_set) {
                this.guard?.soul_heal(this._now());
            }

            if (!this.travel && this.phase === "GO"
                && (action === "scroll" || (action === "talk" && this.pc_travel))) {
                const start = this.clock.now();
                this.travel = { start, last: start, parts: [] };
                this._notify_priority();
            }
            try {
                await this.hands.press(key);
                if (action === "tele") this._stage("첫 텔", true);
            } catch (error) {
                this._cancel_trip();
                if (action === "soul") this.guard?.cancel_soul();
                throw error;
            }

            if (action === "soul") this.soul_at = this._now();

            // 힐은 한 번만 누르면 대상을 고르는 상태가 된다. 바로 두 번 눌러 나에게 쓴다.
            if (action === "heal" || action === "gheal" || action === "remove") {
                await this.clock.wait(50);
                await this.clock.wait(40);
                await this.hands.press(key);
            }

            this._check_stop();

            if (action === "tele") {
                if (entry) {
                    const retry = entry.retries ? ` · 재시도 ${entry.retries}회` : "";
                    this.report(`ATS 확인 → 텔 ${((time - entry.at) / 1000).toFixed(2)}초${retry}`, "log");
                }
                this.slots.after_tele(
                    this.eyes.look()?.sequence ?? r.sequence,
                    time
                );
            }

            const thumb = await shot;
            if (thumb !== null && thumb.length > 0
                && !(action === "home" && r.zone === "SAFE")) {
                this.scenes.push({
                    at: time,
                    sequence: r.sequence,
                    hp: r.hp,
                    mp: r.mp,
                    zone: r.zone,
                    thumb: thumb.slice()
                });
            }
        }

        if (after > 0) {
            await this._pause(after);
        }

        return true;
    }

    private async _read_set(wait_ms = 2000): Promise<1 | 2 | null> {
        const end = this._now() + wait_ms;

        do {
            await this._pause(250);
            const value = await this.eyes.equip();
            this._check_stop();

            if (value !== null) {
                return this.settings.set_swap
                    ? value === 1 ? 2 : 1
                    : value;
            }
        } while (this._now() < end);

        return null;
    }

    private async _switch_set(want: 1 | 2): Promise<void> {
        if (this.settings.set === NONE || this.equipment === want) {
            return;
        }

        if (this.equipment === null) {
            await this._prepare_slot("set");
            this.equipment = await this._read_set();

            if (this.equipment === null || this.equipment === want) {
                return;
            }
        }

        for (let n = 0; n < 2; n++) {
            await this._slot("set");
            const value = await this._read_set(3500);
            this.equipment = value;

            if (value === want || value === null) {
                return;
            }
        }

        this.report("장비교환을 확인하지 못했어요", "log");
    }

    private async _prepare_after_rent(reason: string): Promise<void> {
        this._end_guard();
        this.starting_escape = true;
        const unread = (): never => {
            throw new Finish("HP를 확인하지 못해 방 대여 창을 닫지 않았어요");
        };

        try {
            let sequence = this.eyes.look()?.sequence ?? this.last_sequence;
            let clear = 0;
            let escapes = 0;
            while (clear < 2) {
                const next = await this.eyes.next(sequence, 1500);
                this._check_stop();
                if (!next || next.sequence <= sequence) {
                    throw new Finish("새 화면에서 방 대여 창을 확인하지 못했어요");
                }
                const r = await this._read(unread);
                sequence = r.sequence;
                let visible = false;
                for (const name of ["qty_ok", "rent", "enter_room", "already",
                    "rented", "menu_restart"] as const) {
                    const hits = await this.eyes.find(name);
                    this._check_stop();
                    if (hits.length) {
                        visible = true;
                        break;
                    }
                }
                if (!visible) {
                    clear++;
                    if (clear === 2 && (r.zone !== "SAFE" || r.town_combat)) {
                        throw new Finish(reason);
                    }
                    continue;
                }

                clear = 0;
                if (escapes >= 3) {
                    throw new Finish("방 대여 창이 ESC 3번에도 닫히지 않아 멈췄어요");
                }
                const latest = await this._read(unread);
                if ((latest.hp ?? 0) <= 3) unread();
                this._check_recovery(latest);
                this._check_stop();
                await this.hands.press("Escape");
                this._check_stop();
                this.report(`방 대여 창 닫기 · Escape ${++escapes}번`, "log");
                sequence = (await this._pause(400)).sequence;
            }
            this.report(`방 대여 창 닫힘 확인 · Escape ${escapes}번`, "log");
        } finally {
            this.starting_escape = false;
            this.death.reset();
            this.death_sequence = -1;
        }

        this.equipment = null;
        this.entry_tries.reset();
        this.normal.reset();
        this.stray.reset();
        this.town.reset();
        this.undead.reset();
        this.potion_next = 0;
        this.scenes = [];
        this.unchanged = 0;
        this.phase = "START";
    }

    private async _close_start_windows(): Promise<void> {
        this.starting_escape = true;

        try {
            for (let i = 0; i < 2; i++) {
                await this._key("Escape");
                await this._pause(400);
            }

            for (let i = 0; i < 2; i++) {
                if (!await this._hit("menu_restart")) {
                    return;
                }

                const r = await this._read();

                if (r.hp === null || r.hp < 4) {
                    throw new Finish("HP를 확인하지 못해 메뉴를 닫지 않았어요");
                }

                await this._key("Escape");
                await this._pause(400);
            }

            if (await this._hit("menu_restart")) {
                throw new Finish("리스타트 창이 닫히지 않아요");
            }
        } finally {
            this.starting_escape = false;
            this.death.reset();
            this.death_sequence = -1;
        }
    }

    private _talk_options(): TalkRouteOptions {
        return {
            now: () => this._now(),
            check: () => this._check_stop(),
            read: () => this._read(),
            pause: (ms) => this._pause(ms),
            find: (name) => this.eyes.find(name),
            click: (point) => this._click(point),
            close: () => this._close_start_windows(),
            status: (message) => this._status(message),
            log: (message) => this.report(message, "log"),
            talk: async () => {
                if (!await this._slot("talk")) {
                    throw new Finish("말하는 두루마리 키를 정해 주세요");
                }
            }
        };
    }

    private async _pc_go(): Promise<void> {
        this.pc_travel = true;
        this.normal.reset();
        this.stray.reset();
        this.town.reset();

        try {
            const route = new PcRoute({
                stage: name => this._stage(name),
                ...this._talk_options(),
                click: (point, cursor) => this._click(point, 1, cursor),
                place: this.settings.place,
                arrived: () => {
                    this.pc_travel = false;
                    this.phase = "ENTER";
                    this.step_at = this._now();
                    this.normal.reset();
                    this.stray.reset();
                    this.town.reset();
                    this._start_guard();
                    this.last_sequence = -1;
                },
                entry: (base) => this._entry_ats(base)
            });

            await route.run();
            this.entry_tries.reset();
        } catch (error) {
            this._cancel_trip();
            if (error instanceof PcNormalArrival) {
                throw new ReturnRequest("fatal", error.message);
            }

            if (error instanceof PcRouteFailure) {
                const look = await this._read();

                if (look.zone === "SAFE" || look.town_combat
                    || look.place === "TALK"
                    || await this._hit("ora_npc")
                    || await this._hit("ora_title")) {
                    throw new Finish(error.message);
                }

                throw new ReturnRequest("fatal", error.message);
            }

            throw error;
        } finally {
            this.pc_travel = false;
        }
    }

    private async _start(): Promise<Phase> {
        const pc = this.settings.route === "PC";

        if (pc) {
            const end = this._now() + 3000;
            let first = await this._screen();

            while (first.zone === "UNKNOWN" && this._now() < end) {
                await this.clock.wait(50);
                first = await this._screen();
            }

            if (first.zone === "NORMAL") {
                throw new Finish(PC_NORMAL_START);
            }
        }

        this._status("열린 창 닫기");
        await this._close_start_windows();

        await this._wait_for(3000, (r) => r.zone !== "UNKNOWN");
        let r = await this._start_look();

        if (r.zone === "UNKNOWN" && !r.ats && (r.hp ?? 0) > 3) {
            this.report("시작 위치를 읽지 못했어요 · 새 화면 확인", "log");
            if (!await this.eyes.next(r.sequence, 1500)) {
                this._check_stop();
                throw new Finish("새 화면에서 시작 위치를 읽지 못했어요");
            }
            r = this._without_false_ats(await this._read());
            if (r.zone === "UNKNOWN" && !r.ats && (r.hp ?? 0) > 3) {
                try {
                    await this._recover_start();
                    return this._town_start(true);
                } catch (error) {
                    if (!(error instanceof StartChanged)) throw error;
                    this._end_guard();
                    await this._close_start_windows();
                    r = this._without_false_ats(await this._read());
                }
            }
        }
        if (r.zone === "UNKNOWN" && !r.ats) {
            throw new Finish("시작 위치를 읽지 못했어요");
        }

        if (pc && r.zone === "NORMAL") {
            throw new Finish(PC_NORMAL_START);
        }

        if (!pc && (r.zone === "SAFE" || r.zone === "NORMAL")) {
            await this._check_level();
        }

        if (this.settings.product === "ats") {
            this._status("시작 전 단축키 그림 확인");
            await this.slots.check_icons();
        } else if (r.zone === "SAFE") {
            await this.slots.check_turn_icons();
        }

        const oracle = pc && Boolean(await this._hit("ora_npc"));

        if (r.zone === "SAFE" || oracle) {
            return this._town_start(
                this.settings.product === "ats" || oracle || !in_room(r), oracle
            );
        }

        if (r.zone === "NORMAL") {
            return "ENTER";
        }

        this._start_guard();

        try {
            await this.slots.field_start();
        } catch (error) {
            if (error instanceof HomeEmpty) {
                return this._field_restock();
            }

            if (error instanceof SlotFailure) {
                throw new ReturnRequest("slot", error.message);
            }

            throw error;
        }

        return "HUNT";
    }

    private _without_false_ats(r: Look): Look {
        return this.false_ats && r.zone === "UNKNOWN"
            ? { ...r, ats: false, ats_time: false } : r;
    }

    /**
     * 시작 위치. ATS 매니저는 존 글자가 안 보이면 ATS 표시를 5초까지 더 본다.
     * 진짜 ATS 표시는 계속 보이지만, 마을의 붉은 장식이나 사람은 보였다 안 보였다 한다.
     */
    private async _start_look(): Promise<Look> {
        this.false_ats = false;
        let r = await this._read();

        if (this.settings.product !== "ats") {
            return r;
        }

        const end = this._now() + 5000;
        let sequence = r.sequence;
        let missing = r.ats && r.ats_time ? 0 : 1;

        while (r.zone === "UNKNOWN" && missing < 2 && this._now() < end) {
            await this._pause(100);
            r = await this._read();

            if (r.sequence !== sequence) {
                sequence = r.sequence;
                missing += r.ats && r.ats_time ? 0 : 1;
            }
        }

        if (missing >= 2 && r.zone === "UNKNOWN") {
            this.false_ats = true;
            this.report("존 글자와 ATS 표시가 계속 보이지 않아 시작 위치를 다시 확인", "log");
        }

        return this._without_false_ats(r);
    }

    private async _recover_start(): Promise<void> {
        this._start_guard();
        this.recovery = "start";
        try {
            let reason = "말하는 두루마리 키가 없어요";
            if (this.settings.talk !== NONE) {
                this.report("시작 위치 복구 · 오렌 이동 시도", "log");
                try {
                    if (await this._shopping(() => this.shop.to_oren())) {
                        this._end_guard();
                        this.report("시작 위치 복구 · 오렌 도착", "log");
                        return;
                    }
                    reason = "말하는 두루마리로 오렌에 가지 못했어요";
                } catch (error) {
                    if (!(error instanceof SlotFailure
                        || (error instanceof ReturnRequest && error.route === "slot"))) throw error;
                    reason = error.message;
                }
            }
            this.report(reason + " · 귀환 시도", "log");
            if (!await this._returning(() => this._home(true))) {
                const message = reason + ". 귀환도 확인하지 못했어요";
                this.report(message, "log");
                throw new Finish(message);
            }
            this.report("시작 위치 복구 · 귀환 확인", "log");
        } finally {
            this.recovery = null;
        }
    }

    private async _town_start(to_inn: boolean, oracle = false): Promise<Phase> {
        await this._check_exp_recover("마을 시작");

        if (to_inn) {
            await this._back(false, oracle);
        }

        if (this.settings.set !== NONE) {
            await this._prepare_slot("set");
            this.equipment = await this._read_set();
        }

        return "REST";
    }

    /** 사냥터에서 시작했는데 귀환 주문서가 없다 → 말하는 두루마리로 오렌에 가서 사고 여관부터 시작한다. 자동 구매를 안 쓰면 폰 앱처럼 그대로 사냥한다. */
    private async _field_restock(): Promise<Phase> {
        if (!stock_enabled(this.settings, "home") || this.settings.home_min === 0) {
            this.report("귀환 주문서 없음 · 자동 구매를 쓰지 않아 그대로 사냥", "log");
            return "HUNT";
        }

        this.report("귀환 주문서 없음 → 말하는 두루마리로 오렌에 가서 구매", "log");
        this.ready = false;

        await this._shopping(async () => {
            // ATS는 두루마리로 이동하면 저절로 꺼진다.
            await this._escape_before_talk();

            // 못 가면 여관열쇠로 빠져나온 뒤 알리고 멈춘다.
            if (!await this.shop.to_oren()) {
                throw new ReturnRequest(
                    "slot",
                    "귀환 주문서가 없는데 말하는 두루마리로 오렌에 가지 못했어요"
                );
            }

            this._end_guard();

            // 샀는데도 개수가 늘지 않으면 여기서 알리고 멈춘다.
            const count = await this.supply.restock("home");
            this.report(`귀환 주문서 ${count ?? "?"}개 · 여관에서 준비한 뒤 출발`, "log");
        });

        return this._town_start(true);
    }

    private async _exp(): Promise<Exp | null> {
        if (typeof this.eyes.exp !== "function") {
            return null;
        }

        const values: Exp[] = [];
        let sequence = -1;

        for (let n = 0; n < 6; n++) {
            const r = await this._pause(n === 0 ? 250 : 150);

            if (r.sequence === sequence) {
                continue;
            }

            sequence = r.sequence;
            let value: Exp | null;

            try {
                value = await this.eyes.exp(700);
            } catch (error) {
                this._check_stop();

                if (error instanceof InputBlocked) {
                    throw error;
                }

                this.report("경험치를 읽지 못해 이번 기록을 건너뛰어요", "log");
                return null;
            }

            await this._read();

            if (!value || !Number.isFinite(value.pct)
                || value.pct < 0 || value.pct > 100) {
                continue;
            }

            values.push(value);
            const voted = exp_vote(values);

            if (voted && voted.level !== null) {
                return voted;
            }
        }

        return exp_vote(values);
    }

    private _note_level(value: Exp | null): void {
        const level = value?.level;

        if (level === undefined || level === null
            || !Number.isInteger(level) || level < 1 || level > 200) {
            return;
        }

        this.checked_level = level;
        this.settings.last_level = level;
        this.events?.level(level);
        this._check_stop();
    }

    private _check_place(): void {
        const level = this.checked_level;

        if (this.settings.route !== "PC" && level !== null
            && place_blocked(this.settings.place, level)) {
            throw new Finish(
                `지금 ${level}레벨이라 '${PORTAL_PLACES[0]}'에 못 들어가요`
                + " (50레벨부터 입장 불가). 사냥 설정에서 다른 사냥터를 골라 주세요"
            );
        }
    }

    private async _check_level(): Promise<void> {
        this._note_level(await this._exp());
        this._check_place();
    }

    clear_pickups(): void {
        this.loot = { nalppa: 0, mamul: 0 };
        if (this.live_done) Object.assign(this.live_done, this.loot);
        if (this.pending_turn?.report) Object.assign(this.pending_turn.report, this.loot);
    }

    private _pickup(): void {
        if (!this.eyes.pickup || this.pickup_busy || this._now() < this.pickup_next) return;
        this.pickup_next = this._now() + 400;
        const loot = this.loot;
        this.pickup_busy = true;
        void (async () => {
            const got = await this.eyes.pickup!(this.pickup_fresh);
            if (this.stopped || this.loot !== loot || this.phase !== "HUNT") return;
            this.pickup_fresh = false;
            if (got.strange && !this.pickup_warned) {
                this.pickup_warned = true;
                this.report("날빠 또는 마물 이름 뒤에 ‘획득’이 없어 세지 않았어요", "log");
            }
            if (!got.nalppa && !got.mamul) return;
            loot.nalppa += got.nalppa;
            loot.mamul += got.mamul;
            this.events?.pickup_done?.({
                ...loot, pickup_id: this.pickup_id, pickup_only: true,
                ...(this.hunt_place ? { place: this.hunt_place } : {}),
                end: Date.now(), turn_ms: 0, hunt_ms: 0, gain: 0
            });
        })().catch(() => {
            // 기록 판독 실패로 사냥을 멈추지 않는다.
        }).finally(() => { this.pickup_busy = false; });
    }

    private _start_hunt(): string | null {
        this.hunt_started = this._now();
        this.live_exp = null;
        this.live_seen = null;
        const place = PORTAL_PLACES[this.settings.place] ?? null;
        this.hunt_place = this.hunt_place === undefined || this.hunt_place === place
            ? place : null;
        return place;
    }

    private async _finish_turn(): Promise<void> {
        const from = this.exp_start;
        const to = await this._exp();
        await this._check_exp_loss(to, false);
        const gain = from && to ? exp_gain(from, to) : null;
        const now = this._now();

        const report: Turn | null = from && to && gain !== null
            ? {
                ...(this.loot.nalppa || this.loot.mamul ? { ...this.loot, pickup_id: this.pickup_id } : {}),
                ...(this.hunt_place ? { place: this.hunt_place } : {}),
                end: Date.now(),
                turn_ms: Math.max(0, Math.floor(now - this.turn_started)),
                hunt_ms: Math.max(0, Math.floor(
                    this.hunt_ended - this.hunt_started
                )),
                gain,
                from,
                to
            }
            : null;

        const live = this.live();
        this.live_done = live && { ...live, phase: "rest", gain };
        this.turns++;
        this.turn_allowed = false;
        this.pending_turn = { report, rest_ms: 0, since: null };
        this.exp_start = null;
        this.hunt_started = 0;
        this.hunt_place = undefined;
        this.hunt_ended = 0;

        this.events?.turn_done({ turn: this.turns, report });
        this._check_stop();
        this._note_level(to);
    }

    /** 마을에서 읽은 경험치가 줄었으면 한 번 더 읽어 확인하고 멈춘다. */
    private async _check_exp_loss(value: Exp | null, died: boolean): Promise<void> {
        if (!value) {
            return;
        }

        const last = this.exp_town;
        const start = this.exp_start;

        if (!exp_lost(last, start, value, died)) {
            this.exp_town = value;
            return;
        }

        const again = await this._exp();

        if (again && exp_lost(last, start, again, died)) {
            const from = start ?? last;
            throw new Finish(
                `경험치가 줄었어요(${from?.pct}% → ${again.pct}%). 마을에서 멈췄어요.`
                + " 아덴 성당에서 복구할 수 있는지 확인해 주세요"
            );
        }
    }

    private async _check_exp_recover(stage: string): Promise<void> {
        await this._read();
        const started = this.clock.now();
        let result: boolean | null;
        try {
            result = await this.eyes.exp_recover();
        } catch (error) {
            this._check_stop();
            if (error instanceof InputBlocked) throw error;
            const reason = error instanceof Error ? error.message : "판독 실패";
            this.report(`경험치 복구 표시 · ${stage} · ${this.clock.now() - started}ms · ${reason}`, "log");
            throw new Finish(`경험치 복구 표시 확인 실패(${stage}) · ${reason}`);
        }
        this._check_stop();
        const state = result === true ? "감지" : result === false ? "없음" : "판독 불가";
        this.report(`경험치 복구 표시 · ${stage} · ${state} · ${this.clock.now() - started}ms`, "log");
        if (result === true) {
            throw new Finish("경험치 복구가 필요해요. 아덴 성당에서 복구한 뒤 다시 시작해 주세요");
        }
        if (result !== false) {
            throw new Finish("경험치 복구 표시를 확인할 수 없어 출발을 멈췄어요. 화면을 확인해 주세요");
        }
    }

    private async _potion(): Promise<void> {
        if (!this.settings.potion_on || this.settings.potion === NONE
            || this._now() < this.potion_next
            || typeof this.eyes.blue_potion !== "function") {
            return;
        }

        this.potion_next = this._now() + 5000;
        let off = 0;
        let unknown = 0;
        let sequence = -1;

        for (let n = 0; n < 5; n++) {
            const r = await this._pause(350);

            if (!this._rest_place(r) || !this.settings.potion_on
                || r.mp === null || r.mp >= this.settings.mp_full) {
                return;
            }

            if (r.sequence === sequence) {
                continue;
            }

            sequence = r.sequence;
            const state = await this.eyes.blue_potion();

            if (state === "ON") {
                return;
            }

            if (state === "UNKNOWN") {
                off = 0;
                unknown++;

                if (unknown >= 3) {
                    return;
                }

                continue;
            }

            if (++off >= 2) {
                break;
            }
        }

        if (off < 2 || !this._rest_place(await this._read())) {
            return;
        }

        const previous = (await this.slots.read_view()).tab;

        this._status("파란물약");
        let used = false;

        try {
            await this._prepare_slot("potion");

            // 물약 효과와 탭을 확인하는 동안 MP가 찰 수 있다.
            const latest = await this._read();

            if (this.settings.potion_on && this._rest_place(latest)
                && latest.mp !== null && latest.mp < this.settings.mp_full) {
                this._check_stop();
                await this.hands.press(this.settings.potion);
                this._check_stop();
                used = true;
                await this._pause(300);
            }
        } catch (error) {
            if (!(error instanceof SlotFailure)) {
                throw error;
            }

            this.report(error.message, "log");
            this.potion_next = this._now() + 60000;
        }

        if (previous !== null
            && `F${previous}` !== this.settings.potion_tab) {
            await this._key(`F${previous}`);
            await this._pause(150);

            if ((await this.slots.read_view()).tab !== previous) {
                this.report("파란물약 사용 전 탭으로 돌아오지 못했어요", "log");
            }
        }

        if (!used) {
            return;
        }

        const end = this._now() + 3000;

        while (this._now() < end) {
            await this._pause(300);

            if (await this.eyes.blue_potion() === "ON") {
                return;
            }
        }

        this.potion_next = this._now() + 60000;
        this.report("파란물약 효과를 확인하지 못했어요. 개수와 키 자리를 확인해 주세요", "log");
    }

    /** MP를 채우는 자리. ATS 매니저는 마을이다. */
    private _rest_place(r: Look): boolean {
        return this.settings.product === "ats"
            ? r.zone === "SAFE" && !r.town_combat : in_room(r);
    }

    private async _shopping<T>(work: () => Promise<T>): Promise<T> {
        this.shopping = true;

        try {
            return await work();
        } finally {
            this.shopping = false;
        }
    }

    private async _eat_meat(): Promise<void> {
        if (!this.settings.eat_meat || !this.eyes.meat) return;
        this.eating = true;
        try {
            await this.meat.run({
                shop: this.shop,
                view: async () => {
                    this._check_recovery(await this._read());
                    const view = await this.eyes.meat!();
                    this._check_recovery(await this._read());
                    return view;
                },
                pause: ms => this._pause(ms),
                key: key => this._key(key),
                click: (point, times, cursor) => this._click(point, times, cursor),
                log: message => this.report(message, "log")
            });
        } finally {
            this.eating = false;
        }
    }

    private async _sell_before_back(): Promise<void> {
        if (!this.settings.sell_nalppa || this.settings.talk === NONE
            || typeof this.eyes.weight !== "function") {
            return;
        }

        const weight = await this.eyes.weight();

        if (weight === null || weight < 50) {
            return;
        }

        // 판매 이동 동안에도 HP 귀환 감시는 유지한다.
        this.ready = false;

        await this._shopping(async () => {
            if (!await this.shop.sell(this.settings.sell_mamul)) {
                this.report("판매를 완료하지 못해 그대로 돌아가요", "log");
            }
        });
    }

    private async _resume_hp(): Promise<void> {
        const end = this._now() + this.settings.rest_max_min * 60000;
        let full = 0;
        let sequence = -1;

        while (true) {
            const r = await this._read();
            const goal = Math.max(REST_HP, resume_hp_goal(this.settings.hp_return));

            if (r.zone !== "SAFE" || r.town_combat) {
                throw new Finish("재개 전에 안전존을 확인하지 못했어요");
            }

            if (r.sequence !== sequence) {
                sequence = r.sequence;
                full = r.hp !== null && r.hp >= goal ? full + 1 : 0;
            }

            if (full >= 2) {
                return;
            }

            this._status(`재개 전 HP 회복 ${r.hp ?? "?"}% / ${goal}%`);

            if (this._now() >= end) {
                if (r.hp !== null && r.hp >= REST_HP && r.mp !== null
                    && refill_enough(r.hp, r.mp, goal, this.settings.mp_full)) {
                    return;
                }

                throw new Finish(`HP가 ${goal}%까지 회복되지 않았어요`);
            }

            await this._pause(1000);
        }
    }

    private async _resume_start(): Promise<void> {
        const reason = this.resume_reason;

        if (!reason) {
            return;
        }

        if (!await this._wait_for(
            5000, (r) => r.zone === "SAFE" && !r.town_combat
        )) {
            throw new Finish("마을에 도착한 것을 확인하지 못했어요");
        }

        if (reason.urgent && !this.settings.urgent_resume) {
            throw new Finish("HP 위험으로 귀환하고 마을에서 멈췄어요. 비상 귀환 후 사냥 재개를 확인해 주세요");
        }

        if (!reason.urgent && !this.settings.trouble_resume) {
            throw new Finish(`${reason.why}. 귀환하고 멈췄어요`);
        }

        if (this.resume_limit.full(reason.at)) {
            throw new Finish(
                `10분 안에 2번 재개했는데 또 문제가 생겨 마을에서 멈췄어요. 마지막 문제는 ${reason.why}`
            );
        }
    }

    private async _restart(): Promise<void> {
        this._end_guard();
        this.resume_reason = null;
        this.scenes = [];
        this.deaths++;
        this.report(`사망 확인 · 이번 실행 ${this.deaths}회 · 재개 ${this.settings.death_resume ? "켜짐" : "꺼짐"}`, "log");

        const stop = this.deaths >= 3 || !this.settings.death_resume;
        this.restarting = true;

        try {
            this._status("사망 확인 → 리스타트");
            let gone = false;

            for (let attempt = 0; attempt < 3 && !gone; attempt++) {
                const r = await this._read();

                if (r.hp !== null && r.hp > 3) {
                    gone = true;
                    break;
                }

                const restart = await this._hit("menu_restart");
                const cancel = await this._hit("menu_cancel");
                const latest = await this._read();

                if (restart && cancel && cancel.y > restart.y
                    && latest.hp === 0
                    && await death_window(this.eyes)) {
                    const fresh = await this._hit("menu_restart");
                    const fresh_cancel = await this._hit("menu_cancel");
                    const last = await this._read();

                    if (fresh && fresh_cancel
                        && fresh_cancel.y > fresh.y
                        && Math.abs(fresh.x - restart.x) < 4
                        && Math.abs(fresh.y - restart.y) < 4
                        && last.hp === 0) {
                        this._check_stop();
                        await this.hands.click({ x: fresh.x, y: fresh.y });
                        this._check_stop();
                    }
                }

                const end = this._now() + 5000;
                let absent = 0;
                let sequence = -1;

                while (this._now() < end) {
                    const look = await this._pause(500);

                    if (look.sequence === sequence) {
                        continue;
                    }

                    sequence = look.sequence;
                    absent = await death_window(this.eyes) ? 0 : absent + 1;

                    if (absent >= 2) {
                        gone = true;
                        break;
                    }
                }
            }

            if (stop) {
                let sequence = -1;
                let seen = 0;
                const town = gone && await this._wait_for(30000, (r) => {
                    if (r.sequence === sequence) return false;
                    sequence = r.sequence;
                    seen = r.zone_seen && r.zone === "SAFE" && !r.town_combat
                        && r.hp !== null && r.hp > 0 ? seen + 1 : 0;
                    return seen >= 2;
                }, 300);
                const reason = this.deaths >= 3 ? "이번 실행에서 3번 죽었어요." : "캐릭터가 죽었어요.";
                throw new Finish(reason + (town ? " 마을로 돌아온 뒤 멈췄어요."
                    : " 마을로 돌아왔는지 확인하지 못했어요. 게임 화면을 확인해 주세요."));
            }

            if (!gone) {
                throw new Finish("캐릭터가 죽었어요. 리스타트 창이 닫히지 않아 멈췄어요");
            }

            if (!await this._wait_for(
                30000, (r) => r.hp !== null && r.hp >= 10, 300
            )) {
                throw new Finish("리스타트 뒤 HP를 확인하지 못했어요");
            }

            await this._check_exp_recover("리스타트 후");

            if (this.exp_town || this.exp_start) {
                await this._check_exp_loss(await this._exp(), true);
            }
        } finally {
            this.restarting = false;
            this.death.reset();
            this.death_menu = false;
            this.death_sequence = -1;
            this.unread_since = null;
            this.last_sequence = -1;
        }

        this.phase = "START";
        const until = this.clock.now() + this.settings.death_wait_min * 60000;

        while (this.clock.now() < until) {
            const left = until - this.clock.now();
            this._status(`리스타트 후 대기 ${Math.ceil(left / 1000)}초`);
            await this._pause(Math.min(1000, left));
        }

        this.equipment = null;
        this.entry_tries.reset();
        this.exp_start = null;
        this.hunt_started = 0;
        this.hunt_place = undefined;
        this.hunt_ended = 0;
        this.before_departure = true;
        this.turn_started = Math.floor(this._now());
        this.turn_allowed = false;
        this.potion_next = 0;
        this.normal.reset();
        this.stray.reset();
        this.town.reset();
        this.undead.reset();
    }

    private async _medi(after = 500): Promise<boolean> {
        const before = mp_count(await this._read());

        if (!await this._slot("medi", after)) {
            return false;
        }

        const now = mp_count(await this._read());

        if (before && now) {
            this.report(`메디테이션 · MP ${before.current} → ${now.current}`, "log");
        }

        return true;
    }

    // 여관 도착 때 센 판은 회복이 끝나거나 실행이 끊길 때 한 번만 확정한다.
    private _close_turn(now = Math.floor(this._now()), cut = true): void {
        const pending = this.pending_turn;
        if (!pending) return;
        this.pending_turn = null;
        const turnMs = Math.max(0, now - this.turn_started);
        const restMs = Math.min(turnMs, pending.rest_ms
            + (pending.since === null ? 0 : Math.max(0, now - pending.since)));
        this.turn_started = now;
        const report = pending.report
            ? { ...pending.report, end: Date.now(), turn_ms: turnMs, rest_ms: restMs, ...(cut ? { rest_cut: true as const } : {}) }
            : null;
        this.events?.rest_done?.({ turn: this.turns, report, restMs, turnMs });
    }

    private async _recover(wait_hp = true): Promise<void> {
        const pending = this.pending_turn;
        if (pending) pending.since = Math.floor(this._now());
        try {
            await this._rest(wait_hp);
        } catch (error) {
            // 귀환 요청으로 다시 REST에 들어갈 수 있다.
            if (pending && pending.since !== null) {
                pending.rest_ms += Math.max(0, Math.floor(this._now()) - pending.since);
                pending.since = null;
            }
            throw error;
        }
        const now = Math.floor(this._now());
        this._close_turn(now, false);
        if (this.before_departure) this.turn_started = now;
        this.before_departure = false;
    }

    private async _rest(wait_hp = true): Promise<void> {
        this._status("MP 회복");
        this.rest_outside = null;

        if (!await this._wait_for(5000, (r) => r.zone === "SAFE")) {
            throw new ReturnRequest("fatal", "안전존을 확인하지 못했어요");
        }

        if (this.settings.product === "ats") {
            await this._refill(wait_hp);
            return;
        }

        const hp_ready = (r: Look): boolean =>
            r.hp !== null && r.hp > 3 && (!wait_hp || r.hp >= REST_HP);

        const first = await this._read();

        // 처음부터 회복되어 있으면 기존처럼 바로 사냥 세트로 돌아간다.
        if (first.zone === "SAFE" && hp_ready(first)
            && first.mp !== null && first.mp >= this.settings.mp_full) {
            await this._switch_set(1);
            return;
        }

        const started = this._now();
        const medi = this.settings.medi !== NONE;
        let mp_started = false;
        let reached_goal = false;
        let cast = !medi;
        let wait_from = started;
        let full = 0;
        let sequence = -1;
        let previous: number | null = null;
        let rising_at = started;
        let recast = 0;
        let mp_goal = this.settings.mp_full;
        let near_full = false;
        let r = first;

        while (true) {
            const t = this._now();
            const minutes = this.settings.rest_max_min;
            const end = started + minutes * 60_000;

            // 실행 중 MP 목표를 바꾸면 새 기준으로 다시 확인한다.
            if (mp_goal !== this.settings.mp_full) {
                mp_goal = this.settings.mp_full;
                reached_goal = false;
                near_full = false;
                previous = null;
                rising_at = t;
                full = 0;
            }

            const valid = r.zone === "SAFE"
                && r.hp !== null && r.hp > 3 && r.mp !== null;

            if (valid && r.mp !== null) {
                if (previous === null || r.mp !== previous) {
                    // MP가 내려가면 가득으로 보던 판정도 다시 시작한다.
                    if (previous !== null && r.mp < previous) {
                        near_full = false;
                    }

                    rising_at = t;
                }

                previous = r.mp;

                // 막대가 목표 근처에서 멈추면 가득으로 본다.
                if (r.mp >= mp_goal - 4 && t - rising_at > 12_000) {
                    near_full = true;
                }
            }

            const mp_ready = r.mp !== null && (r.mp >= mp_goal
                || (near_full && r.mp >= mp_goal - 4));

            // 첫 확인이 끝났으면 새 화면 한 장만 최대 1.5초 더 기다린다.
            const confirming = full === 1 && t <= end + 1500;
            if ((t > end && !confirming)
                || (t >= end && !(valid && mp_ready && hp_ready(r)))) {
                if (r.zone !== "SAFE") {
                    throw new Finish("회복 제한 시간 안에 안전존을 확인하지 못했어요");
                }

                if (wait_hp && mp_ready && !hp_ready(r)) {
                    throw new Finish(`HP가 ${minutes}분 안에 ${REST_HP}%까지 차지 않았어요`);
                }

                if (t > end && wait_hp && mp_ready && full < 2) {
                    throw new Finish(`HP가 ${minutes}분 안에 ${REST_HP}%까지 차지 않았어요`);
                }

                throw new Finish(`MP가 ${minutes}분 안에 다 차지 않았어요`);
            }

            if (!valid || r.mp === null) {
                full = 0;
                sequence = -1;
            } else if (mp_ready) {
                // HP만 기다리는 동안에는 MP용 입력과 정체 판정을 모두 쉰다.
                if (!hp_ready(r)) {
                    this._status(`HP 회복 ${r.hp}% / ${REST_HP}%`);
                    full = 0;
                    sequence = -1;
                } else {
                    if (r.sequence !== sequence) {
                        sequence = r.sequence;
                        full++;
                    }

                    if (full >= 2) {
                        break;
                    }

                    if (wait_hp) {
                        this._status(`HP 회복 ${r.hp}% / ${REST_HP}%`);
                    } else {
                        this._status(`MP 회복 ${r.mp}% / ${mp_goal}%`);
                    }
                }

                reached_goal = true;
            } else if (reached_goal && r.mp >= mp_goal - 4) {
                // 목표 근처의 흔들림에는 입력을 반복하지 않는다.
                full = 0;
                sequence = -1;
            } else {
                if (reached_goal) {
                    reached_goal = false;
                    mp_started = false;
                    cast = !medi;
                }
                full = 0;
                sequence = -1;
                this._status(`MP 회복 ${r.mp}% / ${mp_goal}%`);

                const starting_mp = !mp_started;

                if (starting_mp) {
                    mp_started = true;
                    wait_from = t;
                    rising_at = t;
                    recast = 0;
                    await this._switch_set(2);
                }

                const before_potion = await this._read();

                if (before_potion.zone === "SAFE"
                    && before_potion.mp !== null
                    && before_potion.mp < this.settings.mp_full) {
                    await this._potion();
                }

                // 장비 전환과 물약 확인 중에 MP가 찼을 수 있다.
                const latest = await this._read();

                if (latest.zone === "SAFE" && latest.hp !== null
                    && latest.hp > 3 && latest.mp !== null
                    && latest.mp < this.settings.mp_full
                    && this._now() < started + this.settings.rest_max_min * 60_000) {
                    if (!cast) {
                        if (can_medi(latest)
                            || (mp_count(latest) === null
                                && this._now() - wait_from > 60_000)) {
                            cast = await this._medi();
                            rising_at = this._now();
                            previous = null;
                        } else if (starting_mp) {
                            this.report(`MP가 ${MEDI_MP}보다 적어요. 조금 차면 메디테이션을 써요`, "log");
                        }
                    } else if (medi && t - rising_at > 90_000) {
                        recast++;

                        if (recast > 3) {
                            throw new Finish("MP가 오르지 않아요. 메디테이션을 확인해 주세요");
                        }

                        await this._medi(1500);
                        rising_at = this._now();
                    }
                }
            }

            const left = started + this.settings.rest_max_min * 60_000 - this._now();
            r = await this._pause(full === 1 ? 1000 : Math.min(1000, Math.max(1, left)));
        }

        await this._switch_set(1);
    }

    // ATS 매니저: 폰 앱처럼 소울과 힐을 번갈아 써서 HP와 MP를 채운다.
    private async _refill(wait_hp: boolean): Promise<void> {
        const s = { ...this.settings };
        const drain = combo_drain(s);
        const active = drain || s.refill_on;
        const hp_goal = drain ? 100 : active ? s.refill_hp : REST_HP;
        const mp_goal = drain ? 99 : active ? s.mp_full : 0;
        const minutes = drain ? 10 : active ? s.rest_max_min : 10;
        const heal = s.heal !== NONE ? "heal" : "gheal";
        const can_heal = active && s[heal] !== NONE;
        const can_soul = active && s.soul !== NONE && (s.soul_on || s.combo_on);
        const started = this._now();
        const end = started + minutes * 60_000;
        const last_end = drain ? end : Math.max(end, started + 10 * 60_000);
        let plan = new Refill(can_soul, can_heal, hp_goal, mp_goal, drain);
        let hp_only = false;
        let sequence = -1;
        let seen_at = started;
        let used_at = -Infinity;
        let full = 0;
        let out = 0;
        let souls = 0;
        let heals = 0;
        let r = await this._read();

        this.refilling = true;

        try {
            while (true) {
                const t = this._now();

                if (t >= last_end) break;

                if (!hp_only && t >= end) {
                    // 정한 시간이 지나면 MP는 그만 기다리고 HP만 채운다.
                    hp_only = true;
                    full = 0;
                    plan = new Refill(false, can_heal, wait_hp ? REST_HP : 0, 0);
                }

                // 화면이 그대로면 1초에 한 번만 같은 값을 다시 쓴다.
                if (r.sequence === sequence && t - used_at < 1000) {
                    r = await this._pause(100);
                    continue;
                }

                sequence = r.sequence;
                used_at = t;

                if (r.zone !== "SAFE" || r.town_combat) {
                    full = 0;

                    if (r.zone === "UNKNOWN" && t - seen_at < 10_000) {
                        r = await this._pause(200);
                        continue;
                    }

                    if (++out >= 3) {
                        throw new ReturnRequest("fatal", "회복 중에 안전존을 벗어났어요");
                    }

                    r = await this._pause(300);
                    continue;
                }

                out = 0;

                if (r.hp === null || r.hp <= 0 || r.mp === null) {
                    full = 0;
                    r = await this._pause(200);
                    continue;
                }

                seen_at = t;

                if (plan.full(r.hp, r.mp)) {
                    if (++full >= 2) {
                        if (souls + heals > 0) {
                            this.report(`출발 전 회복 끝 · HP ${r.hp}% · MP ${r.mp}% (소울 ${souls}번 · 힐 ${heals}번)`, "log");
                        }
                        return;
                    }
                    r = await this._pause(200);
                    continue;
                }

                full = 0;
                this._status(`출발 전 회복 · HP ${r.hp}/${hp_only ? REST_HP : hp_goal}% · MP ${r.mp}/${hp_only ? 0 : mp_goal}%`);

                const act = plan.next(r.hp, r.mp);

                if (plan.gave_up) {
                    this.report(`출발 전 회복: ${plan.gave_up === "SOUL" ? "소울" : "힐"}을 ${REFILL_MISS}번 눌러도 그대로예요. 자연 회복을 기다려요 (키와 MP 확인)`, "log");
                }

                if (act === "SOUL" && await this._slot("soul", 1250)) {
                    souls++;
                } else if (act === "HEAL" && await this._slot(heal, 750)) {
                    heals++;
                } else {
                    await this._pause(1000);
                }

                r = await this._read();
            }
        } finally {
            this.refilling = false;
        }

        r = await this._read();

        if (drain) {
            throw new Finish(`만피·만엠을 채우지 못해 마을에서 멈췄어요 (HP ${r.hp ?? "?"}% · MP ${r.mp ?? "?"}%)`);
        }

        if (wait_hp && (r.hp === null || r.hp < REST_HP)) {
            throw new Finish(`HP가 ${r.hp ?? "?"}%라서 출발하지 않고 마을에서 멈췄어요 (${REST_HP}% 이상이어야 출발). 힐 키와 MP를 확인해 주세요`);
        }
    }

    private async _bookmark_from_top(): Promise<Hit | null> {
        const end = this._now() + 4500;
        while (this._now() < end) {
            await this._pause(150);
            const top = await this.eyes.bookmark_top?.();
            if (!top) continue;
            await this._click(top);
            this.report("축순 기억 목록 · 스크롤바 상단 클릭", "log");
            const after = await this._pause(350);
            const until = this._now() + 150;
            let fresh = await this._read();
            while (fresh.sequence <= after.sequence && this._now() < until) {
                fresh = await this._pause(Math.min(25, until - this._now()));
            }
            if (fresh.sequence <= after.sequence || !await this.eyes.bookmark_top?.()) continue;
            const hit = await this._hit("bookmark", 1500);
            if (!hit) return null;
            await this._pause(150);
            const current = await this._hit("bookmark");
            if (current && Math.abs(current.x - hit.x) <= 3 && Math.abs(current.y - hit.y) <= 3) return current;
        }
        return null;
    }

    private async _depart_hp(): Promise<void> {
        const minutes = this.settings.product === "ats"
            ? Math.max(10, this.settings.rest_max_min) : this.settings.rest_max_min;
        const end = this._now() + minutes * 60_000;
        let sequence = -1;
        let outside = 0;
        let since = 0;
        const reset = () => { outside = 0; };

        while (true) {
            const r = await this._read(reset);
            const now = this._now();
            const safe = r.zone_seen && r.zone === "SAFE" && !r.town_combat;
            if (safe && r.hp !== null && r.hp >= REST_HP) {
                break;
            }

            // StrayNormal과 같이 새 화면 3장과 최소 600ms를 확인한다.
            if (r.sequence !== sequence) {
                sequence = r.sequence;
                if (r.zone_seen && (r.zone === "NORMAL" || r.zone === "COMBAT")) {
                    if (outside++ === 0) since = now;
                    if (outside >= 3 && now - since >= 600) {
                        throw new ReturnRequest("fatal", "출발 전 안전존을 벗어났어요");
                    }
                } else {
                    reset();
                }
            }
            if (now >= end) {
                throw new Finish(safe ? "출발 전 HP가 " + REST_HP + "%까지 회복되지 않았어요"
                    : "출발 전 안전존을 확인하지 못했어요");
            }
            this._status(safe ? "출발 전 HP 회복 " + r.hp + "% / " + REST_HP + "%"
                : "출발 전 안전존 확인");
            await this.clock.wait(50);
        }
    }

    private async _go(): Promise<void> {
        this.shop.leave();
        this._check_place();
        this._status("출발 전 키 자리와 주문서 확인");

        try {
            await this.slots.departure();
        } catch (error) {
            if (error instanceof SlotFailure) {
                const look = this.eyes.look();

                if (look && look.zone !== "SAFE") {
                    throw new ReturnRequest("slot", error.message);
                }

                throw new Finish(error.message);
            }

            throw error;
        }

        await this._depart_hp();

        if (this.resume_reason !== null) {
            this.resume_limit.add(this.clock.now());
            this.resume_reason = null;
            this._status("점검 끝 → 사냥 재개");
        }

        if (this.settings.route === "PC") {
            await this._check_exp_recover("PC방 출발");
            await this._pc_go();
            return;
        }

        this._status("축순 이동");
        this.moving_hp = null;
        let missing = 0;

        for (let n = 0; n < 4; n++) {
            await this._slot("scroll");
            const bookmark = await this._bookmark_from_top();

            if (bookmark === null) {
                missing++;

                if (missing >= 2) {
                    throw new Finish("기억 목록이 2번 열리지 않았어요. 축순을 확인해 주세요");
                }

                continue;
            }

            this._stage("목록");
            await this._click(bookmark, 2);

            if (await this._wait_for(
                10_000,
                (r) => r.zone === "NORMAL" || r.zone === "COMBAT",
                150
            )) {
                if ((await this._read()).zone === "COMBAT") {
                    await this._pause(400);
                }

                return;
            }
        }

        throw new Finish("축순 이동이 안 돼요. 기억 목록을 확인해 주세요");
    }

    private async _open_portal(): Promise<boolean> {
        if (await this._hit("portal_title")) {
            return true;
        }

        const start = this._now();
        const avoid: Point[] = [];
        let previous = false;
        let previous_at = -Infinity;
        let ok_before = false;
        let misses = 0;
        let taps = 0;

        while (this._now() - start < 4000 && taps < 3) {
            if (previous) {
                await this._pause(150);
            }

            await this._read();
            const view = await this.eyes.portal(previous, avoid);
            this._check_stop();

            if (taps > 0 && await this._hit("portal_title")) {
                return true;
            }

            if (view === null) {
                previous = false;
                ok_before = false;
                misses++;

                if (misses >= 3 && this._now() - start > 1500) {
                    break;
                }

                await this._pause(50);
                continue;
            }

            if (view.at === previous_at) {
                await this._pause(50);
                continue;
            }

            previous_at = view.at;
            const had_previous = previous;
            previous = true;

            if (!view.clear && !had_previous) {
                continue;
            }

            const pick = view.pick;

            if (!pick || pick.free < 10 || pick.visible <= 0) {
                ok_before = false;
                continue;
            }

            if (!view.clear && !ok_before
                && !(pick.free >= 30 && pick.visible >= 0.5)) {
                ok_before = true;
                continue;
            }

            taps++;
            await this._click(pick);

            if (await this._image("portal_title", 700)) {
                return true;
            }

            avoid.push({
                x: pick.x - view.label.x,
                y: pick.y - view.label.y
            });

            previous = false;
            ok_before = false;
        }

        return false;
    }

    private async _pick_land(): Promise<boolean> {
        const end = this._now() + 5000;

        while (this._now() < end) {
            await this._read();

            const abyss = await this.eyes.find("opt_abyss");
            let pick: Hit | undefined;

            if (this.settings.place === 1) {
                pick = abyss.find((hit) => hit.yellow) ?? abyss[0];
            } else {
                const land = await this.eyes.find("opt_land");

                pick = land.find((hit) => hit.yellow
                    && !abyss.some((other) => Math.abs(other.y - hit.y) < hit.height / 2));
            }

            if (pick) {
                await this._click(pick);
                return true;
            }

            await this._pause(50);
        }

        return false;
    }

    private async _pick_shadow(scroll: boolean): Promise<boolean> {
        const end = this._now() + 2500;
        let bars = 0;
        let bar_at = this._now();
        let white = 0;
        let last_y = NaN;
        let sequence = (await this._read()).sequence;

        const bottom = async (): Promise<void> => {
            await this._click({ x: 879, y: 568 });
            bars++;
            bar_at = this._now();
        };

        if (scroll) {
            await bottom();
        }

        while (this._now() < end) {
            const r = await this._pause(50);

            if (r.sequence === sequence) {
                continue;
            }

            sequence = r.sequence;

            const headers = await this.eyes.find("shadow_hdr");
            const abyss = await this.eyes.find("shadow_abyss");
            const lines = await this.eyes.lines();
            const group = shadow_rows(lines);
            const index = this.settings.place - 1;
            let target: Point | null = null;
            let yellow = false;
            let bottom_y = NaN;

            const ordered = [...headers].sort((a, b) => b.y - a.y);

            for (const last of ordered) {
                const near = (y: number): Hit | undefined =>
                    headers.filter((hit) => Math.abs(hit.y - y) <= 5)
                        .sort((a, b) => Math.abs(a.y - y) - Math.abs(b.y - y))[0];

                if (near(last.y + 26) || near(last.y - 104)) {
                    continue;
                }

                const matches = [3, 2, 1, 0].map((n) => near(last.y - n * 26));
                const count = matches.filter((hit) => hit !== undefined).length;
                const abyss_here = abyss.some((hit) => Math.abs(hit.y - last.y) <= 5);

                if ((abyss.length > 0 && !abyss_here)
                    || (count !== 4 && !(count === 3 && abyss_here))) {
                    continue;
                }

                const rows = matches.map((item, i) =>
                    item?.y ?? last.y - (3 - i) * 26
                );

                const y = rows[index];

                if (y === undefined) {
                    continue;
                }

                bottom_y = rows[3] ?? last.y;

                const hit = matches[index];
                const anchor = [...headers]
                    .sort((a, b) => Math.abs(a.y - y) - Math.abs(b.y - y))[0];
                const line = lines.find((item) => Math.abs(item.y - y) <= 5);

                if (anchor && (hit || line)) {
                    target = { x: anchor.x, y };
                    yellow = line?.yellow ?? hit?.yellow ?? false;
                }

                break;
            }

            if (target === null && group !== null) {
                const title = group[0];
                const last = group[3];
                const row = group[index];

                if (title && last && row) {
                    const anchor = headers.find((hit) => Math.abs(hit.y - title.y) <= 8)
                        ?? abyss.find((hit) => Math.abs(hit.y - last.y) <= 8);

                    if (anchor) {
                        target = { x: anchor.x, y: row.y };
                        yellow = row.yellow;
                        bottom_y = last.y;
                    }
                }
            }

            if (!target) {
                white = 0;
                last_y = NaN;

                if (bars < 3 && this._now() - bar_at >= 500) {
                    await bottom();
                }

                continue;
            }

            const still = Math.abs(bottom_y - 545) <= 6 || Math.abs(bottom_y - last_y) <= 3;
            last_y = bottom_y;

            if (!still) {
                continue;
            }

            if (yellow) {
                await this._click(target);
                return true;
            }

            white++;

            if (white >= 2) {
                return false;
            }
        }

        return false;
    }

    private async _confirm_step(): Promise<boolean> {
        let tapped = this._now();
        let taps = 1;

        while (true) {
            await this._pause(40);
            const hit = await this._hit("opt_step");
            const elapsed = this._now() - tapped;

            if (!hit) {
                await this._pause(Math.max(0, 550 - elapsed));
                this.normal.reset();
                return true;
            }

            if (elapsed < 700) {
                continue;
            }

            if (taps >= 2) {
                return false;
            }

            await this._click(hit);
            tapped = this._now();
            this.step_at = tapped;
            taps++;
        }
    }

    private async _first_tele(r: Look): Promise<void> {
        if (this.entry_done || this.settings.tele === NONE) return;
        this._stage("입장");
        this.entry_done = true;
        const attempt = {
            at: (this.entry_scan?.at ?? r.at) - this.away_ms,
            retries: this.entry_scan?.blocked ?? 0
        };
        this.entry_scan = null;
        this.entry_attempt = attempt;
        try {
            while (this._now() - attempt.at <= 2000) {
                if (entry_field(r) && this._can_tele(r)) {
                    const before = this.last_tele;
                    await this._tele(150);
                    if (before !== this.last_tele) return;
                }
                attempt.retries++;
                const seq = r.sequence;
                do {
                    await this.clock.wait(25);
                    r = await this._read(undefined, true);
                } while (seq === r.sequence && this._now() - attempt.at < 2000);
            }
        } finally {
            this.entry_attempt = null;
            this._cancel_trip();
        }
    }

    private async _entry_ats(base: number[]): Promise<void> {
        this.entry_done = false;
        if (this.settings.tele === NONE) {
            await this._wait_entry(base);
            this._stage("입장", true);
            return;
        }
        await this.eyes.entry_scan?.(true);
        this.entry_scan = { at: null, blocked: 0, sequence: -1 };
        try {
            await this._wait_entry(base);
        } finally {
            this.entry_scan = null;
            await this.eyes.entry_scan?.(false);
        }
    }

    private async _wait_entry(base: number[]): Promise<void> {
        const start = this._now();

        if (!(await this._read()).ats) {
            await this._slot("ats");
        }
        const prepare = async () => {
            if (this.settings.tele !== NONE) await this._prepare_slot("tele");
        };
        const end = this._now() + 5000;
        let checked_at = -Infinity;
        let again = false;
        let pending = true;

        while (this._now() < end) {
            const r = await this._read(undefined, true);
            const t = this._now();

            if (t - checked_at > 400) {
                checked_at = t;
                const [hits] = await Promise.all([
                    this.eyes.find("time_over"), pending ? prepare() : undefined
                ]);
                pending = false;

                if (hits.length > base.length
                    || hits.some((hit) => !base.some((y) => Math.abs(y - hit.y) < 8))) {
                    throw new ReturnRequest("time", TIME_OVER);
                }
            }

            const latest = await this._read(undefined, true);
            if (on_field(r) && latest.zone === "SAFE") {
                throw new ReturnRequest("fatal", "사냥터 밖으로 나왔어요");
            }
            if (entry_field(latest)) {
                await this._first_tele(latest);
                return;
            }

            if (!again && t - start > 2150 && !latest.ats && latest.zone !== "NORMAL") {
                again = true;
                await this._slot("ats");
                pending = true;
                checked_at = -Infinity;
            }

            await this.clock.wait(25);
        }

        if ((await this._read()).zone === "NORMAL") {
            throw new ReturnRequest("time", TIME_OVER);
        }

        if (await this._wait_for(
            8000,
            (r) => r.zone === "COMBAT" || (r.ats && (r.ats_time || r.zone === "UNKNOWN"))
        )) {
            return;
        }

        throw new ReturnRequest("portal", "사냥터 입장을 확인하지 못했어요");
    }

    private async _enter(): Promise<void> {
        this._stage("도착");
        this._status("사냥터 입장");
        const r = await this._read();

        if (r.zone === "COMBAT" || (r.zone === "UNKNOWN" && r.ats && r.ats_time)) {
            return;
        }

        if (!await this._open_portal()) {
            throw new ReturnRequest("portal", "포탈 대화창이 열리지 않아요");
        }

        this.normal.reset();
        this.stray.reset();

        this._stage("대화창");
        const shadow = this.settings.place >= 2;
        const picked = shadow ? await this._pick_shadow(true) : await this._pick_land();

        if (!picked) {
            throw new ReturnRequest("portal", "사냥터를 고르지 못했어요");
        }

        if (!await this._image("opt_step", 1000)) {
            const name = shadow ? "shadow_hdr"
                : this.settings.place === 1 ? "opt_abyss" : "opt_land";

            if (await this._hit(name)) {
                const picked_again = shadow
                    ? await this._pick_shadow(false)
                    : await this._pick_land();

                if (!picked_again) {
                    throw new ReturnRequest("portal", "사냥터를 다시 고르지 못했어요");
                }
            }
        }

        const step = await this._hit("opt_step", shadow ? 1500 : 5000);

        if (!step) {
            throw new ReturnRequest("portal", "발을 내딛는 선택지를 찾지 못했어요");
        }

        const base = (await this.eyes.find("time_over")).map((hit) => hit.y);

        this._stage("층 선택");
        await this._click(step);
        this.step_at = this._now();

        if (!await this._confirm_step()) {
            throw new ReturnRequest("portal", "입장 창이 닫히지 않아요");
        }

        this._start_guard();
        await this._entry_ats(base);
    }

    private async _ensure_ats(): Promise<void> {
        const prepare = async () => {
            if (this.entry_scan) await this._prepare_slot("tele");
        };
        for (let n = 0; n < 3; n++) {
            const r = await this._read();

            if (r.ats) {
                await prepare();
                return;
            }

            if (!on_field(r)) {
                const end = this._now() + 5000;
                let latest = r;

                while (!latest.ats && !on_field(latest) && this._now() < end) {
                    latest = await this._pause(Math.min(50, end - this._now()));
                }

                if (latest.ats) {
                    await prepare();
                    return;
                }

                if (!on_field(latest)) {
                    throw new ReturnRequest("fatal", "사냥터 밖으로 나왔어요");
                }
            }

            this._status("ATS 켜기");
            await this._slot("ats");
            await prepare();

            if (await this._wait_for(6000, (look) => look.ats)) {
                return;
            }
        }

        throw new ReturnRequest("fatal", "ATS가 켜지지 않아요");
    }

    private async _tele(after: number): Promise<void> {
        if (this.teleporting || this.settings.tele === NONE) {
            return;
        }

        this.undead.close();
        this.teleporting = true;

        try {
            if (await this._slot("tele", after)) {
                this.last_tele = this._now();
                this.last_drop = this.last_tele;
                this.last_mp = null;
                this.elf?.teleported();
            }
        } finally {
            this.teleporting = false;
        }
    }

    private async _hunt(): Promise<void> {
        this._status("사냥");
        this._start_guard();
        this.ready = false;

        const ats = this.settings.product === "ats";
        // ATS 매니저는 폰처럼 이미 사냥 중이면 첫 텔레포트를 건너뛰고 이어서 사냥한다.
        const resumed = ats && this.resume_hunt && (await this._read()).ats;
        this.resume_hunt = false;

        if (!resumed && !this.entry_done && this.settings.tele !== NONE) {
            this.entry_scan = { at: null, blocked: 0, sequence: -1 };
            try {
                await this._ensure_ats();
                const r = await this._read(undefined, true);
                if (entry_field(r)) await this._first_tele(r);
            } finally {
                this.entry_scan = null;
            }
        } else {
            await this._ensure_ats();
        }
        if (this.settings.tele === NONE) this._stage("입장", true);
        else this._cancel_trip();
        await this._switch_set(1);

        this._start_hunt();
        this.exp_start = await this._exp();
        this._note_level(this.exp_start);
        this.undead.reset();

        this.last_drop = this._now();
        this.last_mp = null;

        if (!resumed && this._now() - this.last_tele >= 15_000) {
            await this._tele(ats ? 900 : 300);
        }

        // ATS 매니저는 폰처럼 ATS를 켠 직후 두 번 텔레포트한다.
        if (ats && !resumed && this.settings.tele !== NONE && Number.isFinite(this.last_tele)) {
            const left = 900 - (this._now() - this.last_tele);
            if (left > 0) await this._pause(left);
            await this._tele(900);
        }

        this.ready = true;

        let reserve_limit = this.settings.mp_return;
        let reserve = new MpReserve(
            reserve_limit,
            this.settings.medi !== NONE
        );
        let low_mp = 0;
        let last_sequence = -1;
        let outside: number | null = null;
        let ats_off: number | null = null;
        let ats_retry = 0;
        let spinning = false;
        let unread_mp: number | null = null;

        const elf = new ElfSkills(this._now(), (message) => this.report(message, "log"));
        this.elf = ats ? elf : null;
        const arrows = new ArrowGuard();
        const arrow_pace = new ArrowPace();
        let arrow_at = -Infinity;
        let arrow_wait = 0;
        let arrow_range_logged = false;
        let arrow_left: number | null = null;
        let arrow_idle_at = this._now();
        const started = this._now();
        const debuff = new DebuffWatch((only) => this.eyes.debuffs?.(only) ?? Promise.resolve([]));
        let damage_at = this._now();
        this.noted_at = this._now();

        while (true) {
            try {
                this._pickup();
                const sampleStart = this._now();
                // MP 부족은 기존대로 새 화면을 120ms 간격으로 확인한다.
                const wait = () => {
                    const left = (low_mp > 0 || (ats && elf.waiting) ? 120 : 500)
                        - (this._now() - sampleStart);
                    return spinning && !low_mp ? Math.min(left, this.undead.delay()) : left;
                };
                if (!ats && this.eyes.ats_sample && wait() > 230) {
                    const mid = await this._pause(230);
                    await this.undead.observe_ats(mid);
                }
                const r = await this._pause(Math.max(1, wait()));

                if (r.sequence === last_sequence) {
                    continue;
                }

                last_sequence = r.sequence;
                const t = this._now();

                this._status(`사냥 · MP ${r.mp ?? "?"}% HP ${r.hp ?? "?"}%`);

                if (ats && t - this.noted_at >= 60_000) this._note_time();

                if (ats && this.settings.debuff_on && on_field(r)) {
                    const maybe = debuff.poll(t);

                    if (maybe.length && await this._debuff()) {
                        return;
                    }
                }

                const limit = this.settings.hunt_max_min * 60_000;

                if (ats && limit > 0 && this.hunt_ms + t - started >= limit) {
                    throw new ReturnRequest("fatal", `사냥 ${this.settings.hunt_max_min}분이 지났어요`);
                }

                if (!ats) {
                    await this.undead.observe(r);
                    await this.undead.observe_ats(r);
                }

                if (r.hp === null || r.hp <= 3) {
                    continue;
                }

                if (r.mp === null) {
                    unread_mp ??= t;
                    low_mp = 0;

                    if (t - unread_mp > 20_000) {
                        throw new ReturnRequest("fatal", "MP를 계속 읽지 못했어요");
                    }
                } else {
                    unread_mp = null;

                    if (this.slots.combat_drop(this.last_mp, r.mp, t)) {
                        this.last_drop = t;
                    }

                    // 마법 사용 직후의 MP도 다음 비교의 기준으로 삼는다.
                    this.last_mp = r.mp;

                    if (reserve_limit !== this.settings.mp_return) {
                        reserve_limit = this.settings.mp_return;
                        reserve = new MpReserve(
                            reserve_limit,
                            this.settings.medi !== NONE
                        );
                        low_mp = 0;
                    }

                    // ATS 매니저에서 0은 MP로 귀환하지 않는다는 뜻이다.
                    low_mp = !(ats && reserve_limit === 0) && reserve.low(r, t) ? low_mp + 1 : 0;
                }

                if (on_field(r)) {
                    outside = null;
                } else {
                    outside ??= t;

                    if (t - outside > 5000) {
                        throw new ReturnRequest("trouble", "사냥터 밖으로 나왔어요");
                    }
                }

                if (low_mp >= 3) {
                    this._status("MP 부족 → 귀환");
                    return;
                }

                if (this._loop_due()) {
                    this._status(`사냥 ${this.settings.loop_min}분 → 귀환`);
                    return;
                }

                // 화살이 순간이동과 같은 탭에 있을 때만 탭을 안 바꾸고 자주 읽는다.
                const arrow_here = this.settings.arrow_tab === this.settings.tele_tab;

                if (ats && low_mp === 0 && r.mp !== null && r.ats
                    && r.zone === "COMBAT" && !r.town_combat) {
                    // 화살이 다른 탭에 있으면 줄어드는 속도에 맞춰 드물게 읽는다.
                    const arrow_gap = !arrow_here ? arrow_wait
                        : this.settings.arrow_idle_sec > 0 ? 1000 : 3000;

                    if (!elf.waiting && t - arrow_at >= arrow_gap
                        && this.settings.arrow !== NONE
                        && (this.settings.arrow_on || (arrow_here && this.settings.arrow_idle_sec > 0))) {
                        await this._prepare_slot("arrow", true);

                        const count = await this.slots.arrow_count();
                        const left = typeof count === "number" ? count : null;
                        const arrow_min = this.settings.arrow_on ? this.settings.arrow_min : -1;
                        const reason = arrows.check(count, arrow_min, this._now(),
                            this.slots.arrow_range);

                        // 못 읽은 동안에는 몬스터가 없다고 보지 않는다.
                        if (left === null || arrow_left === null || left !== arrow_left) {
                            arrow_idle_at = this._now();
                        }

                        const range = this.slots.arrow_range;

                        if (left === null && range && !arrow_range_logged) {
                            arrow_range_logged = true;
                            this.report(`화살 ${range.lo}~${range.hi}발로 보여요 (일부 숫자를 못 읽음)`, "log");
                        }

                        arrow_left = left;
                        arrow_at = this._now();
                        // 비었거나 적어 보이면 곧 다시 보고, 못 읽으면 세 번까지만 바로 다시 읽는다.
                        arrow_wait = arrows.pending || (arrows.unread > 0 && arrows.unread < 3) ? 3000
                            : arrow_pace.next(left, arrow_at, arrow_min);

                        if (arrows.unread === (arrow_here ? 10 : 3)) {
                            this.report("화살 개수를 계속 못 읽고 있어요. 사냥은 계속해요. 화살 칸을 확인해 주세요", "log");
                        }

                        if (reason) {
                            // 개수를 확실히 읽었고 자동 구매가 켜져 있으면 사러 돌아간다.
                            if (this.settings.buy_arrow && (left !== null || count === "empty")) {
                                this._status(reason);
                                return;
                            }

                            throw new ReturnRequest("fatal", reason);
                        }

                        await this._back_to_tele("arrow");
                        continue;
                    }

                    const skill = elf.next(this.settings, t, r.hp, r.mp);

                    if (elf.stuck) {
                        this._status("MP·HP 부족 → 귀환");
                        return;
                    }

                    this.soul_delay = elf.soul_delay(this.settings);
                    this.soul_set = elf.waiting;

                    if (skill && await this._slot(skill)) {
                        elf.sent(this.settings, skill, this._now());
                        this.report(`${LABELS[skill]} 사용`, "log");
                        await this._back_to_tele(skill);
                        continue;
                    }
                }

                if (ats && this.settings.dmg_on && this.eyes.damage && low_mp === 0
                    && !elf.waiting && r.ats && r.zone === "COMBAT" && !r.town_combat
                    && !this.guard?.tele_pending
                    && t - damage_at >= this.settings.dmg_sec * 1000) {
                    damage_at = t;
                    const value = await this.weapon.check();
                    damage_at = this._now();
                    arrow_idle_at = damage_at;

                    if (value !== null && value >= this.settings.dmg_min) {
                        this.damage = value;
                        this.report(`무기 손상도 ${value} → 귀환해서 수리`, "log");
                        this._status(`무기 손상도 ${value} → 귀환`);
                        return;
                    }

                    continue;
                }

                spinning = low_mp === 0 && r.mp !== null
                    && r.ats && on_field(r)
                    && this.settings.undead_on && this.settings.undead !== NONE;
                if (spinning) {
                    if (await this.undead.step((look) =>
                        (look.hp ?? 0) > this.settings.hp_return
                        && !(this.settings.hp_tele_on && this.guard?.tele_pending)
                        && !reserve.low(look, this._now()))) {
                        continue;
                    }
                }

                if (this._loop_due()) {
                    this._status(`사냥 ${this.settings.loop_min}분 → 귀환`);
                    return;
                }

                const idle_ms = (ats ? this.settings.arrow_idle_sec : this.settings.tele_idle_sec) * 1000;
                const max_ms = ats ? 0 : this.settings.tele_max_sec * 1000;
                // 턴사냥은 MP, ATS 매니저는 화살이 줄지 않으면 몬스터가 없다고 본다.
                const quiet = !ats ? t - this.last_drop >= idle_ms
                    : arrow_here && idle_ms > 0 && arrow_left !== null && arrow_left > 0
                        && !(this.settings.arrow_on && arrow_left <= this.settings.arrow_min)
                        && t - arrow_idle_at >= idle_ms;
                const idle = quiet && t - this.last_tele >= idle_ms;
                const too_long = max_ms > 0 && Number.isFinite(this.last_tele)
                    && t - this.last_tele >= max_ms;

                // MP 부족을 확인하는 동안에는 순간이동을 쓰지 않는다.
                if (low_mp === 0 && this._can_tele(r) && (idle || too_long)) {
                    await this._tele(300);
                }

                if (!r.ats && on_field(r) && t - this.last_drop > 6000) {
                    ats_off ??= t;

                    if (ats && t - ats_off > 6000) {
                        // 켜진 ATS를 다시 누르면 꺼진다. 폰처럼 누르지 않고 화살이 줄고 있는지만 본다.
                        if (!await this._still_shooting()
                            && !await this._wait_for(1200, (look) => look.ats)) {
                            throw new ReturnRequest("trouble", "ATS가 꺼졌어요. ATS 시간을 확인해 주세요");
                        }

                        ats_off = null;
                        this.last_drop = this._now();
                        this.last_mp = null;
                    } else if (t - ats_off > 6000) {
                        ats_retry++;

                        if (ats_retry > 3) {
                            throw new ReturnRequest("fatal", "ATS가 자꾸 꺼져요");
                        }

                        if (!(await this._read()).ats) {
                            await this._slot("ats", 1500);
                        }

                        ats_off = null;
                    }
                } else {
                    ats_off = null;
                    ats_retry = 0;
                }
            } catch (error) {
                if (!(error instanceof TeleRequest)) {
                    throw error;
                }

                this.report(error.message, "log");
                await this._danger_tele();
                // 무기를 보다가 피했으면 인벤토리가 열려 있다.
                if (this.weapon.opened) await this.weapon.close();
            }
        }
    }

    /** ATS 표시가 안 보일 때 화살을 3초 간격으로 두 번 세어 아직 쏘고 있는지 본다 */
    private async _still_shooting(): Promise<boolean> {
        if (this.settings.arrow === NONE) return false;

        const count = async () => {
            await this._prepare_slot("arrow", true);
            return this.slots.arrow_count();
        };
        const first = await count();

        if (typeof first !== "number") {
            await this._back_to_tele("arrow");
            return false;
        }

        await this._pause(3000);

        const second = await count();

        await this._back_to_tele("arrow");

        const shooting = typeof second === "number"
            && first - second >= 1 && first - second <= 100;

        if (shooting) this.report("ATS가 꺼져 보이지만 화살이 줄고 있어요 → 사냥 계속", "log");
        return shooting;
    }

    private _note_time(): void {
        const ms = Math.round(this._now() - this.noted_at);
        const now = Date.now();
        this.noted_at = this._now();
        if (ms > 0) this.events?.attack?.({ kind: "time", from: now - ms, to: now });
    }

    /** 걸린 디버프를 새 화면에서 다시 확인하고 처리한다. 마을로 돌아가야 하면 true */
    private async _debuff(): Promise<boolean> {
        const look = async () => {
            this._check_recovery(await this._read());
            return debuff_names(await this.eyes.debuffs!());
        };
        let found = await look();

        if (!found.length) {
            return false;
        }

        const s = this.settings;
        const names = () => found.join(" · ");
        this.debuffs.seen(found, this.hunt_place || "사냥터", s.route === "PC");

        if (s.debuff_mode === 1 && s.remove !== NONE) {
            this.report(`${names()} 걸림 → 텔레포트 → 리무브`, "log");
            const before = this.last_tele;
            await this._tele(300);
            if (this.last_tele !== before) this.debuffs.mark("tele");

            for (let n = 0; n < 3; n++) {
                if (await this._slot("remove", 350)) this.debuffs.mark("remove");

                // 텔레포트 직후 어두운 화면을 풀린 것으로 보지 않게 두 번 이어서 본다.
                found = await look();

                if (!found.length) {
                    await this._pause(150);
                    found = await look();
                }

                if (!found.length) {
                    this.debuffs.mark("gone");
                    this.report("디버프 풀림 → 사냥 계속", "log");
                    return false;
                }

                this.debuffs.still(found);
            }

            this.debuffs.mark("stuck");
            this.report(`${names()} 안 풀림 → 귀환`, "log");
        } else {
            this.report(`${names()} 걸림 → 바로 귀환`
                + (s.debuff_mode === 1 ? " (리무브 키가 없음)" : ""), "log");
        }

        this._status(`${names()} → 귀환`);
        this.debuff_back = true;
        return true;
    }

    /** 마을에서 디버프가 풀릴 때까지 기다린다 */
    private async _wait_debuff(): Promise<void> {
        if (!this.debuff_back) {
            return;
        }

        this.debuffs.mark("home");
        const minutes = this.settings.debuff_wait_min;
        const end = this._now() + minutes * 60_000;
        let clear = 0;

        while (this.settings.debuff_on) {
            await this._read();
            const found = debuff_names(await this.eyes.debuffs!());

            if (found.length) {
                clear = 0;
                this.debuffs.still(found);

                if (this._now() >= end) {
                    this.debuffs.mark("stuck");
                    throw new Finish(`귀환 후 ${minutes}분이 지나도 디버프(${found.join(" · ")})가 안 풀려요`);
                }
            } else if (++clear >= 3) {
                this.debuffs.mark("gone");
                this.report("디버프 풀림 → 마을 준비부터 다시", "log");
                break;
            }

            this._status(found.length ? `${found.join(" · ")} 풀리기를 기다려요` : "디버프 확인");
            await this._pause(1000);
        }

        this.debuffs.end();
        this.debuff_back = false;
    }

    /** 손상된 무기를 숫돌로 고친다. 3번 해도 남으면 출발하지 않는다 */
    private async _repair(): Promise<void> {
        const s = this.settings;

        if (this.weapon.opened) await this.weapon.close();

        if (s.product !== "ats" || !s.dmg_on) {
            this.damage = 0;
            return;
        }

        // 문제로 돌아왔으면 사냥 중에 확인하지 못했을 수 있다.
        if (this.damage === 0 && this.resume_reason && this.eyes.damage && s.whet !== NONE) {
            this._status("재개 전 무기 확인");
            const value = await this.weapon.check();
            if (value !== null && value >= s.dmg_min) this.damage = value;
        }

        if (this.damage === 0) {
            return;
        }

        if (s.whet === NONE) {
            throw new Finish("무기가 손상됐는데 숫돌 키가 '안 씀'이라 수리하지 못하고 마을에서 멈췄어요. 숫돌 칸을 정하거나 무기 손상 확인을 꺼 주세요");
        }

        for (let n = 1; n <= 3; n++) {
            await this._shopping(() => this.supply.whet(this.damage));
            const left = await this.weapon.repair(this.damage, async () => {
                await this._slot("whet");
            });

            if (left !== null && left < s.dmg_min) {
                this.damage = 0;
                return;
            }

            if (left !== null) this.damage = left;
            this.report(`무기 수리 확인 실패 (${n}/3) · 손상도 ${left ?? "못 읽음"}`, "log");
        }

        throw new Finish(`무기를 3번 수리해도 손상이 남아 마을에서 멈췄어요 (손상도 ${this.damage}). 숫돌과 인벤토리를 확인해 주세요`);
    }

    /** 출발 전에 켄트에서 어스를, 기란에서 새해 버프를 받는다 */
    private async _town_trips(): Promise<void> {
        const s = this.settings;

        if (s.product !== "ats" || s.talk === NONE) {
            return;
        }

        const io: TripIo = {
            eyes: this.eyes,
            shop: this.shop,
            now: () => this._now(),
            pause: (ms) => this._pause(ms),
            click: (point) => this._click(point),
            invite: async () => { await this._slot("party"); },
            status: (message) => this._status(message),
            log: (message) => this.report(message, "log")
        };

        if (s.party_on && s.party !== NONE) await earth_party(io, s.party_wait_sec);
        if (s.new_year_on) await new_year(io);
    }

    private _end_guard(): void {
        this.slots.reset();
        this.guard = null;
        this.ready = false;
        this.moving_hp = null;
        this.step_at = null;
        this.last_tele = -Infinity;
        this.entry_done = false;
    }

    private async _reached_safe(ms = 6000, urgent = false): Promise<boolean> {
        const start = this._now();
        let since: number | null = null;

        while (this._now() - start < ms) {
            const r = await this._read();
            const t = this._now();

            if (r.zone === "SAFE") {
                since ??= t;

                if (t - since >= (urgent ? 300 : 400)) {
                    return true;
                }
            } else {
                since = null;

                if (urgent && t - start >= 3000
                    && (r.zone === "COMBAT" || r.zone === "NORMAL")) {
                    return false;
                }
            }

            await this._pause(urgent ? 80 : 150);
        }

        return false;
    }

    private async _leave_town(): Promise<boolean> {
        const r = await this._read();

        if (!town_fight(r)) {
            return r.zone === "SAFE";
        }

        if (this._now() - this.last_town_home < 30_000) {
            return false;
        }

        const latest = await this._pause(300);

        if (!town_fight(latest)) {
            return latest.zone === "SAFE";
        }

        this.last_town_home = this._now();
        await this._slot("home");

        return await this._reached_safe() && !town_fight(await this._read());
    }

    private async _home(urgent: boolean, timeout = 6000, allow_inn = true): Promise<boolean> {
        const r = await this._read();

        if (r.zone === "SAFE") {
            return this._leave_town();
        }

        const actions: TurnAction[] = allow_inn && this.settings.product !== "ats"
            ? ["home", "home", "inn"]
            : ["home", "home"];

        for (const action of actions) {
            const previous = this.skip_thumb;

            try {
                this.skip_thumb ||= urgent;
                await this._slot(action);
            } catch (error) {
                if (!(error instanceof SlotFailure)) {
                    throw error;
                }

                this.report(error.message, "log");
                continue;
            } finally {
                this.skip_thumb = previous;
            }

            if (await this._reached_safe(timeout, urgent)) {
                return this._leave_town();
            }
        }

        return false;
    }

    private async _returning<T>(work: () => Promise<T>): Promise<T> {
        this._end_guard();
        this.homing = true;
        this.normal.reset();
        this.stray.reset();
        this.town.reset();

        try {
            return await work();
        } finally {
            this.homing = false;
            this.blind_home = false;
            this.normal.reset();
            this.stray.reset();
            this.town.reset();
        }
    }

    private async _escape_before_talk(): Promise<void> {
        const r = await this._read();

        if (!this.settings.hp_tele_on
            || this.settings.tele === NONE || r.zone !== "COMBAT"
            || r.town_combat || r.place === "TALK"
            || r.hp === null || r.hp <= 3 || r.hp > this.settings.hp_return
            || await this._hit("ora_npc") || await this._hit("innkeeper")) {
            return;
        }

        // 두루마리 목록을 여는 동안 맞지 않게 위험에서 한 번 벗어난다.
        await this._prepare_slot("tele", true);

        const latest = await this._read();

        if (this.recovery === "rescue" && !ats_off_outside(latest)) return;
        if (!this.settings.hp_tele_on
            || latest.zone !== "COMBAT" || latest.town_combat
            || latest.place === "TALK" || latest.hp === null
            || latest.hp <= 3 || latest.hp > this.settings.hp_return) {
            return;
        }

        this._check_stop();
        await this.hands.press(this.settings.tele);
        this._check_stop();
        await this._pause(300);
    }

    private async _rent_inn(safe: boolean): Promise<void> {
        if (this.settings.talk === NONE) {
            throw new Finish(safe
                ? `${NO_INN}. 말하는 두루마리 키가 안 씀으로 설정돼 있어요`
                : `${NO_INN}. 귀환도 확인하지 못했어요`);
        }

        this.scenes = [];
        this.unchanged = 0;
        this.inn_travel = true;

        try {
            if (!safe) {
                await this._escape_before_talk();
            }

            const route = new InnRoute({
                ...this._talk_options(),
                room: (r) => r.place === "INN" || in_room(r),
                inn: async () => {
                    await this._slot("inn");
                }
            });

            await route.run();
        } catch (error) {
            if (error instanceof SlotFailure) {
                throw new Finish(`${NO_INN}. ${error.message}`);
            }

            throw error;
        } finally {
            this.inn_travel = false;
            this.scenes = [];
            this.unchanged = 0;
        }
    }

    private async _urgent_inn(): Promise<void> {
        this.scenes = [];
        this.unchanged = 0;
        this.skip_thumb = true;

        let sent = false;

        try {
            await this._slot("inn");
            sent = true;
        } catch (error) {
            if (!(error instanceof SlotFailure)) {
                throw error;
            }

            this.report(error.message, "log");
        } finally {
            this.skip_thumb = false;
        }

        // 출발할 때 빈 칸이었으면 잠깐만 보고 바로 귀환 주문서로 간다.
        if (sent && await this._reached_safe(this.slots.inn_empty ? 800 : 6000, true)) {
            if (await this._leave_town()) {
                return;
            }
        }

        const safe = await this._home(true, 6000, false);

        await this._rent_inn(safe);
    }

    /** ATS 매니저는 폰 앱처럼 여관 대신 말하는 두루마리로 오렌에 간다. 위험하면 귀환 주문서를 먼저 쓴다. */
    private async _back_town(urgent: boolean): Promise<void> {
        await this._returning(async () => {
            if (!urgent && await this.shop.at_oren()) {
                return;
            }

            this.shop.leave();

            if (urgent) {
                this._status("위험 → 귀환 주문서");
                await this._home(true, 6000, false);
            }

            if (this.settings.talk === NONE) {
                if (!await this._home(false, 6000, false)) {
                    throw new Finish("귀환 주문서로 마을에 가지 못했어요. 캐릭터 위치를 확인해 주세요");
                }

                return;
            }

            let reason = "말하는 두루마리로 오렌에 가지 못했어요. 두루마리 목록을 확인해 주세요";

            for (let n = 0; n < 2; n++) {
                try {
                    const moved = await this._shopping(async () => {
                        await this._escape_before_talk();
                        return this.shop.to_oren();
                    });

                    if (moved) {
                        return;
                    }
                } catch (error) {
                    if (!(error instanceof SlotFailure)) {
                        throw error;
                    }

                    reason = error.message;
                    this.report(error.message, "log");
                }

                // 사냥터에 남아 있으면 귀환 주문서로 먼저 빠져나온다.
                const safe = await this._home(true, 6000, false);

                if (n > 0 || reason.includes("그림이")) {
                    throw new Finish(safe ? reason : `${reason}. 귀환도 확인하지 못했어요`);
                }
            }
        });
    }

    private async _back(urgent: boolean, oracle = false): Promise<void> {
        if (this.settings.product === "ats") {
            return this._back_town(urgent);
        }

        await this._returning(async () => {
            this._status("여관열쇠 사용");

            if (urgent) {
                await this._urgent_inn();
                return;
            }

            const before = await this._read();

            if (!oracle && in_room(before)) {
                return;
            }

            if (!oracle && town_fight(before) && !await this._leave_town()) {
                throw new Finish("마을 안 전투존에서 귀환하지 못했어요");
            }

            const from_town = oracle || (await this._read()).zone === "SAFE";
            const thumb = from_town ? await this.eyes.thumb() : null;

            try {
                await this._slot("inn");
            } catch (error) {
                if (!(error instanceof SlotFailure)) {
                    throw error;
                }

                this.report(error.message, "log");
                const safe = from_town || await this._home(true, 6000, false);
                await this._rent_inn(safe);
                return;
            }

            if (from_town) {
                const end = this._now() + 5000;

                while (this._now() < end) {
                    const r = await this._read();

                    if (in_room(r)) {
                        return;
                    }

                    if (thumb !== null) {
                        const current = await this.eyes.thumb();

                        if (current !== null && difference(thumb, current) > 25
                            && await this._wait_for(5000, (look) => look.zone === "SAFE"
                                && !look.town_combat)) {
                            return;
                        }
                    }

                    await this._pause(250);
                }
            } else if (await this._reached_safe(this.slots.inn_empty ? 1500 : 5000, urgent)) {
                if (await this._leave_town()) {
                    return;
                }
            }

            const safe = from_town || await this._home(urgent, 6000, false);

            await this._rent_inn(safe);
        });
    }

    private async _wait_in_town(ms: number, what: string): Promise<void> {
        const until = this.clock.now() + ms;

        while (this.clock.now() < until) {
            const left = until - this.clock.now();
            this._status(`${what} ${Math.ceil(left / 1000)}초 남음`);
            await this._pause(Math.min(1000, left));
        }
    }

    private async _handle_return(request: ReturnRequest): Promise<Phase> {
        const route = request.route;
        const original_phase = this.phase;
        const step_at = this.step_at;

        this.report(request.message, "log");
        this._check_stop();

        if (route === "urgent") {
            this.resume_reason = {
                urgent: true,
                at: this.clock.now(),
                why: request.message
            };

            await this._back(true);
            return "REST";
        }

        if (route === "trouble") {
            this.resume_reason = {
                urgent: false,
                at: this.clock.now(),
                why: request.message
            };

            await this._back(false);
            return "REST";
        }

        if (route === "depleted") {
            await this._back(true);
            if (stock_enabled(this.settings, "tele") && this.settings.tele_min > 0) {
                this.report("순간이동 주문서 소진 · 귀환 후 자동 구매 확인", "log");
                return "REST";
            }
            throw new Finish(NO_TELE);
        }

        if (route === "slot") {
            const safe = await this._returning(async () => {
                this.scenes = [];
                this.unchanged = 0;
                this.skip_thumb = true;

                try {
                    const look = await this._read();

                    if (look.zone === "SAFE" && !look.town_combat) {
                        return true;
                    }

                    const actions = this.settings.product === "ats"
                        ? ["home"] as const : ["inn", "home"] as const;

                    for (const action of actions) {
                        try {
                            await this._slot(action);

                            if (await this._reached_safe(6000, true)) {
                                return true;
                            }
                        } catch (error) {
                            if (!(error instanceof SlotFailure)) {
                                throw error;
                            }

                            this.report(error.message, "log");
                        }
                    }

                    return false;
                } finally {
                    this.skip_thumb = false;
                }
            });

            throw new Finish(safe
                ? `${request.message}. 귀환하고 멈췄어요`
                : `${request.message}. 귀환을 확인하지 못했어요`);
        }

        if (route === "frozen") {
            const safe = await this._returning(async () => {
                this.scenes = [];
                this.unchanged = 0;
                this.skip_thumb = true;

                try {
                    const r = await this._read();

                    if (r.zone === "SAFE" && !r.town_combat) {
                        return true;
                    }

                    await this._slot("home");
                    return await this._reached_safe(6000, true)
                        && !town_fight(await this._read());
                } finally {
                    this.skip_thumb = false;
                }
            });

            throw new Finish(safe
                ? `${FROZEN}. 귀환을 확인했어요`
                : `${FROZEN}. 귀환을 확인하지 못했어요`);
        }

        if (route === "move") {
            const elapsed = step_at === null ? -1 : this._now() - step_at;

            // 귀환하면 안전존이 되므로 맞은 자리의 존을 먼저 본다.
            if (elapsed >= 2500 && elapsed < 10_000
                && this.eyes.look()?.zone === "NORMAL") {
                throw new ReturnRequest("time", TIME_OVER);
            }

            await this._returning(async () => {
                await this._slot("home");
                const safe = await this._reached_safe(4000);

                if (safe) {
                    await this._leave_town();
                }
            });

            await this._back(true);
            return "REST";
        }

        const safe = await this._returning(async () => {
            this._status(`${request.message} → 귀환`);

            if (route === "time" && (await this._read()).ats) {
                await this._slot("ats");
            }

            if (route === "town") {
                return this._leave_town();
            }

            return this._home(route === "normal", route === "time" ? 8000 : 6000);
        });

        if (!safe) {
            throw new Finish(`${request.message}. 귀환을 확인하지 못했어요`);
        }

        if (route === "fatal" || route === "time") {
            throw new Finish(`${request.message}. 귀환하고 멈췄어요`);
        }

        if (original_phase === "HUNT" || route === "town") {
            await this._back(false);
            return "REST";
        }

        const next = this.entry_tries.failed();

        if (next === "stop") {
            throw new Finish(
                "입장에 3번 실패해 5분 쉬고 다시 했는데 또 3번 실패해서 마을에서 멈췄어요. "
                + request.message
            );
        }

        if (next === "rest") {
            this.report("입장 3번 실패 · 5분 쉬고 다시 시작해요", "log");
            await this._back(false);
            await this._wait_in_town(ENTRY_REST_MS, "입장 3번 실패 · 다시 시작");
            return "REST";
        }

        await this._wait_in_town(
            ENTRY_AGAIN_MS,
            `입장 실패 ${this.entry_tries.fails}/${ENTRY_LIMIT} · 다시 입장`
        );

        // 입장하다 맞아 HP가 낮으면 바로 다시 출발하지 않고 여관에서 회복한다.
        const look = await this._read();

        if (look.hp === null || look.hp < REST_HP) {
            this.report(`HP ${look.hp ?? "?"}% → 회복한 뒤 출발`, "log");
            await this._back(false);
            return "REST";
        }

        return "GO";
    }

    private async _resolve_request(
        initial: ReturnRequest | TeleRequest
    ): Promise<{ phase: Phase; count_turn: boolean }> {
        let request: ReturnRequest | TeleRequest = initial;
        let returns = 0;
        let teles = 0;
        const original_phase = this.phase;
        let count_turn = false;

        while (true) {
            this._check_stop();

            try {
                if (request instanceof TeleRequest) {
                    teles++;

                    if (teles > 3) {
                        request = new ReturnRequest("fatal", "순간이동을 완료하지 못했어요");
                        continue;
                    }

                    this.report(request.message, "log");
                    await this._danger_tele();

                    return {
                        phase: this.guard !== null ? "HUNT" : original_phase,
                        count_turn: false
                    };
                }

                returns++;

                if (returns > 3) {
                    throw new Finish("귀환 요청이 3번 이어져 멈췄어요. 캐릭터 위치를 확인해 주세요");
                }

                count_turn ||= original_phase === "HUNT"
                    || (original_phase === "ENTER" && request.route === "urgent");

                const phase = await this._handle_return(request);

                return { phase, count_turn: count_turn && phase === "REST" };
            } catch (error) {
                if (error instanceof ReturnRequest || error instanceof TeleRequest) {
                    request = error;
                    continue;
                }

                if (error instanceof RentBlocked) {
                    error.count_turn = count_turn;
                    throw error;
                }
                if (request instanceof ReturnRequest && request.route !== "town"
                    && error instanceof Error && !(error instanceof InputBlocked
                        || error instanceof ScheduledReturn || error instanceof Died)) {
                    const message = await this._rescue(error.message);
                    if (message !== error.message) throw new Finish(message);
                }
                throw error;
            }
        }
    }

    private async _rescue(reason: string): Promise<string> {
        this._check_stop();
        if (this.rescue_used || this.settings.talk === NONE || this.settings_error
            || this.events?.can_run()) return reason;

        const eligible = (r: Look | null): r is Look =>
            this._fresh(r) && ats_off_outside(r) && (r.hp ?? 0) > 3;
        const first = this.eyes.look();
        if (!eligible(first)) return reason;

        const failure = (error: unknown) => {
            this._check_stop();
            if (error instanceof InputBlocked || error instanceof Died
                || error instanceof ScheduledReturn) throw error;
            this.report("귀환 후 오렌 이동 오류 · " + String(error), "log");
        };
        const previous = this.homing;
        try {
            const second = await this.eyes.next(first.sequence, 1500);
            this._check_stop();
            if (!eligible(second) || second.sequence <= first.sequence
                || !eligible(this.eyes.look())) return reason;

            this.rescue_used = true;
            this.homing = true;
            this.recovery = "rescue";
            this.report("귀환 실패 · ATS 꺼짐 확인, 오렌 이동 시도", "log");
            const moved = await this._shopping(async () => {
                try {
                    await this._escape_before_talk();
                } catch (error) {
                    failure(error);
                }
                this._check_stop();
                return eligible(this.eyes.look()) && this.shop.to_oren();
            });
            this._check_stop();
            if (moved) {
                this.report(OREN_RESULT, "log");
                return reason + "\n" + OREN_RESULT;
            }
            this.report("귀환 실패 후 오렌 이동 미확인", "log");
        } catch (error) {
            failure(error);
        } finally {
            this.homing = previous;
            this.recovery = null;
        }
        return reason;
    }

    /** turns 0은 무제한이다. */
    private _turns_done(): boolean {
        return this.settings.turns > 0 && this.turns >= this.settings.turns;
    }

    private async _scheduled_return(): Promise<CycleResult> {
        this.scheduled = true;
        this._end_guard();
        this.scenes = [];
        this.homing = true;
        this.skip_thumb = true;
        const scheduled_at = this.settings.stop_at;
        const result = (ok: boolean, message: string) =>
            ({ ok, message, turns: this.turns, scheduled_at });
        let sent = -1;
        const arrived = () => {
            const r = this.eyes.look();
            return this._fresh(r) && r.sequence > sent
                && r.zone_seen && r.zone === "SAFE" && !r.town_combat
                && r.place !== null && TOWNS.has(r.place);
        };
        const success = () => result(true, "예약 종료 · 마을 확인");
        for (let i = 1; i <= 5; i++) {
            this._check_stop();
            if (arrived()) return success();
            const end = this.clock.now() + 3000;
            this._status(`예약 종료 · 귀환 확인 ${i}/5`);
            const first = this.eyes.look();
            if (this._fresh(first) && first.hp !== null && first.hp > 0) {
                // 기존 입력 가드를 거치고, 퀵슬롯 탭을 실제로 읽은 경우만 주문서를 누른다.
                this.slots.forget();
                await this.hands.press(this.settings.home_tab);
                for (let n = 0; n < 4; n++) {
                    this._check_stop();
                    await this.clock.wait(50);
                }
                this._check_stop();
                const view = await this.slots.read_view(350).catch(() => null);
                this._check_stop();
                if (arrived()) return success();
                const r = this.eyes.look();
                if (view && "F" + view.tab === this.settings.home_tab
                    && this._fresh(r) && r.sequence > first.sequence
                    && r.hp !== null && r.hp > 0 && this.clock.now() < end) {
                    await this.hands.press(this.settings.home);
                    this._check_stop();
                    sent = this.eyes.look()?.sequence ?? r.sequence;
                }
            }
            while (this.clock.now() < end) {
                this._check_stop();
                if (arrived()) return success();
                await this.clock.wait(Math.min(50, Math.max(1, end - this.clock.now())));
            }
        }
        this._check_stop();
        return arrived() ? success() : result(false, await this._rescue(
            "예약 귀환 실패 · 5회 시도 후 마을을 확인하지 못했어요. 캐릭터 위치와 귀환 주문서를 확인하세요."));
    }

    /** 마을 밖에서 난 뜻밖의 오류는 제자리에서 멈추지 않고 귀환 요청으로 바꾼다. */
    private _field_failure(error: unknown): ReturnRequest | null {
        if (this.stopped || !(error instanceof Error)
            || error instanceof Finish || error instanceof InputBlocked
            || error instanceof Died || error instanceof ScheduledReturn
            || error instanceof RentBlocked || error instanceof StartChanged
            || this.settings.home === NONE || this._at_oracle(error) || !this._outside()) {
            return null;
        }

        this.report(`${this.phase} 단계 오류 · ${error.message}`, "log");

        // 입장은 마을에서 다시 시작할 수 있다. 횟수는 입장 재시도 규칙이 제한한다.
        return new ReturnRequest(
            this.phase === "GO" || this.phase === "ENTER" ? "portal" : "fatal",
            error.message || "사냥을 진행하지 못했어요"
        );
    }

    private _outside(): boolean {
        const r = this.eyes.look();

        if (r && r.zone !== "UNKNOWN") {
            // 마을 안 전투존도 공격받을 수 있어 그대로 멈추지 않고 귀환한다.
            return r.zone !== "SAFE" || r.town_combat;
        }

        // 존을 모르면 마을을 떠난 단계일 때만 밖으로 본다.
        return this.phase === "ENTER" || this.phase === "HUNT" || this.phase === "BACK"
            || (this.phase === "GO" && r !== null);
    }

    /** PC방 이동 중 말하는 섬의 오라클 앞은 사냥터가 아니다. 이동 단계가 일부러 멈춘 것을 따른다. */
    private _at_oracle(error: unknown): boolean {
        return this.phase === "GO" && this.settings.route === "PC"
            && (error instanceof Finish || error instanceof PcFloorFailure
                || error instanceof PcOnlyFailure
                || this.eyes.look()?.place === "TALK");
    }

    private _left_outside(error: unknown): boolean {
        if (this.stopped || this.settings_error !== null || this.settings.home === NONE) {
            return false;
        }

        // 포커스나 연결이 막힌 입력은 그대로 멈춘다. 클릭할 곳만 가려졌으면 키는 쓸 수 있다.
        if (error instanceof InputBlocked && error.message !== BLOCK.covered) {
            return false;
        }

        // 시작 위치가 맞지 않아 일부러 멈춘 경우는 움직이지 않는다.
        if (this.phase === "START" && error instanceof Finish) {
            return false;
        }

        // 게임 화면이 굳었으면 이미 귀환을 눌렀다. 확인할 수 없는 주문서를 더 쓰지 않는다.
        if (error instanceof Finish && error.message.startsWith(FROZEN)) {
            return false;
        }

        if (this._at_oracle(error)) {
            return false;
        }

        return this._outside();
    }

    /** 사냥 화면 판독에 기대지 않는 마지막 귀환. 멈추기 전에 한 번만 부른다. */
    private async _last_return(reason: string): Promise<string> {
        this._end_guard();
        this.scenes = [];
        this.homing = true;
        this.scheduled = true;
        this.report(`멈추기 전에 귀환해요 · ${reason}`, "log");

        try {
            for (let i = 1; i <= LAST_RETURNS; i++) {
                const first = this.eyes.look();

                if (this._fresh(first) && first.hp !== 0 && !this.death_menu) {
                    this.slots.forget();
                    await this.hands.press(this.settings.home_tab);

                    for (let n = 0; n < 4; n++) {
                        this._check_stop();
                        await this.clock.wait(50);
                    }

                    const view = await this.slots.read_view(350).catch(() => null);
                    this._check_stop();

                    // 탭을 못 읽으면 이번 사냥에서 귀환 주문서로 확인한 자리만 누른다.
                    const ready = view && view.tab !== null
                        ? "F" + view.tab === this.settings.home_tab
                        : this.slots.home_checked;

                    if (ready && this._outside()) {
                        await this.hands.press(this.settings.home);
                        this._check_stop();
                    }
                }

                const end = this.clock.now() + LAST_RETURN_MS;
                let safe = 0;
                let sequence = -1;

                while (this.clock.now() < end) {
                    this._check_stop();
                    const r = this.eyes.look();

                    if (this._fresh(r) && r.sequence !== sequence) {
                        sequence = r.sequence;
                        safe = r.zone === "SAFE" && !r.town_combat ? safe + 1 : 0;

                        if (safe >= 2) {
                            return `${reason}\n귀환하고 마을에서 멈췄어요`;
                        }
                    }

                    await this.clock.wait(50);
                }
            }
        } catch (error) {
            if (!this.stopped) {
                this.report("마지막 귀환 오류 · " + String(error), "log");
            }
        } finally {
            this.homing = false;
        }

        return `${reason}\n귀환을 확인하지 못했어요. 캐릭터 위치를 바로 확인해 주세요`;
    }

    async run(): Promise<CycleResult> {
        if (this.started) {
            return { ok: false, message: "이미 실행한 사이클이에요", turns: this.turns };
        }

        this.started = true;

        try {
            this._check_stop();

            if (this.settings_error !== null) {
                throw new Finish(this.settings_error);
            }

            let recovering_turn = false;
            let close_rent: string | null = null;
            let retry_pending = false;
            let hunted = false;
            this.turn_started = Math.floor(this._now());

            // 마지막 회복 도중 귀환했다면 턴을 다시 세지 않고 회복만 마친다.
            while (!this._turns_done() || (this.pending_turn && this.phase === "REST")) {
                this._check_stop();

                try {
                    try {
                        if (close_rent) {
                            await this._prepare_after_rent(close_rent);
                            close_rent = null;
                        }
                        switch (this.phase) {
                            case "START":
                                this._apply_route();
                                this._allow_turn();
                                this.phase = await this._start();
                                this.resume_hunt = this.phase === "HUNT";
                                break;

                            case "REST":
                                if (recovering_turn) {
                                    await this._finish_turn();
                                    recovering_turn = false;
                                    // 이전 사냥을 뒤늦게 세어도 재시도는 허용하지 않는다.
                                    if (hunted) retry_pending = false;
                                    hunted = false;
                                }

                                // 마지막 턴은 출발하지 않으므로 MP 회복과 세트 복귀만 한다.
                                if (this._turns_done()) {
                                    await this._recover(false);
                                    break;
                                }

                                this._allow_turn();
                                await this._resume_start();
                                await this._wait_debuff();
                                await this._repair();
                                await this._recover();

                                if (this.resume_reason) {
                                    await this._resume_hp();
                                }

                                await this._check_exp_recover("마을 출발 준비");

                                this._apply_route();
                                this._check_place();

                                await this._shopping(async () => {
                                    await this.supply.run();

                                    if (this.resume_reason) {
                                        await this.supply.check_resume();
                                    }
                                    await this._eat_meat();
                                    await this._town_trips();
                                });

                                this.phase = "GO";
                                break;

                            case "GO":
                                this.entry_done = false;
                                // 회복이 끊긴 뒤 바로 재출발하는 경우에도 이전 판을 닫는다.
                                this._close_turn();
                                // 물건을 산 뒤에는 그때 정한 경로로 출발한다.
                                await this._go();
                                this.phase = this.settings.route === "PC"
                                    ? "HUNT" : "ENTER";
                                break;

                            case "ENTER":
                                await this._enter();
                                this.entry_tries.reset();
                                this.phase = "HUNT";
                                break;

                            case "HUNT": {
                                hunted = true;
                                this.loot = { nalppa: 0, mamul: 0 };
                                this.pickup_id = Date.now();
                                this.pickup_fresh = true;
                                this.pickup_next = 0;
                                const place = this._start_hunt();

                                try {
                                    await this._hunt();
                                } finally {
                                    this.hunt_ended = this._now();
                                    if (this.elf) this._note_time();
                                    // 시간이 되어 돌아온 사냥은 이어서 센다.
                                    this.hunt_ms = this._loop_due()
                                        ? this.hunt_ms + this.hunt_ended - this.hunt_started : 0;
                                    this.elf?.finish(this.hunt_ended);
                                    this.elf = null;
                                    this.live_rate = this.undead.live();
                                    const total = this.undead.finish(Date.now());
                                    if (total) this.events?.undead_done?.(place ? { ...total, place } : total);
                                }

                                this.ready = false;
                                this.phase = "BACK";
                                break;
                            }

                            case "BACK":
                                await this._sell_before_back();
                                this._end_guard();
                                await this._back(false);
                                recovering_turn = true;
                                this.phase = "REST";
                                break;
                        }
                    } catch (error) {
                        this._cancel_trip();
                        const request = error instanceof ReturnRequest
                            || error instanceof TeleRequest ? error : this._field_failure(error);

                        if (!request) {
                            throw error;
                        }

                        const during_back = this.phase === "BACK";
                        const resolved = await this._resolve_request(request);
                        this.phase = resolved.phase;

                        if (resolved.count_turn
                            || (during_back && resolved.phase === "REST")) {
                            recovering_turn = true;
                        }
                    }
                } catch (error) {
                    if (error instanceof RentBlocked) {
                        if (retry_pending) {
                            throw new Finish("준비부터 다시 했지만 사냥을 한 바퀴도 못 돌고 또 방 대여에서 막혀 멈췄어요. 마지막 문제: " + error.message);
                        }
                        recovering_turn ||= this.phase === "BACK" || error.count_turn;
                        this.report(`${error.message} · 창을 닫고 준비부터 다시 해요`, "log");
                        hunted = false;
                        retry_pending = true;
                        close_rent = error.message;
                        continue;
                    }
                    if (!(error instanceof Died)) {
                        throw error;
                    }

                    recovering_turn = false;
                    hunted = false;
                    close_rent = null;
                    this._close_turn();
                    await this._restart();
                }
            }

            this._check_stop();

            return {
                ok: true,
                message: this.settings.product === "ats"
                    ? `목표 사냥 ${this.turns}번 완료` : `목표 ${this.turns}턴 완료`,
                turns: this.turns
            };
        } catch (error) {
            this._close_turn();
            if (error instanceof ScheduledReturn && !this.stopped) {
                return await this._scheduled_return();
            }
            let message = "사냥을 진행하지 못했어요";

            if (error instanceof InputBlocked || error instanceof Finish) {
                message = error.message;
            } else if (error instanceof Error) {
                message = error.message || message;
            }

            if (this._left_outside(error)) {
                message = await this._last_return(message);
            }

            return { ok: false, message, turns: this.turns };
        } finally {
            this._close_turn();
            this._end_guard();
            this.scenes = [];
        }
    }
}
