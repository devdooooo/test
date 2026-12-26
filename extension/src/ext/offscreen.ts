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

interface Processor {
    readable: ReadableStream<VideoFrame>;
}

interface ProcessorConstructor {
    new (options: { track: MediaStreamTrack }): Processor;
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
let stats = empty_stats();
const SAMPLE_HISTORY_LIMIT = 40;
const sample_history: PixelSample[] = [];
let testing = false;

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
    if (!active_session || stats.frame_count === 0) {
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
    reader = null;
    stream = null;
    layout = null;
    testing = false;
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

    if (now - preview_at >= 500 && preview_context) {
        preview_at = now;

        const game = game_in_frame(
            layout.game,
            layout.viewport,
            frame_size
        );

        draw_region(preview_context, frame, game, 320, 240);

        const bitmap = preview_canvas.transferToImageBitmap();

        try {
            preview_channel.postMessage({
                session: active_session,
                bitmap
            });
        } finally {
            bitmap.close();
        }
    }

    if (!testing || !sample_context) {
        return;
    }

    const region = quick_slot_in_frame(
        layout.game,
        layout.viewport,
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

async function start_stream(id: number, stream_id: string): Promise<void> {
    close_stream();

    if (!processor_class || !preview_context || !sample_context) {
        throw new Error("이 크롬에서는 화면 읽기를 지원하지 않습니다.");
    }

    active_session = id;
    ended = false;
    stats = empty_stats();
    clear_samples();
    fps_count = 0;
    preview_at = 0;
    stored_at = 0;

    const constraints = {
        audio: false,
        video: {
            mandatory: {
                chromeMediaSource: "tab",
                chromeMediaSourceId: stream_id,
                maxWidth: 1920,
                maxHeight: 1440,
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

    const processor = new processor_class({ track });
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
            await start_stream(message.session, message.stream_id);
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
            if (JSON.stringify(layout) !== JSON.stringify(message.layout)) {
                clear_samples();
            }

            layout = message.layout;

            if (!layout || !fully_visible(layout.game, layout.viewport)) {
                preview_channel.postMessage({ clear: true });
            }

            return { ok: true };

        case "testing":
            testing = message.enabled;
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
    const last = stats.last_frame_at || started_at;

    if (now - last >= 3000) {
        signal_end(active_session, "화면이 3초 이상 끊겨 멈췄습니다.");
        return;
    }

    if (now - stored_at >= 500) {
        stored_at = now;
        save_stats();
    }
}, 200);
