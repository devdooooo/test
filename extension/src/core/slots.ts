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

        return a[best]! >= 0.9 ? String(best)
            : a[10]! >= 0.5 ? " "
            : a[10]! <= 0.1 ? "*" : "?";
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
        const net = model
            ? join_cells(Array.from({ length: 5 }, (_, i) =>
                model.cell(num, cell_x(k, i))))
            : plain.text;

        return {
            text: model ? SlotFont.pick(plain.text, net) : plain.text,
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
        const i = k - 5;

        if (!Number.isInteger(i) || i < 0 || i >= 8) {
            return null;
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
                || /^0\d/.test(result.text)) {
                return null;
            }

            return value.exact;
        }

        if (value.known || /[\d*]/.test(result.plain + result.net)) {
            return null;
        }

        const full = gray(crop(x - 2, y - 36, 62, 60), 62, true);

        if (SlotFont.is_empty(full, 4)) {
            return "empty";
        }

        let low = 255;
        let high = 0;

        for (const v of full.v) {
            low = Math.min(low, v);
            high = Math.max(high, v);
        }

        return high - low >= 55 && result.text === ""
            && result.plain === "" && result.net === "" ? "none" : null;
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
