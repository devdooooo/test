import { gray, pgm, pnm, type Crop } from "./pixels.ts";
import type { TurnAction, TurnSettings } from "./turn_settings.ts";

// Android ATS 0.68.3의 icons.txt 순서. 같은 물건의 선택 상태는 하나로 합친다.
export const names = "HEAL EXTRA GREATER SOUL MEDI TELEPORT TURN MIGHT HASTE DEX TORNADO REMOVE BLESSW TP TP RET RET ARROW ARROW WHET WHET RED RED WAFER WAFER TALK PARTY ORANGE GREEN IMP FEATHER PET EQUIP HOLYWALK EQUIP EQUIP FEATHER IMP KEY KEY KEY".split(" ");
export type Identity = string | null;
export function valid_identities(a: unknown): a is Identity[] {
    return Array.isArray(a) && a.length === 8 && Array.from(a).every(v =>
        v === null || v === "TELE" || names.includes(v));
}

export function expected(s: TurnSettings, action: TurnAction): string[] | undefined {
    const types: Partial<Record<TurnAction, string[]>> = {
        home: ["RET"], scroll: ["TELE"], tele: [s.tele_magic ? "TELEPORT" : "TP"],
        talk: ["TALK"], arrow: ["ARROW"], medi: ["MEDI"], soul: ["SOUL"],
        heal: [s.greater ? "EXTRA" : "HEAL"], set: ["EQUIP"], inn: ["KEY"]
    };
    return types[action];
}

function normal(a: Float32Array, arrow = false): Float32Array {
    let sum = 0, size = 0, sq = 0;
    for (let i = 0; i < a.length; i++) {
        if (arrow && i < 252 && i % 28 < 16) continue;
        sum += a[i]!;
        size++;
    }
    for (let i = 0; i < a.length; i++) {
        const n = arrow && i < 252 && i % 28 < 16 ? 0 : a[i]! - sum / size;
        a[i] = n;
        sq += n * n;
    }
    const scale = 1 / (Math.sqrt(sq) || 1);
    for (let i = 0; i < a.length; i++) a[i] = a[i]! * scale;
    return a;
}

function dot(a: Float32Array, b: Float32Array): number {
    let sum = 0;
    for (let i = 0; i < a.length; i++) sum += a[i]! * b[i]!;
    return sum;
}

export class SlotIdentity {
    private templates: Float32Array[];
    private mask: number[];
    private paper: Float32Array;

    constructor(sheet: Uint8Array, scroll: Uint8Array) {
        const image = pnm(sheet);
        const g = pgm(scroll);
        if (!("data" in image) || image.width !== 28 || image.height !== names.length * 20
            || g.w !== 70 || g.h !== 88) throw new Error("단축키 그림 규격 오류");
        this.templates = names.map((name, j) => normal(Float32Array.from({ length: 560 }, (_, i) => {
            const p = (j * 560 + i) * 3;
            return image.data[p]! * 0.299 + image.data[p+1]! * 0.587 + image.data[p+2]! * 0.114;
        }), name === "ARROW"));
        this.mask = Array.from({ length: 3080 }, (_, i) => i).filter(i => g.v[i + 3080]! > 128);
        this.paper = normal(Float32Array.from({ length: 1152 }, (_, i) =>
            g.v[(8 + Math.floor(i / 32)) * 70 + 14 + i % 32]!));
    }

    private scroll(crop: Crop, x: number, y: number): Identity {
        const g = gray(crop(x - 5, y - 5, 80, 54), 80).v;
        let best = -1, pos = 0;
        const v = new Float32Array(1152);
        for (let dy = 0; dy <= 10; dy++) for (let dx = 0; dx <= 10; dx++) {
            const start = 80 * dy + dx;
            for (let i = 0; i < v.length; i++) v[i] = g[start + (8 + (i >> 5)) * 80 + 14 + i % 32]!;
            const score = dot(normal(v), this.paper);
            if (score > best) { best = score; pos = start; }
        }
        if (best < 0.65) return null;
        for (let i = 0; i < v.length; i++) v[i] = g[pos + (8 + (i >> 5)) * 80 + 14 + i % 32]!;
        const glow = this.mask.reduce((s, i) => s + g[pos + Math.floor(i / 70) * 80 + i % 70]!, 0)
            / this.mask.length / Math.max(1, v.sort()[921]!);
        return glow >= 0.40 ? "TELE" : glow <= 0.28 ? "TP" : null;
    }

    read(crop: Crop, index: number) {
        const x = 1140 + index % 4 * 76, y = 878 + Math.floor(index / 4) * 74;
        const p = crop(x - 8, y - 6, 72, 52);
        const g = Float32Array.from(p, c => (c >>> 16) * 0.299 + ((c >>> 8) & 255) * 0.587 + (c & 255) * 0.114);
        const scores = new Map<string, { score: number; dx: number; dy: number }>();
        const v = new Float32Array(560);
        for (let dy = -6; dy <= 6; dy += 2) for (let dx = -8; dx <= 8; dx += 2) {
            for (let i = 0; i < 560; i++) {
                const j = (6 + dy + 2 * Math.floor(i / 28)) * 72 + 8 + dx + i % 28 * 2;
                v[i] = g[j]! + g[j+1]! + g[j+72]! + g[j+73]!;
            }
            const arrow = normal(v.slice(), true);
            normal(v);
            for (let i = 0; i < names.length; i++) {
                const name = names[i]!;
                const score = dot(name === "ARROW" ? arrow : v, this.templates[i]!);
                if (score > (scores.get(name)?.score ?? -1)) scores.set(name, { score, dx, dy });
            }
        }
        const sorted = [...scores].sort((a, b) => b[1].score - a[1].score);
        const [name, match] = sorted[0]!;
        const sure = match.score >= 0.85 && match.score - sorted[1]![1].score >= 0.10;
        const id = !sure ? null : name === "TP" ? this.scroll(crop, x + match.dx - 1, y + match.dy - 2) : name;
        return { id, ...match };
    }
}
