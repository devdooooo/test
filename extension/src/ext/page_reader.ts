import pixel from "../../static/reader/pixelfont.pgm";
import place from "../../static/reader/place.pgm";
import slot from "../../static/reader/slotfont.pgm";
import net from "../../static/reader/slotnet.bin";

import { ReadingManager, ScreenReader } from "../core/reader.ts";
import type { ReadingReport } from "../core/reader.ts";
import {
    band_crop,
    band_top,
    solid_pixels,
    video_size_ok,
    VideoFreshness
} from "../core/video.ts";
import type { Raster } from "../core/pixels.ts";
import { READER_PORT, valid_scene_ask } from "./protocol.ts";
import { SCENE_ASSETS } from "./scene_assets.ts";
import { pgm } from "../core/pixels.ts";
import { copy_templates, valid_templates } from "../core/user_templates.ts";
import type { UserTemplates, UserTemplateName } from "../core/eyes.ts";
import { SceneWorker } from "./scene_worker.ts";
import type { PageCommand, PageEvent } from "./protocol.ts";
import { create_video_selector } from "./video_world.ts";
import type { VideoSelector, VideoWorld } from "./video_world.ts";
import type { LaneId } from "./lane_id.ts";

const SOLID_LIMIT_MS = 5000;

interface ReaderWorld extends VideoWorld {
    dudu_page_reader_closes?: Partial<Record<LaneId, () => void>>;
}

function install(): void {
    if (window !== window.top
        || location.origin !== "https://purpleon.plaync.com"
        || !/^\/webplay\/linclassic\/?$/.test(location.pathname)) {
        return;
    }

    // 격리된 세계에서만 화면 번호마다 하나씩 읽는다.
    const world = globalThis as typeof globalThis & ReaderWorld;
    const selectors = world.dudu_video_selectors ??= {};
    const closes = world.dudu_page_reader_closes ??= {};
    let lane: LaneId = 1;

    const port = chrome.runtime.connect({ name: READER_PORT });
    const canvas = document.createElement("canvas");
    const context = canvas.getContext("2d", {
        alpha: false,
        willReadFrequently: true
    });

    let session = 0;
    let closed = false;
    let timer: number | null = null;
    let callback: number | null = null;
    let video: HTMLVideoElement | null = null;
    let selector: VideoSelector | null = null;
    let last_revision = -1;
    let last_identity = -1;
    let reported_loss = -1;
    let reader: ScreenReader | null = null;
    let scene: SceneWorker | null = null;
    let templates: UserTemplates = {};
    const sizes = new Map<UserTemplateName, { w: number; h: number }>();
    let manager = new ReadingManager();

    function template_size(name: UserTemplateName) {
        const saved = sizes.get(name);

        if (saved) {
            return saved;
        }

        const bytes = name === "portal"
            ? SCENE_ASSETS.portal ?? SCENE_ASSETS.lbl_a
            : SCENE_ASSETS[name];

        if (!bytes) {
            return undefined;
        }

        const { w, h } = pgm(bytes);
        const size = { w, h };
        sizes.set(name, size);
        return size;
    }
    let size_key = "";
    let last_key = "";
    let last_sent = -Infinity;
    let has_reading = false;
    let picture_seen = false;
    let solid_since: number | null = null;
    let last_time = -Infinity;
    const freshness = new VideoFreshness();
    const durations: number[] = [];

    const handshake = window.setTimeout(close, 3000);

    function unwatch(): void {
        if (video && callback !== null) {
            video.cancelVideoFrameCallback(callback);
        }

        callback = null;
        video = null;
        freshness.reset();
        scene?.reset();
    }

    function close(): void {
        if (closed) {
            return;
        }

        closed = true;
        window.clearTimeout(handshake);

        if (timer !== null) {
            window.clearInterval(timer);
            timer = null;
        }

        unwatch();
        scene?.close();
        scene = null;
        reader = null;
        canvas.width = 1;
        canvas.height = 1;
        window.removeEventListener("pagehide", close);

        if (closes[lane] === close) {
            delete closes[lane];
        }

        try {
            port.disconnect();
        } catch {
            // 확장이 이미 다시 로드된 경우다.
        }
    }

    function send(message: PageEvent): void {
        if (closed) {
            return;
        }

        try {
            port.postMessage(message);
        } catch {
            close();
        }
    }

    function report_loss(): void {
        if (!selector || reported_loss === selector.revision) {
            return;
        }

        reported_loss = selector.revision;
        send({
            action: "video_lost",
            session,
            video_revision: selector.revision
        });
    }

    function send_reading(reading: ReadingReport | null): void {
        send({
            action: "reading",
            session,
            reading,
            video_revision: last_revision,
            video_identity: last_identity
        });
    }

    function fallback(cause: "canvas" | "solid" | "reader"): void {
        send({ action: "fallback", session, cause });
        close();
    }

    function clear(now: number): void {
        if (has_reading) {
            manager = new ReadingManager();
            durations.length = 0;
            has_reading = false;
            last_key = "";
            last_sent = -Infinity;
        }

        if (now - last_sent >= 500) {
            last_sent = now;
            send_reading(null);
        }
    }

    function watch(next: HTMLVideoElement): void {
        unwatch();
        video = next;
        size_key = "";

        function frame(): void {
            if (closed || video !== next) {
                return;
            }

            freshness.frame(performance.now());
            callback = next.requestVideoFrameCallback(frame);

            if (scene && session && next === video
                && location.origin === "https://purpleon.plaync.com"
                && /^\/webplay\/linclassic\/?$/.test(location.pathname)) {
                const target = selector?.read();

                if (target?.lost) {
                    scene.reset();
                    report_loss();
                    return;
                }

                // 200ms 판독 주기 사이에 배치가 바뀐 경우도 확인한다.
                if (target?.video !== next
                    || target.identity !== last_identity) {
                    scene.reset();
                    return;
                }

                scene.frame(next);
            }
        }

        callback = next.requestVideoFrameCallback(frame);
    }

    function publish(
        now: number,
        width: number,
        height: number
    ): void {
        const values = manager.result(now);
        const key = JSON.stringify(values);

        if (key === last_key && now - last_sent < 500) {
            return;
        }

        last_key = key;
        last_sent = now;
        const average = durations.length === 0 ? 0
            : durations.reduce((a, b) => a + b, 0) / durations.length;

        const reading: ReadingReport = {
            ...values,
            source: "video",
            at: Date.now(),
            width,
            height,
            game_height: height,
            average_ms: Math.round(average * 10) / 10,
            maximum_ms: Math.round(Math.max(0, ...durations) * 10) / 10,
            warning: ""
        };

        send_reading(reading);
    }

    function tick(): void {
        if (closed || !session) {
            return;
        }

        try {
            if (!chrome.runtime.id) {
                close();
                return;
            }
        } catch {
            close();
            return;
        }

        const now = performance.now();

        if (now < last_time) {
            close();
            return;
        }

        last_time = now;

        if (!selector || selectors[lane] !== selector) {
            close();
            return;
        }

        const target = selector.read();
        const current = target.video;

        // 연결과 해제로 번호만 바뀌면 같은 영상이므로 판독을 이어 간다.
        if (last_revision !== selector.revision) {
            last_revision = selector.revision;
            last_key = "";
            last_sent = -Infinity;
        }

        if (last_identity !== target.identity) {
            unwatch();
            last_identity = target.identity;
            manager = new ReadingManager();
            durations.length = 0;
            has_reading = false;
            picture_seen = false;
            solid_since = null;
            last_key = "";
            last_sent = -Infinity;
            size_key = "";
        }

        if (target.lost) {
            report_loss();
        }

        const text = (document.body?.innerText ?? "").replace(/\s+/g, "");

        // 다른 기기 안내는 실제 퍼플온 문구 확인이 필요하다.
        // 게임이 둘이면 안내가 어느 게임 것인지 몰라 내 영상이 멈춘 때만 따른다.
        const disconnected = (text.includes("스트리밍연결이끊어졌습니다")
                || text.includes("다른기기에서퍼플온을이용하고있습니다"))
            && !(target.count >= 2 && freshness.fresh(now));

        if (!current || disconnected
            || current.readyState < 2
            || current.ended
            || !video_size_ok(current.videoWidth, current.videoHeight)
            || location.origin !== "https://purpleon.plaync.com"
            || !/^\/webplay\/linclassic\/?$/.test(location.pathname)) {
            unwatch();
            clear(now);
            return;
        }

        if (current !== video) {
            clear(now);
            watch(current);
            return;
        }

        const width = current.videoWidth;
        const height = current.videoHeight;
        const key = `${width}/${height}`;

        if (size_key !== key) {
            clear(now);
            manager = new ReadingManager();
            size_key = key;
            durations.length = 0;
        }

        if (!freshness.fresh(now)) {
            clear(now);
            return;
        }

        if (!manager.due(now) || !freshness.take(now)) {
            if (has_reading) {
                publish(now, width, height);
            }

            return;
        }

        if (!context || !reader) {
            fallback("reader");
            return;
        }

        const start = performance.now();
        const top = band_top(height);
        const band_height = height - top;

        if (canvas.width !== width || canvas.height !== band_height) {
            canvas.width = width;
            canvas.height = band_height;
        }

        let image: Raster;

        try {
            context.drawImage(
                current,
                0, top, width, band_height,
                0, 0, width, band_height
            );

            const data = context.getImageData(0, 0, width, band_height).data;
            image = { width, height: band_height, channels: 4, data };
        } catch (error) {
            if (error instanceof DOMException && error.name === "InvalidStateError") {
                clear(now);
                return;
            }

            fallback("canvas");
            return;
        }

        if (solid_pixels(image)) {
            // 이동이나 로딩으로 잠깐 까매진 화면은 값만 비운다.
            // 처음부터 계속 단색이면 읽을 수 없는 영상으로 본다.
            solid_since ??= now;
            clear(now);

            if (!picture_seen && now - solid_since >= SOLID_LIMIT_MS) {
                fallback("solid");
            }

            return;
        }

        picture_seen = true;
        solid_since = null;

        try {
            const source = reader.source(band_crop(image, height));
            manager.read(now, source);
        } catch {
            fallback("reader");
            return;
        }

        durations.push(performance.now() - start);

        if (durations.length > 30) {
            durations.shift();
        }

        has_reading = true;
        publish(now, width, height);
    }

    function safe_tick(): void {
        try {
            tick();
        } catch {
            fallback("reader");
        }
    }

    window.addEventListener("pagehide", close, { once: true });
    port.onDisconnect.addListener(close);

    port.onMessage.addListener((message: PageCommand) => {
        if (closed) {
            return;
        }

        if (message?.action === "close") {
            // 화면 연결을 끝낼 때는 고른 영상도 놓아준다.
            if (message.forget && selector && selectors[lane] === selector) {
                delete selectors[lane];
            }

            close();
            return;
        }

        if (message?.action === "templates" && session !== 0) {
            if (Object.keys(message).length !== 2
                || !Object.hasOwn(message, "items")
                || !valid_templates(message.items, template_size)) {
                return;
            }

            const next = copy_templates(message.items);

            if (scene && !scene.set_templates(next)) {
                return;
            }

            templates = next;
            return;
        }

        if (message?.action === "priority" && scene && session !== 0) {
            if ([0, 1, 2, 3].includes(message.level) && Number.isFinite(message.remaining)) {
                scene.lane.level = message.level;
                scene.lane.expires = performance.now() + Math.min(20_000, message.remaining);
            }
            return;
        }

        if (message?.action === "scene" && session !== 0) {
            if (message.enabled === false) {
                scene?.close();
                scene = null;
                return;
            }

            if (message.enabled === true && !scene) {
                try {
                    if (!reader) {
                        throw new Error("화면 읽기가 준비되지 않았습니다.");
                    }

                    scene = new SceneWorker(
                        session,
                        send,
                        () => fallback("reader"),
                        reader
                    );

                    if (!scene.set_templates(templates)) {
                        throw new Error("등록 그림을 적용하지 못했습니다.");
                    }
                } catch {
                    fallback("reader");
                }
            }

            return;
        }

        if (message?.action === "ask" && session !== 0) {
            if (!Number.isSafeInteger(message.id) || message.id <= 0) {
                return;
            }

            const id = message.id;

            if (!valid_scene_ask(message)) {
                send({
                    action: "answer",
                    session,
                    id,
                    error: "화면 판독 요청이 올바르지 않습니다."
                });
                return;
            }

            if (scene) {
                scene.ask(message);
            } else {
                send({
                    action: "answer",
                    session,
                    id: message.id,
                    error: "사냥 화면 읽기가 꺼져 있습니다."
                });
            }

            return;
        }

        if (message?.action !== "begin"
            || !Number.isSafeInteger(message.session)
            || message.session <= 0
            || session !== 0) {
            close();
            return;
        }

        if ((message.lane !== 1 && message.lane !== 2)
            || (message.video_side !== "left" && message.video_side !== "right")
            || !Number.isSafeInteger(message.video_revision)
            || message.video_revision < 0) {
            close();
            return;
        }

        window.clearTimeout(handshake);
        session = message.session;
        closes[message.lane]?.();
        lane = message.lane;
        closes[lane] = close;
        const other: LaneId = lane === 1 ? 2 : 1;

        // 같은 확장의 최상위 프레임 격리 세계에서만 요소를 공유한다.
        // 탭 판독으로 전환해도 입력 검사를 위해 선택기는 남겨 둔다.
        const previous = selectors[lane];

        selector = previous?.session === session
            ? previous
            : create_video_selector(
                session,
                message.video_side,
                message.video_revision,
                lane,
                () => selectors[other]?.owned() ?? null
            );

        selectors[lane] = selector;

        try {
            reader = new ScreenReader({ pixel, place, slot, net });
        } catch {
            fallback("reader");
            return;
        }

        timer = window.setInterval(() => {
            if (scene) scene.schedule_tick(safe_tick);
            else safe_tick();
        }, 200);
        safe_tick();
    });
}

install();
