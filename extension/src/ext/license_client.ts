import {
    TRIAL_TURNS,
    device_code,
    expiry_end,
    fmt_expiry,
    is_blocked,
    is_licensed,
    is_record,
    is_server_url,
    license_state,
    parse_key,
    read_license,
    trusted_now,
    valid_integer
} from "./license.ts";

import type {
    AppId,
    LicenseData,
    LicenseInfo,
    LicenseState,
    LicenseView
} from "./license.ts";

const ROOT = "https://raw.githubusercontent.com/devdooooo/test/turnhunt/license/";

export const DEFAULT_URLS = Object.freeze({
    server: `${ROOT}server.txt`,
    blocklist: `${ROOT}blocklist.txt`,
    logserver: `${ROOT}logserver.txt`
});

export const LICENSE_STORAGE_KEY = "turnhunt_license";

export function license_key(app: AppId): string {
    return `${app}_license`;
}

const URL_INTERVAL = 6 * 3600000;
const BLOCK_INTERVAL = 12 * 3600000;

export type ClientUrls = Partial<Record<keyof typeof DEFAULT_URLS, string>>;

export type ClientFetch = (
    url: string,
    init?: RequestInit
) => Promise<Response>;

export interface LicenseStorage {
    get(key: string): Promise<Record<string, unknown>>;
    set(values: Record<string, unknown>): Promise<void>;
}

export interface LicenseOptions {
    storage: LicenseStorage;
    fetch: ClientFetch;
    now(): number;
    version: string | number;
    app?: AppId;
    urls?: ClientUrls;
    uuid?(): string;
    public_key?: CryptoKey;
    admin_clock_slack_ms?: number;
}

interface ServerResult {
    ok: boolean;
    blocked: boolean;
    expiry: string;
    trialLeft: number;
    admin: boolean;
    now: number;
}

function server_result(raw: unknown): ServerResult | null {
    if (!is_record(raw)
        || typeof raw.ok !== "boolean"
        || typeof raw.blocked !== "boolean"
        || typeof raw.admin !== "boolean"
        || typeof raw.expiry !== "string"
        || (raw.expiry !== "" && !expiry_end(raw.expiry))
        || !valid_integer(raw.trialLeft, 0, TRIAL_TURNS)
        || !valid_integer(raw.now, 1, 8640000000000000)
        || (raw.blocked && (raw.ok || raw.admin))) {
        return null;
    }

    return {
        ok: raw.ok,
        blocked: raw.blocked,
        expiry: raw.expiry,
        trialLeft: raw.trialLeft,
        admin: raw.admin,
        now: raw.now
    };
}

export async function fetch_server_url(
    fetch_fn: ClientFetch,
    file: string
): Promise<string | null> {
    try {
        const response = await fetch_fn(file, {
            cache: "no-store",
            credentials: "omit",
            signal: AbortSignal.timeout(16000)
        });

        if (response.status !== 200) {
            return null;
        }

        const lines = (await response.text()).split(/\r?\n/);

        for (const line of lines) {
            const url = line.trim();

            if (is_server_url(url)) {
                return url;
            }
        }

        return "";
    } catch {
        return null;
    }
}

export async function post_json(
    fetch_fn: ClientFetch,
    url: string,
    body: object,
    timeout_ms = 75000
): Promise<unknown> {
    if (!is_server_url(url)) {
        throw new Error("서버 주소를 확인해 주세요");
    }

    const response = await fetch_fn(url, {
        method: "POST",
        redirect: "follow",
        credentials: "omit",
        cache: "no-store",
        headers: {
            "Content-Type": "text/plain;charset=utf-8"
        },
        body: JSON.stringify(body),
        signal: AbortSignal.timeout(timeout_ms)
    });

    const text = await response.text();

    if (response.status !== 200) {
        return { ok: false, msg: `서버 오류 ${response.status}` };
    }

    try {
        return JSON.parse(text) as unknown;
    } catch {
        return { ok: false, msg: `서버 오류 ${response.status}` };
    }
}

export class LicenseClient {
    private readonly options: LicenseOptions;
    readonly app: AppId;
    private readonly urls: Record<keyof typeof DEFAULT_URLS, string>;
    private data: LicenseData | null = null;
    private info: LicenseInfo | null = null;
    private queue: Promise<void> = Promise.resolve();

    constructor(options: LicenseOptions) {
        this.options = options;
        this.app = options.app ?? "turnhunt";
        this.urls = {
            server: options.urls?.server ?? DEFAULT_URLS.server,
            blocklist: options.urls?.blocklist ?? DEFAULT_URLS.blocklist,
            logserver: options.urls?.logserver ?? DEFAULT_URLS.logserver
        };
    }

    private enqueue<T>(work: () => Promise<T>): Promise<T> {
        const result = this.queue.then(work);

        // 앞 요청이 실패해도 다음 요청은 처리한다.
        this.queue = result.then(() => undefined, () => undefined);

        return result;
    }

    private view(): LicenseView {
        if (!this.data) {
            throw new Error("인증 정보를 먼저 불러와 주세요");
        }

        return {
            data: this.data,
            info: this.info,
            now: this.options.now(),
            admin_clock_slack_ms: this.options.admin_clock_slack_ms ?? 0
        };
    }

    private async verify(code: string, key: string): Promise<LicenseInfo | null> {
        return this.options.public_key
            ? parse_key(code, key, { public_key: this.options.public_key })
            : parse_key(code, key);
    }

    private async save(next: LicenseData): Promise<void> {
        await this.options.storage.set({
            [license_key(this.app)]: { ...next }
        });

        this.data = next;
    }

    private async ensure_loaded(): Promise<LicenseData> {
        if (this.data) {
            return this.data;
        }

        const stored = await this.options.storage.get(license_key(this.app));
        const raw = stored[license_key(this.app)];
        const data = read_license(raw);

        if (!data.seed && !data.code) {
            // 기존 기록이 깨졌으면 새 기기를 자동 등록하지 않는다.
            if (raw !== undefined) {
                throw new Error("저장된 기기코드를 확인할 수 없어요. 관리자에게 문의해 주세요");
            }

            data.seed = this.options.uuid
                ? this.options.uuid()
                : crypto.randomUUID();

            if (!read_license(data).seed) {
                throw new Error("기기 식별값을 만들지 못했어요");
            }
        }

        if (!data.code) {
            data.code = await device_code(data.seed, this.app);
        } else if (data.seed && await device_code(data.seed, this.app) !== data.code) {
            // 이미 시트에 등록됐을 수 있는 코드를 우선한다.
            data.seed = "";
        }

        const info = data.key
            ? await this.verify(data.code, data.key)
            : null;

        // 저장이 끝나기 전에는 이 코드로 서버를 부르지 않는다.
        await this.save(data);
        this.info = info;

        return data;
    }

    load(): Promise<LicenseState> {
        return this.enqueue(async () => {
            await this.ensure_loaded();
            return this.state();
        });
    }

    state(): LicenseState {
        return license_state(this.view());
    }

    server_url(): string {
        return this.data?.server_url ?? "";
    }

    private async refresh_url(): Promise<void> {
        const d = this.data!;
        const age = this.options.now() - d.url_at;

        if (d.server_url && age >= 0 && age < URL_INTERVAL) {
            return;
        }

        const url = await fetch_server_url(
            this.options.fetch,
            this.urls.server
        );

        // 통신 실패나 잘못된 주소 때문에 기존 서버 인증을 풀지 않는다.
        if (!url) {
            return;
        }

        await this.save({
            ...d,
            server_url: url,
            url_at: this.options.now()
        });
    }

    private async server_call(op: "check" | "turn"): Promise<boolean> {
        const d = this.data!;

        if (!is_server_url(d.server_url)) {
            return false;
        }

        const url = new URL(d.server_url);

        url.searchParams.set("op", op);
        url.searchParams.set("code", d.code);
        url.searchParams.set("v", String(this.options.version));
        url.searchParams.set("app", this.app);

        let result: ServerResult | null;

        try {
            const response = await this.options.fetch(url.toString(), {
                redirect: "follow",
                credentials: "omit",
                cache: "no-store",
                signal: AbortSignal.timeout(25000)
            });

            if (response.status !== 200) {
                return false;
            }

            result = server_result(await response.json());
        } catch {
            return false;
        }

        if (!result) {
            return false;
        }

        // ok가 false여도 차단 또는 체험 종료를 알리는 정상 응답이다.
        await this.save({
            ...d,
            blocked: result.blocked,
            s_ok: result.ok,
            s_expiry: result.expiry,
            s_trial_left: result.trialLeft,
            s_admin: result.admin,
            s_at: this.options.now(),
            srv_time: Math.max(d.srv_time, result.now)
        });

        return true;
    }

    private async check_blocklist(force: boolean): Promise<boolean> {
        const d = this.data!;
        const now = this.options.now();
        const age = now - d.last_check;

        if (!force && d.last_check > 0
            && age >= 0 && age < BLOCK_INTERVAL) {
            return true;
        }

        let next: LicenseData;
        let success: boolean;

        try {
            const response = await this.options.fetch(this.urls.blocklist, {
                cache: "no-store",
                credentials: "omit",
                signal: AbortSignal.timeout(16000)
            });

            const date = Date.parse(response.headers.get("Date") ?? "");

            next = {
                ...d,
                last_check: now,
                srv_time: valid_integer(date, 1)
                    ? Math.max(date, d.srv_time)
                    : d.srv_time
            };

            success = response.status === 200;

            if (success) {
                const lines = (await response.text()).split(/\r?\n/);

                next.blocked = lines.some(
                    (line) => line.trim().toUpperCase() === d.code
                );
            }
        } catch {
            return false;
        }

        await this.save(next);

        return success;
    }

    check(force = false): Promise<boolean> {
        return this.enqueue(async () => {
            await this.ensure_loaded();
            await this.refresh_url();

            return this.data!.server_url
                ? this.server_call("check")
                : this.check_blocklist(force);
        });
    }

    turn(): Promise<boolean> {
        return this.enqueue(async () => {
            await this.ensure_loaded();
            await this.refresh_url();

            if (this.data!.server_url) {
                // 서버가 이미 셌을 수 있어 실패한 턴을 다시 보내지 않는다.
                return this.server_call("turn");
            }

            if (!is_licensed(this.view())) {
                const d = this.data!;

                await this.save({
                    ...d,
                    trial: Math.min(Number.MAX_SAFE_INTEGER, d.trial + 1)
                });
            }

            return true;
        });
    }

    register(key: string): Promise<string | null> {
        return this.enqueue(async () => {
            const d = await this.ensure_loaded();
            const info = await this.verify(d.code, key);

            if (!info) {
                return "인증키가 맞지 않아요 (다른 기기 코드이거나 잘못 복사됨)";
            }

            const view = this.view();

            if (expiry_end(info.expiry) <= trusted_now(view)) {
                return `이미 만료된 인증키예요 (${fmt_expiry(info.expiry)})`;
            }

            if (is_blocked(view)) {
                return "이 기기는 사용이 중지됐어요. 관리자에게 문의해 주세요";
            }

            await this.save({ ...d, key: key.trim() });
            this.info = info;

            return null;
        });
    }
}
