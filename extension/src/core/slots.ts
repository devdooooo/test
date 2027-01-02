import { dot, glyphs, gray, normalize } from "./pixels.ts";
import type { Crop, Gray } from "./pixels.ts";

export type SlotValue = number | "empty" | "none" | null;

export class SlotNum {
    static readonly MAX = 99999;
    static readonly NONE = new SlotNum("");
    static readonly ZERO = new SlotNum("", true);

    readonly text: string;
    readonly empty: boolean;
    readonly known: boolean;
    readonly lo: number;
    readonly hi: number;
    readonly exact: number | null;

    constructor(text: string, empty = false) {
        this.text = text;
        this.empty = empty;
        const sure = text.replace(/^\?+/, "");
        this.known = empty || sure.length > 0;
        this.lo = sure.length === 0 ? 0 : Number(
            [...sure].map((c, i) => c !== "*" ? c
                : i === 0 && sure.length > 1 ? "1" : "0").join("")
        );
        this.hi = empty ? 0 : sure.length === 0
            ? SlotNum.MAX
            : Number(text.replace(/\D/g, "9"));
        this.exact = this.known && this.lo === this.hi ? this.lo : null;
    }

    only(from: number, to: number): number | null {
        if (!/\d/.test(this.text) || this.text.includes("?")) {
            return null;
        }

        let result: number | null = null;

        for (let n = Math.max(from, this.lo); n <= Math.min(to, this.hi); n++) {
            const s = String(n);

            if (s.length !== this.text.length
                || [...this.text].some((c, i) => c !== "*" && c !== s[i])) {
                continue;
            }

            if (result !== null) {
                return null;
            }

            result = n;
        }

        return result;
    }

    toString(): string {
        return this.empty ? "0(빈칸)" : this.text || "숫자 없음";
    }
}

const NI = 280;
const NH = 40;
const B1 = NI * NH;
const W2 = B1 + NH;
const B2 = W2 + 11 * NH;

export class SlotNet {
    private readonly p: Float32Array;
    private readonly z = new Float32Array(NI);
    private readonly hidden = new Float32Array(NH);
    private readonly output = new Float32Array(11);

    constructor(bytes: Uint8Array) {
        if (bytes.byteLength !== (B2 + 11) * 4) {
            throw new Error("퀵슬롯 모델 크기가 다릅니다.");
        }

        const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);
        this.p = new Float32Array(B2 + 11);

        for (let i = 0; i < this.p.length; i++) {
            const value = view.getFloat32(i * 4, true);

            if (!Number.isFinite(value)) {
                throw new Error("퀵슬롯 모델 값이 잘못되었습니다.");
            }

            this.p[i] = value;
        }
    }

    private _prob(g: Gray, x: number, out: Float32Array): void {
        const z = this.z;
        const p = this.p;
        let mean = 0;

        for (let j = 0; j < 20; j++) {
            for (let i = 0; i < 14; i++) {
                const xx = x - 2 + i;
                const yy = 5 + j;
                const v = xx < 0 || xx >= g.w || yy >= g.h
                    ? 0 : g.v[yy * g.w + xx]!;
                z[j * 14 + i] = v;
                mean += v;
            }
        }

        mean /= NI;
        let q = 0;

        for (let i = 0; i < NI; i++) {
            const v = z[i]! - mean;
            z[i] = v;
            q += v * v;
        }

        q = Math.sqrt(q / NI) + 4;

        for (let k = 0; k < NH; k++) {
            let t = p[B1 + k]!;

            for (let i = 0; i < NI; i++) {
                t += p[k * NI + i]! * z[i]! / q;
            }

            this.hidden[k] = Math.max(0, t);
        }

        let maximum = -Infinity;

        for (let c = 0; c < 11; c++) {
            let t = p[B2 + c]!;

            for (let k = 0; k < NH; k++) {
                t += p[W2 + c * NH + k]! * this.hidden[k]!;
            }

            this.output[c] = t;
            maximum = Math.max(maximum, t);
        }

        let sum = 0;

        for (let c = 0; c < 11; c++) {
            const v = Math.exp(this.output[c]! - maximum);
            this.output[c] = v;
            sum += v;
        }

        for (let c = 0; c < 11; c++) {
            out[c] = out[c]! + this.output[c]! / sum / 3;
        }
    }

    cell(g: Gray, x: number): string {
        return this.cell_info(g, x).text;
    }

    cell_info(g: Gray, x: number): { text: string; blank: number } {
        const a = new Float32Array(11);

        for (let dx = -1; dx <= 1; dx++) {
            this._prob(g, x + dx, a);
        }

        let best = 0;

        for (let i = 1; i < 10; i++) {
            if (a[i]! > a[best]!) {
                best = i;
            }
        }

        const text = a[best]! >= 0.9 ? String(best)
            : a[10]! >= 0.5 ? " "
            : a[10]! <= 0.1 ? "*" : "?";

        return { text, blank: a[10]! };
    }
}

const LAST_X = [50, 47.6, 46, 44.3, 50, 47, 46.2, 44.2];
const GW = 10;
const GH = 16;

function cell_x(k: number, i: number): number {
    return Math.round(LAST_X[k - 5]! - i * 10.85) + 12;
}

function join_cells(cell: string[], scores?: number[]): string {
    let last = -1;

    for (let i = 0; i < cell.length; i++) {
        if (/[\d*]/.test(cell[i]!)
            && (!scores || i === 0 || scores[i]! >= 0.86 || cell[i - 1] !== " ")) {
            last = i;
        }
    }

    let text = "";

    for (let i = 0; i < cell.length; i++) {
        const c = cell[i]!;

        if (i <= last) {
            text = (/\d/.test(c) ? c : "*") + text;
        } else if (c === "?") {
            text = "?" + text;
        } else {
            break;
        }
    }

    return text;
}

export interface SlotDetail {
    value: SlotValue;
    range: { lo: number; hi: number } | null;
}

// 흰 글자의 세로 분포와 모양, 모델의 빈칸 확률을 함께 확인한다.
export function sure_blank(
    num: Gray,
    x: number,
    score: number,
    probability: number | null
): boolean {
    if (x < 0 || x + GW > num.w || num.h < 24
        || !Number.isFinite(score)) {
        return false;
    }

    let first = 24;
    let last = -1;
    let rows = 0;
    let longest = 0;
    let run = 0;
    let light = 0;
    let minimum = 255;
    let maximum = 0;

    for (let y = 7; y < 23; y++) {
        let count = 0;

        for (let xx = x + 1; xx < x + GW - 1; xx++) {
            const v = num.v[y * num.w + xx]!;

            minimum = Math.min(minimum, v);
            maximum = Math.max(maximum, v);

            if (v >= 180) {
                count++;
            }
        }

        if (count > 0) {
            first = Math.min(first, y);
            last = y;
            rows++;
            run++;
            longest = Math.max(longest, run);
            light += count;
        } else {
            run = 0;
        }
    }

    // PC 화면의 숫자 획은 늘 205 이상으로 밝다. 그런 점이 없으면 아이콘 무늬다.
    if (maximum < 200 && score < 0.58) {
        return probability === null || probability > 0.6;
    }

    // 화질이 낮으면 아이콘 무늬 점수가 0.62까지 오른다. 숫자는 0.86보다 높다.
    // 숫자 획처럼 세로로 이어지지 않는 어두운 무늬만 빈칸으로 본다.
    if (maximum < 200 && score < 0.62 && rows <= 2 && light <= 5) {
        return probability === null ? score < 0.58 : probability > 0.4;
    }

    // 실제 PC 화면으로 확인 필요
    if (score >= 0.58
        || (probability !== null && !(probability >= 0.90))) {
        return false;
    }

    // 넓고 밝은 단색 배경은 글자 획과 구분한다.
    // 실제 PC 화면으로 확인 필요
    const flat = maximum - minimum <= 8 && score < 0.35;
    const white_stroke = rows >= 6 && last - first >= 8
        || longest >= 7;

    if (white_stroke && !flat) {
        return false;
    }

    if (probability === null) {
        return score < 0.45 && (flat || light <= 4);
    }

    return flat || light <= 12 || probability >= 0.985;
}

export class SlotFont {
    private readonly templates: Float32Array[];
    private readonly net: SlotNet | null;
    private readonly buf = new Float32Array(GW * GH);

    constructor(sheet: Gray, net: SlotNet | null = null) {
        this.templates = glyphs(sheet, 10, GW, GH);
        this.net = net;
    }

    static join_net(cell: string[]): string {
        return join_cells(cell);
    }

    static pick(plain: string, net: string): string {
        if (!/\d/.test(net)) {
            return /^\d+$/.test(plain) ? plain : net;
        }

        const a = new SlotNum(plain);
        const b = new SlotNum(net);

        if (a.known && (a.lo > b.hi || b.lo > a.hi)) {
            return "";
        }

        return a.exact !== null ? plain : net;
    }

    static is_empty(full: Gray, edge = 0): boolean {
        if (full.w !== 62 || full.h !== 60
            || edge < 0 || edge >= 30 || !Number.isInteger(edge)) {
            return false;
        }

        const values = new Float32Array((62 - edge * 2) * (60 - edge * 2));
        let i = 0;

        for (let y = edge; y < 60 - edge; y++) {
            for (let x = edge; x < 62 - edge; x++) {
                values[i++] = full.v[y * 62 + x]!;
            }
        }

        values.sort();
        const at = (p: number) => values[Math.floor(values.length * p / 100)]!;

        return at(97) <= 110 && at(90) - at(10) >= 10;
    }

    private _plain(num: Gray, k: number): {
        text: string;
        cells: string[];
        scores: number[];
    } {
        const cells: string[] = [];
        const scores: number[] = [];

        for (let i = 0; i < 5; i++) {
            const x = cell_x(k, i);
            const matches = new Float32Array(10).fill(-1);

            for (let yy = 5; yy <= 9; yy++) {
                for (let xx = Math.max(0, x - 2); xx <= x + 2; xx++) {
                    if (xx + GW > num.w || yy + GH > num.h) {
                        continue;
                    }

                    for (let j = 0; j < GH; j++) {
                        const row = (yy + j) * num.w + xx;

                        for (let a = 0; a < GW; a++) {
                            this.buf[j * GW + a] = num.v[row + a]!;
                        }
                    }

                    if (normalize(this.buf) < 1 / Math.sqrt(GW * GH)) {
                        continue;
                    }

                    for (let d = 0; d < 10; d++) {
                        matches[d] = Math.max(
                            matches[d]!, dot(this.buf, this.templates[d]!)
                        );
                    }
                }
            }

            let b1 = -1;
            let b2 = -1;
            let best = 0;

            for (let d = 0; d < 10; d++) {
                const s = matches[d]!;

                if (s > b1) {
                    b2 = b1;
                    b1 = s;
                    best = d;
                } else {
                    b2 = Math.max(b2, s);
                }
            }

            let minimum = 999;
            let maximum = -1;

            for (let yy = 8; yy < 22; yy++) {
                for (let xx = Math.max(0, x); xx < Math.min(num.w, x + GW); xx++) {
                    const v = num.v[yy * num.w + xx]!;
                    minimum = Math.min(minimum, v);
                    maximum = Math.max(maximum, v);
                }
            }

            scores.push(b1);
            cells.push(maximum - minimum < 55 || b1 < 0.68 ? " "
                : (b1 >= 0.86 && b1 - b2 >= 0.03)
                    || (b1 >= 0.78 && b1 - b2 >= 0.08) ? String(best)
                : b1 >= 0.81 ? "*" : "?");
        }

        return { text: join_cells(cells, scores), cells, scores };
    }

    private _read(num: Gray, k: number): {
        text: string;
        plain: string;
        net: string;
        last: string;
        score: number;
    } {
        const plain = this._plain(num, k);
        const model = this.net;
        const info = model
            ? Array.from({ length: 5 }, (_, i) =>
                model.cell_info(num, cell_x(k, i)))
            : null;
        const net = info
            ? join_cells(info.map((item) => item.text))
            : plain.text;

        let text = model ? SlotFont.pick(plain.text, net) : plain.text;
        const sure = text.replace(/^\?+/, "");
        const left = sure.length;

        // 다섯 자리가 차면 더 왼쪽에 숫자가 들어갈 자리가 없다.
        if (left > 0 && left < 5) {
            const blank = sure_blank(
                num,
                cell_x(k, left),
                plain.scores[left]!,
                info?.[left]?.blank ?? null
            );

            const other_digit = plain.cells.slice(left).some((c) =>
                /[\d*]/.test(c))
                || (info?.slice(left).some((c) =>
                    /[\d*]/.test(c.text)) ?? false);

            if (!blank || other_digit || text.startsWith("?")) {
                text = "?" + sure;
            }
        }

        return {
            text,
            plain: plain.text,
            net,
            last: plain.cells[0]!,
            score: plain.scores[0]!
        };
    }

    read(num: Gray, k: number): string {
        return this._read(num, k).text;
    }

    read_slot(crop: Crop, k: number): SlotValue {
        return this.read_detail(crop, k).value;
    }

    read_detail(crop: Crop, k: number): SlotDetail {
        const i = k - 5;
        const unknown: SlotDetail = { value: null, range: null };

        if (!Number.isInteger(i) || i < 0 || i >= 8) {
            return unknown;
        }

        const x = 1139 + 76 * (i % 4);
        const y = 912 + 74 * Math.floor(i / 4);
        const num = gray(crop(x - 12, y, 80, 28), 80);
        const result = this._read(num, k);
        const value = new SlotNum(result.text);

        if (value.exact !== null) {
            // '만'을 숫자로 잘못 붙이지 않도록 일의 자리도 확인한다.
            const last = result.text.at(-1);

            if (result.last !== last || result.score < 0.78
                || (/\d$/.test(result.net) && result.net.at(-1) !== last)
                || /^0\d/.test(result.text) || value.exact > SlotNum.MAX) {
                return unknown;
            }

            return {
                value: value.exact,
                range: { lo: value.exact, hi: value.exact }
            };
        }

        if (value.known) {
            const sure = result.text.replace(/^\?+/, "");

            if (!/\d/.test(sure) || sure.length > 5
                || (/\d$/.test(sure)
                    && (result.last !== sure.at(-1) || result.score < 0.78))) {
                return unknown;
            }

            const hi = result.text.startsWith("?") ? SlotNum.MAX : value.hi;

            // 범위가 한 값으로 좁혀지면 앞이 잘린 숫자다. 확실한 값처럼 내보내지 않는다.
            if (value.lo >= hi) {
                return unknown;
            }

            return { value: null, range: { lo: value.lo, hi } };
        }

        if (/[\d*]/.test(result.plain + result.net)) {
            return unknown;
        }

        const full = gray(crop(x - 2, y - 36, 62, 60), 62, true);

        if (SlotFont.is_empty(full, 4)) {
            return { value: "empty", range: { lo: 0, hi: 0 } };
        }

        let low = 255;
        let high = 0;

        for (const v of full.v) {
            low = Math.min(low, v);
            high = Math.max(high, v);
        }

        return {
            value: high - low >= 55 && result.text === ""
                && result.plain === "" && result.net === "" ? "none" : null,
            range: null
        };
    }
}

export class SlotTab {
    static read(g: Gray): number | null {
        if (g.w !== 130 || g.h !== 35) {
            return null;
        }

        const values = [16, 61, 106].map((center) => {
            const a = new Float32Array(21 * 13);

            for (let i = 0; i < a.length; i++) {
                a[i] = g.v[
                    (13 + Math.floor(i / 21)) * g.w + center - 10 + i % 21
                ]!;
            }

            a.sort();
            return a[Math.floor(a.length * 85 / 100)]!;
        });

        const best = values.indexOf(Math.max(...values));

        return values[best]! >= 130
            && values.every((v, i) => i === best || v <= 100) ? best + 1 : null;
    }
}
