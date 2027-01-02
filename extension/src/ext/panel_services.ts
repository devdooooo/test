import { LicenseClient } from "./license_client.ts";
import type { ClientFetch, ClientUrls } from "./license_client.ts";
import type { LicenseState } from "./license.ts";
import { ProfileClient } from "./profile_client.ts";
import { LogClient } from "./log_client.ts";
import { InputBlocked } from "../core/guard.ts";
import {
    REPORT_STORAGE,
    UNDEAD_STORAGE,
    read_undead,
    add_report,
    read_report
} from "../core/report.ts";
import type { Turn, UndeadTotal } from "../core/report.ts";
import { lane_key } from "./lane_id.ts";
import type { LaneId } from "./lane_id.ts";
import type { ProfileAction } from "./protocol.ts";

declare const __DUDU_TEST_ORIGIN__: string;

const origin = __DUDU_TEST_ORIGIN__;
export const version = chrome.runtime.getManifest().version;

const urls: ClientUrls = origin ? {
    server: `${origin}/server.txt`,
    blocklist: `${origin}/blocklist.txt`,
    logserver: `${origin}/logserver.txt`
} : {};

// 시험 빌드에서는 저장돼 있던 실제 서버 주소와 외부 리디렉션도 차단한다.
const client_fetch: ClientFetch = origin
    ? async (url, init) => {
        const target = new URL(url);

        if (target.origin !== origin || target.username || target.password) {
            throw new Error("시험 서버 밖으로 요청할 수 없어요");
        }

        return fetch(url, { ...init, redirect: "error" });
    }
    : (url, init) => fetch(url, init);

export const license = new LicenseClient({
    storage: {
        get: (key) => chrome.storage.local.get(key),
        set: (values) => chrome.storage.local.set(values)
    },
    fetch: client_fetch,
    now: () => Date.now(),
    version,
    urls
});

const profiles = new ProfileClient({
    license,
    fetch: client_fetch,
    version
});

export const problem_client = new LogClient({
    fetch: client_fetch,
    urls
});

let loaded = false;
let last_check = 0;
let checking: Promise<boolean> | null = null;
let report_queue: Promise<void> = Promise.resolve();

export class LicenseRequired extends InputBlocked {}

export async function load_license(): Promise<LicenseState> {
    const state = await license.load();
    loaded = true;
    return state;
}

export function current_license(): LicenseState | null {
    return loaded ? license.state() : null;
}

export async function check_license(force = false): Promise<boolean> {
    const age = Date.now() - last_check;

    if (!force && loaded && last_check > 0 && age >= 0 && age < 60000) {
        return true;
    }

    if (!checking) {
        checking = (async () => {
            if (!loaded) {
                await load_license();
            }

            const ok = await license.check(true);

            if (ok) {
                last_check = Date.now();
            }

            return ok;
        })().finally(() => {
            checking = null;
        });
    }

    return checking;
}

export function run_error(): string | null {
    const state = current_license();

    return state?.can_run
        ? null
        : state?.status_text || "인증 상태를 확인해 주세요";
}

export async function profile_call(action: ProfileAction) {
    const result = await profiles.call(action.op, action.fields);

    if (!result.ok) {
        throw new InputBlocked(result.msg);
    }

    return result;
}

export function save_report(turn: Turn | UndeadTotal | null, lane: LaneId): Promise<void> {
    const report_key = lane_key(REPORT_STORAGE, lane);
    const undead_key = lane_key(UNDEAD_STORAGE, lane);
    const task = report_queue.then(async () => {
        if (!turn) {
            await chrome.storage.local.set({ [report_key]: [], [undead_key]: [] });
            return;
        }

        if ("tries" in turn) {
            const stored = await chrome.storage.local.get(undead_key);
            const list = read_undead(stored[undead_key]);
            list.push(turn);
            await chrome.storage.local.set({ [undead_key]: read_undead(list) });
            return;
        }

        const stored = await chrome.storage.local.get(report_key);
        const list = read_report(stored[report_key]);

        await chrome.storage.local.set({
            [report_key]: add_report(list, turn)
        });
    });

    report_queue = task.catch(() => undefined);
    return task;
}
