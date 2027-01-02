import {
    RAW_STORAGE,
    SUMMARY_PREFIX,
    add_raw,
    raw_text,
    summary_key
} from "../core/round_log.ts";
import type { RawRound } from "../core/round_log.ts";

import { lane_key, page_lane } from "./lane_id.ts";
import type { LaneId } from "./lane_id.ts";

// 2번 화면 기록은 앞글자부터 달라 1번 목록에 섞이지 않는다.
function prefix(lane: LaneId): string {
    return lane === 1 ? "" : "2@";
}

let queue: Promise<void> = Promise.resolve();

export function save_round(at: number, line: string, raw: RawRound | null, lane: LaneId): Promise<void> {
    const task = queue.then(async () => {
        const key = prefix(lane) + summary_key(at);
        const raw_key = lane_key(RAW_STORAGE, lane);
        const stored = await chrome.storage.local.get([key, raw_key]);
        const list = Array.isArray(stored[key]) ? stored[key] as string[] : [];

        await chrome.storage.local.set({ [key]: [...list, line] });

        if (raw && raw.lines.length > 0) {
            await chrome.storage.local.set({ [raw_key]: add_raw(stored[raw_key], raw) });
        }
    });

    queue = task.catch(() => undefined);
    return task;
}

export async function summary_text(): Promise<string> {
    const stored = await chrome.storage.local.get(null);

    return Object.keys(stored)
        .filter((key) => key.startsWith(prefix(page_lane) + SUMMARY_PREFIX))
        .sort()
        .flatMap((key) => stored[key] as string[])
        .join("\n");
}

export async function raw_log_text(): Promise<string> {
    const key = lane_key(RAW_STORAGE, page_lane);
    const stored = await chrome.storage.local.get(key);
    return raw_text(stored[key]);
}
