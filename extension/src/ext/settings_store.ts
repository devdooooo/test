import { schedule_change } from "../core/scheduled_stop.ts";
import {
    DEFAULT_TURN_SETTINGS
} from "../core/turn_settings.ts";
import type { TurnSettings } from "../core/turn_settings.ts";
import {
    HUNT_STORAGE,
    needs_keys_upgrade,
    read_hunt_settings,
    stored_hunt_settings,
    validate_hunt_settings
} from "./hunt_settings.ts";
import { apply_profile, UNDO_STORAGE } from "../core/profile.ts";

type Listener = (settings: TurnSettings) => void;
type Change = (settings: TurnSettings) => void;

const listeners = new Set<Listener>();
const storage = chrome.storage.local;

let value: TurnSettings = { ...DEFAULT_TURN_SETTINGS };
let queue: Promise<void> = Promise.resolve();
let initialized = false;

function publish(next: TurnSettings): void {
    value = { ...next };

    for (const listener of listeners) {
        listener({ ...value });
    }
}

// 패널과 서비스 워커가 같은 저장소를 함께 쓰므로 두 쪽 모두 잠근다.
function serial<T>(work: () => Promise<T>): Promise<T> {
    const result = queue.then(() =>
        navigator.locks.request("dudu-turn-settings", work)
    );

    queue = result.then(() => undefined, () => undefined);
    return result;
}

async function read_current(): Promise<TurnSettings> {
    const stored = await storage.get(HUNT_STORAGE);
    return read_hunt_settings(stored[HUNT_STORAGE]).settings;
}

export function settings_value(): TurnSettings {
    return { ...value };
}

export function watch_settings(listener: Listener): () => void {
    listeners.add(listener);

    if (initialized) {
        listener(settings_value());
    }

    return () => listeners.delete(listener);
}

export function load_settings(): Promise<TurnSettings> {
    return serial(async () => {
        const stored = await storage.get(HUNT_STORAGE);
        const raw: unknown = stored[HUNT_STORAGE];
        const checked = read_hunt_settings(raw);

        if (needs_keys_upgrade(raw)) {
            await storage.set({
                [HUNT_STORAGE]: stored_hunt_settings(checked.settings)
            });
        }

        initialized = true;
        publish(checked.settings);
        return settings_value();
    });
}

export function change_settings(
    change: Change,
    strict: boolean | (() => boolean) = true
): Promise<TurnSettings> {
    return serial(async () => {
        const next = await read_current();

        const before = { ...next };
        change(next);
        const require_valid = typeof strict === "function" ? strict() : strict;
        schedule_change(before, next, Date.now());

        const checked = validate_hunt_settings(next);

        if (require_valid && checked.error) {
            throw new RangeError(checked.error);
        }

        // 단축키를 서로 바꾸는 도중의 중복은 저장하되 시작할 때 검사한다.
        const saved = require_valid ? checked.settings : next;

        await storage.set({
            [HUNT_STORAGE]: stored_hunt_settings(saved)
        });

        initialized = true;
        publish(saved);
        return settings_value();
    });
}

export function settings_idle(): Promise<void> {
    return queue;
}

export function restore_profile(
    before: TurnSettings,
    incoming: TurnSettings,
    allowed: () => boolean
): Promise<TurnSettings> {
    return serial(async () => {
        const now = await read_current();

        if (!allowed()) {
            throw new RangeError("사냥을 멈춘 뒤 불러와 주세요");
        }

        for (const key of Object.keys(now) as (keyof TurnSettings)[]) {
            if (key !== "last_level" && now[key] !== before[key]) {
                throw new RangeError("설정이 바뀌었어요. 다시 확인해 주세요");
            }
        }

        const next = apply_profile(now, incoming);

        await storage.set({
            [UNDO_STORAGE]: { ...now },
            [HUNT_STORAGE]: stored_hunt_settings(next)
        });

        initialized = true;
        publish(next);
        return settings_value();
    });
}

export function undo_profile(
    allowed: () => boolean
): Promise<TurnSettings> {
    return serial(async () => {
        const stored = await storage.get([HUNT_STORAGE, UNDO_STORAGE]);
        const raw: unknown = stored[UNDO_STORAGE];

        if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
            throw new RangeError("되돌릴 설정이 없어요");
        }

        if (!allowed()) {
            throw new RangeError("사냥을 멈춘 뒤 불러와 주세요");
        }

        const now = read_hunt_settings(stored[HUNT_STORAGE]).settings;
        const next = apply_profile(now, raw as TurnSettings);

        await storage.set({
            [HUNT_STORAGE]: stored_hunt_settings(next),
            [UNDO_STORAGE]: null
        });

        initialized = true;
        publish(next);
        return settings_value();
    });
}

export async function can_undo(): Promise<boolean> {
    const stored = await storage.get(UNDO_STORAGE);
    return Boolean(stored[UNDO_STORAGE]);
}

chrome.storage.onChanged.addListener((changes, area) => {
    if (area !== "local" || !changes[HUNT_STORAGE]) {
        return;
    }

    const next = read_hunt_settings(changes[HUNT_STORAGE].newValue).settings;

    initialized = true;
    publish(next);
});
