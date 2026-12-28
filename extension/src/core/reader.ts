import type { SlotIdentity } from "./slot_identity.ts";
import { average3, hp_pct, mp_pct } from "./bars.ts";
import { checked_amount, PixelFont } from "./font.ts";
import type { Amount } from "./font.ts";
import { gray, pgm } from "./pixels.ts";
import type { Crop } from "./pixels.ts";
import { PlaceReader } from "./place.ts";
import type { Place } from "./place.ts";
import { SlotFont, SlotNet, SlotTab } from "./slots.ts";
import type { SlotDetail, SlotValue } from "./slots.ts";

export interface Reading {
    hp_bar: number | null;
    mp_bar: number | null;
    hp: Amount | null;
    mp: Amount | null;
    place: Place | null;
    tab: number | null;
    slots: SlotValue[];
}

export interface ReadingReport extends Reading {
    source: "video" | "tab";
    at: number;
    width: number;
    height: number;
    game_height: number;
    average_ms: number;
    maximum_ms: number;
    warning: string;
}

export function empty_reading(): Reading {
    return {
        hp_bar: null,
        mp_bar: null,
        hp: null,
        mp: null,
        place: null,
        tab: null,
        slots: Array<SlotValue>(8).fill(null)
    };
}

export interface ReaderAssets {
    pixel: Uint8Array;
    place: Uint8Array;
    slot: Uint8Array;
    net: Uint8Array;
    identity?: SlotIdentity;
}

export interface ReaderSource {
    bars(): [number | null, number | null];
    amount(kind: "hp" | "mp", bar: number | null): Amount | null;
    name_pixels(): Uint32Array;
    place(px: Uint32Array): Place | null;
    tab(): number | null;
    slot(k: number): SlotValue;
}

function bar_pixels(crop: Crop, x: number, y: number, w: number) {
    const px = crop(x, y, w, 16);

    return average3((xx, yy) => px[(yy - y) * w + xx - x]!);
}

export class ScreenReader {
    private readonly pixel: PixelFont;
    private readonly places: PlaceReader;
    private readonly slots: SlotFont;
    private readonly identity?: SlotIdentity;

    constructor(assets: ReaderAssets) {
        this.identity = assets.identity;
        this.pixel = PixelFont.load(assets.pixel);
        this.places = new PlaceReader(pgm(assets.place));
        this.slots = new SlotFont(pgm(assets.slot), new SlotNet(assets.net));
    }

    source(crop: Crop): ReaderSource {
        return {
            bars: () => {
                const hp_avg = bar_pixels(crop, 312, 871, 318);
                const mp_avg = bar_pixels(crop, 747, 871, 306);
                const hp = hp_pct(315, 627, 878, 878, 1, hp_avg);
                const mp = mp_pct(750, 1050, 880, 880, 1, mp_avg);

                // 검은 화면과 단색 덮개를 MP 0%로 표시하지 않는다.
                let low = 255;
                let high = 0;

                for (let x = 755; x < 1050; x += 10) {
                    for (const y of [874, 878, 883]) {
                        const c = mp_avg(x, y);
                        const light = ((c >>> 16) + ((c >>> 8) & 255)
                            + (c & 255)) / 3;
                        low = Math.min(low, light);
                        high = Math.max(high, light);
                    }
                }

                if (mp === null || high - low < 10) {
                    return [hp, null];
                }

                // 숫자가 있는 화면과 비교하면 막대 끝이 늘 2%쯤 낮게 잡힌다.
                return [hp, mp > 0 ? Math.min(100, mp + 2) : 0];
            },
            amount: (kind, bar) => this.pixel.read(crop, kind, bar),
            name_pixels: () => crop(-4, 802, 228, 48),
            place: (px) => this.places.read(px)?.place ?? null,
            tab: () => SlotTab.read(gray(crop(1140, 835, 130, 35), 130)),
            slot: (k) => this.inspect_slot(crop, k).detail.value
        };
    }

    inspect_slot(crop: Crop, k: number) {
        const match = this.identity?.read(crop, k - 5);
        const id = match?.id ?? null;
        const detail = match && id && ["RET", "ARROW", "TELE", "TP", "RED", "WAFER", "WHET"].includes(id)
            ? this.aligned_slot(crop, k, match.dx, match.dy)
            : this.slot_detail(crop, k);
        return { id, detail };
    }

    aligned_slot(crop: Crop, k: number, dx: number, dy: number): SlotDetail {
        // 아이콘 중심 기준으로 일의 자리 근처만 비교한다. 옆 숫자를 끝자리로 읽지 않는다.
        const counts = new Map<number, number>();
        let first: SlotDetail | undefined;
        const bias = (k - 5) % 4 === 3 ? 2 : 0;
        for (const offset of [0, -1, 1, 2, -2]) {
            const detail = this.slot_detail((x, y, w, h) => crop(x + dx + bias + offset, y + dy, w, h), k);
            first ??= detail;
            if (typeof detail.value === "number") {
                const n = (counts.get(detail.value) ?? 0) + 1;
                counts.set(detail.value, n);
                if (n >= 3) return detail;
            }
        }
        if (counts.size === 1) {
            for (const [value, n] of counts) {
                if (n >= 2) return { value, range: { lo: value, hi: value } };
            }
        }
        return counts.size === 0 && first?.value === null ? first : { value: null, range: null };
    }

    slot_detail(crop: Crop, k: number): SlotDetail {
        return this.slots.read_detail(crop, k);
    }

    unit_price(crop: Crop, x: number, y: number): number | null {
        const left = Math.round(x) - 130;
        const top = Math.round(y) - 20;

        if (left < 0 || top < 0 || left + 150 > 1440 || top + 40 > 1080) {
            return null;
        }

        return this.pixel.price(gray(crop(left, top, 150, 40), 150));
    }

    buy_total(crop: Crop): number | null {
        return this.pixel.total(gray(crop(80, 600, 170, 40), 170));
    }

    exp(crop: Crop): { level: number | null; pct: number } | null {
        return this.pixel.exp(gray(crop(20, 860, 250, 42), 250));
    }

    // 실제 화면 자료 시험에서는 한 장의 판독 결과를 직접 확인한다.
    read_once(crop: Crop): Reading {
        const source = this.source(crop);
        const [hp_bar, mp_bar] = source.bars();
        const tab = source.tab();

        return {
            hp_bar,
            mp_bar,
            hp: source.amount("hp", hp_bar),
            mp: source.amount("mp", mp_bar),
            place: source.place(source.name_pixels()),
            tab,
            slots: Array.from({ length: 8 }, (_, i) =>
                tab === null ? null : source.slot(i + 5))
        };
    }
}

class Confirm<T> {
    private previous: T | null = null;
    private value: T | null = null;
    private at = -Infinity;
    private previous_at = -Infinity;
    private readonly ttl: number;

    constructor(ttl: number) {
        this.ttl = ttl;
    }

    feed(value: T | null, now: number): boolean {
        this.get(now);

        if (value === null) {
            this.previous = null;
            this.previous_at = -Infinity;
            return false;
        }

        if (value === this.previous && now - this.previous_at < this.ttl) {
            this.value = value;
            this.at = now;
            this.previous_at = now;
            return false;
        }

        if (this.value !== value) {
            this.value = null;
            this.at = -Infinity;
        }

        this.previous = value;
        this.previous_at = now;
        return true;
    }

    get(now: number): T | null {
        if (now - this.at >= this.ttl) {
            this.value = null;
        }

        if (now - this.previous_at >= this.ttl) {
            this.previous = null;
        }

        return this.value;
    }
}

class AmountMemory {
    private maximum = new Confirm<number>(5000);
    private value = new Confirm<string>(5000);

    feed(amount: Amount | null, bar: number | null, now: number): void {
        const valid = checked_amount(amount, bar);
        this.maximum.feed(valid?.maximum ?? null, now);
        this.value.feed(valid ? `${valid.current}/${valid.maximum}` : null, now);
    }

    get(now: number, bar: number | null): Amount | null {
        const maximum = this.maximum.get(now);
        const value = this.value.get(now);

        if (maximum === null || value === null) {
            return null;
        }

        const raw = value.split("/");

        if (Number(raw[1]) !== maximum) {
            return null;
        }

        return checked_amount({ current: Number(raw[0]), maximum }, bar);
    }
}

function name_changed(a: Uint32Array | null, b: Uint32Array): boolean {
    if (!a || a.length !== b.length) {
        return true;
    }

    let changed = 0;
    let samples = 0;

    for (let y = 8; y < 40; y += 2) {
        for (let x = 8; x < 220; x += 2) {
            const i = y * 228 + x;
            const p = a[i]!;
            const q = b[i]!;
            const d = Math.abs((p >>> 16) - (q >>> 16))
                + Math.abs(((p >>> 8) & 255) - ((q >>> 8) & 255))
                + Math.abs((p & 255) - (q & 255));

            if (d >= 105) {
                changed++;
            }

            samples++;
        }
    }

    return changed >= samples * 0.12;
}

function slot_memories(): Confirm<Exclude<SlotValue, null>>[] {
    return Array.from({ length: 8 }, () =>
        new Confirm<Exclude<SlotValue, null>>(10000));
}

export class ReadingManager {
    private hp_bar = new Confirm<number>(1000);
    private mp_bar = new Confirm<number>(1000);
    private hp = new AmountMemory();
    private mp = new AmountMemory();
    private name = new Confirm<Place>(10000);
    private tab = new Confirm<number>(10000);
    private slots = slot_memories();

    private observed_tab: number | null = null;
    private last_name: Uint32Array | null = null;
    private next_bar = -Infinity;
    private next_number = -Infinity;
    private next_name = -Infinity;
    private next_slots = -Infinity;
    private name_retry = false;
    private slot_retry = false;
    private last_time = -Infinity;

    due(now: number): boolean {
        return now >= Math.min(
            this.next_bar, this.next_number, this.next_name, this.next_slots
        );
    }

    read(now: number, source: ReaderSource): Reading {
        if (!Number.isFinite(now) || now < this.last_time) {
            throw new RangeError("읽기 시각을 확인해 주세요.");
        }

        this.last_time = now;
        let bars: [number | null, number | null] | null = null;
        let name_px: Uint32Array | null = null;

        if (now >= this.next_bar) {
            this.next_bar = now + 200;
            bars = source.bars();
            this.hp_bar.feed(bars[0], now);
            this.mp_bar.feed(bars[1], now);

            // 탭만 가볍게 확인하여 이전 탭 개수를 즉시 지운다.
            const tab = source.tab();

            if (tab !== this.observed_tab) {
                this.observed_tab = tab;
                this.tab = new Confirm<number>(10000);
                this.slots = slot_memories();
                this.next_slots = now;
                this.slot_retry = false;
            }

            this.tab.feed(tab, now);

            name_px = source.name_pixels();

            if (name_changed(this.last_name, name_px)) {
                this.next_name = now;
                this.name_retry = false;
            }
        }

        if (now >= this.next_number) {
            this.next_number = now + 1000;
            bars ??= source.bars();
            this.hp.feed(source.amount("hp", bars[0]), bars[0], now);
            this.mp.feed(source.amount("mp", bars[1]), bars[1], now);
        }

        if (now >= this.next_name) {
            const px = name_px ?? source.name_pixels();
            this.last_name = px.slice();
            const pending = this.name.feed(source.place(px), now);

            if (pending && !this.name_retry) {
                this.next_name = now + 500;
                this.name_retry = true;
            } else {
                this.next_name = now + 5000;
                this.name_retry = false;
            }
        }

        if (now >= this.next_slots) {
            let pending = false;

            if (this.observed_tab !== null) {
                const tab = source.tab();

                if (tab !== this.observed_tab) {
                    this.observed_tab = tab;
                    this.tab = new Confirm<number>(10000);
                    this.tab.feed(tab, now);
                    this.slots = slot_memories();
                    this.slot_retry = false;
                }

                if (tab !== null) {
                    for (let i = 0; i < 8; i++) {
                        const changed = this.slots[i]!.feed(source.slot(i + 5), now);
                        pending = pending || changed;
                    }
                }
            }

            if (pending && !this.slot_retry) {
                this.next_slots = now + 500;
                this.slot_retry = true;
            } else {
                this.next_slots = now + 3000;
                this.slot_retry = false;
            }
        }

        return this.result(now);
    }

    result(now: number): Reading {
        const hp_bar = this.hp_bar.get(now);
        const mp_bar = this.mp_bar.get(now);
        const tab = this.tab.get(now);

        return {
            hp_bar,
            mp_bar,
            hp: this.hp.get(now, hp_bar),
            mp: this.mp.get(now, mp_bar),
            place: this.name.get(now),
            tab,
            slots: this.slots.map((slot) => tab === null ? null : slot.get(now))
        };
    }
}
