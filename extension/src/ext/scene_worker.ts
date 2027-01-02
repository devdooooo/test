import pickup from "../../static/reader/pickup.pgm";
import { PickupReader, pickup_crop } from "../core/pickup.ts";
import sheet from "../../static/reader/slot_icons.ppm";
import glow from "../../static/reader/slot_glow.pgm";
import { COUNTED, SlotIdentity } from "../core/slot_identity.ts";
import place from "../../static/reader/place.pgm";

import { SceneReader } from "../core/scene.ts";
import { PlaceReader } from "../core/place.ts";
import type { Found } from "../core/place.ts";
import { ZoneMemory } from "../core/zone_memory.ts";
import { game_crop, pgm } from "../core/pixels.ts";
import type { ScreenReader } from "../core/reader.ts";
import type { Look, SlotView, UserTemplates } from "../core/eyes.ts";
import type { Raster } from "../core/pixels.ts";
import type { Work } from "../core/match.ts";
import type { SlotIcons } from "../core/slot_scan.ts";
import { solid_pixels, video_size_ok } from "../core/video.ts";

import { SCENE_ASSETS } from "./scene_assets.ts";
import {
    SCENE_WIDTH,
    SCENE_HEIGHT,
    name_pixels,
    run_work
} from "./scene_work.ts";
import { SlotIconReader } from "./slot_icon_reader.ts";
import { travel_icon } from "../core/travel_icon.ts";
import { undead_glow } from "../core/undead_rate.ts";

import { bookmark_top } from "../core/bookmark.ts";
import { read_ats } from "../core/ats_setup.ts";
import { cooldown } from "../core/cooldown.ts";
import type { SceneAsk, SceneEvent } from "./protocol.ts";

import { SceneSchedule } from "./scene_schedule.ts";
import type { ReaderLane } from "./scene_schedule.ts";

const world = globalThis as typeof globalThis & { dudu_schedule?: SceneSchedule };
const schedule = world.dudu_schedule ??= new SceneSchedule(run => {
    void yield_recovery().then(run);
});

const LOOK_MS = 100;
const NAME_MS = 1000;
const FRAME_LIMIT_MS = 1500;
const REQUEST_LIMIT_MS = 3000;

interface Frame {
    image: Raster;
    at: number;
    sequence: number;
}

interface FrameWaiter {
    after: number;
    resolve: (frame: Frame) => void;
    reject: (error: Error) => void;
    timer: number;
}

type Sender = (message: SceneEvent) => void;

function pause(): Promise<void> {
    return new Promise((resolve) => window.setTimeout(resolve, 0));
}

function yield_recovery(): Promise<void> {
    return new Promise((resolve) => {
        const { port1, port2 } = new MessageChannel();
        port1.onmessage = () => {
            port1.close();
            port2.close();
            resolve();
        };
        port2.postMessage(null);
    });
}

export class SceneWorker {
    readonly lane: ReaderLane = { level: 3, expires: 0, hp: null, completed: -Infinity };

    private async scheduled<T>(work: Work<T>, current: () => boolean, look: boolean,
        single: () => Promise<void> = pause, wait = () => schedule.wait(this.lane, look)): Promise<T> {
        if (schedule.lanes.size < 2) return run_work(work, current, single);
        await wait();
        return run_work(work, current, wait);
    }

    private readonly reader = new SceneReader(SCENE_ASSETS);
    private readonly places = new PlaceReader(pgm(place));
    private readonly screen: ScreenReader;
    private readonly canvas = document.createElement("canvas");
    private readonly context: CanvasRenderingContext2D;
    private readonly send: Sender;
    private readonly session: number;
    private readonly failed: () => void;
    private readonly waiters = new Set<FrameWaiter>();

    private chat?: PickupReader;
    private icons: SlotIconReader | null = null;
    private memory = new ZoneMemory();
    private frame_value: Frame | null = null;
    private generation = 0;
    private fast_until = 0;
    private sequence = 0;
    private last_capture = -Infinity;
    private last_name = -Infinity;
    private reading = false;
    private closed = false;

    constructor(
        session: number,
        send: Sender,
        failed: () => void,
        screen: ScreenReader
    ) {
        this.screen = screen;
        this.session = session;
        this.send = send;
        this.failed = failed;

        this.canvas.width = SCENE_WIDTH;
        this.canvas.height = SCENE_HEIGHT;

        const context = this.canvas.getContext("2d", {
            alpha: false,
            willReadFrequently: true
        });

        if (!context) {
            throw new Error("사냥 화면을 준비하지 못했습니다.");
        }

        this.context = context;
        schedule.lanes.add(this.lane);
    }

    // 화면 아래쪽을 따로 읽는 200ms 주기 작업도 두 화면에서만 순서를 맞춘다.
    private tick_pending = false;

    schedule_tick(tick: () => void): void {
        if (schedule.lanes.size < 2) {
            tick();
            return;
        }
        if (this.tick_pending) return;
        this.tick_pending = true;
        void schedule.wait(this.lane).then(() => {
            this.tick_pending = false;
            if (!this.closed) tick();
        });
    }

    set_templates(items: UserTemplates): boolean {
        if (this.closed || !this.reader.set_templates(items)) {
            return false;
        }

        this.reset();
        return true;
    }

    reset(): void {
        this.generation++;
        this.frame_value = null;
        this.memory = new ZoneMemory();
        this.last_capture = -Infinity;
        this.last_name = -Infinity;
        this.reading = false;

        for (const waiter of this.waiters) {
            window.clearTimeout(waiter.timer);
            waiter.reject(new Error("화면 읽기가 초기화되었습니다."));
        }

        this.waiters.clear();
    }

    close(): void {
        if (this.closed) {
            return;
        }

        this.closed = true;
        schedule.lanes.delete(this.lane);
        this.reset();
        this.icons?.close();
        this.icons = null;
        this.canvas.width = 1;
        this.canvas.height = 1;
    }

    private current(generation: number): boolean {
        return !this.closed && generation === this.generation;
    }

    private next_frame(): Promise<Frame> {
        const after = this.sequence;

        return new Promise((resolve, reject) => {
            const waiter: FrameWaiter = {
                after,
                resolve,
                reject,
                timer: window.setTimeout(() => {
                    this.waiters.delete(waiter);
                    reject(new Error("새 화면이 없습니다."));
                }, FRAME_LIMIT_MS)
            };

            this.waiters.add(waiter);
        });
    }

    private publish_frame(frame: Frame): void {
        for (const waiter of this.waiters) {
            if (frame.sequence > waiter.after) {
                window.clearTimeout(waiter.timer);
                this.waiters.delete(waiter);
                waiter.resolve(frame);
            }
        }
    }

    frame(video: HTMLVideoElement): void {
        if (this.closed) {
            return;
        }

        const now = performance.now();
        const sequence = ++this.sequence;

        if (this.reading || now - this.last_capture < (now < this.fast_until ? 45 : LOOK_MS - 5)) {
            return;
        }

        if (!video.isConnected || video.readyState < 2
            || video.ended || video.paused
            || !video_size_ok(video.videoWidth, video.videoHeight)) {
            this.reset();
            return;
        }

        this.last_capture = now;

        const at = Date.now();
        const generation = this.generation;

        try {
            this.context.drawImage(video, 0, 0, SCENE_WIDTH, SCENE_HEIGHT);

            const data = this.context.getImageData(
                0, 0, SCENE_WIDTH, SCENE_HEIGHT
            ).data;

            const image: Raster = {
                width: SCENE_WIDTH,
                height: SCENE_HEIGHT,
                channels: 4,
                data
            };

            if (solid_pixels(image)) {
                this.frame_value = null;
                return;
            }

            const frame = { image, at, sequence };
            this.frame_value = frame;
            this.publish_frame(frame);
            this.reading = true;

            void this.read(frame, generation).catch(() => {
                if (this.current(generation)) {
                    this.failed();
                }
            }).finally(() => {
                if (this.current(generation)) {
                    this.reading = false;
                }
            });
        } catch (error) {
            this.frame_value = null;

            if (error instanceof DOMException
                && error.name === "InvalidStateError") {
                return;
            }

            this.failed();
        }
    }

    private async read(frame: Frame, generation: number): Promise<void> {
        const { image, at, sequence } = frame;
        const current = () => this.current(generation);

        const look = await this.scheduled(
            this.reader.look(image, at, sequence),
            current,
            true
        );

        if (!current()) {
            return;
        }

        let name: Found | null | undefined;
        let other = false;

        if (at - this.last_name >= NAME_MS || at < this.last_name) {
            name = this.places.read(name_pixels(image));
            other = this.places.other_name;
            this.last_name = at;
        }

        if (!current() || Date.now() - at > FRAME_LIMIT_MS) {
            return;
        }

        const count = this.screen.source(game_crop(image, {
            x: 0,
            y: 0,
            width: SCENE_WIDTH,
            height: SCENE_HEIGHT
        })).amount("mp", look.mp);

        const value: Look = {
            ...this.memory.finish(look, name, other),
            mp_count: count
        };

        this.lane.completed = performance.now();
        this.lane.hp = value.hp;
        this.send({
            action: "look",
            session: this.session,
            look: value
        });
    }

    private identity?: SlotIdentity;

    private *read_slots(image: Raster, spellCell?: number, cell?: number, sequence = 0, at = 0): Work<SlotView> {
        const crop = game_crop(image, {
            x: 0,
            y: 0,
            width: SCENE_WIDTH,
            height: SCENE_HEIGHT
        });

        const source = this.screen.source(crop);
        const value = source.tab();

        const tab = value === 1 || value === 2 || value === 3
            ? value : null;

        const result: SlotView = {
            tab,
            slots: [],
            travel: [],
            ranges: []
        };

        let start = performance.now();

        for (let i = 0; i < 8; i++) {
            let detail: import("../core/slots.ts").SlotDetail = tab === null || (tab - 1) * 8 + i === spellCell
                ? { value: null, range: null }
                : this.screen.slot_detail(crop, i + 5);

            const asked = tab !== null && cell === (tab - 1) * 8 + i;
            const spell = tab === null || (tab - 1) * 8 + i === spellCell;

            if (asked || (!spell && detail.value === null)) {
                this.identity ??= new SlotIdentity(sheet, glow);
                const { dx, dy, ...icon } = this.identity.read(crop, i);

                if (asked) {
                    result.icon = { ...icon, cell: cell!, sequence, at };
                }

                // 숫자는 그림과 함께 밀린다. 그림 자리에 맞춰 다시 읽는다.
                if (icon.id === "ARROW") {
                    detail = this.screen.aligned_slot(crop, i + 5, dx, dy);
                } else if (!spell && icon.id && COUNTED.has(icon.id) && typeof detail.value !== "number") {
                    const again = this.screen.aligned_slot(crop, i + 5, dx, dy);
                    if (typeof again.value === "number") detail = again;
                }
            }
            result.travel!.push(tab === null ? null : travel_icon(crop, i));
            result.slots.push(detail.value);
            result.ranges!.push(detail.range);

            if (performance.now() - start >= 8) {
                yield;
                start = performance.now();
            }
        }

        return result;
    }

    ask(message: SceneAsk): void {
        if (this.closed) {
            return;
        }

        const generation = this.generation;
        const started = performance.now();
        let frame = this.frame_value;
        const heavy = ["thumb", "equip", "exp", "exp_recover", "pickup", "pickup_start",
            "ats_sample", "undead_sample", "weight", "blue_potion"].includes(message.kind)
            || (message.kind === "debuffs" && !message.only);
        let deferred = 0;
        const current = () => this.current(generation)
            && performance.now() - started - deferred < REQUEST_LIMIT_MS;
        const wait = async (first = false) => {
            if (!heavy || !schedule.lower(this.lane)) return schedule.wait(this.lane);
            const at = performance.now();
            const notify = (paused: boolean) => this.send({
                action: "defer", id: message.id, session: this.session, paused
            });
            notify(true);
            // 새 영상과 우선 화면의 다음 요청에 한 프레임을 양보한다.
            // 숨겨진 탭에서는 애니메이션 콜백이 멈출 수 있다.
            if (first && !document.hidden) {
                await new Promise<void>(resolve => {
                    const timer = window.setTimeout(resolve, 32);
                    requestAnimationFrame(() => {
                        window.clearTimeout(timer);
                        resolve();
                    });
                });
            }
            await schedule.wait(this.lane);
            deferred += performance.now() - at;
            if (!this.closed) notify(false);
        };
        const run = <T>(work: Work<T>, single = pause) =>
            this.scheduled(work, current, false, single, wait);

        const calculate = async (): Promise<unknown> => {
            if (message.kind === "entry_fast" || message.kind === "entry_normal") {
                this.fast_until = message.kind === "entry_fast" ? performance.now() + 5500 : 0;
                return true;
            }
            if (message.kind === "meat") {
                const fresh = await this.next_frame();
                if (!current() || Date.now() - fresh.at > FRAME_LIMIT_MS) throw new Error("새 화면이 없습니다.");
                return this.screen.meat(game_crop(fresh.image, {
                    x: 0, y: 0, width: SCENE_WIDTH, height: SCENE_HEIGHT
                }), fresh.sequence);
            }
            if (message.kind === "ats_setup") {
                const fresh = await this.next_frame();
                if (!current() || Date.now() - fresh.at > FRAME_LIMIT_MS) throw new Error("새 화면이 없습니다.");
                return { ...read_ats(fresh.image), at: fresh.at };
            }

            if (message.kind === "slot_icons") {
                // 요청 뒤에 도착한 프레임만 사용한다.
                const fresh = await this.next_frame();

                if (!current() || Date.now() - fresh.at > FRAME_LIMIT_MS) {
                    throw new Error("새 화면이 없습니다.");
                }

                const view = await run(this.read_slots(fresh.image));

                if (!current()) {
                    throw new Error("새 화면이 없습니다.");
                }

                this.icons ??= new SlotIconReader();

                const crop = game_crop(fresh.image, { x: 0, y: 0, width: SCENE_WIDTH, height: SCENE_HEIGHT });
                this.identity ??= new SlotIdentity(sheet, glow);
                const ids = view.slots.map((v, i) => v === "none" ? this.identity!.read(crop, i).id : null);
                const result: SlotIcons = {
                    ids,
                    tab: view.tab,
                    slots: view.slots,
                    icons: this.icons.read(fresh.image)
                };

                return result;
            }

            if (heavy && schedule.lower(this.lane)) {
                await wait(true);
                if (!current()) throw new Error("화면 판독을 취소했습니다.");
                frame = this.frame_value;
            }
            if (!frame || Date.now() - frame.at > FRAME_LIMIT_MS
                || Date.now() < frame.at - 100) {
                throw new Error("새 화면이 없습니다.");
            }

            const { image, at } = frame;

            if (message.kind === "pickup" || message.kind === "pickup_start") {
                if (!this.chat || message.kind === "pickup_start") {
                    this.chat = new PickupReader(pgm(pickup), this.screen.pixel);
                }
                const crop = game_crop(image, { x: 0, y: 0, width: SCENE_WIDTH, height: SCENE_HEIGHT });
                return run(this.chat.feed(pickup_crop(crop)), yield_recovery);
            }

            switch (message.kind) {

                case "bookmark_top":
                    return bookmark_top(image);
                case "shop_qty":
                    return run(this.reader.shop_qty(image, message.point));

                case "unit_price":
                case "undead_sample":
                case "ats_sample":
                case "buy_total":
                case "exp": {
                    const crop = game_crop(image, {
                        x: 0, y: 0, width: SCENE_WIDTH, height: SCENE_HEIGHT
                    });

                    if (message.kind === "ats_sample") {
                        return { exp: this.screen.exp(crop), cooldown: cooldown(image) };
                    }
                    if (message.kind === "undead_sample") {
                        return { glow: undead_glow(image, message.point), exp: this.screen.exp(crop) };
                    }
                    if (message.kind === "unit_price") {
                        return this.screen.unit_price(
                            crop, message.point.x, message.point.y
                        );
                    }

                    return message.kind === "exp"
                        ? this.screen.exp(crop)
                        : this.screen.buy_total(crop);
                }

                case "weight":
                    return this.reader.weight(image);

                case "shop_list":
                    return Array.from(await run(this.reader.shop_list(image)));

                case "debuffs":
                    return run(this.reader.debuffs(image, message.only), yield_recovery);

                case "damage":
                    return run(this.reader.damage(image));

                case "blue_potion":
                    return run(this.reader.blue_potion(image));

                case "exp_recover":
                    // 비활성 탭에서도 타이머 지연이 수십 번 누적되지 않게 한다.
                    return run(this.reader.exp_recover(image), yield_recovery);


                case "crop_template":
                    return run(this.reader.crop_template(
                        image, message.name, message.point
                    ));

                case "find":
                    return run(this.reader.find(image, message.name));

                case "portal":
                    return run(this.reader.portal(
                        image,
                        at,
                        message.previous,
                        message.avoid
                    ));

                case "slots":
                    return run(this.read_slots(image, message.spellCell, message.iconCell, frame.sequence, at));

                case "equip":
                    return run(this.reader.equip(image));

                case "lines":
                    return run(this.reader.lines(image));

                case "thumb": {
                    const value = await run(this.reader.thumb(image));
                    return value === null ? null : Array.from(value);
                }
            }
        };

        void calculate().then((value) => {
            if (current()) {
                this.send({
                    action: "answer",
                    session: this.session,
                    id: message.id,
                    value
                });
            }
        }).catch((error: unknown) => {
            if (!this.closed) {
                this.send({
                    action: "answer",
                    session: this.session,
                    id: message.id,
                    error: error instanceof Error
                        && error.message === "새 화면이 없습니다."
                        ? error.message
                        : "사냥 화면을 읽지 못했습니다."
                });
            }
        });
    }
}
