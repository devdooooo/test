import { gray, type Crop } from "./pixels.ts";

// 테두리와 수량을 뺀 60×50 영역의 5픽셀 블록별 밝기 특징.
const patterns = {
    home: "002bb8643221003ccddddcb701acdda8aca302bcda5549c2129bc98a48a1129aa746376212685477783112843577883112774778874115aa68877737",
    scroll: "015cca988766016bcdddddc904acdcccccb604bca5696bd6149945b937b6149537a7338515633888787314543777777216785878876337aa98877584",
    spell: "43221223222243223555432242236bec99523237efd35fe3325dfe318ffc339ff71217fb34dfe122215246ff91222275385d31222211431712222222"
};

export type TravelIcon = keyof typeof patterns | null;

function normalize(a: number[]): number[] {
    const mean = a.reduce((x, y) => x + y) / a.length;
    const centered = a.map(x => x - mean);
    const norm = Math.hypot(...centered);
    return centered.map(x => x / (norm || 1));
}

const refs = (Object.keys(patterns) as (keyof typeof patterns)[]).map(kind =>
    ({ kind, vector: normalize(Array.from(patterns[kind], x => parseInt(x, 16))) }));

export function travel_icon(crop: Crop, index: number): TravelIcon {
    for (const offset of [0, 4, -3]) {
        const match = identify(crop, index, offset);
        if (match) return match;
    }
    return null;
}

function identify(crop: Crop, index: number, offset: number): TravelIcon {
    const x = 1134 + 75 * (index % 4) + offset;
    const y = 874 + 74 * Math.floor(index / 4);
    const pixels = gray(crop(x, y, 60, 50), 60).v;
    const blocks = Array<number>(120).fill(0);
    for (let i = 0; i < pixels.length; i++) {
        const j = Math.floor(i / 300) * 12 + Math.floor(i % 60 / 5);
        blocks[j] = blocks[j]! + pixels[i]! / 25;
    }
    if (Math.max(...blocks) - Math.min(...blocks) < 60) return null;
    const v = normalize(blocks);
    const scores = refs.map(({ kind, vector }) => ({
        kind, score: vector.reduce((s, a, i) => s + a * v[i]!, 0)
    })).sort((a, b) => b.score - a.score);
    const best = scores[0]!;
    return best.score >= 0.86 && best.score - scores[1]!.score >= 0.06 ? best.kind : null;
}
