import {
    fully_visible,
    game_in_frame,
    quick_slot_in_frame
} from "../core/geometry.ts";
import type {
    FrameStats,
    PixelSample,
    Rect
} from "../core/ports.ts";
import {
    empty_stats,
    PREVIEW_CHANNEL
} from "./protocol.ts";
import type {
    Layout,
    ScreenAction,
    ScreenEvent,
    ScreenReply
} from "./protocol.ts";

import { capture_size, resize } from "../core/pixels.ts";
import type { Crop } from "../core/pixels.ts";
import { empty_reading, ReadingManager, ScreenReader } from "../core/reader.ts";
import type { ReadingReport } from "../core/reader.ts";

interface Processor {
    readable: ReadableStream<VideoFrame>;
}

interface ProcessorConstructor {
    new (options: { track: MediaStreamTrack; maxBufferSize?: number }): Processor;
}

const processor_class = (
    globalThis as unknown as {
        MediaStreamTrackProcessor?: ProcessorConstructor;
    }
).MediaStreamTrackProcessor;

const preview_channel = new BroadcastChannel(PREVIEW_CHANNEL);
const preview_canvas = new OffscreenCanvas(320, 240);
const sample_canvas = new OffscreenCanvas(48, 24);
const preview_context = preview_canvas.getContext("2d", {
    alpha: false
});
const sample_context = sample_canvas.getContext("2d", {
    alpha: false,
    willReadFrequently: true
});

let active_session = 0;
let stream: MediaStream | null = null;
let reader: ReadableStreamDefaultReader<VideoFrame> | null = null;
let layout: Layout | null = null;
let layout_two: Layout | null = null;
let preview_two_at = 0;
let stats = empty_stats();
const SAMPLE_HISTORY_LIMIT = 40;
const sample_history: PixelSample[] = [];
let testing = false;
let testing_lane: 1 | 2 = 1;
let tab_reader_enabled = false;

const read_canvas = new OffscreenCanvas(1, 1);
const read_context = read_canvas.getContext("2d", {
    alpha: false,
    willReadFrequently: true
});

let screen_reader: ScreenReader | null = null;
let manager = new ReadingManager();
let load_failed = false;
let last_reading = "";
let last_sent_at = -Infinity;
let last_game_height = 0;
let frame_key = "";
let settling_frames = 0;
let requested_size = "";
let resize_running = false;
let resize_revision = 0;
const durations: number[] = [];

async function load_reader(id: number): Promise<void> {
    async function asset(name: string): Promise<Uint8Array> {
        const response = await fetch(chrome.runtime.getURL(`reader/${name}`));

        if (!response.ok) {
            throw new Error("읽기 자료 오류");
        }

        return new Uint8Array(await response.arrayBuffer());
    }

    try {
        const [pixel, place, slot, net] = await Promise.all([
            asset("pixelfont.pgm"),
            asset("place.pgm"),
            asset("slotfont.pgm"),
            asset("slotnet.bin")
        ]);

        if (id === active_session) {
            screen_reader = new ScreenReader({ pixel, place, slot, net });
            load_failed = false;
        }
    } catch {
        if (id === active_session) {
            load_failed = true;
            publish_reading(Date.now(), true);
        }
    }
}

function reset_reading(send = true): void {
    manager = new ReadingManager();
    durations.length = 0;
    last_reading = "";
    last_sent_at = -Infinity;
    last_game_height = 0;
    frame_key = "";
    settling_frames = 1;

    if (send && active_session && tab_reader_enabled) {
        send_event({
            action: "reading",
            session: active_session,
            reading: null
        });
    }
}

function can_read(): boolean {
    return tab_reader_enabled
        && layout !== null && layout.reader_visible !== false
        && fully_visible(layout.game, layout.viewport);
}

function publish_reading(now: number, force = false): void {
    if (!active_session || !tab_reader_enabled) {
        return;
    }

    const visible = can_read();
    const values = visible && !load_failed
        ? manager.result(now)
        : empty_reading();
    const warning = load_failed ? "읽기 자료를 못 불러왔습니다"
        : visible && last_game_height > 0 && last_game_height < 700
            ? "게임 화면이 작아 정확하지 않을 수 있습니다"
            : "";
    const key = JSON.stringify([
        values, warning, stats.width, stats.height, last_game_height
    ]);

    if (!force && key === last_reading && now - last_sent_at < 500) {
        return;
    }

    last_sent_at = now;
    last_reading = key;
    const average = durations.length
        ? durations.reduce((a, b) => a + b, 0) / durations.length : 0;
    const reading: ReadingReport = {
        ...values,
        source: "tab",
        at: now,
        width: stats.width,
        height: stats.height,
        game_height: last_game_height,
        average_ms: Math.round(average * 10) / 10,
        maximum_ms: Math.round(Math.max(0, ...durations) * 10) / 10,
        warning
    };

    send_event({ action: "reading", session: active_session, reading });
}

// 캔버스에서는 정수 좌표로 1:1 복사만 한다.
function frame_crop(frame: VideoFrame, game: Rect): Crop {
    const context = read_context;

    if (!context) {
        throw new Error("화소를 가져올 수 없습니다.");
    }

    const sx = game.width / 1440;
    const sy = game.height / 1080;
    const left = Math.max(0, Math.floor(game.x));
    const top = Math.max(0, Math.floor(game.y));
    const right = Math.min(frame.displayWidth, Math.ceil(game.x + game.width));
    const bottom = Math.min(frame.displayHeight, Math.ceil(game.y + game.height));

    return (x, y, w, h) => {
        const x0 = game.x + x * sx;
        const y0 = game.y + y * sy;
        const xx = Math.max(left, Math.floor(x0) - 1);
        const yy = Math.max(top, Math.floor(y0) - 1);
        const width = Math.min(right, Math.ceil(x0 + w * sx) + 1) - xx;
        const height = Math.min(bottom, Math.ceil(y0 + h * sy) + 1) - yy;

        if (width <= 0 || height <= 0) {
            throw new RangeError("게임 영역을 벗어났습니다.");
        }

        if (read_canvas.width < width) {
            read_canvas.width = width;
        }

        if (read_canvas.height < height) {
            read_canvas.height = height;
        }

        context.drawImage(frame, xx, yy, width, height, 0, 0, width, height);
        const data = context.getImageData(0, 0, width, height).data;

        return resize({ width, height, channels: 4, data }, {
            x: x0 - xx,
            y: y0 - yy,
            width: w * sx,
            height: h * sy
        }, w, h);
    };
}

function read_game(frame: VideoFrame, game: Rect, now: number): void {
    const key = `${frame.displayWidth}/${frame.displayHeight}`;

    if (key !== frame_key) {
        reset_reading();
        frame_key = key;
    }

    last_game_height = Math.round(game.height);

    if (settling_frames > 0) {
        settling_frames--;
        return;
    }

    if (!screen_reader || !manager.due(now)) {
        publish_reading(now);
        return;
    }

    const start = performance.now();

    try {
        const source = screen_reader.source(frame_crop(frame, game));
        manager.read(now, source);
    } catch {
        reset_reading();
        return;
    }

    durations.push(performance.now() - start);

    if (durations.length > 30) {
        durations.shift();
    }

    publish_reading(now);
}

async function adjust_capture(): Promise<void> {
    if (resize_running) {
        return;
    }

    resize_running = true;

    try {
        while (active_session && stream && layout) {
            const id = active_session;
            const revision = resize_revision;
            const track = stream.getVideoTracks()[0];

            if (!track) {
                return;
            }

            const size = capture_size(
                layout.viewport, layout.game, layout.device_scale ?? 1
            );
            const key = `${size.width}/${size.height}`;

            if (key === requested_size) {
                return;
            }

            requested_size = key;

            try {
                await track.applyConstraints({
                    width: { ideal: size.width, max: size.width },
                    height: { ideal: size.height, max: size.height },
                    frameRate: { max: 30 }
                });
            } catch {
                if (id === active_session) {
                    send_event({
                        action: "reader_log",
                        session: id,
                        message: "받는 크기를 바꾸지 못해 기존 크기를 유지합니다."
                    });
                }
            }

            if (id === active_session && revision === resize_revision) {
                return;
            }
        }
    } finally {
        resize_running = false;
    }
}

function clear_samples(): void {
    sample_history.length = 0;
}

function get_sample(
    after_sequence?: number,
    after_at?: number
): PixelSample | null {
    if (after_sequence === undefined) {
        return sample_history.at(-1) ?? null;
    }

    const minimum_at = after_at ?? 0;

    return sample_history.find((sample) =>
        sample.sequence > after_sequence && sample.at >= minimum_at
    ) ?? null;
}
let started_at = 0;
let fps_at = 0;
let fps_count = 0;
let preview_at = 0;
let stored_at = 0;
let ended = false;

function send_event(event: ScreenEvent): void {
    void chrome.runtime.sendMessage({
        to: "background",
        ...event
    }).catch(() => undefined);
}

function current_stats(): FrameStats {
    const now = Date.now();
    const last = stats.last_frame_at || started_at;

    return {
        ...stats,
        fps: last > 0 && now - last >= 1000 ? 0 : stats.fps,
        longest_gap_ms: Math.max(
            stats.longest_gap_ms,
            last > 0 ? Math.max(0, now - last) : 0
        )
    };
}

function save_stats(): void {
    if (!active_session) {
        return;
    }

    send_event({
        action: "stats",
        session: active_session,
        stats: current_stats()
    });
}

function signal_end(id: number, reason: string): void {
    if (id !== active_session || ended) {
        return;
    }

    ended = true;

    send_event({
        action: "ended",
        session: id,
        reason
    });

    close_stream();
}

function close_stream(): void {
    const old_reader = reader;
    const old_stream = stream;

    active_session = 0;
    tab_reader_enabled = false;
    reset_reading(false);
    screen_reader = null;
    load_failed = false;
    requested_size = "";
    resize_revision++;
    reader = null;
    stream = null;
    layout = null;
    testing = false;
    layout_two = null;
    clear_samples();
    started_at = 0;

    if (old_reader) {
        void old_reader.cancel().catch(() => undefined);
    }

    for (const track of old_stream?.getTracks() ?? []) {
        track.stop();
    }

    preview_channel.postMessage({ clear: true });
}

function draw_region(
    context: OffscreenCanvasRenderingContext2D,
    frame: VideoFrame,
    rect: Rect,
    width: number,
    height: number
): void {
    context.drawImage(
        frame,
        rect.x,
        rect.y,
        rect.width,
        rect.height,
        0,
        0,
        width,
        height
    );
}

function send_preview(frame: VideoFrame, from: Layout, lane: 1 | 2): void {
    const game = game_in_frame(from.game, from.viewport, {
        width: frame.displayWidth,
        height: frame.displayHeight
    });

    draw_region(preview_context!, frame, game, 320, 240);

    const bitmap = preview_canvas.transferToImageBitmap();

    try {
        preview_channel.postMessage({ session: active_session, lane, bitmap });
    } finally {
        bitmap.close();
    }
}

function process_frame(frame: VideoFrame): void {
    const now = Date.now();

    if (stats.last_frame_at > 0) {
        stats.longest_gap_ms = Math.max(
            stats.longest_gap_ms,
            now - stats.last_frame_at
        );
    }

    stats.last_frame_at = now;
    stats.frame_count++;
    stats.width = frame.displayWidth;
    stats.height = frame.displayHeight;
    fps_count++;

    if (now - fps_at >= 1000) {
        stats.fps = Math.round(fps_count * 10000 / (now - fps_at)) / 10;
        fps_count = 0;
        fps_at = now;
    }

    if (layout_two && preview_context && now - preview_two_at >= 500
        && fully_visible(layout_two.game, layout_two.viewport)) {
        preview_two_at = now;
        send_preview(frame, layout_two, 2);
    }

    if (!layout || !fully_visible(layout.game, layout.viewport)) {
        clear_samples();
        return;
    }

    const frame_size = {
        width: frame.displayWidth,
        height: frame.displayHeight
    };

    if (frame_size.width <= 0 || frame_size.height <= 0) {
        return;
    }

    if (can_read()) {
        const game = game_in_frame(layout.game, layout.viewport, frame_size);
        read_game(frame, game, now);
    } else {
        publish_reading(now);
    }

    if (now - preview_at >= 500 && preview_context) {
        preview_at = now;
        send_preview(frame, layout, 1);
    }

    if (!testing || !sample_context) {
        return;
    }

    const tested = testing_lane === 2 && layout_two ? layout_two : layout;

    const region = quick_slot_in_frame(
        tested.game,
        tested.viewport,
        frame_size
    );

    draw_region(sample_context, frame, region, 48, 24);

    const rgba = sample_context.getImageData(0, 0, 48, 24).data;
    const pixels: number[] = [];

    for (let index = 0; index < rgba.length; index += 4) {
        pixels.push(
            rgba[index]!,
            rgba[index + 1]!,
            rgba[index + 2]!
        );
    }

    sample_history.push({
        at: now,
        sequence: stats.frame_count,
        pixels
    });

    if (sample_history.length > SAMPLE_HISTORY_LIMIT) {
        sample_history.shift();
    }
}

async function read_frames(
    id: number,
    local_reader: ReadableStreamDefaultReader<VideoFrame>
): Promise<void> {
    try {
        while (active_session === id) {
            const result = await local_reader.read();

            if (result.done) {
                signal_end(id, "화면 받기가 끝나 멈췄습니다.");
                return;
            }

            const frame = result.value;

            try {
                if (id === active_session) {
                    process_frame(frame);
                }
            } finally {
                frame.close();
            }
        }
    } catch {
        signal_end(id, "화면을 읽지 못해 멈췄습니다.");
    } finally {
        try {
            local_reader.releaseLock();
        } catch {
            // 이미 정리된 읽기 연결은 그대로 둔다.
        }
    }
}

async function start_stream(
    id: number,
    stream_id: string,
    initial_layout: Layout | null
): Promise<void> {
    close_stream();

    if (!processor_class || !preview_context || !sample_context || !read_context) {
        throw new Error("이 크롬에서는 화면 읽기를 지원하지 않습니다.");
    }

    active_session = id;
    ended = false;
    stats = empty_stats();
    clear_samples();
    fps_count = 0;
    preview_at = 0;
    stored_at = 0;
    layout = initial_layout;
    const size = capture_size(
        layout?.viewport, layout?.game, layout?.device_scale ?? 1
    );
    requested_size = `${size.width}/${size.height}`;
    tab_reader_enabled = false;

    const constraints = {
        audio: false,
        video: {
            mandatory: {
                chromeMediaSource: "tab",
                chromeMediaSourceId: stream_id,
                maxWidth: size.width,
                maxHeight: size.height,
                maxFrameRate: 30
            }
        }
    } as unknown as MediaStreamConstraints;

    const incoming = await navigator.mediaDevices.getUserMedia(constraints);

    if (active_session !== id) {
        for (const track of incoming.getTracks()) {
            track.stop();
        }

        throw new Error("화면 받기를 취소했습니다.");
    }

    stream = incoming;
    const track = incoming.getVideoTracks()[0];

    if (!track) {
        close_stream();
        throw new Error("받을 수 있는 화면이 없습니다.");
    }

    track.addEventListener("ended", () => {
        signal_end(id, "화면 연결이 끊겨 멈췄습니다.");
    }, { once: true });

    started_at = Date.now();
    fps_at = started_at;

    const processor = new processor_class({ track, maxBufferSize: 1 });
    void adjust_capture();
    reader = processor.readable.getReader();

    void read_frames(id, reader);
}

async function handle(message: ScreenAction): Promise<ScreenReply> {
    if (message.action === "reset") {
        close_stream();
        return { ok: true };
    }

    if (message.action === "start") {
        try {
            await start_stream(
                message.session, message.stream_id, message.layout ?? null
            );
            return { ok: true };
        } catch {
            if (active_session === message.session) {
                close_stream();
            }

            return {
                ok: false,
                error: "퍼플온 화면을 받지 못했습니다."
            };
        }
    }

    if (message.session !== active_session) {
        return {
            ok: false,
            error: "화면 연결이 바뀌었습니다."
        };
    }

    switch (message.action) {
        case "close":
            close_stream();
            return { ok: true };

        case "layout":
            if (message.lane === 2) {
                layout_two = message.layout;

                if (!layout_two || !fully_visible(layout_two.game, layout_two.viewport)) {
                    preview_channel.postMessage({ clear: true, lane: 2 });
                }

                return { ok: true };
            }

            if (JSON.stringify(layout) !== JSON.stringify(message.layout)) {
                clear_samples();
                reset_reading();
                layout = message.layout;
                resize_revision++;
                void adjust_capture();
                publish_reading(Date.now(), true);
            }

            if (!layout || !fully_visible(layout.game, layout.viewport)) {
                preview_channel.postMessage({ clear: true, lane: 1 });
            }

            return { ok: true };

        case "tab_reader":
            if (tab_reader_enabled !== message.enabled) {
                tab_reader_enabled = message.enabled;
                reset_reading(false);

                if (tab_reader_enabled) {
                    if (!screen_reader) {
                        load_failed = false;
                        void load_reader(active_session);
                    }

                    publish_reading(Date.now(), true);
                }
            }

            return { ok: true };

        case "testing":
            if (!message.enabled && testing_lane !== (message.lane ?? 1)) {
                return { ok: true };
            }

            testing = message.enabled;
            testing_lane = message.lane ?? 1;
            clear_samples();
            return { ok: true };

        case "sample":
            return {
                ok: true,
                sample: get_sample(
                    message.after_sequence,
                    message.after_at
                )
            };

        case "stats":
            return { ok: true, stats: current_stats() };
    }
}

chrome.runtime.onMessage.addListener((message, sender, respond) => {
    if (message?.to !== "offscreen"
        || sender.id !== chrome.runtime.id
        || sender.url !== chrome.runtime.getURL("background.js")) {
        return false;
    }

    void handle(message as ScreenAction)
        .then(respond)
        .catch(() => respond({
            ok: false,
            error: "화면 받기 요청을 처리하지 못했습니다."
        }));

    return true;
});

setInterval(() => {
    if (!active_session || !started_at || ended) {
        return;
    }

    const now = Date.now();

    // 원본 영상도 멈춘 경우 화면 받기를 유지한다.
    // 프레임 지연은 background에서 페이지 상태와 함께 판단한다.
    // 트랙 종료와 읽기 실패는 기존 signal_end로 처리한다.
    publish_reading(now);

    if (now - stored_at >= 500) {
        stored_at = now;
        save_stats();
    }
}, 200);
