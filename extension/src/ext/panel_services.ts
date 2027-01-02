import { ATTACK_STORAGE, add_attack } from "../core/attack_report.ts";
import type { AttackEvent } from "../core/attack_report.ts";
import { LicenseClient } from "./license_client.ts";
import type { ClientFetch, ClientUrls } from "./license_client.ts";
import type { AppId, LicenseState } from "./license.ts";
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
import type { LaneId } from "./lane_id.ts";
import { product_key } from "./lane_id.ts";
import type { Product } from "../core/turn_settings.ts";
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

// 인증은 프로그램마다 따로라서 턴사냥 키로 ATS 매니저를 쓸 수 없다.
function create_service(app: AppId) {
    const license = new LicenseClient({
        app,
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
        app,
        license,
        fetch: client_fetch,
        version
    });

    let loaded = false;
    let last_check = 0;
    let checking: Promise<boolean> | null = null;
    async function load_license(): Promise<LicenseState> {
        const state = await license.load();
        loaded = true;
        return state;
    }

    function current_license(): LicenseState | null {
        return loaded ? license.state() : null;
    }

    async function check_license(force = false): Promise<boolean> {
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

    function run_error(): string | null {
        const state = current_license();

        return state?.can_run
            ? null
            : state?.status_text || "인증 상태를 확인해 주세요";
    }

    async function profile_call(action: ProfileAction) {
        const result = await profiles.call(action.op, action.fields);

        if (!result.ok) {
            throw new InputBlocked(result.msg);
        }

        return result;
    }

    return {
        app,
        license,
        load_license,
        current_license,
        check_license,
        run_error,
        profile_call
    };
}

const services = {
    turn: create_service("turnhunt"),
    ats: create_service("elfats")
};

export function service(product: Product) {
    return services[product];
}

export const problem_client = new LogClient({
    fetch: client_fetch,
    urls
});

export class LicenseRequired extends InputBlocked {}

let report_queue: Promise<void> = Promise.resolve();

// 공격 기록은 ATS 매니저에만 있다.
export function save_attack(event: AttackEvent, lane: LaneId): Promise<void> {
    const key = product_key(ATTACK_STORAGE, "ats", lane);
    const task = report_queue.then(async () => {
        const stored = await chrome.storage.local.get(key);
        await chrome.storage.local.set({ [key]: add_attack(stored[key], event, Date.now()) });
    });

    report_queue = task.catch(() => undefined);
    return task;
}

export function save_report(
    turn: Turn | UndeadTotal | null,
    lane: LaneId,
    product: Product
): Promise<void> {
    const report_key = product_key(REPORT_STORAGE, product, lane);
    const undead_key = product_key(UNDEAD_STORAGE, product, lane);
    const task = report_queue.then(async () => {
        if (!turn) {
            await chrome.storage.local.set({
                [report_key]: [], [undead_key]: [],
                ...(product === "ats" ? { [product_key(ATTACK_STORAGE, "ats", lane)]: {} } : {})
            });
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
