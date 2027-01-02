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
import { lane_key, page_lane } from "./lane_id.ts";
import type { LaneId } from "./lane_id.ts";
import { apply_profile, UNDO_STORAGE } from "../core/profile.ts";

type Listener = (settings: TurnSettings) => void;
type Change = (settings: TurnSettings) => void;

const storage = chrome.storage.local;

export type SettingsStore = ReturnType<typeof create_store>;

const stores = new Map<LaneId, SettingsStore>();

// 화면 번호마다 설정을 따로 둔다.
export function settings_store(lane: LaneId): SettingsStore {
    let store = stores.get(lane);

    if (!store) {
        store = create_store(lane);
        stores.set(lane, store);
    }

    return store;
}

function create_store(lane: LaneId) {
    const hunt_key = lane_key(HUNT_STORAGE, lane);
    const undo_key = lane_key(UNDO_STORAGE, lane);
    const listeners = new Set<Listener>();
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
            navigator.locks.request(lane_key("dudu-turn-settings", lane), work)
        );

        queue = result.then(() => undefined, () => undefined);
        return result;
    }

    // 2번 화면을 처음 쓸 때는 1번 설정을 그대로 가져오고, 그 뒤로는 따로 쓴다.
    async function read_raw(): Promise<unknown> {
        const stored = await storage.get([hunt_key, HUNT_STORAGE]);

        if (stored[hunt_key] !== undefined || lane === 1) {
            return stored[hunt_key];
        }

        const first = read_hunt_settings(stored[HUNT_STORAGE]).settings;
        first.stop_on = false;
        const copied = stored_hunt_settings(first);
        await storage.set({ [hunt_key]: copied });
        return copied;
    }

    async function read_current(): Promise<TurnSettings> {
        return read_hunt_settings(await read_raw()).settings;
    }

    function settings_value(): TurnSettings {
        return { ...value };
    }

    function watch_settings(listener: Listener): () => void {
        listeners.add(listener);

        if (initialized) {
            listener(settings_value());
        }

        return () => listeners.delete(listener);
    }

    function load_settings(): Promise<TurnSettings> {
        return serial(async () => {
            const raw = await read_raw();
            const checked = read_hunt_settings(raw);

            if (needs_keys_upgrade(raw)) {
                await storage.set({
                    [hunt_key]: stored_hunt_settings(checked.settings)
                });
            }

            initialized = true;
            publish(checked.settings);
            return settings_value();
        });
    }

    function change_settings(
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
                [hunt_key]: stored_hunt_settings(saved)
            });

            initialized = true;
            publish(saved);
            return settings_value();
        });
    }

    function settings_idle(): Promise<void> {
        return queue;
    }

    function restore_profile(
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
                [undo_key]: { ...now },
                [hunt_key]: stored_hunt_settings(next)
            });

            initialized = true;
            publish(next);
            return settings_value();
        });
    }

    function undo_profile(
        allowed: () => boolean
    ): Promise<TurnSettings> {
        return serial(async () => {
            const stored = await storage.get(undo_key);
            const raw: unknown = stored[undo_key];

            if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
                throw new RangeError("되돌릴 설정이 없어요");
            }

            if (!allowed()) {
                throw new RangeError("사냥을 멈춘 뒤 불러와 주세요");
            }

            const now = await read_current();
            const next = apply_profile(now, raw as TurnSettings);

            await storage.set({
                [hunt_key]: stored_hunt_settings(next),
                [undo_key]: null
            });

            initialized = true;
            publish(next);
            return settings_value();
        });
    }

    async function can_undo(): Promise<boolean> {
        const stored = await storage.get(undo_key);
        return Boolean(stored[undo_key]);
    }

    chrome.storage.onChanged.addListener((changes, area) => {
        if (area !== "local" || !changes[hunt_key]) {
            return;
        }

        const next = read_hunt_settings(changes[hunt_key].newValue).settings;

        initialized = true;
        publish(next);
    });

    return {
        load: load_settings,
        change: change_settings,
        idle: settings_idle,
        restore: restore_profile,
        undo: undo_profile,
        can_undo,
        value: settings_value,
        watch: watch_settings
    };
}

// 조작 창은 자기 화면 번호의 설정만 다룬다.
const page = settings_store(page_lane);
export const load_settings = page.load;
export const change_settings = page.change;
export const settings_idle = page.idle;
export const restore_profile = page.restore;
export const undo_profile = page.undo;
export const can_undo = page.can_undo;
export const settings_value = page.value;
export const watch_settings = page.watch;
