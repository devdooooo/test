export const TRIAL_TURNS = 10;
export const GRACE_MS = 24 * 3600000;

const DAY_MS = 86400000;
const ABC = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
const PUB = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE6GPzJoMqbrBsRzU8/F0akTM8qDLYluTBvnlPSsusvjrj49yHwbZVOHMhoiru92P6q+MNlHvhdeIU1S9NS2jhXw==";

export interface LicenseData {
    seed: string;
    code: string;
    key: string;
    trial: number;
    blocked: boolean;
    server_url: string;
    url_at: number;
    last_check: number;
    srv_time: number;
    s_at: number;
    s_ok: boolean;
    s_expiry: string;
    s_trial_left: number;
    s_admin: boolean;
}

export interface LicenseInfo {
    code: string;
    expiry: string;
}

export interface LicenseView {
    data: Readonly<LicenseData>;
    info: LicenseInfo | null;
    now: number;
    admin_clock_slack_ms?: number;
}

export interface LicenseState {
    code: string;
    blocked: boolean;
    licensed: boolean;
    admin: boolean;
    trial_left: number;
    days_left: number;
    expiry: string | null;
    can_run: boolean;
    status_text: string;
}

export function is_record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

export function is_device_code(value: unknown): value is string {
    return typeof value === "string"
        && /^DUDU-[A-HJ-NP-Z2-9]{4}-[A-HJ-NP-Z2-9]{4}$/.test(value);
}

declare const __DUDU_TEST_ORIGIN__: string;

export function is_server_url(value: unknown): value is string {
    // 일반 빌드와 직접 실행하는 단위 시험에서는 기존 주소 검사만 쓴다.
    if (typeof __DUDU_TEST_ORIGIN__ !== "undefined"
        && __DUDU_TEST_ORIGIN__ !== "") {
        if (typeof value !== "string" || /[\s\\]/.test(value)) {
            return false;
        }

        try {
            const url = new URL(value);

            return url.origin === __DUDU_TEST_ORIGIN__
                && !url.username && !url.password && !url.hash;
        } catch {
            return false;
        }
    }

    if (typeof value !== "string"
        || !value.startsWith("https://script.google.com/")
        || /[\s\\]/.test(value)) {
        return false;
    }

    try {
        const url = new URL(value);

        return url.origin === "https://script.google.com"
            && !url.username && !url.password && !url.hash;
    } catch {
        return false;
    }
}

export function valid_integer(
    value: unknown,
    min = 0,
    max = Number.MAX_SAFE_INTEGER
): value is number {
    return typeof value === "number"
        && Number.isSafeInteger(value)
        && value >= min && value <= max;
}

export function expiry_end(expiry: string): number {
    if (!/^\d{8}$/.test(expiry)) {
        return 0;
    }

    const year = Number(expiry.slice(0, 4));
    const month = Number(expiry.slice(4, 6));
    const day = Number(expiry.slice(6, 8));

    if (year < 1000 || month < 1 || month > 12 || day < 1) {
        return 0;
    }

    const date = new Date(Date.UTC(year, month - 1, day));

    if (date.getUTCFullYear() !== year
        || date.getUTCMonth() !== month - 1
        || date.getUTCDate() !== day) {
        return 0;
    }

    // 한국 시간으로 만료일 다음 날 0시
    return date.getTime() + DAY_MS - 9 * 3600000;
}

export function fmt_expiry(expiry: string): string {
    return expiry.length === 8
        ? `${expiry.slice(0, 4)}.${expiry.slice(4, 6)}.${expiry.slice(6)}`
        : expiry;
}

export function read_license(raw: unknown): LicenseData {
    const r = is_record(raw) ? raw : {};
    const code = typeof r.code === "string"
        ? r.code.trim().toUpperCase()
        : "";

    const seed = typeof r.seed === "string"
        && /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(r.seed)
        ? r.seed
        : "";

    const server_url = is_server_url(r.server_url) ? r.server_url : "";

    const valid_server = server_url !== ""
        && valid_integer(r.s_at, 1)
        && typeof r.s_ok === "boolean"
        && typeof r.blocked === "boolean"
        && typeof r.s_admin === "boolean"
        && typeof r.s_expiry === "string"
        && (r.s_expiry === "" || expiry_end(r.s_expiry) !== 0)
        && valid_integer(r.s_trial_left, 0, TRIAL_TURNS)
        && valid_integer(r.srv_time, 1);

    return {
        seed,
        code: is_device_code(code) ? code : "",
        key: typeof r.key === "string" ? r.key : "",
        trial: valid_integer(r.trial) ? r.trial : 0,
        blocked: r.blocked === true,
        server_url,
        url_at: server_url && valid_integer(r.url_at) ? r.url_at : 0,
        last_check: valid_integer(r.last_check) ? r.last_check : 0,
        srv_time: valid_integer(r.srv_time) ? r.srv_time : 0,
        s_at: valid_server && valid_integer(r.s_at) ? r.s_at : 0,
        s_ok: valid_server && r.s_ok === true,
        s_expiry: valid_server && typeof r.s_expiry === "string"
            ? r.s_expiry : "",
        s_trial_left: valid_server && valid_integer(r.s_trial_left)
            ? r.s_trial_left : TRIAL_TURNS,
        s_admin: valid_server && r.s_admin === true
    };
}

// 프로그램마다 기기코드가 다르다.
export type AppId = "turnhunt" | "elfats";

export async function device_code(
    seed: string,
    app: AppId = "turnhunt"
): Promise<string> {
    const input = new TextEncoder().encode(`dudu-${app}-pc:${seed}`);
    const digest = new Uint8Array(
        await crypto.subtle.digest("SHA-256", input)
    );

    // 40비트를 한꺼번에 비트 연산하면 상위 8비트가 잘린다.
    let bits = 0;
    let count = 0;
    let result = "";

    for (const byte of digest.slice(0, 5)) {
        bits = (bits << 8) | byte;
        count += 8;

        while (count >= 5) {
            count -= 5;
            result += ABC.charAt((bits >>> count) & 31);
        }

        bits &= (1 << count) - 1;
    }

    return `DUDU-${result.slice(0, 4)}-${result.slice(4)}`;
}

function decode_base64(value: string) {
    const normalized = value.replace(/-/g, "+").replace(/_/g, "/");
    const raw = atob(normalized);
    const bytes = new Uint8Array(raw.length);

    for (let i = 0; i < raw.length; i++) {
        bytes[i] = raw.charCodeAt(i);
    }

    return bytes;
}

let public_key: Promise<CryptoKey> | undefined;

function verification_key(): Promise<CryptoKey> {
    public_key ??= crypto.subtle.importKey(
        "spki",
        decode_base64(PUB),
        { name: "ECDSA", namedCurve: "P-256" },
        false,
        ["verify"]
    );

    return public_key;
}

export async function parse_key(
    code: string,
    key: string,
    options: { public_key?: CryptoKey } = {}
): Promise<LicenseInfo | null> {
    try {
        const clean = key.trim().replace(/\s/g, "");
        const parts = clean.split(".");

        if (parts.length !== 2 || !is_device_code(code)
            || !parts.every((part) => /^[A-Za-z0-9_-]+={0,2}$/.test(part))) {
            return null;
        }

        const payload = decode_base64(parts[0]!);
        const signature = decode_base64(parts[1]!);

        if (signature.length !== 64) {
            return null;
        }

        const pub = options.public_key ?? await verification_key();
        const verified = await crypto.subtle.verify(
            { name: "ECDSA", hash: "SHA-256" },
            pub,
            signature,
            payload
        );

        if (!verified) {
            return null;
        }

        const fields = new TextDecoder("utf-8", { fatal: true })
            .decode(payload).split(";");

        if (fields.length !== 3 || fields[0] !== "v1"
            || fields[1] !== code || !expiry_end(fields[2]!)) {
            return null;
        }

        return { code, expiry: fields[2]! };
    } catch {
        return null;
    }
}

export function trusted_now(view: LicenseView): number {
    return Math.max(view.now, view.data.srv_time);
}

function server_fresh(view: LicenseView): boolean {
    const d = view.data;

    return d.s_at > 0 && view.now - d.s_at < GRACE_MS;
}

export function is_blocked(view: LicenseView): boolean {
    return view.data.blocked;
}

export function best_expiry(view: LicenseView): string | null {
    const d = view.data;
    const now = trusted_now(view);
    let best: string | null = null;

    if (d.server_url && server_fresh(view)
        && expiry_end(d.s_expiry) > now) {
        best = d.s_expiry;
    }

    if (view.info && view.info.code === d.code
        && expiry_end(view.info.expiry) > now
        && (!best || view.info.expiry > best)) {
        best = view.info.expiry;
    }

    return best;
}

export function is_licensed(view: LicenseView): boolean {
    return !is_blocked(view) && best_expiry(view) !== null;
}

export function trial_left(view: LicenseView): number {
    const d = view.data;

    return Math.max(0, d.server_url
        ? d.s_trial_left
        : TRIAL_TURNS - d.trial);
}

export function days_left(view: LicenseView): number {
    const expiry = best_expiry(view);

    return expiry
        ? Math.max(0, Math.floor(
            (expiry_end(expiry) - trusted_now(view)) / DAY_MS
        ))
        : 0;
}

export function is_admin(view: LicenseView): boolean {
    const d = view.data;
    const age = view.now - d.s_at;
    const slack = view.admin_clock_slack_ms ?? 0;

    return !!d.server_url && d.s_admin && !is_blocked(view)
        && d.s_at > 0 && age >= -slack && age < GRACE_MS;
}

export function can_run(view: LicenseView): boolean {
    if (is_blocked(view)) {
        return false;
    }

    if (is_licensed(view)) {
        return true;
    }

    if (view.data.server_url && !server_fresh(view)) {
        return false;
    }

    return trial_left(view) > 0;
}

export function status_text(view: LicenseView): string {
    if (is_blocked(view)) {
        return "⛔ 사용 중지된 기기예요. 관리자에게 문의해 주세요";
    }

    if (is_licensed(view)) {
        return `✓ 인증됨 · ${fmt_expiry(best_expiry(view)!)}까지 (${days_left(view)}일 남음)`;
    }

    if (view.data.server_url && !server_fresh(view)) {
        return "📡 인터넷을 연결하고 인증을 확인해 주세요";
    }

    if (view.info?.code === view.data.code) {
        return `⌛ 인증 만료 (${fmt_expiry(view.info.expiry)})`;
    }

    if (trial_left(view) > 0) {
        return `체험 중 · ${trial_left(view)}턴 남음 (전체 ${TRIAL_TURNS}턴)`;
    }

    return `체험 ${TRIAL_TURNS}턴이 끝났어요. 인증이 필요해요`;
}

export function license_state(view: LicenseView): LicenseState {
    return {
        code: view.data.code,
        blocked: is_blocked(view),
        licensed: is_licensed(view),
        admin: is_admin(view),
        trial_left: trial_left(view),
        days_left: days_left(view),
        expiry: best_expiry(view),
        can_run: can_run(view),
        status_text: status_text(view)
    };
}
