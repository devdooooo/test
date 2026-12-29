import {
    RAW_STORAGE,
    SUMMARY_PREFIX,
    add_raw,
    raw_text,
    summary_key
} from "../core/round_log.ts";
import type { RawRound } from "../core/round_log.ts";

let queue: Promise<void> = Promise.resolve();

export function save_round(at: number, line: string, raw: RawRound | null): Promise<void> {
    const task = queue.then(async () => {
        const key = summary_key(at);
        const stored = await chrome.storage.local.get([key, RAW_STORAGE]);
        const list = Array.isArray(stored[key]) ? stored[key] as string[] : [];

        await chrome.storage.local.set({ [key]: [...list, line] });

        if (raw && raw.lines.length > 0) {
            await chrome.storage.local.set({ [RAW_STORAGE]: add_raw(stored[RAW_STORAGE], raw) });
        }
    });

    queue = task.catch(() => undefined);
    return task;
}

export async function summary_text(): Promise<string> {
    const stored = await chrome.storage.local.get(null);

    return Object.keys(stored)
        .filter((key) => key.startsWith(SUMMARY_PREFIX))
        .sort()
        .flatMap((key) => stored[key] as string[])
        .join("\n");
}

export async function raw_log_text(): Promise<string> {
    const stored = await chrome.storage.local.get(RAW_STORAGE);
    return raw_text(stored[RAW_STORAGE]);
}
