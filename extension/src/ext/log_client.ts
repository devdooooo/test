import { is_device_code, is_record } from "./license.ts";
import type { AppId } from "./license.ts";

import {
    DEFAULT_URLS,
    fetch_server_url,
    post_json
} from "./license_client.ts";

import type {
    ClientFetch,
    ClientUrls
} from "./license_client.ts";

export interface LogTextInput {
    app?: AppId;
    version: string;
    code: string;
    events: string | readonly string[];
    logs: string | readonly string[];
    stream: number | { fps?: number | null } | null;
    reading: string | Record<string, unknown> | null;
}

export interface LogOptions {
    fetch: ClientFetch;
    urls?: ClientUrls;
}

export interface LogResult {
    ok: boolean;
    msg: string;
}

const NOT_READY = "로그 서버가 아직 준비되지 않았어요";
const SENT = "보냈어요. 관리자가 확인할게요 (7일 보관)";
const FAILED = "보내기 실패 · 인터넷 연결을 확인해 주세요";

const READING_FIELDS = [
    "sequence",
    "hp",
    "mp",
    "hp_pct",
    "mp_pct",
    "zone",
    "place",
    "other_place",
    "town_combat",
    "level",
    "state",
    "status"
] as const;

function lines(value: string | readonly string[]): string {
    return typeof value === "string" ? value : value.join("\n");
}

function reading_text(reading: LogTextInput["reading"]): string {
    if (typeof reading === "string") {
        return reading.trim() || "없음";
    }

    if (!is_record(reading)) {
        return "없음";
    }

    // 판독 객체 전체를 직렬화하면 화면 데이터가 섞일 수 있다.
    const values: string[] = [];

    for (const field of READING_FIELDS) {
        const value = reading[field];

        if (typeof value === "boolean"
            || (typeof value === "number" && Number.isFinite(value))
            || (typeof value === "string" && value.length <= 100)) {
            values.push(`${field}=${String(value)}`);
        }
    }

    return values.join(" · ") || "없음";
}

export function build_log_text(input: LogTextInput): string {
    const events = lines(input.events);
    const logs = lines(input.logs).split(/\r?\n/).slice(-4000).join("\n");
    const fps = typeof input.stream === "number"
        ? input.stream
        : input.stream?.fps;

    const fps_text = typeof fps === "number"
        && Number.isFinite(fps) && fps >= 0
        ? `${fps} fps`
        : "미확인";

    const name = input.app === "elfats" ? "두두 PC ATS 매니저" : "두두 턴사냥 PC";
    let text = `${name} 최근 기록 · v${input.version} · ${input.code}\n`;

    if (events.trim()) {
        text += `\n===== 활동 기록 =====\n${events}\n`;
    }

    text += `\n===== 디버그 로그 (최근) =====\n${logs}`;
    text += "\n\n===== PC 상태 =====";
    text += `\n확장 버전: ${input.version}`;
    text += `\n스트리밍: ${fps_text}`;
    text += `\n최근 판독: ${reading_text(input.reading)}`;

    return text;
}

export class LogClient {
    private readonly options: LogOptions;

    constructor(options: LogOptions) {
        this.options = options;
    }

    async send(note: string, input: LogTextInput): Promise<LogResult> {
        const url = await fetch_server_url(
            this.options.fetch,
            this.options.urls?.logserver ?? DEFAULT_URLS.logserver
        );

        if (!url) {
            return { ok: false, msg: NOT_READY };
        }

        if (!is_device_code(input.code)) {
            return { ok: false, msg: FAILED };
        }

        try {
            const raw = await post_json(this.options.fetch, url, {
                app: input.app ?? "turnhunt",
                v: input.version,
                code: input.code,
                note: note.slice(0, 500),
                log: build_log_text(input).slice(-390000)
            }, 45000);

            if (is_record(raw)
                && raw.ok === true
                && typeof raw.id === "string" && raw.id.length > 0
                && typeof raw.type === "string"
                && raw.images === 0
                && typeof raw.why === "string") {
                return { ok: true, msg: SENT };
            }
        } catch {
            return { ok: false, msg: FAILED };
        }

        return { ok: false, msg: FAILED };
    }
}
