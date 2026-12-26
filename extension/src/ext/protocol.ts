import type {
    FrameStats,
    GameSnapshot,
    PixelSample,
    Point,
    Rect,
    Size
} from "../core/ports.ts";
import type { RunState } from "../core/guard.ts";
import type { StreamStatus } from "../core/stream_watch.ts";
import type { TestResult } from "../core/tabtest.ts";
import type { ReadingReport } from "../core/reader.ts";
import type { ImageName, Look } from "../core/eyes.ts";
import type { TurnSettings } from "../core/turn_settings.ts";
import type { SlotBook } from "../core/slot_scan.ts";

export type SceneAsk =
    | { action: "ask"; id: number; kind: "find"; name: ImageName }
    | {
        action: "ask";
        id: number;
        kind: "portal";
        previous: boolean;
        avoid: readonly Point[];
    }
    | {
        action: "ask";
        id: number;
        kind: "equip" | "lines" | "thumb" | "slots" | "slot_icons";
    };

export type SceneEvent =
    | { action: "look"; session: number; look: Look }
    | { action: "answer"; session: number; id: number; value: unknown }
    | { action: "answer"; session: number; id: number; error: string };

export const PREVIEW_CHANNEL = "dudu-pc-preview-v1";
export const READER_PORT = "dudu-pc-reader-v1";

export type PageCommand =
    | { action: "begin"; session: number }
    | { action: "scene"; enabled: boolean }
    | SceneAsk
    | { action: "close" };

export type PageEvent =
    | SceneEvent
    | { action: "reading"; session: number; reading: ReadingReport | null }
    | { action: "fallback"; session: number; cause: "canvas" | "solid" | "reader" };

export interface Layout {
    game: Rect;
    viewport: Size;
    device_scale?: number;
    reader_visible?: boolean;
}

export interface LogEntry {
    at: number;
    message: string;
}

export interface Halt {
    kind: "emergency" | "auto";
    reason: string;
    at: number;
    completed?: boolean;
}

export interface PanelState {
    state: RunState;
    halt: Halt | null;
    capturing: boolean;
    attached: boolean;
    busy: boolean;
    testing: boolean;
    hunting: boolean;
    hunt_status: string;
    hunt_turns: number;
    video_reader: boolean;
    focus_emulation: boolean;
    reason: string;
    stats: FrameStats;
    stream: StreamStatus;
    snapshot: GameSnapshot | null;
    result: TestResult | null;
    logs: LogEntry[];
    reading: ReadingReport | null;
    reading_history: ReadingReport[];
    session: number;
    connection_id?: number;
}

export type PanelAction =
    | { action: "state" }
    | { action: "start"; emulate: boolean }
    | { action: "stop" }
    | { action: "focus" }
    | { action: "test"; threshold: number }
    | { action: "read_slots" }
    | { action: "hunt"; settings: TurnSettings }
    | { action: "key"; name: string; dangerous: boolean }
    | { action: "click"; ratio: Point; dangerous: boolean }
    | { action: "emulate"; enabled: boolean };

export type ScreenAction =
    | { action: "start"; stream_id: string; session: number; layout?: Layout | null }
    | { action: "close"; session: number }
    | { action: "reset" }
    | { action: "layout"; session: number; layout: Layout | null }
    | { action: "testing"; session: number; enabled: boolean }
    | { action: "tab_reader"; session: number; enabled: boolean }
    | {
        action: "sample";
        session: number;
        after_sequence?: number;
        after_at?: number;
    }
    | { action: "stats"; session: number };

export type ScreenEvent =
    | { action: "stats"; session: number; stats: FrameStats }
    | { action: "ended"; session: number; reason: string }
    | { action: "reading"; session: number; reading: ReadingReport | null }
    | { action: "reader_log"; session: number; message: string };

export interface ScreenReply {
    ok: boolean;
    error?: string;
    stats?: FrameStats;
    sample?: PixelSample | null;
}

export interface PanelReply {
    ok: boolean;
    error?: string;
    state: PanelState;
    slot_book?: SlotBook;
}

export function empty_stats(): FrameStats {
    return {
        fps: 0,
        longest_gap_ms: 0,
        last_frame_at: 0,
        frame_count: 0,
        width: 0,
        height: 0
    };
}

export function own_sender(
    sender: chrome.runtime.MessageSender,
    page: string
): boolean {
    return sender.id === chrome.runtime.id
        && sender.url === chrome.runtime.getURL(page);
}
