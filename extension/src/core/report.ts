import type { Product } from "./turn_settings.ts";

export const REPORT_STORAGE = "turn_report";
export const UNDEAD_STORAGE = "undead_report";
// 한 판씩 자세히 남기는 개수. 더 오래된 판은 사냥터별 하루 합계로 줄인다.
export const REPORT_MAX = 500;

export interface Exp {
    level: number | null;
    pct: number;
}

interface HourData {
    count: number;
    gain: number;
    hunt: number;
    rest: number;
    corrected: number;
}

interface Loot {
    nalppa?: number;
    mamul?: number;
}

export function loot_text(row: Loot): string {
    return "날빠 " + (row.nalppa ?? 0) + " · 마물 " + (row.mamul ?? 0);
}

export interface Turn extends Loot {
    /** 사냥 중 임시 합계를 판 종료 때 교체한다. */
    pickup_id?: number;
    pickup_only?: true;
    rest_cut?: true;
    /** 하루 합계의 시간당 계산용 값. 실제 회복 시간은 rest_ms에 보존한다. */
    hourly?: HourData;
    place?: string;
    /** 하루 합계에서 첫 판의 종료 시각 */
    first_end?: number;
    end: number;
    turn_ms: number;
    rest_ms?: number;
    hunt_ms: number;
    gain: number;
    from?: Exp | null;
    to?: Exp | null;
    /** 하루 합계로 줄인 줄에만 있다. 합친 판 수 */
    count?: number;
}

/** 아직 끝나지 않은 판. 기록에 저장하지 않고 화면에만 보여 준다. */
export interface LiveTurn extends Loot {
    phase: "ready" | "hunt" | "back" | "rest";
    place: string | null;
    hunt_ms: number;
    rest_ms: number;
    gain: number | null;
    hit: number;
    miss: number;
}

export interface ReportTotals extends Loot {
    modern: boolean;
    hourly: HourData;
    count: number;
    gain: number;
    turn_ms: number;
    rest_ms?: number;
    hunt_ms: number;
    average_gain: number;
    average_turn_ms: number;
    average_hunt_ms: number;
    per_hour: number;
    hunt_per_hour: number;
    from: Exp | null;
    to: Exp | null;
}

export interface ReportDay extends ReportTotals {
    start: number;
}

export interface ReportGroups {
    last: Turn | null;
    base: ReportTotals;
    base_name: "오늘" | "7일";
    today: ReportTotals;
    week: ReportTotals;
    days: ReportDay[];
}

function is_record(value: unknown): value is Record<string, unknown> {
    return typeof value === "object" && value !== null && !Array.isArray(value);
}

function valid_ms(value: unknown): value is number {
    return typeof value === "number"
        && Number.isSafeInteger(value)
        && value >= 0;
}

function valid_pct(value: unknown): value is number {
    return typeof value === "number"
        && Number.isFinite(value)
        && value >= 0
        && value <= 100;
}

function read_exp(raw: unknown): Exp | null {
    if (!is_record(raw) || !valid_pct(raw.pct)) {
        return null;
    }

    const level = raw.level;

    if (level !== null && level !== undefined
        && (typeof level !== "number"
            || !Number.isSafeInteger(level)
            || level < 0 || level > 200)) {
        return null;
    }

    return {
        level: level ?? null,
        pct: raw.pct
    };
}

function read_turn(raw: unknown): Turn | null {
    if (!is_record(raw)) {
        return null;
    }

    // 폰 기록의 필드 이름도 읽을 수 있게 한다.
    const turn_ms = raw.turn_ms === undefined ? raw.turnMs : raw.turn_ms;
    const hunt_ms = raw.hunt_ms === undefined ? raw.huntMs : raw.hunt_ms;

    if (!valid_ms(raw.end) || raw.end > 8_640_000_000_000_000
        || !valid_ms(turn_ms) || !valid_ms(hunt_ms)
        || typeof raw.gain !== "number" || !Number.isFinite(raw.gain)
        || raw.gain < 0) {
        return null;
    }

    const from_raw = raw.from === undefined && raw.exp0 !== undefined
        ? { level: raw.lv0, pct: raw.exp0 }
        : raw.from;

    const to_raw = raw.to === undefined && raw.exp1 !== undefined
        ? { level: raw.lv1, pct: raw.exp1 }
        : raw.to;

    const from = read_exp(from_raw);
    const to = read_exp(to_raw);

    if ((from_raw != null && from === null)
        || (to_raw != null && to === null)) {
        return null;
    }

    return {
        end: raw.end,
        ...(valid_ms(raw.nalppa) ? { nalppa: raw.nalppa } : {}),
        ...(valid_ms(raw.mamul) ? { mamul: raw.mamul } : {}),
        ...(raw.pickup_only === true ? { pickup_only: true as const,
            ...(valid_ms(raw.pickup_id) ? { pickup_id: raw.pickup_id } : {}) } : {}),
        ...(typeof raw.place === "string" && raw.place.length <= 40 && raw.place.trim()
            ? { place: raw.place.trim() } : {}),
        ...(valid_ms(raw.count) && raw.count > 0 && valid_ms(raw.first_end)
            && raw.first_end <= raw.end && day_start(raw.first_end) === day_start(raw.end)
            ? { first_end: raw.first_end } : {}),
        turn_ms,
        ...(valid_ms(raw.rest_ms) && raw.rest_ms <= turn_ms ? {
            rest_ms: raw.rest_ms,
            ...(raw.rest_cut === true ? { rest_cut: true as const } : {}),
            ...(valid_ms(raw.count) && raw.count > 0 && valid_hour(raw.hourly, raw.count)
                ? { hourly: raw.hourly } : {})
        } : {}),
        hunt_ms,
        gain: raw.gain,
        from,
        to,
        ...(valid_ms(raw.count) && raw.count > 0 ? { count: raw.count } : {})
    };
}

// 최근 REPORT_MAX개는 그대로 두고, 나머지는 같은 날끼리 합친다.
// 일간·주간 합계는 줄이기 전과 같다.
function compact<T extends { end: number }>(
    list: T[],
    rolled: (row: T) => boolean,
    key: (row: T) => string,
    merge: (a: T, b: T) => T,
    mark: (row: T) => T
): T[] {
    const extra = list.filter((row) => !rolled(row)).length - REPORT_MAX;

    if (extra <= 0) {
        return list;
    }

    const days = new Map<string, T>();
    const recent: T[] = [];
    let left = extra;

    for (const row of list) {
        if (!rolled(row) && left <= 0) {
            recent.push(row);
            continue;
        }

        if (!rolled(row)) {
            left -= 1;
        }

        const id = key(row);
        const old = days.get(id);
        const next = rolled(row) ? row : mark(row);
        days.set(id, old ? merge(old, next) : next);
    }

    return [...days.values(), ...recent].sort((a, b) => a.end - b.end);
}

function valid_hour(value: unknown, count: number): value is HourData {
    if (!value || typeof value !== "object") return false;
    const h = value as HourData;
    return valid_ms(h.count) && h.count <= count && valid_ms(h.corrected)
        && h.corrected <= h.count && valid_ms(h.hunt) && Number.isFinite(h.rest)
        && h.rest >= 0 && Number.isFinite(h.gain);
}

function empty_hour(): HourData {
    return { count: 0, gain: 0, hunt: 0, rest: 0, corrected: 0 };
}

function add_hour(a: HourData, b: HourData): HourData {
    return { count: a.count + b.count, gain: a.gain + b.gain, hunt: a.hunt + b.hunt,
        rest: a.rest + b.rest, corrected: a.corrected + b.corrected };
}

// 기간을 자르기 전에 사냥터별 상세 기록으로 한 번만 기준을 만든다.
function recovery_model(list: readonly Turn[]) {
    const samples = new Map<string | undefined, number[]>();
    for (const row of list) {
        if (row.count || row.rest_cut || row.rest_ms === undefined) continue;
        const values = samples.get(row.place) ?? [];
        values.push(row.rest_ms);
        samples.set(row.place, values);
    }
    const rules = new Map<string | undefined, { normal: number; unusual: (ms: number) => boolean }>();
    const mean = (values: number[]) => values.reduce((sum, v) => sum + v, 0) / values.length;
    for (const [place, values] of samples) {
        const m = mean(values);
        const sd = Math.sqrt(mean(values.map(v => (v - m) ** 2)));
        const unusual = (ms: number) => values.length >= 10 && sd > 0 && Math.abs(ms - m) > 2 * sd;
        rules.set(place, { normal: mean(values.filter(v => !unusual(v))), unusual });
    }
    return (row: Turn): HourData => {
        if (row.hourly) return row.hourly;
        if (row.rest_ms === undefined) return empty_hour();
        const rule = rules.get(row.place);
        const adjust = !row.count && (row.rest_cut || rule?.unusual(row.rest_ms));
        if (adjust && !rule) return empty_hour();
        return { count: row.count ?? 1, gain: row.gain, hunt: row.hunt_ms,
            rest: adjust && rule ? rule.normal : row.rest_ms, corrected: adjust ? 1 : 0 };
    };
}

export function read_report(raw: unknown): Turn[] {
    if (!Array.isArray(raw)) {
        return [];
    }

    const list: Turn[] = [];

    for (const entry of raw) {
        const turn = read_turn(entry);

        if (turn !== null) {
            list.push(turn);
        }
    }

    if (list.length <= REPORT_MAX) return list.sort((a, b) => a.end - b.end);
    const hour = recovery_model(list);
    return compact(
        list.sort((a, b) => a.end - b.end),
        (row) => row.count !== undefined,
        (row) => day_start(row.end) + ":" + !!row.pickup_only + ":" + (row.rest_ms !== undefined) + ":" + (row.place ?? ""),
        (a, b) => ({
            ...a,
            ...(a.rest_ms !== undefined && b.rest_ms !== undefined
                ? { rest_ms: a.rest_ms + b.rest_ms, hourly: add_hour(hour(a), hour(b)) } : {}),
            first_end: Math.min(first_time(a), first_time(b)),
            end: b.end,
            turn_ms: a.turn_ms + b.turn_ms,
            hunt_ms: a.hunt_ms + b.hunt_ms,
            nalppa: (a.nalppa ?? 0) + (b.nalppa ?? 0),
            mamul: (a.mamul ?? 0) + (b.mamul ?? 0),
            gain: a.gain + b.gain,
            from: (first_time(a) <= first_time(b) ? a : b).from ?? null,
            to: b.to ?? null,
            count: (a.count ?? 1) + (b.count ?? 1)
        }),
        (row) => {
            const { rest_cut, ...data } = row;
            return { ...data, first_end: row.end, count: 1,
                ...(row.rest_ms !== undefined ? { hourly: hour(row) } : {}) };
        }
    );
}

export function add_report(
    list: readonly Turn[],
    turn: Turn
): Turn[] {
    const prior = turn.pickup_id === undefined ? list
        : list.filter(row => !row.pickup_only || row.pickup_id !== turn.pickup_id);
    return read_report([...prior, turn]);
}

/** 경험치가 줄었는지. 레벨업이나 레벨 판독 실수로 볼 수 있으면 false다. */
export function exp_below(from: Exp, to: Exp): boolean {
    if (!valid_pct(from.pct) || !valid_pct(to.pct)) {
        return false;
    }

    if (from.level === null || to.level === null) {
        return to.pct < from.pct && from.pct - to.pct <= 50;
    }

    if (to.level === from.level) {
        return to.pct < from.pct;
    }

    return to.level === from.level - 1 && to.pct > from.pct
        && from.pct + 100 - to.pct <= 50;
}

/** 죽지 않았으면 판독 실수일 수 있어 앞선 두 값 모두보다 적을 때만 손실로 본다. */
export function exp_lost(
    last: Exp | null,
    start: Exp | null,
    to: Exp,
    died: boolean
): boolean {
    const known = [last, start].filter((value): value is Exp => value !== null);

    return died
        ? known.some((value) => exp_below(value, to))
        : known.length === 2 && known.every((value) => exp_below(value, to));
}

export function exp_gain(from: Exp, to: Exp): number | null {
    if (!valid_pct(from.pct) || !valid_pct(to.pct)) {
        return null;
    }

    const up = from.level !== null && to.level !== null
        ? to.level - from.level
        : 0;

    let gain: number;

    if (up >= 1 && up <= 3 && to.pct < from.pct) {
        gain = (100 - from.pct) + (up - 1) * 100 + to.pct;
    } else if (to.pct + 50 < from.pct) {
        gain = (100 - from.pct) + to.pct;
    } else {
        gain = to.pct - from.pct;
    }

    return gain < 0 ? null : gain;
}

// 같은 비율이 두 번 이상 나오고 레벨도 두 번 같을 때만 레벨을 쓴다.
export function exp_vote(values: readonly Exp[]): Exp | null {
    const groups = new Map<number, Exp[]>();

    for (const value of values) {
        const group = groups.get(value.pct) ?? [];
        group.push(value);
        groups.set(value.pct, group);
    }

    let same: Exp[] = [];

    for (const group of groups.values()) {
        if (group.length > same.length) {
            same = group;
        }
    }

    if (same.length < 2) {
        return null;
    }

    const levels = new Map<number, number>();

    for (const value of same) {
        if (value.level !== null) {
            levels.set(value.level, (levels.get(value.level) ?? 0) + 1);
        }
    }

    let level: number | null = null;
    let count = 1;

    for (const [candidate, n] of levels) {
        if (n > count) {
            level = candidate;
            count = n;
        }
    }

    return { level, pct: same[0]!.pct };
}

export function exp_text(value: Exp): string {
    const level = value.level === null ? "" : `Lv.${value.level} `;

    return `${level}${value.pct.toFixed(4)}%`;
}

export function pct(value: number): string {
    const sign = value < 0 || Object.is(value, -0) ? "-" : "+";

    return `${sign}${Math.abs(value).toFixed(4)}%`;
}

export function report_log_line(
    from: Exp,
    to: Exp,
    gain: number,
    unit: string,
    turn_ms: number,
    hunt_ms: number
): string {
    return `리포트: 경험치 ${exp_text(from)} → ${exp_text(to)}`
        + ` (${pct(gain)}) ${unit} ${Math.floor(turn_ms / 1000)}초`
        + ` 사냥 ${Math.floor(hunt_ms / 1000)}초`;
}

export function report_duration(ms: number): string {
    const seconds = Math.floor(ms / 1000);
    const minutes = Math.floor(seconds / 60);

    if (minutes >= 60) {
        return `${Math.floor(minutes / 60)}시간 ${minutes % 60}분`;
    }

    if (minutes > 0) {
        return `${minutes}분 ${seconds % 60}초`;
    }

    return `${seconds}초`;
}

function exp_span(
    from: Exp | null | undefined,
    to: Exp | null | undefined
): string {
    return from && to ? `${exp_text(from)} → ${exp_text(to)}` : "";
}

function day_start(time: number, offset: number = 0): number {
    const date = new Date(time);
    date.setDate(date.getDate() + offset);
    date.setHours(0, 0, 0, 0);

    return date.getTime();
}

function day_text(time: number): string {
    const date = new Date(time);
    const week = ["일", "월", "화", "수", "목", "금", "토"];

    return `${date.getMonth() + 1}/${date.getDate()}(${week[date.getDay()]})`;
}

function first_time(turn: Turn): number {
    return turn.first_end ?? turn.end;
}

export type ReportRange = "today" | "week" | "all";

export function report_places(
    list: readonly Turn[], range: ReportRange, now: number = Date.now(),
    undead: readonly UndeadTotal[] = []
) {
    const start = range === "all" ? 0 : day_start(now, range === "week" ? -6 : 0);
    const hour = recovery_model(list);
    const groups = new Map<string | null, Turn[]>();
    for (const turn of list) {
        if (turn.end < start) continue;
        const place = turn.place ?? null;
        const rows = groups.get(place) ?? [];
        rows.push(turn);
        groups.set(place, rows);
    }
    const rates = new Map<string, UndeadTotal[]>();
    for (const row of rate_rows(undead, start, now)) {
        if (!row.place) continue;
        if (!groups.has(row.place)) groups.set(row.place, []);
        const records = rates.get(row.place) ?? [];
        records.push(row);
        rates.set(row.place, records);
    }
    return Array.from(groups, ([place, rows]) => ({
        place, ...report_totals(rows, hour), rate: rate_totals(place ? rates.get(place) ?? [] : [])
    }))
        .sort((a, b) => Number(!a.place) - Number(!b.place)
            || Number(!a.count) - Number(!b.count) || Number(b.modern) - Number(a.modern)
            || Number(!a.hourly.count) - Number(!b.hourly.count) || b.per_hour - a.per_hour);
}

export function report_totals(list: readonly Turn[], hour = recovery_model(list)): ReportTotals {
    let hourly = empty_hour();
    let modern = false;
    let first: Turn | undefined;
    let last: Turn | undefined;
    let nalppa = 0, mamul = 0;
    let gain = 0;
    let turn_ms = 0;
    let rest_ms: number | undefined = 0;
    let hunt_ms = 0;
    let count = 0;

    for (const turn of list) {
        nalppa += turn.nalppa ?? 0;
        mamul += turn.mamul ?? 0;
        if (turn.pickup_only) continue;
        if (!first || first_time(turn) < first_time(first)) first = turn;
        if (!last || turn.end >= last.end) last = turn;
        count += turn.count ?? 1;
        if (turn.rest_ms !== undefined) {
            modern = true;
            hourly = add_hour(hourly, hour(turn));
        }
        gain += turn.gain;
        turn_ms += turn.turn_ms;
        rest_ms = rest_ms !== undefined && turn.rest_ms !== undefined
            ? rest_ms + turn.rest_ms : undefined;
        hunt_ms += turn.hunt_ms;
    }

    const duration = modern ? hourly.hunt + hourly.rest : turn_ms;
    return {
        modern, hourly, nalppa, mamul,
        count,
        gain,
        turn_ms,
        hunt_ms,
        ...(count && rest_ms !== undefined ? { rest_ms } : {}),
        average_gain: count > 0 ? gain / count : 0,
        average_turn_ms: count > 0 ? Math.floor(turn_ms / count) : 0,
        average_hunt_ms: count > 0 ? Math.floor(hunt_ms / count) : 0,
        per_hour: duration > 0 ? (modern ? hourly.gain : gain) * 3_600_000 / duration : 0,
        hunt_per_hour: hunt_ms > 0 ? gain * 3_600_000 / hunt_ms : 0,
        from: first?.from ?? null,
        to: last?.to ?? null
    };
}

export function hourly_text(total: ReportTotals): string {
    if (!total.count || (total.modern && !total.hourly.count)) return "—";
    return pct(total.per_hour) + (total.modern ? "" : " (이전 방식)");
}

export function per_hour(list: readonly Turn[]): number {
    return report_totals(list).per_hour;
}

export function report_groups(
    list: readonly Turn[],
    now: number = Date.now()
): ReportGroups {
    const turns = read_report(list);
    const today_start = day_start(now);
    const week_start = day_start(now, -6);

    const model = recovery_model(turns);
    const today = report_totals(
        turns.filter((turn) => turn.end >= today_start), model
    );

    const week = report_totals(
        turns.filter((turn) => turn.end >= week_start), model
    );

    const days: ReportDay[] = [];

    for (let d = 0; d <= 6; d += 1) {
        const start = day_start(now, -d);
        const end = day_start(now, 1 - d);

        const rows = turns.filter((turn) =>
            turn.end >= start && turn.end < end
        );

        if (rows.length > 0) {
            days.push({ start, ...report_totals(rows, model) });
        }
    }

    return {
        last: turns.filter(t => !t.pickup_only).at(-1) ?? null,
        base: today.count > 0 ? today : week,
        base_name: today.count > 0 ? "오늘" : "7일",
        today,
        week,
        days
    };
}

function total_text(total: ReportTotals): string {
    return `${pct(total.gain)} · ${total.count}회 · ${report_duration(total.turn_ms)}`;
}

export interface UndeadTotal {
    place?: string;
    cooldown?: boolean;
    auto?: number;
    flashes?: number;
    /** 하루 합계로 줄인 줄 */
    day?: boolean;
    end: number;
    tries: number;
    hit: number;
    miss: number;
    up: number;
    same: number;
}

export function read_undead(raw: unknown): UndeadTotal[] {
    if (!Array.isArray(raw)) return [];
    const list = raw.filter((r): r is UndeadTotal =>
        is_record(r) && valid_ms(r.end) && valid_ms(r.tries) && r.tries > 0
        && valid_ms(r.hit) && valid_ms(r.miss) && r.hit + r.miss <= r.tries
        && valid_ms(r.up) && valid_ms(r.same) && r.up + r.same <= r.tries)
        .map<UndeadTotal>(({ place, ...row }) => typeof place === "string" && place.length <= 40 && place.trim()
            ? { ...row, place: place.trim() } : row);

    return compact(
        list,
        (row) => row.day === true,
        (row) => `${day_start(row.end)}:${row.cooldown === true}:${row.place ?? ""}`,
        (a, b) => ({
            ...a,
            end: Math.max(a.end, b.end),
            tries: a.tries + b.tries,
            hit: a.hit + b.hit,
            miss: a.miss + b.miss,
            up: a.up + b.up,
            same: a.same + b.same,
            ...(a.auto !== undefined || b.auto !== undefined
                ? { auto: (a.auto ?? 0) + (b.auto ?? 0) } : {}),
            ...(a.flashes !== undefined || b.flashes !== undefined
                ? { flashes: (a.flashes ?? 0) + (b.flashes ?? 0) } : {})
        }),
        (row) => ({ ...row, day: true })
    );
}

function rate_rows(records: readonly UndeadTotal[], start: number, end: number) {
    const cooldown = records.some(r => r.cooldown === true);
    return records.filter(r => (!cooldown || r.cooldown === true) && r.end >= start && r.end <= end);
}

function rate_totals(records: readonly UndeadTotal[]) {
    let hit = 0, miss = 0, tries = 0;
    for (const r of records) {
        tries += r.tries;
        hit += r.hit;
        miss += r.miss;
    }
    return { hit, miss, tries, percent: hit + miss ? Math.round(100 * hit / (hit + miss)) : null };
}

function turn_rate(records: readonly UndeadTotal[], start: number, end: number): string {
    const rows = rate_rows(records, start, end);
    const cooldown = rows[0]?.cooldown === true;
    const { hit, miss, tries, percent } = rate_totals(rows);
    const value = percent === null ? "판정 자료 없음" : percent + "%";
    const detail = cooldown && tries ? ` (시행 ${tries} · 성공 ${hit} · 실패 ${miss} · 미판정 ${tries-hit-miss})` : "";
    return `  턴성공률 : ${value}${detail}`;
}

export function report_summary(
    list: readonly Turn[],
    now: number = Date.now(),
    undead: readonly UndeadTotal[] = [],
    product: Product = "turn"
): string {
    const groups = report_groups(list, now);
    const { last, base, base_name, today, week, days } = groups;
    const latest = undead.reduce((end, r) => r.end <= now ? Math.max(end, r.end) : end, -1);
    const recent = last
        ? turn_rate(undead, last.end - last.turn_ms, last.end)
        : turn_rate(undead, latest, latest);
    const hour = turn_rate(undead, now - 3600000, now);
    const daily = turn_rate(undead, day_start(now), now);
    const weekly = turn_rate(undead, day_start(now, -6), now);
    const note = undead.some(r => r.cooldown) ? "턴 언데드 쿨타임 시작당 1회, 경험치가 오르면 성공입니다. 미판정과 이전 방식 기록은 제외합니다. 시간당은 최근 60분입니다." : "이전 방식의 추정 기록입니다. 시간당은 최근 60분 기준입니다.";

    // ATS 매니저에는 턴 언데드가 없어 성공률 줄을 뺀다.
    const undead_lines = product === "ats" ? [recent, hour, daily, weekly, note] : [];

    if (last === null) {
        if (days.length) {
            return ["■ 일간 (오늘)", loot_text(today), daily, "", "■ 주간 (최근 7일)", loot_text(week), weekly,
                ...days.map(d => day_text(d.start) + "  " + loot_text(d))].filter((line) => !undead_lines.includes(line)).join("\n");
        }
        if (latest >= day_start(now, -6)) {
            return ["■ 1회당", recent, "", "■ 시간당", hour, "", "■ 일간 (오늘)", daily,
                "", "■ 주간 (최근 7일)", weekly, "", note].join("\n");
        }
        return "아직 기록이 없어요.\n"
            + `${product === "ats" ? "ATS 사냥" : "턴사냥"}을 한 번 돌고 여관에 돌아오면 기록돼요.\n`
            + "(경험치는 화면 왼쪽 아래 % 숫자를 읽어요)";
    }

    const lines: string[] = [];

    if (last.to) {
        lines.push(`■ 지금  ${exp_text(last.to)}`, "");
    }

    const recent_span = exp_span(last.from, last.to);
    const recovery = last.rest_ms ?? Math.max(0, last.turn_ms - last.hunt_ms);

    lines.push("■ 1회당");
    lines.push(`  평균 ${pct(base.average_gain)}  (${base_name} ${base.count}회)`);
    lines.push(
        `  최근 ${pct(last.gain)}${recent_span ? ` (${recent_span})` : ""}`
        + ` · 사냥 ${report_duration(last.hunt_ms)}`
        + ` + 회복 ${report_duration(recovery)}`
    );
    lines.push(
        `  평균 사냥 ${report_duration(base.average_hunt_ms)}`
        + ` · 턴 전체 ${report_duration(base.average_turn_ms)}`,
        recent,
        ""
    );

    lines.push("■ 시간당 (사냥 + 회복)");

    if (today.count > 0) {
        lines.push(`  오늘 ${hourly_text(today)}`);
    }

    lines.push(`  7일 ${hourly_text(week)}`);

    if (week.hunt_ms > 0) {
        lines.push(`  (사냥 시간만 ${pct(week.hunt_per_hour)})`);
    }

    lines.push(hour, "", `■ 일간 (오늘 ${day_text(now)})`);
    lines.push(`  ${total_text(today)}`);
    lines.push("  " + loot_text(today), daily);

    const today_span = exp_span(today.from, today.to);

    if (today_span) {
        lines.push(`  ${today_span}`);
    }

    lines.push("", "■ 주간 (최근 7일)");
    lines.push(`  합계 ${total_text(week)}`);
    lines.push("  " + loot_text(week), weekly);

    for (const day of days) {
        lines.push(`  ${day_text(day.start)}  ${total_text(day)} · ${loot_text(day)}`);

        const span = exp_span(day.from, day.to);

        if (span) {
            lines.push(`      ${span}`);
        }
    }

    lines.push(
        "",
        note,
        "경험치는 화면 왼쪽 아래 레벨·% 숫자로 계산해요 (실제 경험치 값은 화면에 없어서 %로만).",
        "레벨이 오르면 (100 - 시작%) + 끝%  예) Lv.45 90.9555% → Lv.46 10.9555% = +20.0000%"
    );

    return lines.filter((line) => !undead_lines.includes(line)).join("\n");
}
