import { checked_amount } from "../core/font.ts";
import type { Amount } from "../core/font.ts";
import type { ReadingReport } from "../core/reader.ts";
import { video_size_ok } from "../core/video.ts";

const PLACES = new Set([
    "OREN", "TALK", "TRIA", "KENT", "HEINE", "GIRAN",
    "SILVER", "WALL", "INN", "LAND", "SHADOW"
]);

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function integer(value: unknown, low: number, high: number): value is number {
    return typeof value === "number" && Number.isSafeInteger(value)
        && value >= low && value <= high;
}

function percent(value: unknown): value is number | null {
    return value === null || integer(value, 0, 100);
}

function amount(
    value: unknown,
    bar: number | null
): value is Amount | null {
    if (value === null) {
        return true;
    }

    if (!record(value)
        || Object.keys(value).length !== 2
        || !integer(value.current, 0, 99999)
        || !integer(value.maximum, 1, 99999)) {
        return false;
    }

    return checked_amount({
        current: value.current,
        maximum: value.maximum
    }, bar) !== null;
}

function duration(value: unknown): value is number {
    return typeof value === "number"
        && Number.isFinite(value) && value >= 0 && value <= 60000;
}

export function valid_video_report(
    value: unknown,
    now: number
): value is ReadingReport {
    if (!record(value)
        || value.source !== "video"
        || !integer(value.at, now - 1500, now + 100)
        || !integer(value.width, 1, 32768)
        || !integer(value.height, 1, 32768)
        || !video_size_ok(value.width, value.height)
        || value.game_height !== value.height
        || value.warning !== ""
        || !duration(value.average_ms)
        || !duration(value.maximum_ms)
        || value.average_ms > value.maximum_ms
        || !percent(value.hp_bar)
        || !percent(value.mp_bar)
        || !amount(value.hp, value.hp_bar)
        || !amount(value.mp, value.mp_bar)
        || !(value.place === null
            || (typeof value.place === "string" && PLACES.has(value.place)))
        || !(value.tab === null || integer(value.tab, 1, 3))
        || !Array.isArray(value.slots)
        || value.slots.length !== 8) {
        return false;
    }

    const allowed = new Set([
        "source", "at", "width", "height", "game_height",
        "average_ms", "maximum_ms", "warning",
        "hp_bar", "mp_bar", "hp", "mp", "place", "tab", "slots"
    ]);

    if (Object.keys(value).some((key) => !allowed.has(key))) {
        return false;
    }

    for (let i = 0; i < 8; i++) {
        const slot: unknown = value.slots[i];

        if (slot !== null && (value.tab === null
            || (slot !== "empty" && slot !== "none"
                && !integer(slot, 0, 99999)))) {
            return false;
        }
    }

    return true;
}
