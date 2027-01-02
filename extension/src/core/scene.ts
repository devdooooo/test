import { average3, hp_pct, mp_pct } from "./bars.ts";
import {
    is_user_template_name, USER_TEMPLATE_NAMES
} from "./eyes.ts";
import type {
    DamageView, DebuffId, PotionState, UserTemplate,
    UserTemplateName, UserTemplates
} from "./eyes.ts";
import { valid_templates } from "./user_templates.ts";
import { shop_list, shop_qty, read_weight } from "./shop_reading.ts";
import { blue_potion, DebuffReader, ExpRecoverReader } from "./buff_reading.ts";
import { game_crop, pgm } from "./pixels.ts";
import type {
    Hit, ImageName, Look, MenuLine, PortalView, Zone
} from "./eyes.ts";
import {
    blur, checkpoint, cut_gray, finish, half_gray, label_candidates,
    luminance, match, refine_labels, TimeSlice
} from "./match.ts";
import type { Peak, Work } from "./match.ts";
import { pixel, pnm, resize } from "./pixels.ts";
import type { Gray, Raster } from "./pixels.ts";
import type { Place } from "./place.ts";
import { portal_corner } from "./portal_corner.ts";
import type { Point, Rect } from "./ports.ts";

export const SHOP_NAMES = [
    "talk_tria", "shop_search", "sug_scroll", "filt_bless",
    "filt_opt", "res_row", "yes_no", "shop_row", "scroll_icon",
    "buy_btn", "buy_ok", "talk_town", "bius_title", "bius_buy",
    "talk_arrow", "arrow_npc", "arrow_title", "arrow_buy_btn", "row_silver",
    "row_tp", "row_cret", "row_ret", "arrow_buy_ok",
    "sell_btn", "sell_row", "sell_row2", "sell_ok",
    "pc_only", "ime_ko", "yes_no2",
    "inv_close", "dmg_lbl", "row_red", "row_whet", "party_earth", "party_elf",
    "party_end", "party_join", "party_left", "talk_giran", "talk_kent", "wh_brave",
    "wh_cancel", "wh_clan", "wh_devil", "wh_find", "wh_green", "wh_green2",
    "wh_mine", "wh_ok", "wh_speed", "wh_strong", "wh_title", "wh_wafer"
] as const;

const GRAY_NAMES = [
    ...SHOP_NAMES,
    "bookmark", "opt_land", "opt_abyss", "opt_step", "portal_title",
    "lbl_a", "lbl_b", "lbl_a2", "lbl_b2", "menu_restart",
    "menu_cancel", "time_over", "shadow_abyss",
    "talk_inn", "ora_npc", "ora_title", "ora_land", "ora_abyss",
    "ora_shadow", "ora_shadow_abyss", "ora_floor_ask",
    "ora_floor_row", "ora_fl1", "ora_fl2",
    "innkeeper", "rent", "already", "qty_ok", "rented", "enter_room"
] as const;

const COLOR_NAMES = [
    "shadow_hdr", "equip1", "equip2", "zone_safe", "zone_combat_c"
] as const;

type ColorName = typeof COLOR_NAMES[number];
type TemplateName = typeof GRAY_NAMES[number] | ColorName | "portal";
type ShopName = typeof SHOP_NAMES[number];
type ExtraName = ShopName | "portal" | "portal_clean" | "blue_potion" | "exp_recover"
    | "debuff_silence" | "debuff_curse_paralyze" | "debuff_decay_potion"
    | `sq_${number}`;

export type SceneAssets =
    Record<Exclude<TemplateName, ShopName | "portal">, Uint8Array>
    & Partial<Record<ExtraName, Uint8Array>>;

export interface PlaceInput {
    place: Place | null;
    other_place: boolean;
}

const DIALOG: Rect = { x: 0, y: 0, width: 580, height: 720 };
const GAME: Rect = { x: 0, y: 0, width: 1440, height: 850 };
const LABELS: Rect = { x: 0, y: 0, width: 1440, height: 860 };
const CHAT: Rect = { x: 110, y: 920, width: 1040, height: 150 };
const EQUIP: Rect = { x: 1000, y: 820, width: 440, height: 260 };
const TIME_OVER: Rect = { x: 240, y: 870, width: 910, height: 208 };

const SPECS: Record<ImageName, readonly [Rect, number]> = {
    bookmark: [DIALOG, 0.85],
    opt_land: [DIALOG, 0.85],
    opt_abyss: [DIALOG, 0.92],
    opt_step: [DIALOG, 0.85],
    portal_title: [DIALOG, 0.85],
    shadow_hdr: [DIALOG, 0.72],
    shadow_abyss: [DIALOG, 0.75],
    menu_restart: [GAME, 0.8],
    menu_cancel: [GAME, 0.8],
    time_over: [TIME_OVER, 0.75],
    talk_inn: [DIALOG, 0.85],
    ora_npc: [GAME, 0.85],
    ora_title: [DIALOG, 0.88],
    ora_land: [DIALOG, 0.88],
    ora_abyss: [DIALOG, 0.90],
    ora_shadow: [DIALOG, 0.90],
    ora_shadow_abyss: [DIALOG, 0.90],
    ora_floor_ask: [DIALOG, 0.80],
    ora_floor_row: [DIALOG, 0.82],
    ora_fl1: [DIALOG, 0.60],
    ora_fl2: [DIALOG, 0.60],
    innkeeper: [GAME, 0.78],
    // 바로 아래 "홀을 대여한다"가 0.89까지 나와서 높게 둔다.
    rent: [DIALOG, 0.94],
    already: [DIALOG, 0.85],
    qty_ok: [GAME, 0.80],
    rented: [DIALOG, 0.85],
    enter_room: [DIALOG, 0.85],
    talk_tria: [DIALOG, 0.88],
    shop_search: [DIALOG, 0.85],
    sug_scroll: [{ x: 0, y: 92, width: 350, height: 108 }, 0.88],
    filt_bless: [DIALOG, 0.88],
    filt_opt: [{ x: 0, y: 140, width: 350, height: 120 }, 0.90],
    res_row: [{ x: 0, y: 130, width: 350, height: 530 }, 0.93],
    yes_no: [{ x: 650, y: 940, width: 600, height: 135 }, 0.88],
    shop_row: [DIALOG, 0.93],
    scroll_icon: [DIALOG, 0.90],
    buy_btn: [{ x: 0, y: 560, width: 550, height: 140 }, 0.88],
    buy_ok: [{ x: 0, y: 900, width: 1250, height: 180 }, 0.88],
    talk_arrow: [DIALOG, 0.88],
    arrow_npc: [{ x: 340, y: 60, width: 900, height: 640 }, 0.82],
    arrow_title: [{ x: 0, y: 0, width: 440, height: 120 }, 0.88],
    arrow_buy_btn: [DIALOG, 0.88],
    row_silver: [DIALOG, 0.90],
    talk_town: [DIALOG, 0.88],
    // 실제 PC 화면으로 확인 필요
    bius_title: [DIALOG, 0.88],
    bius_buy: [DIALOG, 0.85],
    row_tp: [DIALOG, 0.90],
    row_cret: [DIALOG, 0.92],
    // 고른 줄은 파란 바탕이라 0.887이었다. 비슷한 줄은 자리로 거른다.
    row_ret: [DIALOG, 0.88],
    arrow_buy_ok: [{ x: 250, y: 560, width: 330, height: 140 }, 0.80],
    sell_btn: [DIALOG, 0.85],
    sell_row: [DIALOG, 0.88],
    sell_row2: [DIALOG, 0.88],
    sell_ok: [{ x: 250, y: 560, width: 330, height: 140 }, 0.80],
    // 채팅창 왼쪽 끝에서 시작하는 줄만. 다른 사람 말은 이름만큼 오른쪽에서 시작한다.
    pc_only: [{ x: 246, y: 900, width: 282, height: 160 }, 0.70],
    // 채팅 입력칸의 한글 입력 표시
    ime_ko: [{ x: 240, y: 1035, width: 60, height: 45 }, 0.85],
    // 아래는 폰 ATS 매니저의 그림이다. 폰 화면 x에서 450을 빼면 PC 자리가 된다.
    inv_close: [{ x: 980, y: 0, width: 140, height: 60 }, 0.80],
    dmg_lbl: [{ x: 1080, y: 60, width: 360, height: 660 }, 0.75],
    row_red: [DIALOG, 0.90],
    row_whet: [DIALOG, 0.88],
    talk_kent: [DIALOG, 0.88],
    talk_giran: [DIALOG, 0.85],
    party_elf: [{ x: 250, y: 60, width: 1000, height: 640 }, 0.75],
    party_join: [CHAT, 0.85],
    party_earth: [CHAT, 0.85],
    party_left: [CHAT, 0.85],
    party_end: [CHAT, 0.88],
    wh_title: [{ x: 0, y: 0, width: 310, height: 120 }, 0.82],
    wh_find: [DIALOG, 0.82],
    wh_mine: [DIALOG, 0.82],
    wh_clan: [DIALOG, 0.82],
    wh_ok: [DIALOG, 0.85],
    wh_cancel: [DIALOG, 0.85],
    wh_strong: [DIALOG, 0.82],
    wh_speed: [DIALOG, 0.82],
    wh_green2: [DIALOG, 0.82],
    wh_green: [DIALOG, 0.82],
    wh_brave: [DIALOG, 0.82],
    wh_wafer: [DIALOG, 0.82],
    wh_devil: [DIALOG, 0.82],
    portal: [GAME, 0.72]
};

const ORACLE_CHOICES = [
    "ora_land", "ora_abyss", "ora_shadow", "ora_shadow_abyss"
] as const;

function rivals(name: ImageName): readonly ImageName[] {
    if (name === "opt_land") {
        return ["opt_abyss"];
    }

    if (ORACLE_CHOICES.some((item) => item === name)) {
        return ORACLE_CHOICES.filter((item) => item !== name);
    }

    return [];
}

const PW = 196;
const PH = 252;
const HALF_W = 98;
const HALF_H = 126;
const ANGLE = -22 * Math.PI / 180;
const COS = Math.cos(ANGLE);
const SIN = Math.sin(ANGLE);

function full_rect(image: Raster): Rect {
    return { x: 0, y: 0, width: image.width, height: image.height };
}

function red_blue(image: Raster): Gray {
    const v = new Float32Array(image.width * image.height);

    for (let i = 0; i < v.length; i++) {
        const p = i * image.channels;
        v[i] = image.data[p]! - image.data[p + 2]!;
    }

    return { w: image.width, h: image.height, v };
}

function check_frame(image: Raster): void {
    if (image.width !== 1440 || image.height !== 1080
        || image.channels !== 4 || image.data.length < 1440 * 1080 * 4) {
        throw new RangeError("1440×1080 네 채널 화면이 필요합니다.");
    }
}

function bars(image: Raster): [number | null, number | null] {
    const avg = average3((x, y) => pixel(image, x, y));
    const hp = hp_pct(315, 627, 878, 878, 1, avg);
    const mp = mp_pct(750, 1050, 880, 880, 1, avg);
    let low = 255;
    let high = 0;

    for (let x = 755; x < 1050; x += 10) {
        for (const y of [874, 878, 883]) {
            const c = avg(x, y);
            const light = ((c >>> 16) + ((c >>> 8) & 255) + (c & 255)) / 3;
            low = Math.min(low, light);
            high = Math.max(high, light);
        }
    }

    return [
        hp,
        mp === null || high - low < 10
            ? null : mp > 0 ? Math.min(100, mp + 2) : 0
    ];
}

function ats_state(image: Raster, center: Point): [boolean, boolean] {
    let red = 0;
    let orange = 0;
    let icon_n = 0;
    let time_n = 0;

    for (let y = center.y - 35; y <= center.y + 35; y += 2) {
        for (let x = center.x - 35; x <= center.x + 35; x += 2) {
            const c = pixel(image, x, y);
            const r = c >>> 16;
            const g = (c >>> 8) & 255;
            const b = c & 255;

            if (r >= 150 && r - Math.max(g, b) >= 70) {
                red++;
            }

            icon_n++;
        }
    }

    for (let y = center.y + 28; y <= center.y + 52; y += 2) {
        for (let x = center.x - 110; x <= center.x + 110; x += 2) {
            const c = pixel(image, x, y);
            const r = c >>> 16;
            const g = (c >>> 8) & 255;
            const b = c & 255;

            if (r >= 150 && r - g >= 35 && r - b >= 40) {
                orange++;
            }

            time_n++;
        }
    }

    return [
        red >= Math.max(6, Math.floor(icon_n * 0.03)),
        orange >= Math.max(8, Math.floor(time_n * 0.03))
    ];
}

function black_ratio(image: Raster): number {
    let count = 0;

    for (let y = 60; y < 640; y += 10) {
        for (let x = 100; x < 1340; x += 10) {
            const c = pixel(image, x, y);
            const gray = ((c >>> 16) * 4899 + ((c >>> 8) & 255) * 9617
                + (c & 255) * 1868 + 8192) >> 14;

            if (gray <= 12) {
                count++;
            }
        }
    }

    return count / (124 * 58);
}

function yellow(image: Raster, rect: Rect, warm = 18): boolean {
    let difference = 0;
    let n = 0;
    const right = Math.min(image.width - 1, rect.x + rect.width);
    const bottom = Math.min(image.height - 1, rect.y + rect.height);

    for (let y = rect.y; y <= bottom; y += 2) {
        for (let x = rect.x; x <= right; x += 2) {
            const c = pixel(image, x, y);
            const r = c >>> 16;
            const g = (c >>> 8) & 255;
            const b = c & 255;

            if (r + g + b >= 393) {
                difference += r - b;
                n++;
            }
        }
    }

    return n >= 20 && difference >= n * warm;
}

function inside_ellipse(x: number, y: number): boolean {
    const u = (x * COS + y * SIN) / 74;
    const v = (y * COS - x * SIN) / 114;
    return u * u + v * v <= 1;
}

interface PortalPatch {
    at: number;
    gray: Uint8Array;
    purple: Uint8Array;
    saturated: Uint8Array;
    median: number;
    body: boolean;
    left: number;
    top: number;
}

function* portal_patch(
    image: Raster,
    label: Point,
    at: number,
    clock: TimeSlice
): Work<PortalPatch | null> {
    const left = label.x + 81 - HALF_W;
    const top = label.y + 188 - HALF_H;

    if (left < 0 || top < 0 || left + PW > image.width
        || top + PH > image.height) {
        return null;
    }

    const gray = new Uint8Array(PW * PH);
    const purple = new Uint8Array(PW * PH);
    const saturated = new Uint8Array(PW * PH);
    const hist = new Uint32Array(256);
    let count = 0;
    let body_count = 0;
    let body_purple = 0;
    let body_sum = 0;

    for (let y = 0; y < PH; y++) {
        for (let x = 0; x < PW; x++) {
            const i = y * PW + x;
            const c = pixel(image, left + x, top + y);
            const r = c >>> 16;
            const g = (c >>> 8) & 255;
            const b = c & 255;
            const high = Math.max(r, g, b);
            const low = Math.min(r, g, b);
            const value = (r * 4899 + g * 9617 + b * 1868 + 8192) >> 14;
            const dx = x - HALF_W;
            const dy = y - HALF_H;

            gray[i] = value;
            purple[i] = Number(b - g >= 12 && r - g >= 3);
            saturated[i] = Number(high > 0
                && Math.round((high - low) * 255 / high) > 90);

            if (inside_ellipse(dx, dy)) {
                hist[value] = hist[value]! + 1;
                count++;
            }

            if (dx >= -94 && dx < 94 && dy >= -114 && dy < 114
                && inside_ellipse(dx + 0.5, dy + 0.5)) {
                body_count++;
                body_purple += purple[i]!;
                body_sum += r + g + b;
            }
        }

        if ((y & 15) === 15) {
            yield* checkpoint(clock);
        }
    }

    let median = 0;
    let acc = 0;

    while (median < 255 && acc + hist[median]! < Math.floor(count / 2)) {
        acc += hist[median]!;
        median++;
    }

    return {
        at, gray, purple, saturated, median, left, top,
        body: body_count > 0 && body_purple >= body_count * 0.04
            && body_sum >= body_count * 3 * 60
    };
}

// 수평과 수직으로 나누어 3×3 열기를 한다.
function* morphology(
    source: Uint8Array,
    grow: boolean,
    clock: TimeSlice
): Work<Uint8Array> {
    let input = source;

    for (let pass = 0; pass < 2; pass++) {
        const out = new Uint8Array(PW * PH);
        const step = pass === 0 ? 1 : PW;
        const size = pass === 0 ? PW : PH;

        for (let y = 0; y < PH; y++) {
            for (let x = 0; x < PW; x++) {
                const i = y * PW + x;
                const p = pass === 0 ? x : y;
                const a = input[p === 0 ? i : i - step]!;
                const b = input[i]!;
                const c = input[p + 1 === size ? i : i + step]!;

                out[i] = grow ? a | b | c : a & b & c;
            }

            if ((y & 31) === 31) {
                yield* checkpoint(clock);
            }
        }

        input = out;
    }

    return input;
}

// 줄마다 누적합을 만들어 지름 25인 타원으로 넓힌다.
function* expand(
    mask: Uint8Array,
    clock: TimeSlice
): Work<Uint8Array> {
    const stride = PW + 1;
    const sums = new Uint16Array(stride * PH);
    const out = new Uint8Array(PW * PH);
    const radii = Array.from({ length: 25 }, (_, i) =>
        Math.round(Math.sqrt(144 - (i - 12) ** 2)));

    for (let y = 0; y < PH; y++) {
        let sum = 0;

        for (let x = 0; x < PW; x++) {
            sum += mask[y * PW + x]!;
            sums[y * stride + x + 1] = sum;
        }
    }

    for (let y = 0; y < PH; y++) {
        for (let dy = Math.max(-12, -y); dy <= Math.min(12, PH - 1 - y); dy++) {
            const row = (y + dy) * stride;
            const radius = radii[dy + 12]!;

            for (let x = 0; x < PW; x++) {
                const a = row + Math.max(0, x - radius);
                const b = row + Math.min(PW, x + radius + 1);

                if (sums[b]! !== sums[a]!) {
                    out[y * PW + x] = 1;
                }
            }
        }

        if ((y & 7) === 7) {
            yield* checkpoint(clock);
        }
    }

    return out;
}

// OpenCV의 5×5 L2 거리 가중치를 사용한다.
const DISTANCE_STEPS: readonly (readonly [number, number])[] = [
    [-1, 1],
    [-PW, 1],
    [-PW - 1, 1.4],
    [-PW + 1, 1.4],
    [-2 * PW - 1, 2.1969],
    [-2 * PW + 1, 2.1969],
    [-PW - 2, 2.1969],
    [-PW + 2, 2.1969]
];

function* choose_point(
    patch: PortalPatch,
    before: Uint8Array | null,
    avoid: readonly Point[],
    clean: Gray | null,
    clock: TimeSlice
): Work<PortalView["pick"]> {
    const mask = new Uint8Array(PW * PH);

    for (let i = 0; i < mask.length; i++) {
        const value = patch.gray[i]!;
        const moved = before !== null && Math.abs(before[i]! - value) > 35;
        const bad = (value < patch.median - 45 || patch.saturated[i] === 1)
            && patch.purple[i] === 0;

        mask[i] = Number(moved || bad);
    }

    yield* checkpoint(clock);

    const eroded = yield* morphology(mask, false, clock);
    const opened = yield* morphology(eroded, true, clock);
    const blocked = yield* expand(opened, clock);

    // 피할 좌표는 이름표 왼쪽 위 기준이다.
    for (const point of avoid) {
        const cx = Math.round(point.x - 81 + HALF_W);
        const cy = Math.round(point.y - 188 + HALF_H);

        for (let y = Math.max(0, cy - 24); y <= Math.min(PH - 1, cy + 24); y++) {
            for (let x = Math.max(0, cx - 24); x <= Math.min(PW - 1, cx + 24); x++) {
                if ((x - cx) ** 2 + (y - cy) ** 2 <= 24 ** 2) {
                    blocked[y * PW + x] = 1;
                }
            }
        }
    }

    const distance = new Float32Array(PW * PH);
    let visible = 0;

    for (let y = 4; y < PH - 4; y++) {
        for (let x = 4; x < PW - 4; x++) {
            const i = y * PW + x;

            if (!blocked[i]) {
                distance[i] = 10000;
                visible++;
            }
        }
    }

    if (visible === 0) {
        return null;
    }

    for (const direction of [1, -1]) {
        for (let row = 4; row < PH - 4; row++) {
            const y = direction === 1 ? row : PH - 1 - row;

            for (let col = 4; col < PW - 4; col++) {
                const x = direction === 1 ? col : PW - 1 - col;
                const i = y * PW + x;
                let d = distance[i]!;

                if (d === 0) {
                    continue;
                }

                for (const [offset, cost] of DISTANCE_STEPS) {
                    d = Math.min(d, distance[i + direction * offset]! + cost);
                }

                distance[i] = d;
            }

            if ((row & 7) === 7) {
                yield* checkpoint(clock);
            }
        }
    }

    let best = 0;

    for (let i = 1; i < distance.length; i++) {
        if (distance[i]! > distance[best]!) {
            best = i;
        }
    }

    // 비어 있는 모서리를 먼저 누르고, 네 곳이 다 막혔을 때만 가장 안쪽 자리를 쓴다.
    const corner = portal_corner(
        { w: PW, h: PH, v: patch.gray }, clean,
        avoid.map((point) => ({ x: point.x - 81, y: point.y - 188 })),
        (x, y) => distance[y * PW + x]! >= 10
    );
    yield* checkpoint(clock);

    if (corner) {
        best = (HALF_H + corner.y) * PW + HALF_W + corner.x;
    }

    return {
        x: patch.left + best % PW,
        y: patch.top + Math.floor(best / PW),
        free: distance[best]!,
        visible: visible / (4 * 94 * 122)
    };
}

interface Label extends Point {
    score: number;
}

export class SceneReader {
    private readonly templates = new Map<TemplateName, Gray>();
    private readonly colors = new Map<ColorName, Raster>();
    private readonly soft = new Map<TemplateName, Gray>();
    private readonly small_labels = new Map<string, Gray>();
    private readonly ats_center: Point;
    private readonly assets: SceneAssets;
    private readonly originals = new Map<UserTemplateName, Gray>();
    private user = new Map<UserTemplateName, Gray>();
    private quantity: Gray[] | null = null;
    private potion: Gray | null = null;
    private recovery: ExpRecoverReader | null = null;
    private debuff: DebuffReader | null = null;
    private previous: { at: number; gray: Uint8Array } | null = null;
    private readonly clean: Gray | null;

    constructor(assets: SceneAssets, ats_center: Point = { x: 690, y: 740 }) {
        if (!Number.isInteger(ats_center.x) || !Number.isInteger(ats_center.y)
            || ats_center.x < 0 || ats_center.x >= 1440
            || ats_center.y < 0 || ats_center.y >= 1080) {
            throw new RangeError("ATS 중심 좌표를 확인해 주세요.");
        }

        this.ats_center = { ...ats_center };
        this.assets = assets;
        this.clean = assets.portal_clean ? pgm(assets.portal_clean) : null;

        for (const name of GRAY_NAMES) {
            const bytes = assets[name];

            if (!bytes) {
                if (SHOP_NAMES.some((item) => item === name)) {
                    continue;
                }

                throw new Error(`${name} 그림이 없습니다.`);
            }

            const image = pnm(bytes);

            if (!("v" in image)) {
                throw new Error(`${name} 회색 그림이 필요합니다.`);
            }

            this.templates.set(name, image);
        }

        // PC의 기존 포탈 이름표 첫 조각을 등록 기준으로 사용한다.
        this.templates.set("portal", assets.portal
            ? pgm(assets.portal) : this.templates.get("lbl_a")!);

        for (const name of USER_TEMPLATE_NAMES) {
            const tpl = this.templates.get(name);

            if (tpl) {
                this.originals.set(name, tpl);
            }
        }

        for (const name of COLOR_NAMES) {
            const image = pnm(assets[name]);

            if ("v" in image) {
                throw new Error(`${name} 컬러 그림이 필요합니다.`);
            }

            this.colors.set(name, image);
            this.templates.set(name, name.startsWith("zone_")
                ? red_blue(image)
                : finish(luminance(image, full_rect(image))));
        }
    }

    template_size(name: UserTemplateName): { w: number; h: number } | undefined {
        const tpl = this.originals.get(name);
        return tpl ? { w: tpl.w, h: tpl.h } : undefined;
    }

    set_templates(items: UserTemplates): boolean {
        if (!valid_templates(items, (name) => this.template_size(name))) {
            return false;
        }

        const next = new Map<UserTemplateName, Gray>();

        for (const name of USER_TEMPLATE_NAMES) {
            const item = items[name];

            if (item) {
                next.set(name, {
                    w: item.w,
                    h: item.h,
                    v: Float32Array.from(item.v)
                });
            }
        }

        // 전부 검사한 뒤 한 번에 교체한다.
        this.user = next;
        this.soft.clear();
        this.small_labels.clear();
        this.previous = null;
        return true;
    }

    private _template(name: TemplateName): Gray | undefined {
        if (name === "lbl_a" && this.user.has("portal")) {
            return this.user.get("portal");
        }

        return is_user_template_name(name)
            ? this.user.get(name) ?? this.templates.get(name)
            : this.templates.get(name);
    }

    *crop_template(
        image: Raster,
        name: UserTemplateName,
        point: Point
    ): Work<UserTemplate | null> {
        check_frame(image);
        const size = this.template_size(name);

        if (!size || !Number.isFinite(point.x) || !Number.isFinite(point.y)) {
            return null;
        }

        const { w, h } = size;
        const x = Math.round(point.x) - Math.floor(w / 2);
        const y = Math.round(point.y) - Math.floor(h / 2);

        if (x < 0 || y < 0 || x + w > 1440 || y + h > 1080) {
            return null;
        }

        const g = yield* luminance(image, { x, y, width: w, height: h });
        return { w, h, v: Array.from(g.v) };
    }

    *shop_qty(image: Raster, point: Point, minimum = 0.75): Work<number | null> {
        check_frame(image);

        if (!this.quantity) {
            const templates: Gray[] = [];

            for (let i = 0; i < 10; i++) {
                const bytes = this.assets[`sq_${i}`];

                if (!bytes) {
                    return null;
                }

                templates.push(pgm(bytes));
            }

            this.quantity = templates;
        }

        return yield* shop_qty(
            game_crop(image, full_rect(image)), point, this.quantity, minimum
        );
    }

    /** 무기 설명의 '손상도: N'. 글자가 없으면 손상이 없는 것이다. */
    *damage(image: Raster): Work<DamageView> {
        const hit = (yield* this.find(image, "dmg_lbl"))
            .sort((a, b) => b.score - a.score)[0];

        if (!hit) {
            return { label: false, value: null };
        }

        // 설명 글씨는 상점 숫자와 모양이 조금 달라 기준을 낮춘다.
        const value = yield* this.shop_qty(image, { x: hit.x + 64, y: hit.y }, 0.6);
        return { label: true, value };
    }

    *debuffs(image: Raster, only?: DebuffId): Work<DebuffId[]> {
        check_frame(image);

        if (!this.debuff) {
            const sources: [DebuffId, Raster][] = [];

            for (const [id, name] of [
                ["silence", "debuff_silence"],
                ["curse", "debuff_curse_paralyze"],
                ["decay", "debuff_decay_potion"]
            ] as const) {
                const source = this.assets[name] ? pnm(this.assets[name]) : null;

                if (!source || "v" in source) {
                    return [];
                }

                sources.push([id, source]);
            }

            this.debuff = new DebuffReader(sources);
        }

        return yield* this.debuff.read(image, only);
    }

    weight(image: Raster): number | null {
        check_frame(image);
        return read_weight(image);
    }

    *shop_list(image: Raster): Work<Uint8Array> {
        check_frame(image);
        return yield* shop_list(image);
    }

    *blue_potion(image: Raster): Work<PotionState> {
        check_frame(image);

        if (!this.assets.blue_potion) {
            return "UNKNOWN";
        }

        this.potion ??= pgm(this.assets.blue_potion);

        return yield* blue_potion(
            game_crop(image, full_rect(image)), this.potion
        );
    }

    *exp_recover(image: Raster): Work<boolean | null> {
        check_frame(image);

        if (!this.assets.exp_recover) {
            return null;
        }

        if (!this.recovery) {
            const source = pnm(this.assets.exp_recover);

            if ("v" in source) {
                return null;
            }

            this.recovery = new ExpRecoverReader(source);
        }

        return yield* this.recovery.read(image);
    }

    private *read_zone(image: Raster, clock: TimeSlice): Work<Zone> {
        // 오른쪽 30칸은 PC 화면 밖이므로 마지막 화소를 연장한다.
        const px = resize(image, {
            x: 1210, y: 796, width: 260, height: 60
        }, 130, 30);
        const area: Gray = {
            w: 130,
            h: 30,
            v: Float32Array.from(px, (c) => (c >>> 16) - (c & 255))
        };

        let white = 0;
        let pink = 0;
        let n = 0;

        for (let y = 809; y < 843; y += 2) {
            for (let x = 1248; x < 1436; x += 2) {
                const c = pixel(image, x, y);
                const r = c >>> 16;
                const g = (c >>> 8) & 255;
                const b = c & 255;

                if (Math.min(r, g, b) >= 225) {
                    white++;
                }

                if (r - g >= 25 && r - b >= 8 && r >= 150 && g <= 215) {
                    pink++;
                }

                n++;
            }
        }

        const options = { exact: true, limit: 1 };
        const safe = (yield* match(area, this.templates.get("zone_safe")!,
            -1, options, clock))[0];
        const combat = (yield* match(area, this.templates.get("zone_combat_c")!,
            -1, options, clock))[0];
        const min = white / n >= 0.035 ? 0.65 : 0.55;
        const s = safe?.score ?? -1;
        const c = combat?.score ?? -1;

        if (s >= min && s - c >= 0.12 && (safe?.std ?? 0) >= 5) {
            return "SAFE";
        }

        if (c >= min && c - s >= 0.12 && (combat?.std ?? 0) >= 5) {
            return "COMBAT";
        }

        return white / n >= 0.035 && pink / n < 0.02 ? "NORMAL" : "UNKNOWN";
    }

    *look(
        image: Raster,
        at: number,
        sequence: number,
        location: PlaceInput = { place: null, other_place: false }
    ): Work<Look> {
        check_frame(image);
        const clock = new TimeSlice();
        const [hp, mp] = bars(image);
        const [ats, ats_time] = ats_state(image, this.ats_center);
        const black = black_ratio(image);
        yield* checkpoint(clock);

        const zone = yield* this.read_zone(image, clock);

        return {
            at, sequence, hp, mp, ats, ats_time, black,
            zone,
            zone_seen: zone !== "UNKNOWN",
            town_combat: false,
            place: location.place,
            other_place: location.other_place
        };
    }

    *find(image: Raster, name: ImageName): Work<Hit[]> {
        check_frame(image);
        const clock = new TimeSlice();
        const [rect, threshold] = SPECS[name];
        const tpl = this._template(name);

        if (!tpl) {
            return [];
        }

        const area = yield* luminance(image, rect, clock);
        let peaks = yield* match(area, tpl, threshold, {
            limit: 4096
        }, clock);

        // 마우스가 올라간 Yes는 흰 글자로 바뀐다.
        if (name === "yes_no" && peaks.length === 0) {
            const hover = this.templates.get("yes_no2");

            if (hover) {
                peaks = yield* match(area, hover, threshold, {}, clock);
            }
        }

        const hits: Hit[] = [];

        for (const p of peaks) {
            const left = rect.x + p.x;
            const top = rect.y + p.y;

            // 같은 줄의 다른 사냥터 그림이 더 잘 맞으면 후보에서 뺀다.
            let rejected = false;

            for (const rival_name of rivals(name)) {
                const rival = this._template(rival_name)!;
                const x = Math.max(0, p.x - 12);
                const y = Math.max(0, p.y - 6);
                const w = Math.min(area.w - x, rival.w + 24);
                const h = Math.min(area.h - y, rival.h + 12);

                if (w < rival.w || h < rival.h) {
                    continue;
                }

                const around = cut_gray(area, x, y, w, h);
                const minimum = name === "opt_land" ? 0.92 : p.score;

                const other = (yield* match(around, rival, minimum,
                    { exact: true, limit: 1 }, clock))[0];

                if (other && other.score > p.score) {
                    rejected = true;
                    break;
                }
            }

            if (rejected) {
                continue;
            }

            const box = { x: left, y: top, width: tpl.w, height: tpl.h };
            // 폰 영상에서는 압축 때문에 안내 글의 노란빛이 22까지 옅어졌다.
            const colored = yellow(image, box, name === "pc_only" ? 8 : 18);

            // 안내 글은 노란빛이다. 흰 글자는 다른 사람 말일 수 있다.
            if (name === "pc_only" && !colored) {
                continue;
            }

            hits.push({
                x: left + Math.floor(tpl.w / 2),
                y: top + Math.floor(tpl.h / 2),
                left, top,
                width: tpl.w,
                height: tpl.h,
                score: p.score,
                yellow: colored
            });

            yield* checkpoint(clock);
        }

        if (name === "rent" && !hits.length) {
            // 흐린 영상에서는 입장 줄을 기준으로 방과 홀 두 줄을 함께 대조한다.
            const entries = yield* this.find(image, "enter_room");
            if (entries.length !== 1) return [];
            const entry = entries[0]!;
            const rows = yield* match(area, tpl, 0.78, { limit: 4096 }, clock);
            const row = (offset: number) => rows.filter(p =>
                Math.abs(rect.x + p.x - entry.left) <= 3
                && Math.abs(rect.y + p.y + offset - entry.top) <= 2);
            const rooms = row(77);
            const halls = row(51);
            if (rooms.length !== 1 || halls.length !== 1) return [];
            const room = rooms[0]!;
            if (room.score < 0.90 || room.score < halls[0]!.score + 0.04) return [];
            const left = rect.x + room.x;
            const top = rect.y + room.y;
            const box = { left, top, width: tpl.w, height: tpl.h };
            if (!yellow(image, { x: left, y: top, width: tpl.w, height: tpl.h }, 18)) return [];
            hits.push({ ...box, x: left + Math.floor(tpl.w / 2), y: top + Math.floor(tpl.h / 2),
                score: room.score, yellow: true });
        }

        return hits.sort((a, b) =>
            a.top - b.top || b.score - a.score || a.left - b.left);
    }

    private *label_template(
        name: TemplateName,
        wide: boolean,
        clock: TimeSlice
    ): Work<Gray> {
        const tpl = this._template(name)!;

        if (!wide) {
            return tpl;
        }

        const saved = this.soft.get(name);

        if (saved) {
            return saved;
        }

        const result = yield* blur(tpl, clock);
        this.soft.set(name, result);
        return result;
    }

    private *small_label(
        name: TemplateName,
        wide: boolean,
        clock: TimeSlice
    ): Work<Gray> {
        const key = `${name}_${wide ? 1 : 0}`;
        const saved = this.small_labels.get(key);

        if (saved) {
            return saved;
        }

        const tpl = yield* this.label_template(name, wide, clock);
        const small = yield* half_gray(tpl, clock);
        this.small_labels.set(key, small);
        return small;
    }

    private *labels(
        area: Gray,
        small: Gray,
        wide: boolean,
        clock: TimeSlice
    ): Work<Label[]> {
        const out: Label[] = [];
        const pairs = this.user.has("portal")
            ? [["lbl_a", "lbl_b"]] as const
            : [
                ["lbl_a", "lbl_b"],
                ["lbl_a2", "lbl_b2"]
            ] as const;
        const templates: Gray[] = [];

        for (const [an] of pairs) {
            templates.push(yield* this.small_label(an, wide, clock));
        }

        const candidates = yield* label_candidates(
            small, templates, wide, clock
        );

        for (let i = 0; i < pairs.length; i++) {
            const [an, bn] = pairs[i]!;
            const points = candidates[i]!;

            if (points.length === 0) {
                continue;
            }

            const a = yield* this.label_template(an, wide, clock);
            const b = yield* this.label_template(bn, wide, clock);
            const peaks = yield* refine_labels(
                area, a, points, wide ? 0.42 : 0.5, wide ? 10 : 6, clock
            );

            for (const p of peaks) {
                if (p.y < 80 && p.x < 580) {
                    continue;
                }

                const x = p.x + 84;
                const y = p.y - 8;

                if (y < 0 || x + b.w + 24 > area.w
                    || y + b.h + 16 > area.h) {
                    continue;
                }

                const part = cut_gray(area, x, y, b.w + 24, b.h + 16);
                const second = (yield* match(part, b, -1,
                    { exact: true, limit: 1 }, clock))[0];

                if (!second) {
                    continue;
                }

                const score = (p.score + second.score) / 2;

                if (score >= (wide ? 0.5 : 0.6)) {
                    out.push({ x: p.x, y: p.y, score });
                }
            }
        }

        return out.sort((a, b) => b.score - a.score);
    }

    *portal(
        image: Raster,
        at: number,
        previous: boolean,
        avoid: readonly Point[] = []
    ): Work<PortalView | null> {
        check_frame(image);
        const clock = new TimeSlice();
        const area = yield* luminance(image, LABELS, clock);
        const prior = previous ? this.previous : null;

        for (const wide of [false, true]) {
            const source = wide ? yield* blur(area, clock) : area;
            const small = yield* half_gray(source, clock);
            const labels = yield* this.labels(source, small, wide, clock);

            for (const candidate of labels) {
                const label = { x: candidate.x, y: candidate.y };
                const patch = yield* portal_patch(image, label, at, clock);

                if (!patch) {
                    if (!wide) {
                        this.previous = null;
                        return { at, label, clear: true, pick: null };
                    }

                    continue;
                }

                if (wide && !patch.body) {
                    continue;
                }

                const before = prior && at - prior.at >= 150
                    ? prior.gray : null;
                const pick = yield* choose_point(
                    patch, before, avoid, this.clean, clock
                );

                if (!prior || at - prior.at >= 150 || at < prior.at) {
                    this.previous = { at, gray: patch.gray };
                }

                return { at, label, clear: !wide, pick };
            }
        }

        this.previous = null;
        return null;
    }

    *equip(image: Raster): Work<1 | 2 | null> {
        check_frame(image);
        const clock = new TimeSlice();
        const area = yield* luminance(image, EQUIP, clock);
        const one = this.templates.get("equip1")!;
        const two = this.templates.get("equip2")!;
        let best: Peak | undefined;

        for (const tpl of [one, two]) {
            const p = (yield* match(area, tpl, 0.65, { limit: 1 }, clock))[0];

            if (p && (!best || p.score > best.score)) {
                best = p;
            }
        }

        if (!best) {
            return null;
        }

        const x = Math.max(0, best.x - 4);
        const y = Math.max(0, best.y - 4);
        const box = cut_gray(area, x, y,
            Math.min(area.w - x, Math.max(one.w, two.w) + 8),
            Math.min(area.h - y, Math.max(one.h, two.h) + 8));
        const scores: number[] = [];

        for (const tpl of [one, two]) {
            const digit = cut_gray(tpl,
                Math.floor(tpl.w * 14 / 64),
                Math.floor(tpl.h * 24 / 64),
                Math.floor(tpl.w * 36 / 64),
                Math.floor(tpl.h * 36 / 64));
            const p = (yield* match(box, digit, -1,
                { exact: true, limit: 1 }, clock))[0];

            scores.push(p?.score ?? 0);
        }

        const a = scores[0]!;
        const b = scores[1]!;

        if (Math.max(a, b) < 0.7) {
            return null;
        }

        return a - b >= 0.1 ? 1 : b - a >= 0.1 ? 2 : null;
    }

    *lines(image: Raster): Work<MenuLine[]> {
        check_frame(image);
        const clock = new TimeSlice();
        const width = 417;
        const height = 610;
        const bright = new Uint16Array(height);
        const yellow_count = new Uint16Array(height);
        const left = new Int16Array(height).fill(width);
        const right = new Int16Array(height).fill(-1);
        const out: MenuLine[] = [];
        const data = image.data;

        for (let y = 0; y < height; y++) {
            let count = 0;
            let colored = 0;
            let lx = width;
            let rx = -1;
            const row = y * image.width * 4;

            for (let x = 0; x < width; x += 2) {
                const i = row + x * 4;
                const r = data[i]!;
                const g = data[i + 1]!;
                const b = data[i + 2]!;

                if (r >= 140 && g >= 130) {
                    count++;
                    lx = Math.min(lx, x);
                    rx = x;

                    if (Math.floor((r + g) / 2) - b >= 30
                        && Math.abs(r - g) <= 45) {
                        colored++;
                    }
                }
            }

            bright[y] = count;
            yellow_count[y] = colored;
            left[y] = lx;
            right[y] = rx;

            if ((y & 31) === 31) {
                yield* checkpoint(clock);
            }
        }

        let y = 0;

        while (y < height) {
            if (bright[y]! < 3) {
                y++;
                continue;
            }

            let end = y;
            let gap = 0;
            let total = 0;
            let colored = 0;
            let lx = width;
            let rx = -1;

            while (end < height && gap <= 2) {
                if (bright[end]! >= 3) {
                    gap = 0;
                    total += bright[end]!;
                    colored += yellow_count[end]!;
                    lx = Math.min(lx, left[end]!);
                    rx = Math.max(rx, right[end]!);
                } else {
                    gap++;
                }

                end++;
            }

            const bottom = end - gap;

            if (bottom - y >= 8 && bottom - y <= 34
                && rx - lx >= 60 && total >= 20) {
                out.push({
                    // 줄 높이가 홀수여도 좌표는 정수로 낸다.
                    y: Math.round((y + bottom) / 2),
                    yellow: colored / total >= 0.3
                });
            }

            y = end;
        }

        return out;
    }

    *thumb(image: Raster): Work<Uint8Array> {
        check_frame(image);
        const clock = new TimeSlice();
        const out = new Uint8Array(72 * 42);

        for (let y = 0; y < 42; y++) {
            const row = resize(image, {
                x: 0,
                y: y * 850 / 42,
                width: 1440,
                height: 850 / 42
            }, 72, 1);

            for (let x = 0; x < 72; x++) {
                const c = row[x]!;
                out[y * 72 + x] = ((c >>> 16) * 4899
                    + ((c >>> 8) & 255) * 9617
                    + (c & 255) * 1868 + 8192) >> 14;
            }

            yield* checkpoint(clock);
        }

        return out;
    }
}
