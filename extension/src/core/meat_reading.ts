import type { PixelFont } from "./font.ts";
import type { Crop } from "./pixels.ts";
import type { Point } from "./ports.ts";

export interface MeatView {
    sequence: number;
    pct: number | null;
    row: Point | null;
    bag: boolean;
    scroll: number | null;
    items: Point[];
    // 1은 수량이 없는 단품, 0은 다른 이름 또는 판독 불가
    count: number;
    label: boolean;
}

// 가방 고기 그림만 24×21로 줄인 밝기 표본
const ICON = [
    "111111111111111111111111", "111111111111111111377111",
    "1111111111111134118fe211", "111111111111169831cfc541",
    "111111111111899877db8bb2", "111111111118b8899a977ac3",
    "11111111137b8889aa975452", "1111111148a8899aaa874211",
    "1111157688887a9898643422", "12213a9988788a8776322522",
    "12217a887887786554322622", "212188788776664433345522",
    "222176667887644434455222", "222132357875545343422222",
    "212134246554355222222222", "2969cb234553353222222222",
    "2bdeb5552442342222222222", "2ba656520123442222222222",
    "2ab886211233332222222222", "235c93211443322222222222",
    "222a72222132222222222222"
].join("").split("").map(c => parseInt(c, 16));

export function meat_icon(crop: Crop, point: Point): boolean {
    const px = crop(point.x - 30, point.y - 27, 60, 54);
    for (let y = 0; y <= 12; y += 2) {
        for (let x = 0; x <= 12; x += 2) {
            let error = 0, brown = 0, white = 0;
            for (let k = 0; k < ICON.length && error <= 850; k++) {
                const i = (y + 2 * Math.floor(k / 24)) * 60 + x + 2 * (k % 24);
                const c = px[i]!;
                const r = c >>> 16, g = c >> 8 & 255, b = c & 255;
                error += Math.abs((r + g) / 34 - ICON[k]!);
                if (r - b > 55 && r > 90 && g > b + 12) brown++;
                if (b > 150 && r > 170 && ICON[k]! >= 8) white++;
            }
            if (error <= 850 && brown >= 85 && white >= 8) return true;
        }
    }
    return false;
}

// 45×24 '고기' 획과 빈 공간을 함께 비교한다.
const STROKES = [
    [7,4,19,4], [19,5,19,14], [11,12,11,19], [3,20,20,20],
    [27,5,35,5], [35,6,34,12], [34,12,26,18], [41,2,41,21]
] as const;

function name_at(mask: Uint8Array, w: number, x: number, y: number): boolean {
    const near = (i: number) => mask[i] || mask[i-1] || mask[i+1] || mask[i-w] || mask[i+w];
    if (!near((y+4)*w+x+12) || !near((y+20)*w+x+6) || !near((y+10)*w+x+41)) return false;
    for (const [a,b,c,d] of STROKES) {
        const n = Math.max(Math.abs(c-a), d-b);
        let hits = 0;
        for (let k = 0; k <= n; k++) {
            if (near((y+Math.round(b+(d-b)*k/n))*w+x+Math.round(a+(c-a)*k/n))) hits++;
        }
        if (hits < n * 0.82) return false;
    }
    let extra = 0;
    for (let j = 1; j < 23; j++) {
        for (let i = -20; i < 45; i++) {
            if (!mask[(y+j)*w+x+i]) continue;
            if (i < 0 || i > 43 || (i < 17 && j >= 7 && j < 11)
                || (i >= 22 && i < 31 && j > 7 && j < 13)
                || (i > 21 && i < 38 && j >= 20)) extra++;
        }
    }
    return extra < 7;
}

function ink(px: Uint32Array, yellow: boolean): Uint8Array {
    return Uint8Array.from(px, c => {
        const r = c >>> 16, g = c >> 8 & 255, b = c & 255;
        return Number(yellow ? r >= 165 && g >= 140 && r-b >= 38 && r-g < 60
            : Math.min(r,g,b) > 135);
    });
}

function row(crop: Crop): Point | null {
    const w = 180;
    const mask = ink(crop(75, 24, w, 96), false);
    for (let y = 1; y < 70; y++) {
        for (let x = 21; x < 55; x++) {
            if (!name_at(mask, w, x, y)) continue;
            let extra = 0;
            for (let j = 1; j < 23; j++) {
                for (let i = 45; i < 115; i++) extra += mask[(y+j)*w+x+i]!;
            }
            if (extra < 5) return { x: 362, y: 24+y+49 };
        }
    }
    return null;
}

export function tooltip(crop: Crop, font: PixelFont): number {
    const w = 330, h = 595;
    const mask = ink(crop(1070, 5, w, h), true);
    const gray = { w, h, v: Float32Array.from(mask, n => n*255) };
    for (let y = 3; y < h-28; y++) {
        for (let x = 75; x <= 158; x++) {
            if (!name_at(mask, w, x, y)) continue;
            const sum = (a: number, b: number, top = 1, end = 23) => {
                let n = 0;
                for (let j = top; j < end; j++) {
                    for (let i = a; i < b; i++) n += mask[(y+j)*w+x+i]!;
                }
                return n;
            };
            if (sum(45, 145) < 4) return 1;
            // 양쪽 괄호의 세로획과 숫자 폭, 닫는 괄호 뒤의 여백까지 확인한다.
            for (let length = 1; length <= 5; length++) {
                for (let left = 50; left <= 61; left++) {
                    const right = left + Math.round(15 + length*11.25);
                    if (sum(45,left-2) > 3 || sum(right+5,145) > 3
                        || sum(left-1,left+3,5,19) < 18 || sum(right-2,right+2,5,19) < 18
                        || sum(left,left+5,3,8) < 3 || sum(right-4,right+2,3,8) < 3
                        || sum(left,left+5,18,23) < 3 || sum(right-4,right+2,18,23) < 3) continue;
                    const count = font.tooltip_count(gray, x+left+7, y+4, length);
                    if (count !== null) return count;
                }
            }
        }
    }
    return 0;
}

export function meat_view(crop: Crop, font: PixelFont, sequence: number): MeatView {
    const view: MeatView = { sequence, pct: font.hunger(crop), row: row(crop),
        bag: false, items: [], count: 0, scroll: null, label: false };
    const rail = crop(1402, 68, 12, 500);
    let track = 0, peak = 0, bright = 0;
    for (let y = 0; y < 500; y++) {
        const r = (x: number) => rail[y*12+x]! >>> 16;
        if (r(6) > 100 && r(6) - r(10) > 45) track++;
        for (let x = 0; x < 12; x++) {
            if (r(x) > 165) bright++;
            if (y >= 24 && rail[(y-24)*12+x]! >>> 16 > 165) bright--;
        }
        if (bright > 100 && bright > peak) {
            peak = bright;
            view.scroll = y + 56;
        }
    }
    if (track < 200) return view;
    view.bag = true;
    for (let i = 0; i < 32; i++) {
        const p = { x: Math.round(1131 + (i%4)*69.5), y: Math.round(74 + Math.floor(i/4)*69.5) };
        if (meat_icon(crop, p)) view.items.push(p);
    }
    view.count = tooltip(crop, font);
    view.label = view.count > 0;
    return view;
}
