import type { LaneId } from "./lane_id.ts";
import type {
    FrameStats,
    GameSnapshot,
    PixelSample,
    Point,
    Rect,
    Size
} from "../core/ports.ts";
import type { RunState } from "../core/guard.ts";
import type { VideoSide } from "../core/video_selection.ts";
import type { StreamStatus } from "../core/stream_watch.ts";
import type { TestResult } from "../core/tabtest.ts";
import type { ReadingReport } from "../core/reader.ts";
import type { LiveTurn } from "../core/report.ts";
import type {
    DebuffId, ImageName, Look, UserTemplateName, UserTemplates
} from "../core/eyes.ts";
import { DEBUFF_IDS, is_image_name, is_user_template_name } from "../core/eyes.ts";
import type { Product, TurnSettings } from "../core/turn_settings.ts";
import type { SlotBook } from "../core/slot_scan.ts";
import type { LicenseState } from "./license.ts";
import type {
    ProfileOperation,
    ProfileRequests,
    ProfileResponses
} from "./profile_client.ts";

export interface StoredImage {
    w: number;
    h: number;
    pixels: string;
}

export type ProfileAction = {
    [K in ProfileOperation]: {
        action: "profile";
        op: K;
        fields: ProfileRequests[K];
    }
}[ProfileOperation];

export type SceneAsk =
    | {
        action: "ask";
        id: number;
        kind: "shop_qty" | "unit_price" | "undead_sample";
        point: Point;
    }
    | {
        action: "ask";
        id: number;
        kind: "damage" | "pickup" | "pickup_start" | "buy_total" | "exp" | "weight" | "shop_list" | "meat" | "entry_fast" | "entry_normal"
            | "blue_potion" | "exp_recover" | "ats_sample" | "bookmark_top" | "ats_setup";
    }
    | {
        action: "ask";
        id: number;
        kind: "crop_template";
        name: UserTemplateName;
        point: Point;
    }
    | { action: "ask"; id: number; kind: "debuffs"; only?: DebuffId }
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
        kind: "equip" | "lines" | "thumb" | "slot_icons";
    }
    | {
        action: "ask";
        id: number;
        kind: "slots";
        spellCell?: number;
        iconCell?: number;
    };

function ask_record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null
        && !Array.isArray(value);
}

function ask_fields(
    value: Record<string, unknown>,
    extra: readonly string[]
): boolean {
    const names = ["action", "id", "kind", ...extra];

    return Object.keys(value).length === names.length
        && names.every((name) => Object.hasOwn(value, name));
}

function ask_point(value: unknown): value is Point {
    return ask_record(value)
        && Object.keys(value).length === 2
        && Object.hasOwn(value, "x") && Object.hasOwn(value, "y")
        && typeof value.x === "number" && Number.isFinite(value.x)
        && typeof value.y === "number" && Number.isFinite(value.y)
        && value.x >= 0 && value.x < 1440
        && value.y >= 0 && value.y < 1080;
}

export function valid_scene_ask(value: unknown): value is SceneAsk {
    if (!ask_record(value) || value.action !== "ask"
        || typeof value.id !== "number"
        || !Number.isSafeInteger(value.id) || value.id <= 0) {
        return false;
    }

    switch (value.kind) {
        case "find":
            return ask_fields(value, ["name"]) && is_image_name(value.name);

        case "shop_qty":
        case "undead_sample":
        case "unit_price":
            return ask_fields(value, ["point"]) && ask_point(value.point);

        case "crop_template":
            return ask_fields(value, ["name", "point"])
                && is_user_template_name(value.name)
                && ask_point(value.point);

        case "portal":
            if (!ask_fields(value, ["previous", "avoid"])
                || typeof value.previous !== "boolean"
                || !Array.isArray(value.avoid) || value.avoid.length > 4096) {
                return false;
            }

            for (let i = 0; i < value.avoid.length; i++) {
                if (!ask_point(value.avoid[i])) {
                    return false;
                }
            }

            return true;

        case "slots":
            return ask_fields(value, ["spellCell", "iconCell"].filter(k => Object.hasOwn(value, k)))
                && ["spellCell", "iconCell"].every(k => !Object.hasOwn(value, k)
                    || (typeof value[k] === "number" && Number.isInteger(value[k])
                        && value[k] >= 0 && value[k] < 24));

        case "debuffs":
            return ask_fields(value, Object.hasOwn(value, "only") ? ["only"] : [])
                && (!Object.hasOwn(value, "only")
                    || DEBUFF_IDS.some((id) => id === value.only));

        case "damage":
        case "equip":
        case "lines":
        case "thumb":
        case "slot_icons":
        case "buy_total":
        case "exp":
        case "ats_sample":
        case "ats_setup":
        case "bookmark_top":
        case "entry_fast":
        case "entry_normal":
        case "pickup":
        case "pickup_start":
        case "meat":
        case "weight":
        case "shop_list":
        case "blue_potion":
        case "exp_recover":
            return ask_fields(value, []);

        default:
            return false;
    }
}

export type SceneEvent =
    | { action: "defer"; session: number; id: number; paused: boolean }
    | { action: "look"; session: number; look: Look }
    | { action: "answer"; session: number; id: number; value: unknown }
    | { action: "answer"; session: number; id: number; error: string };

export const PREVIEW_CHANNEL = "dudu-pc-preview-v1";
export const READER_PORT = "dudu-pc-reader-v1";

export type PageCommand =
    | { action: "priority"; level: 0 | 1 | 2 | 3; remaining: number }
    | { action: "templates"; items: UserTemplates }
    | {
        action: "begin";
        session: number;
        lane: LaneId;
        video_side: VideoSide;
        video_revision: number;
    }
    | { action: "scene"; enabled: boolean }
    | SceneAsk
    | { action: "close"; forget?: boolean };

export type PageEvent =
    | SceneEvent
    | {
        action: "reading";
        session: number;
        reading: ReadingReport | null;
        video_revision: number;
        video_identity: number;
    }
    | { action: "video_lost"; session: number; video_revision: number }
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
    ats_off?: boolean;
    kind: "emergency" | "auto";
    reason: string;
    at: number;
    completed?: boolean;
}

export interface PanelState {
    state: RunState;
    product: Product;
    license: LicenseState | null;
    admin_mode: boolean;
    halt: Halt | null;
    capturing: boolean;
    attached: boolean;
    busy: boolean;
    testing: boolean;
    hunting: boolean;
    hunt_status: string;
    hunt_turns: number;
    slot_counts?: Record<number, number>;
    video_reader: boolean;
    video_count: number;
    video_side: VideoSide;
    video_message: string;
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
    lane: LaneId;
    // 미리보기 그림이 붙는 화면 받기 번호
    capture_session: number;
    other_hunting: boolean;
}

export type PanelAction =
    | { action: "state" }
    | { action: "reload" }
    | { action: "video_side"; side: VideoSide }
    | { action: "disconnect" }
    | { action: "live"; patch: Partial<TurnSettings> }
    | { action: "license"; op: "load" | "check" | "register"; key?: string }
    | { action: "product"; product: Product }
    | { action: "admin"; op: "toggle" | "off" }
    | ProfileAction
    | { action: "profile_apply"; settings: TurnSettings; before: TurnSettings }
    | { action: "profile_undo" }
    | { action: "report_problem"; note: string }
    | { action: "report_clear" }
    | { action: "report_live" }
    | { action: "crop_image"; name: string; ratio: Point }
    | { action: "images" }
    | { action: "start"; emulate: boolean }
    | { action: "stop" }
    | { action: "stop_all" }
    | { action: "focus" }
    | { action: "test"; threshold: number }
    | { action: "read_slots" }
    | { action: "ats_setup"; confirmed: true }
    | { action: "hunt"; settings: TurnSettings }
    | { action: "key"; name: string; dangerous: boolean }
    | { action: "click"; ratio: Point; dangerous: boolean }
    | { action: "emulate"; enabled: boolean };

export type ScreenAction =
    | { action: "start"; stream_id: string; session: number; layout?: Layout | null }
    | { action: "close"; session: number }
    | { action: "reset" }
    | { action: "layout"; session: number; layout: Layout | null; lane?: LaneId }
    | { action: "testing"; session: number; enabled: boolean; lane?: LaneId }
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
    profile?: ProfileResponses[ProfileOperation];
    message?: string;
    /** report_live의 답. 사냥 중이 아니면 null */
    live?: LiveTurn | null;
    image?: StoredImage;
    license_required?: boolean;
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

// 1번은 panel.html 그대로, 2번은 뒤에 번호가 붙은 같은 창이다.
export function panel_lane(
    sender: chrome.runtime.MessageSender
): LaneId | null {
    if (sender.id !== chrome.runtime.id) {
        return null;
    }

    const url = sender.url?.replace(/#.*$/, "");

    return url === chrome.runtime.getURL("panel.html")
        || url === chrome.runtime.getURL("panel.html?lane=1") ? 1
        : url === chrome.runtime.getURL("panel.html?lane=2") ? 2 : null;
}
