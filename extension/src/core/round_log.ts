import type { Turn } from "./report.ts";
import { stop_why } from "./stop_why.ts";

// 원본 로그는 최근 50판만, 요약 로그는 이벤트마다 JSON 한 줄로 계속 보관한다.
export const RAW_STORAGE = "raw_rounds";
export const RAW_ROUNDS = 50;
export const RAW_LINES = 3000;
export const SUMMARY_PREFIX = "round_log:";

export interface RawRound {
    at: number;
    turn: number;
    lines: string[];
}

export function summary_key(at: number): string {
    const date = new Date(at);
    return `${SUMMARY_PREFIX}${date.getFullYear()}-${String(date.getMonth() + 1).padStart(2, "0")}`;
}

export function turn_line(at: number, version: string, turn: number, report: Turn | null): string {
    return JSON.stringify({
        t: at,
        v: version,
        kind: "turn",
        n: turn,
        place: report?.place ?? null,
        turnMs: report?.turn_ms ?? null,
        huntMs: report?.hunt_ms ?? null,
        gain: report?.gain ?? null,
        from: report?.from ?? null,
        to: report?.to ?? null
    });
}

export function rest_line(at: number, version: string, n: number, restMs: number, turnMs: number): string {
    return JSON.stringify({ t: at, v: version, kind: "rest", n, restMs, turnMs });
}

export function stop_line(
    at: number, version: string, turn: number, message: string, completed: boolean
): string {
    return JSON.stringify({
        t: at,
        v: version,
        kind: completed ? "done" : "stop",
        n: turn,
        why: completed ? "완료" : stop_why(message).title,
        msg: message
    });
}

export function add_raw(raw: unknown, round: RawRound): RawRound[] {
    const old = Array.isArray(raw) ? raw as RawRound[] : [];
    return [...old, { ...round, lines: round.lines.slice(-RAW_LINES) }].slice(-RAW_ROUNDS);
}

export function raw_text(raw: unknown): string {
    return (Array.isArray(raw) ? raw as RawRound[] : [])
        .map((round) => `===== ${round.turn}판 =====\n${round.lines.join("\n")}`)
        .join("\n\n");
}
