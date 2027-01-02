import { readFile } from "node:fs/promises";

const GRAY = [
    "bookmark", "opt_land", "opt_abyss", "opt_step",
    "portal_title", "lbl_a", "lbl_b", "menu_restart", "menu_cancel",
    "talk_inn", "ora_npc", "ora_title", "ora_land", "ora_abyss",
    "ora_shadow", "ora_shadow_abyss", "ora_floor_ask",
    "ora_floor_row", "ora_fl1", "ora_fl2",
    "innkeeper", "rent", "already", "qty_ok", "rented", "enter_room",
    "talk_town", "bius_title", "bius_buy", "arrow_buy_ok", "row_ret",
    "sell_btn", "sell_ok", "sell_row", "sell_row2",
    "pc_only", "blue_potion",
    "talk_tria", "shop_search", "ime_ko", "sug_scroll",
    "filt_bless", "filt_opt", "res_row", "yes_no",
    "shop_row", "scroll_icon", "buy_btn", "buy_ok",
    "sq_0", "sq_1", "sq_2", "sq_3", "sq_4",
    "sq_5", "sq_6", "sq_7", "sq_8", "sq_9",
    "inv_close", "dmg_lbl"
];

const COLOR = [
    "zone_safe", "zone_combat_c", "equip1", "equip2", "debuff_silence", "shadow_hdr"
];

function decode(bytes) {
    let offset = 0;

    function token() {
        while (offset < bytes.length) {
            if (bytes[offset] === 35) {
                while (offset < bytes.length && bytes[offset] !== 10) {
                    offset++;
                }
            } else if (bytes[offset] <= 32) {
                offset++;
            } else {
                break;
            }
        }

        const start = offset;

        while (offset < bytes.length && bytes[offset] > 32) {
            offset++;
        }

        return bytes.subarray(start, offset).toString("ascii");
    }

    const kind = token();
    const width = Number(token());
    const height = Number(token());
    const depth = Number(token());
    const channels = kind === "P5" ? 1 : kind === "P6" ? 3 : 0;

    if (bytes[offset] === 13 && bytes[offset + 1] === 10) {
        offset++;
    }

    offset++;

    if (!channels || depth !== 255
        || !Number.isSafeInteger(width) || width <= 0
        || !Number.isSafeInteger(height) || height <= 0
        || bytes.length - offset !== width * height * channels) {
        throw new Error("시험용 그림 형식을 확인해 주세요.");
    }

    return {
        width,
        height,
        channels,
        data: bytes.subarray(offset).toString("base64")
    };
}

export async function load_templates() {
    const templates = {};

    for (const name of [...GRAY, ...COLOR]) {
        const suffix = COLOR.includes(name) ? "ppm" : "pgm";
        const url = new URL(
            `../static/reader/tpl/${name}.${suffix}`,
            import.meta.url
        );

        templates[name] = decode(await readFile(url));
    }

    templates.chat = decode(await readFile(new URL("./chat.ppm", import.meta.url)));
    templates.ora_white = templates.ora_land;

    for (const name of ["slot_icons.ppm", "slot_glow.pgm"]) {
        templates[name] = decode(await readFile(new URL("../static/reader/" + name, import.meta.url)));
    }
    templates.slotfont = decode(await readFile(
        new URL("../static/reader/slotfont.pgm", import.meta.url)
    ));

    templates.pixelfont = decode(await readFile(
        new URL("../static/reader/pixelfont.pgm", import.meta.url)
    ));

    return templates;
}

function install_game(templates, token, size, twin = false) {
    const canvas = document.createElement("canvas");
    canvas.width = 1440;
    canvas.height = 1080;

    const context = canvas.getContext("2d", { alpha: false });
    let video = document.querySelector("video");

    // 두 번째 게임은 상태, 그림, 입력 기록을 모두 따로 가진다.
    if (twin) {
        const first = video;
        video = first.cloneNode();
        first.style.cssText = "width:600px;height:450px";
        video.style.cssText
            = "position:absolute;left:610px;top:0;width:600px;height:450px";
        video.muted = true;
        document.getElementById("activity").style.pointerEvents = "none";
        document.body.append(video);
    }

    context.imageSmoothingEnabled = false;

    const pictures = {};

    for (const [name, template] of Object.entries(templates)) {
        const bytes = Uint8Array.from(
            atob(template.data),
            (character) => character.charCodeAt(0)
        );

        const picture = document.createElement("canvas");
        picture.width = template.width;
        picture.height = template.height;

        const drawing = picture.getContext("2d");
        const image = drawing.createImageData(picture.width, picture.height);

        for (let i = 0; i < picture.width * picture.height; i++) {
            const p = i * template.channels;
            const q = i * 4;

            if (template.channels === 3) {
                image.data[q] = bytes[p];
                image.data[q + 1] = bytes[p + 1];
                image.data[q + 2] = bytes[p + 2];
            } else {
                // 축순은 주문서 바깥의 발광 영역이 밝다.
                const value = name === "slot_glow.pgm" && bytes[p + 3080] > 128
                    ? 145 : bytes[p];
                const yellow = [
                    "opt_land", "opt_step", "ora_land", "ora_abyss",
                    "ora_shadow", "ora_shadow_abyss",
                    "ora_floor_row", "ora_fl1", "ora_fl2", "pc_only"
                ].includes(name);

                image.data[q] = value;
                image.data[q + 1] = yellow ? Math.round(value * 0.94) : value;
                image.data[q + 2] = yellow ? Math.round(value * 0.72) : value;
            }

            image.data[q + 3] = 255;
        }

        drawing.putImageData(image, 0, 0);
        pictures[name] = picture;
    }

    const pattern = document.createElement("canvas");
    pattern.width = 1440;
    pattern.height = 1080;

    const pattern_context = pattern.getContext("2d");
    const pixels = pattern_context.createImageData(1440, 1080);
    let seed = 123456;

    for (let i = 0; i < pixels.data.length; i += 4) {
        seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;

        const value = 18 + (seed >>> 28);

        pixels.data[i] = value;
        pixels.data[i + 1] = value;
        pixels.data[i + 2] = value;
        pixels.data[i + 3] = 255;
    }

    pattern_context.putImageData(pixels, 0, 0);

    const positions = {
        bookmark: [73, 121],
        portal_title: [61, 90],
        opt_land: [61, 321],
        opt_step: [61, 501],
        menu_restart: [590, 360],
        menu_cancel: [590, 460],
        talk_inn: [71, 121],
        ora_npc: [701, 231],
        ora_title: [61, 91],
        ora_land: [61, 321],
        ora_white: [61, 321],
        ora_abyss: [61, 371],
        ora_shadow: [61, 421],
        ora_shadow_abyss: [61, 471],
        ora_floor_ask: [61, 151],
        ora_floor_row: [81, 301],
        ora_fl1: [221, 301],
        ora_fl2: [221, 351],
        innkeeper: [801, 301],
        rent: [61, 321],
        already: [61, 241],
        qty_ok: [591, 421],
        rented: [61, 251],
        enter_room: [61, 391],
        talk_town: [71, 241],
        bius_title: [61, 91],
        bius_buy: [61, 301],
        sell_btn: [61, 361],
        arrow_buy_ok: [321, 641],
        sell_ok: [321, 641],
        row_ret: [84, 301],
        talk_tria: [71, 321],
        shop_search: [41, 61],
        ime_ko: [253, 1041],
        sug_scroll: [61, 121],
        filt_bless: [61, 101],
        filt_opt: [61, 171],
        res_row: [61, 271],
        yes_no: [751, 981],
        shop_row: [28, 301],
        scroll_icon: [33, 275],
        buy_btn: [291, 651],
        buy_ok: [351, 941]
    };

    let state;
    let draw_count = 0;
    let second_video = null;
    let second_canvas = null;
    let second_context = null;
    let second_inputs = [];
    let second_stream = null;

    function fill(x, y, width, height, color) {
        context.fillStyle = color;
        context.fillRect(x, y, width, height);
    }

    function paste(name, x, y, scale = 1) {
        const picture = pictures[name];

        context.drawImage(
            picture,
            x,
            y,
            picture.width * scale,
            picture.height * scale
        );
    }

    function option(name) {
        const [x, y] = positions[name];
        paste(name, x, y);
    }

    // 실제 게임처럼 목록 맨 아래에 흰 제목과 노란 층 세 줄이 26픽셀 간격으로 나온다.
    function draw_shadow_list() {
        for (let i = 0; i < 4; i++) {
            const y = 455 + i * 26;

            if (i === 0) {
                context.filter = "grayscale(1)";
            }

            paste("shadow_hdr", 61, y);
            context.filter = "none";
        }

        // 높이가 홀수인 줄. 가운데 좌표가 0.5로 끝나던 오류를 다시 만든다.
        fill(90, 400, 160, 11, "#e6dcb4");
    }

    function inside(name, x, y) {
        const [left, top] = positions[name];
        const picture = pictures[name];

        return x >= left - 5 && x < left + picture.width + 5
            && y >= top - 5 && y < top + picture.height + 5;
    }

    function mark(name) {
        state.history.push({
            name,
            at: Date.now(),
            zone: state.zone,
            stage: state.stage
        });
    }

    function change(stage, zone) {
        if (stage === "book") state.book_top = false;
        state.stage = stage;
        state.zone = zone;
        state.changed_at = Date.now();
        state.revision++;
        mark(stage);
        draw();
    }

    function reset(mode) {
        state = {
            mode,
            stage: "inn",
            zone: "SAFE",
            hp: 100,
            mp: mode === "elf" ? 60 : 100,
            arrows: 5000,
            debuff: false,
            damage: 0,
            whets: 5,
            whet_aim: false,
            bag: false,
            bag_info: false,
            ats: false,
            equip: 1,
            slot: 1,
            revision: 0,
            changed_at: Date.now(),
            trigger_at: 0,
            recovered_at: 0,
            combat_at: 0,
            tele_count: 0,
            tele_remaining: mode === "spell" ? null
                : mode === "two_tele" ? 2 : 14,
            scroll_remaining: mode === "pc_empty" ? 0
                : mode === "no_number" ? 1 : mode === "market" ? 3 : 28,
            shop_mode: ["elf", "buy", "buy_chat", "buy_wrong", "sell", "market", "field_buy", "slot_empty", "slot_wrong"].includes(mode),
            market_ime: false,
            market_query: "",
            market_focused: false,
            market_result_clicks: 0,
            leaked_letters: 0,
            home_remaining: ["field_buy", "slot_empty"].includes(mode) ? 0
                : ["buy", "buy_chat", "buy_wrong"].includes(mode) ? 4 : 7,
            price: 132,
            shop_scrolled: false,
            shop_selected: false,
            shop_digits: "",
            shop_total: 0,
            buy_clicks: 0,
            buy_qty: [],
            typed_qty: [],
            leaked_digits: 0,
            sell_arrows: [0, 0],
            sell_other: 0,
            sell_clicks: 0,
            restart_clicks: 0,
            pc_notice_at: 0,
            potion_active: mode === "potion_on",
            potion_mode: ["potion_off", "potion_on"].includes(mode),
            pc: [
                "pc", "oracle_miss", "pc_empty", "pc_white",
                "pc_floor2", "pc_abyss_floor", "pc_only", "pc_old"
            ].includes(mode),
            floor_clicks: [],
            rent_mode: ["rent", "already", "town_rent"].includes(mode),
            has_key: !["rent", "already", "town_rent"].includes(mode),
            owned: mode === "already",
            rent_count: 0,
            rent_clicks: 0,
            history: [],
            inputs: [],
            unexpected: []
        };

        if (mode === "town_rent") {
            state.stage = "outside";
        }

        if (mode === "field_buy") {
            state.stage = "combat";
            state.zone = "COMBAT";
            state.ats = true;
        }

        mark(state.stage);
        draw();

        return snapshot();
    }

    function snapshot() {
        return {
            ...state,
            draw_count,
            frames: video.getVideoPlaybackQuality().totalVideoFrames,
            second_inputs: [...second_inputs],
            second_ready: Boolean(second_video
                && second_video.readyState >= 2
                && second_video.videoWidth === size[0]
                && second_video.videoHeight === size[1]),
            first_connected: video.isConnected
        };
    }

    function draw_second() {
        if (!second_context) {
            return;
        }

        const drawing = second_context;

        drawing.save();
        drawing.setTransform(size[0] / 1440, 0, 0, size[1] / 1080, 0, 0);
        drawing.drawImage(canvas, 0, 0);

        // 왼쪽의 HP 100%와 구별되는 오른쪽 HP 40%를 그린다.
        drawing.fillStyle = "#131313";
        drawing.fillRect(310, 870, 322, 20);
        drawing.fillStyle = "#bc292c";
        drawing.fillRect(315, 873, Math.round(312 * 0.4), 12);
        drawing.fillStyle = "#181818";
        drawing.fillRect(418, 891, 205, 30);
        drawing.fillStyle = "#ffffff";
        drawing.font = "bold 16px monospace";
        drawing.fillText("400/1000", 430, 910);
        drawing.restore();
    }

    function add_second() {
        if (second_video) {
            return;
        }

        second_inputs = [];
        second_video = document.createElement("video");
        second_video.tabIndex = 0;
        second_video.muted = true;
        second_video.autoplay = true;
        second_video.playsInline = true;

        video.style.width = "600px";
        video.style.height = "450px";
        second_video.style.position = "absolute";
        second_video.style.left = "610px";
        second_video.style.top = "0";
        second_video.style.width = "600px";
        second_video.style.height = "450px";

        document.getElementById("activity").style.pointerEvents = "none";
        document.body.append(second_video);

        for (const type of [
            "keydown", "keyup", "keypress",
            "pointerdown", "pointerup", "pointermove",
            "mousedown", "mouseup", "mousemove",
            "click", "dblclick", "wheel", "contextmenu"
        ]) {
            second_video.addEventListener(type, (event) => {
                second_inputs.push({
                    type: event.type,
                    code: event.code ?? "",
                    trusted: event.isTrusted,
                    at: Date.now()
                });
            }, true);
        }

        second_canvas = document.createElement("canvas");
        second_canvas.width = size[0];
        second_canvas.height = size[1];

        second_context = second_canvas.getContext("2d", { alpha: false });
        second_context.imageSmoothingQuality = "high";
        draw_second();

        second_stream = second_canvas.captureStream(30);
        second_video.srcObject = second_stream;
        second_video.play().catch(() => undefined);
    }

    function remove_first() {
        if (!second_video || !video.isConnected) {
            throw new Error("두 화면 준비가 필요합니다.");
        }

        video.remove();
        return Date.now();
    }

    function remove_second() {
        if (second_stream) {
            for (const track of second_stream.getTracks()) {
                track.stop();
            }
        }

        second_video?.remove();
        second_video = null;
        second_stream = null;
        second_canvas = null;
        second_context = null;

        if (!video.isConnected) {
            document.body.prepend(video);
            video.play().catch(() => undefined);
        }

        video.style.removeProperty("width");
        video.style.removeProperty("height");
        document.getElementById("activity").style.removeProperty("pointer-events");
    }

    function trigger(mode) {
        if (state.stage !== "combat" && mode !== "debuff_end") {
            throw new Error("전투존에 들어오지 않았습니다.");
        }

        state.trigger_at = Date.now();

        switch (mode) {
            case "chat_before":
            case "chat_after":
                state.chat = mode;
                break;
            case "mp_no_key":
                state.has_key = false;
                state.owned = false;
                // 열쇠 없이 MP가 부족해진 귀환을 재현한다.
            case "mp_slow":
            case "mp":
                // 회복 도중 정지를 시험할 시간을 둔다.
                state.slow_rest = mode === "mp_slow";
                state.mp = 0;
                mark("mp_low");
                break;

            case "debuff":
                state.debuff = true;
                mark("debuff");
                break;

            case "debuff_end":
                state.debuff = false;
                mark("debuff_end");
                break;

            case "damage":
                state.damage = 2;
                mark("damage");
                break;

            case "arrow":
                state.arrows = 250;
                mark("arrow_low");
                break;

            case "danger_tele":
                state.hp = 55;
                mark("danger_tele");
                break;

            case "hp":
                state.hp = 20;
                mark("hp_low");
                break;

            case "hp_only":
                state.hp = 10;
                state.mp = 100;
                mark("hp_only_low");
                break;

            case "death":
                state.hp = 0;
                state.ats = false;
                state.stage = "death";
                mark("death");
                break;

            case "ats_off":
                state.ats = false;
                mark("ats_off");
                break;

            case "live_hp":
                state.hp = 70;
                mark("live_hp");
                break;

            case "normal":
                state.zone = "NORMAL";
                mark("normal");
                break;

            default:
                throw new Error("알 수 없는 시험 조건");
        }

        draw();
        return state.trigger_at;
    }

    function draw_slots() {
        fill(1140, 835, 130, 35, "#242424");

        const center = [1156, 1201, 1246][state.slot - 1];

        fill(center - 10, 848, 21, 13, "#eeeeee");

        for (let i = 0; i < 8; i++) {
            const x = 1168 + i % 4 * 76;
            const y = 906 + Math.floor(i / 4) * 74;

            fill(x - 20, y - 24, 56, 58, "#242424");

            if ((i === 6 && state.slot === 2 && state.tele_remaining === 0)
                || (i === 7 && state.slot === 1 && !state.home_remaining)
                || (i === 1 && state.slot === 2 && state.mode === "pc_empty")
                || (i === 5 && state.slot === 2 && !state.has_key)) {
                const left = 1137 + i % 4 * 76;
                const top = 883 + Math.floor(i / 4) * 74;

                for (let j = 0; j < 62; j++) {
                    fill(left + j, top, 1, 60,
                        j % 2 === 0 ? "#232323" : "#3c3c3c");
                }

                continue;
            }

            fill(x - 14, y - 19, 29, 25, "#957744");
            fill(x - 8, y - 15, 14, 16, "#dbc78c");

            // 마법은 수량 대신 아이콘으로 확인하므로 travel_icon.ts의 밝기 특징대로 그린다.
            if (i === 6 && state.slot === 2 && state.mode === "spell") {
                const spell = "43221223222243223555432242236bec99523237efd35fe3325dfe318ffc339ff71217fb34dfe122215246ff91222275385d31222211431712222222";

                for (let j = 0; j < spell.length; j++) {
                    const light = parseInt(spell[j], 16) * 17;
                    fill(1284 + j % 12 * 5, 948 + Math.floor(j / 12) * 5, 5, 5,
                        `rgb(${light}, ${light}, ${light})`);
                }

                continue;
            }

            let value = null;

            if (i === 1 && state.slot === 2
                && state.mode !== "no_number") {
                value = state.scroll_remaining;
            }

            if (i === 6 && state.slot === 2) {
                value = document.getElementById("chat-cover")?.dataset.unreadable ? "00" : state.tele_remaining === 1 ? null : state.tele_remaining;
            }

            if (i === 7 && state.slot === 1) {
                value = state.home_remaining;
            }

            // 요정 단축키. slot_icons.ppm의 소울, 힐, 화살 줄이다.
            const elf = state.mode === "elf"
                ? { "1/0": 3, "1/3": 0, "1/5": 19, "3/2": 17 }[`${state.slot}/${i}`] : undefined;

            if (elf !== undefined) {
                context.imageSmoothingEnabled = false;
                context.drawImage(pictures["slot_icons.ppm"], 0, elf * 20, 28, 20, x - 28, y - 28, 56, 40);
                context.imageSmoothingEnabled = true;

                if (elf === 17) {
                    value = state.arrows;
                } else if (elf === 19) {
                    value = state.whets;
                }
            }

            if (state.slot === 2 && i === 1) {
                context.drawImage(pictures["slot_glow.pgm"], 0, 0, 70, 44, x - 29, y - 30, 70, 44);
            } else if ((state.slot === 1 && i === 7) || (state.slot === 2 && i === 6)) {
                const row = i === 6 ? 13 : state.mode === "slot_wrong" ? 25 : 15;
                context.imageSmoothingEnabled = false;
                context.drawImage(pictures["slot_icons.ppm"], 0, row * 20, 28, 20, x - 28, y - 28, 56, 40);
                context.imageSmoothingEnabled = true;
            }

            if (value !== null) {
                draw_count_digits(i, value);
            }
        }
    }

    function draw_count_digits(slot, value) {
        // src/core/slots.ts의 LAST_X와 같은 자리에 slotfont.pgm 글자를 놓는다.
        const last_x = [50, 47.6, 46, 44.3, 50, 47, 46.2, 44.2][slot];
        const text = String(value);
        const top = 919 + Math.floor(slot / 4) * 74;

        for (let i = 0; i < text.length; i++) {
            const digit = Number(text[text.length - 1 - i]);
            const left = 1139 + slot % 4 * 76 + Math.round(last_x - i * 10.85);

            context.drawImage(
                pictures.slotfont, digit * 10, 0, 10, 16, left, top, 10, 16
            );
        }
    }

    // 숫자 한 칸은 11×16, 글자 간격은 11.25다.
    // 실제 글꼴 시트 배열과 영상 변환 뒤 판독은 확인 필요.
    function draw_pixel_text(text, left, top) {
        const order = "0123456789.%,/";
        const font = pictures.pixelfont;

        for (let i = 0; i < text.length; i++) {
            const index = order.indexOf(text[i]);

            if (index < 0) {
                throw new Error("지원하지 않는 숫자 글자");
            }

            context.drawImage(
                font, index * 11, 0, 11, 16,
                Math.round(left + i * 11.25), top, 11, 16
            );
        }
    }

    // 개수는 확장이 비교하는 숫자 그림을 그대로 붙인다.
    function draw_shop_qty(value, x, y) {
        const digits = [...String(value)].map((digit) => pictures[`sq_${digit}`]);
        const width = digits.reduce((sum, item) => sum + item.width, 0);

        let left = Math.round(x - width / 2);

        fill(x - 32, y - 13, 64, 26, "#181818");

        for (const item of digits) {
            context.drawImage(item, left, Math.round(y - item.height / 2));
            left += item.width;
        }
    }

    function draw_market() {
        const stage = state.stage;

        if (stage === "tria") {
            fill(86, 117, 60, 80, "#986f42");
            return;
        }

        if (stage === "market_paid") {
            option("buy_ok");
            return;
        }

        if (!stage.startsWith("market_")) {
            return;
        }

        fill(0, 0, 550, 710, "#181818");

        if (stage === "market_search") {
            option("shop_search");

            if (state.market_focused && state.market_ime) {
                option("ime_ko");
            }

            if (state.market_query === "tnsrksdlehd") {
                option("sug_scroll");
            }

            return;
        }

        if (stage === "market_filter") {
            option("filt_bless");
            return;
        }

        if (stage === "market_options") {
            option("filt_opt");
            return;
        }

        if (stage === "market_results") {
            option("res_row");
            return;
        }

        if (stage === "market_confirm") {
            option("yes_no");
            return;
        }

        if (stage === "market_list") {
            option("buy_btn");

            fill(24, 271, 380, 110,
                state.shop_selected ? "#263d65" : "#282828");

            // 이름과 아이콘이 서로 가리지 않도록 놓는다.
            // 아이콘 중심과 이름 중심의 세로 차이는 27이다.
            // 영상 변환 뒤 두 그림의 동시 판독은 확인 필요.
            option("scroll_icon");
            option("shop_row");

            // shop_row의 개수칸 중심은 (362, 359)다.
            // 줄 아이콘 클릭 위치는 (60, 338)이다.
            fill(42, 332, 36, 24, "#b99d68");

            const price = String(state.price);

            fill(232, 339, 96, 40, "#181818");
            draw_pixel_text(
                price,
                362 - 51.1 - (price.length - 1) * 11.25,
                351
            );

            draw_shop_qty(Number(state.shop_digits || "0"), 362, 359);

            fill(80, 600, 170, 40, "#181818");
            draw_pixel_text(`${state.shop_total}/999999`, 83.75, 615);
        }
    }

    function draw_shop() {
        const stage = state.stage;

        if (state.mode === "market") {
            draw_market();
            return;
        }

        if (stage === "oren") {
            fill(1263, 408, 80, 120, "#986f42");
            return;
        }

        if (!["bius", "buy_list", "sell_list"].includes(stage)) {
            return;
        }

        fill(0, 0, 550, 710, "#181818");

        if (stage === "bius") {
            option("bius_title");
            option("bius_buy");
            option("sell_btn");
            return;
        }

        fill(419, 75, 13, 510, "#626262");
        fill(420, state.shop_scrolled ? 540 : 80, 11, 28, "#c8c8c8");

        if (stage === "buy_list") {
            option("arrow_buy_ok");

            if (state.shop_scrolled) {
                // row_ret의 개수칸 중심은 (362, 352)다.
                fill(35, 293, 360, 79,
                    state.shop_selected ? "#263d65" : "#282828");
                fill(42, 310, 36, 42, "#b99d68");
                option("row_ret");

                // 단가 마지막 글자는 개수칸 중심에서 왼쪽으로 51.1이다.
                const price = String(state.price);

                fill(232, 332, 96, 40, "#181818");
                draw_pixel_text(
                    price,
                    362 - 51.1 - (price.length - 1) * 11.25,
                    344
                );

                draw_shop_qty(Number(state.shop_digits || "0"), 362, 352);
            }

            fill(80, 600, 170, 40, "#181818");
            draw_pixel_text(`${state.shop_total}/999999`, 83.75, 615);
            return;
        }

        option("sell_ok");

        if (state.shop_scrolled) {
            for (const [index, top] of [201, 401].entries()) {
                paste("sell_row", 97, top);
                draw_shop_qty(state.sell_arrows[index], 362, top + 50);
                fill(381, top + 47, 7, 7, "#dbb76e");
            }

            // 마물 판매를 끈 시험에서 이 줄은 누르면 안 된다.
            paste("sell_row2", 97, 301);
            draw_shop_qty(0, 362, 351);
            fill(381, 348, 7, 7, "#dbb76e");
        }

        // 판매 합계에는 빗금이 없다.
        context.fillStyle = "#eeeeee";
        context.font = "16px monospace";
        context.fillText("Total :", 80, 629);
        draw_pixel_text(
            String((state.sell_arrows[0] + state.sell_arrows[1]) * 100),
            160, 615
        );
    }

    // 원본 명암의 순서를 살리면서 밝기의 상한과 하한을 정한다.
    // 실제 영상에서 90백분위 밝기와 일치율은 확인 필요.
    function draw_potion() {
        const active = state.potion_active;
        const y = active ? 4 : 54;

        fill(0, 0, 800, 95, "#151515");

        context.save();
        fill(401, y, 36, 36, active ? "#bebebe" : "#080808");
        context.globalAlpha = active ? 0.22 : 0.32;
        paste("blue_potion", 401, y);
        context.restore();

        if (active) {
            // 가장 어두운 화소도 180보다 밝게 만든다.
            context.save();
            context.globalAlpha = 0.35;
            fill(401, y, 36, 36, "#ffffff");
            context.restore();
        }
    }

    function draw_zone() {
        if (state.zone === "NORMAL") {
            fill(1280, 817, 120, 14, "#f0f0f0");
            return;
        }

        const name = state.zone === "SAFE"
            ? "zone_safe" : "zone_combat_c";

        const picture = pictures[name];

        paste(
            name,
            1210 + 2 * Math.floor((115 - picture.width) / 2),
            796 + 2 * Math.floor((30 - picture.height) / 2),
            2
        );
    }

    function draw_bars() {
        fill(310, 870, 322, 20, "#131313");

        if (state.hp > 0) {
            const width = Math.round(312 * state.hp / 100);

            fill(315, 873, width, 12, "#bc292c");
        } else {
            fill(312, 873, 318, 4, "#b4b4b4");
            fill(312, 877, 318, 3, "#888888");
            fill(312, 880, 318, 3, "#505050");
            fill(312, 883, 318, 3, "#303030");
        }

        fill(747, 870, 306, 18, "#101010");

        if (state.mp > 0) {
            fill(
                750, 874,
                Math.round(300 * state.mp / 100),
                7,
                "#294c87"
            );
        }

        // 空 막대도 단색 화면과 구별한다.
        fill(750, 882, 300, 4, "#969696");

        context.font = "bold 16px monospace";
        context.fillStyle = "#ffffff";
        context.fillText(`${state.hp * 10}/1000`, 430, 910);
        context.fillText(`${state.mp * 10}/1000`, 850, 910);
    }

    function draw() {
        if (!state) {
            return;
        }

        draw_count++;

        context.drawImage(pattern, 0, 0);

        const frozen = (state.mode === "frozen" && state.tele_count > 0);

        if (state.stage === "inn" || state.stage === "book") {
            fill(0, 0, 1440, 790, "#050505");
            fill(420, 180, 600, 380, "#373048");
            fill(520, 230, 400, 280, "#57422f");
        } else {
            // 오래 사냥하는 두 번째 게임은 순간이동마다 배경도 바뀐다.
            fill(0, 0, 1440, 790, (twin || state.mode === "elf") && state.tele_count % 2 ? "#4a3a30" : "#314554");
            fill(120, 120, 1200, 520, "#364c61");
        }

        if (!frozen) {
            const x = 240 + (draw_count * 8) % 850;
            fill(x, 600, 65, 42, "#769a87");
        }

        if (state.stage === "book") {
            fill(10, 45, 540, 620, "#202020");
            fill(446, 60, 5, 510, "#ded0aa");
            fill(439, 48, 14, 8, "#efecdd");
            fill(439, 574, 14, 8, "#efecdd");
            if (state.book_top) option("bookmark");
        }

        if (state.stage === "talk_list") {
            fill(10, 45, 540, 620, "#202020");
            option("talk_inn");

            if (state.mode === "market") {
                option("talk_tria");
            } else if (state.shop_mode) {
                option("talk_town");
            }
        }

        if (state.shop_mode) {
            draw_shop();
        }

        if (state.debuff) {
            paste("debuff_silence", 300, 20, 0.8);
        }

        if (state.bag) {
            fill(1060, 0, 380, 720, "#181818");
            paste("inv_close", 1030, 10);

            if (state.bag_info && state.damage > 0) {
                paste("dmg_lbl", 1130, 200);
                draw_shop_qty(state.damage, 1130 + 39 + 64, 212);
            }
        }

        if (["oracle", "oracle_dialog"].includes(state.stage)) {
            fill(700, 260, 206, 180, "#865c40");
            if (!state.oracle_hidden) option("ora_npc");

            if (state.stage === "oracle_dialog") {
                fill(0, 0, 570, 710, "#191919");
                option("ora_title");
                option(state.mode === "pc_white" ? "ora_white" : "ora_land");
                option("ora_abyss");
                option("ora_shadow");
                option("ora_shadow_abyss");
            }
        }

        if (state.stage === "floor") {
            // NPC와 제목이 안 보여도 층 창 자체로 입장을 막아야 한다.
            fill(0, 0, 570, 710, "#191919");
            option("ora_floor_ask");
            paste("ora_floor_row", 81, 301);
            paste("ora_floor_row", 81, 351);
            option("ora_fl1");
            option("ora_fl2");
        }

        if (["outside", "keeper_dialog", "quantity",
            "already", "rented"].includes(state.stage)) {
            fill(760, 280, 145, 205, "#755944");
            option("innkeeper");

            if (state.stage !== "outside") {
                fill(0, 0, 570, 710, "#191919");
            }

            if (state.stage === "keeper_dialog") {
                option("rent");
                option("enter_room");
            }

            if (state.stage === "quantity") {
                fill(560, 320, 320, 175, "#191919");
                option("qty_ok");
            }

            if (state.stage === "already" || state.stage === "rented") {
                option(state.stage);
            }
        }

        if (state.stage === "portal") {
            fill(683, 282, 196, 252, "#916eb4");
            paste("lbl_a", 700, 220);
            paste("lbl_b", 796, 220);
        }

        if (state.stage === "dialog" || state.stage === "step") {
            fill(0, 0, 570, 710, "#191919");
            option("portal_title");

            if (state.stage === "dialog") {
                option("opt_land");
                draw_shadow_list();
            } else {
                option("opt_step");
            }
        }

        if (state.stage === "combat") {
            fill(200, 140, 900, 360, "#405942");

            if (!frozen) {
                const x = 300 + (draw_count * 13) % 650;

                fill(x, 270, 100, 100, "#8e9f6c");
            }
        }

        draw_zone();
        draw_bars();
        draw_slots();
        if (state.chat && state.stage === "combat") {
            const rows = state.chat === "chat_before" ? [4, 6, 0, 1] : [0, 1, 2, 9];
            rows.forEach((n, k) => context.drawImage(pictures.chat, 0, n * 27, 412, 27,
                245, 938 + Math.round(k * 80 / 3), 412, 27));
        }

        paste(`equip${state.equip}`, 1141, 951);

        if (state.mode === "sell") {
            // 66칸 중 40칸을 채워 무게를 60%로 표시한다.
            fill(48, 965, 66, 3, "#151515");
            fill(48, 965, state.sell_clicks ? 20 : 40, 3, "#d8d8d8");
        }

        if (state.mode === "pc_old") {
            paste("pc_only", 253, 967);
        }

        if (state.pc_notice_at > 0) {
            paste("pc_only", 253, 1021);
        }

        // 버프 줄이 기억 목록의 스크롤바를 덮지 않게 한다.
        if (state.potion_mode && state.stage !== "book") {
            draw_potion();
        }

        if (state.ats) {
            fill(673, 723, 34, 34, "#e4bd46");
            fill(678, 728, 24, 24, "#dc2823");

            // 노멀존에서는 ATS 남은 시간이 보이지 않는다.
            if (state.zone !== "NORMAL") {
                fill(630, 776, 120, 8, "#cd9b87");

                context.font = "14px monospace";
                context.fillStyle = "#dc9b72";
                context.fillText("00:59:59", 653, 799);
            }
        }

        if (state.stage === "death") {
            fill(480, 230, 480, 360, "#1c1c1c");
            option("menu_restart");
            option("menu_cancel");
        }

        // 같은 그림도 새 영상 프레임으로 계속 보낸다.
        if (frozen) {
            context.drawImage(pattern, 0, 0, 1, 1, 0, 0, 1, 1);
        }

        if (!twin) {
            window.draw_ats?.(context);
            window.draw_count = draw_count;
        }
    }

    function record(event, extra = {}) {
        const item = {
            type: event.type,
            code: event.code ?? "",
            key: event.key ?? "",
            alt: event.altKey ?? false,
            trusted: event.isTrusted,
            video: event.target === video,
            at: Date.now(),
            zone: state.zone,
            stage: state.stage,
            tab: state.slot,
            hp: state.hp,
            mp: state.mp,
            ...extra
        };

        state.inputs.push(item);
        return item;
    }

    function return_inn() {
        state.ats = false;

        // 비상 귀환 후 MP는 그대로 두고 HP만 약 5초 동안 회복한다.
        if (state.mode === "hp_only" && state.trigger_at > 0) {
            state.hp = 10;
            state.mp = 100;
            state.hp_ready_at = 0;
            change("inn", "SAFE");

            const current = state;
            const arrived_at = Date.now();

            const timer = setInterval(() => {
                if (state !== current || state.stage !== "inn") {
                    clearInterval(timer);
                    return;
                }

                const elapsed = Date.now() - arrived_at;
                state.hp = Math.min(100, 10 + Math.floor(elapsed * 90 / 5000));

                if (state.hp >= 90 && !state.hp_ready_at) {
                    state.hp_ready_at = Date.now();
                    mark("hp_ready");
                }

                if (state.hp >= 100) {
                    clearInterval(timer);
                    state.recovered_at = Date.now();
                    mark("hp_recovered");
                }

                draw();
            }, 100);

            return;
        }

        state.mp = state.mode === "elf" ? 60 : 20;
        state.hp = 100;

        change("inn", "SAFE");

        const current = state;

        setTimeout(() => {
            if (state !== current || state.stage !== "inn") {
                return;
            }

            state.mp = 100;
            state.recovered_at = Date.now();

            mark("recovered");
            draw();
        }, state.slow_rest ? 15000 : 900);
    }

    // 다른 게임 영상에 들어간 키는 그 게임이 기록한다.
    function for_other(event) {
        return event.target !== video && event.target?.tagName === "VIDEO"
            && window.hunt_twin;
    }

    window.addEventListener("keydown", (event) => {
        event.preventDefault();

        if (for_other(event)) {
            return;
        }

        const item = record(event);

        if (event.target !== video || !event.isTrusted) {
            state.unexpected.push(item);
            return;
        }

        if ((state.mode === "frozen" && state.tele_count > 0) || state.stage === "death") {
            return;
        }

        if (state.mode === "market") {
            const searching = state.stage === "market_search"
                && state.market_focused;

            if (event.code === "Lang1" || event.key === "HangulMode") {
                if (!searching) {
                    state.unexpected.push(item);
                    return;
                }

                state.market_ime = !state.market_ime;
                mark("hangul_mode");
                draw();
                return;
            }

            // ATS의 Alt+G는 검색 글자에 포함하지 않는다.
            if (/^Key[A-Z]$/.test(event.code) && !event.altKey) {
                if (!searching) {
                    state.leaked_letters++;
                    state.unexpected.push(item);
                    return;
                }

                if (!state.market_ime) {
                    state.unexpected.push(item);
                    return;
                }

                const letter = event.code.slice(3).toLowerCase();
                state.market_query += letter;

                if (!"tnsrksdlehd".startsWith(state.market_query)) {
                    state.unexpected.push(item);
                }

                mark("search_letter");
                draw();
                return;
            }

            if (searching && event.code === "Backspace") {
                state.market_query = state.market_query.slice(0, -1);
                mark("search_backspace");
                draw();
                return;
            }
        }

        const digit = /^[0-9]$/.test(event.key)
            ? event.key
            : /^(Digit|Numpad)[0-9]$/.test(event.code)
                ? event.code.slice(-1) : null;

        if (digit !== null || event.code === "Backspace") {
            if (!["buy_list", "market_list"].includes(state.stage)
                || !state.shop_selected) {
                if (digit !== null) {
                    state.leaked_digits++;
                }

                state.unexpected.push(item);
                return;
            }

            state.shop_digits = digit === null
                ? state.shop_digits.slice(0, -1)
                : state.shop_digits + digit;

            const qty = Number(state.shop_digits || "0");

            // 잘못된 합계는 단가로 나누어떨어지지 않게 만든다.
            state.shop_total = state.price * qty
                + (state.mode === "buy_wrong" && qty > 0 ? 1 : 0);

            if (digit !== null) {
                state.typed_qty.push(qty);
                mark("shop_digit");
            }

            if (state.mode === "buy_chat") {
                setTimeout(steal_focus, 60);
            }

            draw();
            return;
        }

        if (state.mode === "elf" && event.code === "Tab") {
            state.bag = !state.bag;
            state.bag_info = false;
            mark("bag");
            draw();
            return;
        }

        if (state.mode === "elf" && state.slot === 1 && event.code === "F10") {
            if (!state.bag || state.zone !== "SAFE" || state.whets < 1) {
                state.unexpected.push(item);
                return;
            }

            state.whet_aim = true;
            mark("whet");
            return;
        }

        if (state.mode === "elf" && state.slot === 1 && ["F5", "F8"].includes(event.code)) {
            if (["town", "oren"].includes(state.stage)) {
                // 마을에서도 소울로 MP를, 힐로 HP를 채운다.
                if (event.code === "F5") {
                    state.hp = Math.max(5, state.hp - 9);
                    state.mp = Math.min(100, state.mp + 5);
                } else {
                    state.hp = Math.min(100, state.hp + 8);
                    state.mp = Math.max(0, state.mp - 1);
                }

                mark(event.code === "F5" ? "town_soul" : "town_heal");
                draw();
                return;
            }

            if (state.stage !== "combat" || !state.ats) {
                state.unexpected.push(item);
                return;
            }

            mark(event.code === "F5" ? "soul" : "heal");
            draw();
            return;
        }

        switch (event.code) {
            case "AltLeft":
            case "AltRight":
                return;

            case "F1":
            case "F2":
            case "F3":
                state.slot = Number(event.code.slice(1));
                break;

            case "F5":
                if (state.mode === "spin" && state.slot === 2 && state.stage === "combat" && state.ats) {
                    mark("undead");
                    return;
                }
                if (!state.potion_mode || state.slot !== 3
                    || state.stage !== "inn") {
                    state.unexpected.push(item);
                    return;
                }

                mark("potion");
                state.potion_active = true;
                break;

            case "F8":
                if (state.slot !== 2
                    || (!state.pc && !state.rent_mode && !state.shop_mode)
                    || !["inn", "town", "combat", "outside", "oren", "tria"]
                        .includes(state.stage)) {
                    state.unexpected.push(item);
                    return;
                }

                mark("talk_key");
                change("talk_list", state.zone);
                return;

            case "F6":
                if (state.pc || state.slot !== 2) {
                    state.unexpected.push(item);
                    return;
                }

                if (state.mode === "missing") {
                    mark("no_scroll");
                    return;
                }

                if ((state.stage === "inn"
                    || (state.shop_mode && state.stage === "oren")
                    || (state.mode === "market" && state.stage === "tria"))
                    && state.scroll_remaining > 0) {
                    state.scroll_remaining--;
                    change("book", "SAFE");
                    return;
                }

                break;

            case "KeyG":
                if (event.altKey) {
                    state.ats = !state.ats;
                    mark(state.ats ? "ats_on" : "ats_off");
                }

                break;

            case "F9":
                if (state.slot !== 1) {
                    state.unexpected.push(item);
                    return;
                }

                state.equip = state.equip === 1 ? 2 : 1;
                mark(`equip${state.equip}`);
                break;

            case "F11":
                if (state.slot !== 2
                    || (state.mode !== "spell" && state.tele_remaining <= 0)) {
                    state.unexpected.push(item);
                    return;
                }

                if (state.stage === "combat") {
                    state.tele_count++;

                    if (state.mode === "spell") {
                        state.mp = Math.max(0, state.mp - 8);
                        mark("tele_spell");
                    } else {
                        state.tele_remaining--;
                    }

                    mark("tele");
                }

                break;

            case "F10":
                // ATS 매니저는 여관열쇠를 쓰지 않는다.
                if (state.slot !== 2 || state.mode === "elf") {
                    state.unexpected.push(item);
                    return;
                }

                mark("inn_key");

                if (!state.has_key) {
                    mark("inn_failed");
                    return;
                }

                return_inn();
                return;

            case "F12":
                if (state.slot !== 1) {
                    state.unexpected.push(item);
                    return;
                }

                state.ats = false;
                mark("home_key");
                change("town", "SAFE");
                return;

            case "F7":
                if (state.slot !== 1) {
                    state.unexpected.push(item);
                    return;
                }

                mark("meditation");
                break;

            case "Escape":
                // 파란물약은 여관에서 MP를 채울 때만 본다. 시작하면 MP를 낮춘다.
                if (state.potion_mode && !state.potion_low) {
                    const current = state;

                    state.potion_low = true;
                    state.mp = 20;

                    setTimeout(() => {
                        if (state === current && state.stage === "inn") {
                            state.mp = 100;
                            mark("recovered");
                            draw();
                        }
                    }, 9000);
                }

                if (state.mode === "market"
                    && state.stage.startsWith("market_")) {
                    state.market_focused = false;
                    state.shop_selected = false;
                    change("tria", "SAFE");
                    return;
                }

                if (["bius", "buy_list", "sell_list"].includes(state.stage)) {
                    state.shop_selected = false;
                    change("oren", "SAFE");
                    return;
                }

                if (["keeper_dialog", "already", "rented",
                    "quantity"].includes(state.stage)) {
                    change("outside", "SAFE");
                    return;
                }

                if (state.stage === "oracle_dialog" || state.stage === "floor") {
                    if (state.stage === "floor") {
                        mark("floor_closed");
                    }

                    change("oracle", "COMBAT");
                    return;
                }

                if (state.stage === "talk_list") {
                    change(state.pc ? "inn" : "town", "SAFE");
                    return;
                }

                if (state.stage === "dialog" || state.stage === "step") {
                    change("portal", "NORMAL");
                    return;
                }

                break;

            default:
                state.unexpected.push(item);
        }

        draw();
    }, true);

    window.addEventListener("keyup", (event) => {
        event.preventDefault();

        if (!for_other(event)) {
            record(event);
        }
    }, true);

    function steal_focus() {
        const id = twin ? "chat-input-two" : "chat-input";
        let input = document.getElementById(id);

        if (!input) {
            const rect = video.getBoundingClientRect();
            const bar = document.createElement("div");
            Object.assign(bar.style, {
                position: "fixed", zIndex: "9999", display: "flex",
                left: rect.left + "px", top: rect.top + rect.height * 0.84 + "px",
                width: rect.width + "px", height: rect.height * 0.16 + "px"
            });
            input = document.createElement("input");
            input.id = id;
            input.style.flex = "1";
            input.placeholder = "대화를 입력해 주세요.";
            const send = document.createElement("button");
            send.textContent = "보내기";
            send.onclick = () => { state.chat_sent = true; };
            const close = document.createElement("button");
            close.textContent = "닫기";
            close.onclick = () => {
                state.chat_nonempty ||= input.value !== "";
                state.chat_closed = (state.chat_closed ?? 0) + 1;
                bar.remove();
            };
            bar.append(input, send, close);
            document.body.append(bar);
        }

        input.focus();
        state.chat_steals = (state.chat_steals ?? 0) + 1;
    }

    video.addEventListener("mousedown", (event) => {
        const rect = video.getBoundingClientRect();

        const x = Math.round((event.clientX - rect.left) * 1440 / rect.width);
        const y = Math.round((event.clientY - rect.top) * 1080 / rect.height);

        record(event, { x, y, count: event.detail });

        video.focus({ preventScroll: true });

        if (state.bag && x >= 1030) {
            if (x < 1400 && y > 40 && y < 110) {
                if (state.whet_aim) {
                    state.whet_aim = false;
                    state.whets--;
                    state.damage--;
                }

                state.bag_info = true;
                mark("weapon");
                draw();
            }

            return;
        }

        if (state.mode === "spin" && state.stage === "combat" && state.ats
            && Math.abs(x - 720) <= 110 && Math.abs(y - 390) <= 76) {
            mark("spin");
            return;
        }

        if (state.stage === "death" && state.mode === "resume") {
            if (!inside("menu_restart", x, y)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            state.restart_clicks++;
            state.hp = 50;
            state.mp = 20;
            mark("restart");
            change("town", "SAFE");
            return;
        }

        if ((state.mode === "frozen" && state.tele_count > 0) || state.stage === "death") {
            return;
        }

        function near(name, dx, dy) {
            const [left, top] = positions[name];

            return Math.abs(x - left - dx) <= 5
                && Math.abs(y - top - dy) <= 5;
        }

        function close_to(px, py) {
            return Math.abs(x - px) <= 5 && Math.abs(y - py) <= 5;
        }

        if (state.stage === "tria") {
            if (!close_to(116, 147)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            state.market_focused = false;
            state.market_query = "";
            state.market_result_clicks = 0;
            state.shop_selected = false;
            state.shop_digits = "";
            state.shop_total = 0;

            mark("market_npc");
            change("market_search", "SAFE");
            return;
        }

        if (state.stage === "market_search") {
            if (inside("shop_search", x, y)) {
                state.market_focused = true;
                mark("search_focus");
                draw();
                return;
            }

            if (state.market_focused && state.market_ime
                && state.market_query === "tnsrksdlehd"
                && inside("sug_scroll", x, y)) {
                state.market_focused = false;
                mark("sug_scroll");
                change("market_filter", "SAFE");
                return;
            }

            state.unexpected.push(state.inputs.at(-1));
            return;
        }

        if (state.stage === "market_filter") {
            if (!inside("filt_bless", x, y)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("filt_bless");
            change("market_options", "SAFE");
            return;
        }

        if (state.stage === "market_options") {
            if (!inside("filt_opt", x, y)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("filt_opt");
            change("market_results", "SAFE");
            return;
        }

        if (state.stage === "market_results") {
            if (!inside("res_row", x, y)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            state.market_result_clicks++;

            if (event.detail === 2 && state.market_result_clicks === 2) {
                mark("result_double");
                change("market_confirm", "SAFE");
            }

            return;
        }

        if (state.stage === "market_confirm") {
            if (!inside("yes_no", x, y)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("market_yes");
            change("market_list", "SAFE");
            return;
        }

        if (state.stage === "market_list") {
            if (close_to(60, 338)) {
                state.shop_selected = true;
                state.shop_digits = "";
                state.shop_total = 0;
                mark("market_icon");
                draw();
                return;
            }

            if (inside("buy_btn", x, y)) {
                const qty = Number(state.shop_digits || "0");

                state.buy_clicks++;
                state.buy_qty.push(qty);
                state.scroll_remaining += qty;
                state.shop_selected = false;

                mark("market_buy");
                change("market_paid", "SAFE");

                const current = state;

                // 구매 완료 안내는 잠시 표시한 뒤 사라진다.
                setTimeout(() => {
                    if (state === current && state.stage === "market_paid") {
                        mark("buy_notice_gone");
                        change("tria", "SAFE");
                    }
                }, 1500);

                return;
            }

            state.unexpected.push(state.inputs.at(-1));
            return;
        }

        if (state.stage === "market_paid") {
            state.unexpected.push(state.inputs.at(-1));
            return;
        }

        if (state.stage === "oren") {
            if (!close_to(1303, 468)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("bius_click");
            change("bius", "SAFE");
            return;
        }

        if (state.stage === "bius") {
            state.shop_scrolled = false;
            state.shop_selected = false;
            state.shop_digits = "";
            state.shop_total = 0;

            if (state.mode === "sell" && inside("sell_btn", x, y)) {
                mark("sell_btn");
                change("sell_list", "SAFE");
                return;
            }

            if (state.mode !== "sell" && inside("bius_buy", x, y)) {
                mark("bius_buy");
                change("buy_list", "SAFE");
                return;
            }

            state.unexpected.push(state.inputs.at(-1));
            return;
        }

        if (state.stage === "buy_list") {
            if (close_to(425, 554)) {
                state.shop_scrolled = true;
                mark("buy_scroll");
                draw();
                return;
            }

            if (state.shop_scrolled && close_to(60, 331)) {
                state.shop_selected = true;
                state.shop_digits = "";
                state.shop_total = 0;
                mark("buy_icon");

                // 퍼플온처럼 채팅 입력칸이 열리며 포커스를 가져간다.
                if (state.mode === "buy_chat") {
                    setTimeout(steal_focus, 160);
                }

                draw();
                return;
            }

            // 첫 구매 클릭이 안 먹은 경우를 흉내 낸다.
            if (state.mode === "field_buy" && !state.buy_missed
                && inside("arrow_buy_ok", x, y)) {
                state.buy_missed = true;
                mark("buy_missed");
                return;
            }

            if (inside("arrow_buy_ok", x, y)) {
                const qty = Number(state.shop_digits || "0");

                state.buy_clicks++;
                state.buy_qty.push(qty);
                if (state.mode !== "slot_empty") state.home_remaining += qty;
                state.shop_selected = false;
                mark("buy_ok");
                change("oren", "SAFE");
                return;
            }

            state.unexpected.push(state.inputs.at(-1));
            return;
        }

        if (state.stage === "sell_list") {
            if (Math.abs(x - 425) <= 5 && y >= 55 && y <= 559) {
                if (!state.shop_scrolled && !close_to(425, 554)) {
                    state.unexpected.push(state.inputs.at(-1));
                    return;
                }

                state.shop_scrolled = true;
                mark("sell_scroll");
                draw();
                return;
            }

            if (state.shop_scrolled) {
                for (const [index, top] of [201, 401].entries()) {
                    if (close_to(384, top + 50)) {
                        state.sell_arrows[index]++;
                        mark(`sell_arrow_${index}`);
                        draw();
                        return;
                    }
                }

                if (x >= 35 && x <= 405 && y >= 301 && y <= 380) {
                    state.sell_other++;
                    mark("sell_other");
                    draw();
                    return;
                }
            }

            if (inside("sell_ok", x, y)) {
                state.sell_clicks++;
                mark("sell_ok");
                change("oren", "SAFE");
                return;
            }

            state.unexpected.push(state.inputs.at(-1));
            return;
        }

        if (state.stage === "talk_list") {
            if (state.mode === "market" && inside("talk_tria", x, y)) {
                mark("talk_tria");
                change("tria", "SAFE");
                return;
            }

            if (state.mode !== "market"
                && state.shop_mode && inside("talk_town", x, y)) {
                mark("talk_town");
                state.ats = false;
                change("oren", "SAFE");
                return;
            }

            if (!near("talk_inn", 27, 66)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("talk_click");
            state.ats = false;
            change(state.pc ? "oracle" : "outside",
                state.pc ? "COMBAT" : "SAFE");
            return;
        }

        if (state.stage === "oracle") {
            if (state.oracle_hidden && Math.abs(x - 943) <= 5 && Math.abs(y - 1005) <= 5) {
                state.oracle_hidden = false;
                mark("oracle_clear");
                draw();
                return;
            }
            if (state.oracle_hidden || !near("ora_npc", 103, 62)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("oracle_click");
            if (state.mode === "oracle_miss" && !state.oracle_missed) {
                state.oracle_missed = true;
                state.oracle_hidden = true;
                draw();
                return;
            }
            change("oracle_dialog", "COMBAT");
            return;
        }

        if (state.stage === "floor") {
            const floor = Math.abs(x - 144) <= 6
                ? Math.abs(y - 314) <= 6 ? 1
                    : Math.abs(y - 364) <= 6 ? 2 : 0
                : 0;

            state.floor_clicks.push(floor);

            if (floor !== 2 || state.mode !== "pc_floor2") {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("floor_2");
            state.combat_at = Date.now();
            change("combat", "COMBAT");
            return;
        }

        if (state.stage === "oracle_dialog") {
            if (state.mode === "pc_floor2" || state.mode === "pc_abyss_floor") {
                const name = state.mode === "pc_floor2"
                    ? "ora_shadow" : "ora_shadow_abyss";

                if (!inside(name, x, y)) {
                    state.unexpected.push(state.inputs.at(-1));
                    return;
                }

                mark(name);
                change("floor", "COMBAT");
                return;
            }

            if (state.mode === "pc_white" || !inside("ora_land", x, y)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("oracle_land");

            if (state.mode === "pc_only") {
                state.pc_notice_at = Date.now();
                mark("pc_notice");
                draw();
                return;
            }

            state.combat_at = Date.now();
            change("combat", "COMBAT");
            return;
        }

        if (state.stage === "outside") {
            if (!inside("innkeeper", x, y)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("keeper_click");
            change("keeper_dialog", "SAFE");
            return;
        }

        if (state.stage === "keeper_dialog") {
            if (inside("rent", x, y)) {
                state.rent_clicks++;
                mark("rent_click");

                if (state.owned) {
                    state.has_key = true;
                    change("already", "SAFE");
                } else {
                    change("quantity", "SAFE");
                }

                return;
            }

            if (inside("enter_room", x, y) && state.owned) {
                mark("enter_click");
                return_inn();
                return;
            }

            state.unexpected.push(state.inputs.at(-1));
            return;
        }

        if (state.stage === "quantity") {
            if (!near("qty_ok", 30, 16) || state.owned) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            state.rent_count++;
            state.owned = true;
            state.has_key = true;
            mark("rent_ok");
            change("rented", "SAFE");
            return;
        }

        if (["already", "rented"].includes(state.stage)) {
            state.unexpected.push(state.inputs.at(-1));
            return;
        }

        if (state.stage === "book" && Math.abs(x - 443) < 8 && Math.abs(y - 84) < 4) {
            state.book_top = true;
            draw();
            return;
        }

        if (state.stage === "book"
            && inside("bookmark", x, y)
            && event.detail === 2) {
            mark("double");
            change("portal", "NORMAL");
            return;
        }

        if (state.stage === "portal"
            && x >= 683 && x < 879
            && y >= 282 && y < 534) {
            mark("portal_click");
            change("dialog", "NORMAL");
            return;
        }

        if (state.stage === "dialog" && inside("opt_land", x, y)) {
            mark("land_click");
            change("step", "NORMAL");
            return;
        }

        if (state.stage === "dialog" && x >= 61 && x < 194 && y >= 481 && y < 557) {
            mark("shadow_click_" + Math.floor((y - 455) / 26));
            change("step", "NORMAL");
            return;
        }

        if (state.stage === "step" && inside("opt_step", x, y)) {
            mark("step_click");
            state.combat_at = Date.now();
            change("combat", "COMBAT");
        }
    });

    video.addEventListener("mouseup", (event) => {
        record(event, { count: event.detail });
    });

    function remove() {
        clearInterval(drawing_timer);

        for (const track of video.srcObject.getTracks()) {
            track.stop();
        }

        video.remove();
        return Date.now();
    }

    window.test_token = token;
    window[twin ? "hunt_twin" : "hunt_game"] = {
        remove,
        reset,
        snapshot,
        trigger,
        add_second,
        remove_first,
        remove_second
    };

    reset("normal");

    // 퍼플온이 화질을 낮춰 작은 영상을 보내는 경우를 흉내 낸다.
    const output = document.createElement("canvas");
    output.width = size[0];
    output.height = size[1];

    const output_context = output.getContext("2d", { alpha: false });
    output_context.imageSmoothingQuality = "high";

    const small = size[0] !== canvas.width || size[1] !== canvas.height;

    video.srcObject = (small ? output : canvas).captureStream(30);
    video.play().catch(() => undefined);

    let last_draw = 0;
    const drawing_timer = setInterval(() => {
        if (window.slow_portal && Date.now() - last_draw < 135) return;
        last_draw = Date.now();
        draw();

        if (small) {
            output_context.drawImage(canvas, 0, 0, size[0], size[1]);
        }

        if (second_video) {
            draw_second();
        }
    }, 33);
}

export function fake_html(templates, token, size = [1440, 1080]) {
    return `<!doctype html>
<html lang="ko">
<head>
    <meta charset="utf-8">
    <meta http-equiv="Content-Security-Policy"
        content="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; media-src blob:; img-src data:; connect-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'">
    <link rel="icon" href="data:,">
    <title>두두 PC 턴사냥 시험</title>
    <style>
        html, body {
            margin: 0;
            padding: 0;
            overflow: hidden;
            background: #101820;
        }

        video {
            display: block;
            width: 960px;
            height: 720px;
            object-fit: contain;
            outline: none;
        }

        #activity {
            position: fixed;
            left: 970px;
            top: 10px;
            width: 12px;
            height: 12px;
            background: #ffad42;
            animation: moving 500ms linear infinite alternate;
        }

        @keyframes moving {
            from { transform: translateY(0); }
            to { transform: translateY(100px); }
        }
    </style>
</head>
<body>
    <video tabindex="0" muted autoplay playsinline></video>
    <div id="activity"></div>
    <script>
        {
            const install = ${install_game.toString()};
            const data = [
                ${JSON.stringify(templates)},
                ${JSON.stringify(token)},
                ${JSON.stringify(size)}
            ];
            install(...data);
            window.add_twin = () => install(...data, true);
            window.remove_twin = () => {
                window.hunt_twin?.remove();
                delete window.hunt_twin;
                const first = document.querySelector("video");
                first.removeAttribute("style");
            };
        }
    </script>
</body>
</html>`;
}
