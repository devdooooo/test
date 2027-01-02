// ATS 매니저의 공격·디버프 기록. 폰 앱의 공격 리포트와 같은 기준으로 센다.

export const ATTACK_STORAGE = "attack_report";

const KEEP_MS = 30 * 86_400_000;
const GROUP_MS = 60_000;
const HOUR_MS = 3_600_000;
const MAX_ROWS = 5000;

export interface Attack {
    at: number;
    why: string;
    before: number;
    hp: number;
    home: boolean;
    place: string;
    pc: boolean;
    /** 소울로 깎인 HP를 공격으로 잘못 본 텔레포트 */
    soul: boolean;
}

export const DEBUFF_STEPS = ["tele", "remove", "home", "stuck", "gone"] as const;
export type DebuffStep = typeof DEBUFF_STEPS[number];

export interface DebuffHit {
    at: number;
    names: string[];
    place: string;
    pc: boolean;
    did: DebuffStep[];
}

export interface AttackBook {
    attacks: Attack[];
    debuffs: DebuffHit[];
    /** 정각 시각마다 사냥한 시간(ms) */
    hours: Record<string, number>;
}

export type AttackEvent =
    | { kind: "attack"; row: Attack }
    | { kind: "debuff"; row: DebuffHit }
    | { kind: "time"; from: number; to: number };

export interface AttackCount {
    groups: number;
    tele: number;
    home: number;
    low: number | null;
}

export interface AttackSummary {
    log: Attack[];
    debuffs: DebuffHit[];
    total: AttackCount;
    souls: number;
    hours: { hour: number; count: AttackCount; debuffs: number }[];
    places: { place: string; count: AttackCount }[];
    debuff_counts: { name: string; count: number }[];
    peak: number | null;
}

export function debuff_action(hit: DebuffHit): string {
    return [
        hit.did.includes("tele") && "텔레포트",
        hit.did.includes("remove") && "리무브",
        hit.did.includes("home") && "귀환"
    ].filter(Boolean).join(" → ");
}

export function debuff_result(hit: DebuffHit): string {
    if (hit.did.includes("gone")) {
        return hit.did.includes("home") ? "마을에서 풀림" : "풀림";
    }

    return hit.did.includes("stuck") ? "안 풀림" : "결과 모름";
}

function record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function time(value: unknown): value is number {
    return typeof value === "number" && Number.isSafeInteger(value) && value > 0;
}

function text(value: unknown, max = 40): value is string {
    return typeof value === "string" && value.length > 0 && value.length <= max;
}

function pct(value: unknown): value is number {
    return typeof value === "number" && Number.isInteger(value) && value >= 0 && value <= 100;
}

function read_attack(v: unknown): Attack | null {
    return record(v) && time(v.at) && text(v.why) && pct(v.before) && pct(v.hp)
        && typeof v.home === "boolean" && text(v.place) && typeof v.pc === "boolean"
        ? { at: v.at, why: v.why, before: v.before, hp: v.hp, home: v.home,
            place: v.place, pc: v.pc, soul: v.soul === true }
        : null;
}

function read_debuff(v: unknown): DebuffHit | null {
    if (!record(v) || !time(v.at) || !text(v.place) || typeof v.pc !== "boolean"
        || !Array.isArray(v.names) || !v.names.length || v.names.length > 8
        || !v.names.every((name) => text(name)) || !Array.isArray(v.did)) {
        return null;
    }

    const did = v.did;
    return { at: v.at, names: v.names, place: v.place, pc: v.pc,
        did: DEBUFF_STEPS.filter((step) => did.includes(step)) };
}

// 손상된 줄은 버리고 나머지를 살린다.
export function read_attacks(raw: unknown): AttackBook {
    const book: AttackBook = { attacks: [], debuffs: [], hours: {} };

    if (!record(raw)) {
        return book;
    }

    for (const row of Array.isArray(raw.attacks) ? raw.attacks : []) {
        const item = read_attack(row);
        if (item) book.attacks.push(item);
    }

    for (const row of Array.isArray(raw.debuffs) ? raw.debuffs : []) {
        const item = read_debuff(row);
        if (item) book.debuffs.push(item);
    }

    if (record(raw.hours)) {
        for (const [at, ms] of Object.entries(raw.hours)) {
            if (time(Number(at)) && typeof ms === "number" && ms > 0 && ms <= HOUR_MS) {
                book.hours[at] = ms;
            }
        }
    }

    return book;
}

export function add_attack(raw: unknown, event: AttackEvent, now: number): AttackBook {
    const book = read_attacks(raw);

    if (event.kind === "attack") {
        book.attacks.push(event.row);
    } else if (event.kind === "debuff") {
        // 같은 건은 처리하면서 계속 고쳐 쓴다.
        const index = book.debuffs.findIndex((row) => row.at === event.row.at);

        if (index >= 0) {
            book.debuffs[index] = event.row;
        } else {
            book.debuffs.push(event.row);
        }
    } else {
        for (let at = event.from; at < event.to;) {
            const hour = at - at % HOUR_MS;
            const next = Math.min(event.to, hour + HOUR_MS);
            book.hours[hour] = Math.min(HOUR_MS, (book.hours[hour] ?? 0) + next - at);
            at = next;
        }
    }

    const from = now - KEEP_MS;
    book.attacks = book.attacks.filter((row) => row.at >= from).slice(-MAX_ROWS);
    book.debuffs = book.debuffs.filter((row) => row.at >= from).slice(-MAX_ROWS);

    for (const at of Object.keys(book.hours)) {
        if (Number(at) < from) delete book.hours[at];
    }

    return book;
}

function hour_of(at: number): number {
    return new Date(at).getHours();
}

function count(rows: readonly { row: Attack; first: boolean }[]): AttackCount {
    return {
        groups: rows.filter((item) => item.first).length,
        tele: rows.filter((item) => !item.row.home).length,
        home: rows.filter((item) => item.row.home).length,
        low: rows.length ? Math.min(...rows.map((item) => item.row.hp)) : null
    };
}

export function attack_summary(raw: unknown, from: number): AttackSummary {
    const book = read_attacks(raw);
    const log = book.attacks.filter((row) => row.at >= from).sort((a, b) => a.at - b.at);
    const debuffs = book.debuffs.filter((row) => row.at >= from).sort((a, b) => b.at - a.at);
    const hits = log.filter((row) => !row.soul);
    // 1분 넘게 쉬었다가 다시 맞으면 새 공격으로 센다.
    const rows = hits.map((row, i) => ({
        row, first: i === 0 || row.at - hits[i - 1]!.at > GROUP_MS
    }));
    const spent = new Map<number, number>();

    for (const [at, ms] of Object.entries(book.hours)) {
        if (Number(at) + HOUR_MS > from) {
            const hour = hour_of(Number(at));
            spent.set(hour, (spent.get(hour) ?? 0) + ms);
        }
    }

    const names = new Map<string, number>();
    const debuff_hours = new Map<number, number>();

    for (const hit of debuffs) {
        const hour = hour_of(hit.at);
        debuff_hours.set(hour, (debuff_hours.get(hour) ?? 0) + hit.names.length);
        for (const name of hit.names) names.set(name, (names.get(name) ?? 0) + 1);
    }

    const used = new Set([...rows.map((item) => hour_of(item.row.at)), ...debuff_hours.keys()]);
    const hours = [...used].sort((a, b) => a - b).map((hour) => ({
        hour,
        count: count(rows.filter((item) => hour_of(item.row.at) === hour)),
        debuffs: debuff_hours.get(hour) ?? 0
    }));
    const place_name = (row: Attack) => row.place + (row.pc ? " · PC방" : "");
    const places = [...new Set(rows.map((item) => place_name(item.row)))].map((place) => ({
        place, count: count(rows.filter((item) => place_name(item.row) === place))
    }));
    let peak: number | null = null;
    let best = 0;

    // 10분 넘게 사냥한 시간대만 견준다.
    for (const { hour, count: n } of hours) {
        const ms = spent.get(hour) ?? 0;

        if (ms >= 600_000 && n.groups / ms > best) {
            best = n.groups / ms;
            peak = hour;
        }
    }

    return {
        log: [...log].reverse(), debuffs, total: count(rows),
        souls: log.length - hits.length, hours, places, peak,
        debuff_counts: [...names].map(([name, n]) => ({ name, count: n }))
    };
}
