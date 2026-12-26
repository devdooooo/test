import place from "../../static/reader/place.pgm";

import { SceneReader } from "../core/scene.ts";
import { PlaceReader } from "../core/place.ts";
import type { Found } from "../core/place.ts";
import { ZoneMemory } from "../core/zone_memory.ts";
import { game_crop, pgm } from "../core/pixels.ts";
import type { ScreenReader } from "../core/reader.ts";
import type { SlotView } from "../core/eyes.ts";
import type { Raster } from "../core/pixels.ts";
import type { Work } from "../core/match.ts";
import { solid_pixels, video_size_ok } from "../core/video.ts";

import { SCENE_ASSETS } from "./scene_assets.ts";
import {
    SCENE_WIDTH,
    SCENE_HEIGHT,
    name_pixels,
    run_work
} from "./scene_work.ts";
import type { SceneAsk, SceneEvent } from "./protocol.ts";

const LOOK_MS = 100;
const NAME_MS = 1000;
const FRAME_LIMIT_MS = 1500;
const REQUEST_LIMIT_MS = 3000;

interface Frame {
    image: Raster;
    at: number;
    sequence: number;
}

type Sender = (message: SceneEvent) => void;

function pause(): Promise<void> {
    return new Promise((resolve) => window.setTimeout(resolve, 0));
}

export class SceneWorker {
    private readonly reader = new SceneReader(SCENE_ASSETS);
    private readonly places = new PlaceReader(pgm(place));
    private readonly screen: ScreenReader;
    private readonly canvas = document.createElement("canvas");
    private readonly context: CanvasRenderingContext2D;
    private readonly send: Sender;
    private readonly session: number;
    private readonly failed: () => void;

    private memory = new ZoneMemory();
    private frame_value: Frame | null = null;
    private generation = 0;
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
    }

    reset(): void {
        this.generation++;
        this.frame_value = null;
        this.memory = new ZoneMemory();
        this.last_capture = -Infinity;
        this.last_name = -Infinity;
        this.reading = false;
    }

    close(): void {
        if (this.closed) {
            return;
        }

        this.closed = true;
        this.reset();
        this.canvas.width = 1;
        this.canvas.height = 1;
    }

    private current(generation: number): boolean {
        return !this.closed && generation === this.generation;
    }

    // 새 영상 프레임을 받은 경우에만 호출한다.
    frame(video: HTMLVideoElement): void {
        if (this.closed) {
            return;
        }

        const now = performance.now();
        const sequence = ++this.sequence;

        if (this.reading || now - this.last_capture < LOOK_MS - 5) {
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

            // getImageData는 매번 독립된 화소 배열을 만든다.
            // 앞선 요청이 쓰고 있는 배열은 다음 화면에 덮이지 않는다.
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

        const look = await run_work(
            this.reader.look(image, at, sequence),
            current,
            pause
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

        const value = this.memory.finish(look, name, other);

        this.send({
            action: "look",
            session: this.session,
            look: value
        });
    }

    private *read_slots(image: Raster): Work<SlotView> {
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
            slots: []
        };

        let start = performance.now();

        for (let i = 0; i < 8; i++) {
            result.slots.push(tab === null ? null : source.slot(i + 5));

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
        const frame = this.frame_value;

        const current = () => this.current(generation)
            && performance.now() - started < REQUEST_LIMIT_MS;

        const run = <T>(work: Work<T>) => run_work(work, current, pause);

        const calculate = async (): Promise<unknown> => {
            if (!frame || Date.now() - frame.at > FRAME_LIMIT_MS
                || Date.now() < frame.at - 100) {
                throw new Error("새 화면이 없습니다.");
            }

            const { image, at } = frame;

            switch (message.kind) {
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
                    return run(this.read_slots(image));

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
