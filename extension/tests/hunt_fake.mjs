import { readFile } from "node:fs/promises";

const GRAY = [
    "bookmark", "opt_land", "opt_abyss", "opt_step",
    "portal_title", "lbl_a", "lbl_b", "menu_restart", "menu_cancel",
    "talk_inn", "ora_npc", "ora_title", "ora_land", "ora_abyss",
    "ora_shadow", "ora_shadow_abyss", "ora_floor_ask",
    "ora_floor_row", "ora_fl1", "ora_fl2",
    "innkeeper", "rent", "already", "qty_ok", "rented", "enter_room"
];

const COLOR = [
    "zone_safe", "zone_combat_c", "equip1", "equip2"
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

    templates.ora_white = templates.ora_land;

    templates.slotfont = decode(await readFile(
        new URL("../static/reader/slotfont.pgm", import.meta.url)
    ));

    return templates;
}

function install_game(templates, token) {
    const canvas = document.createElement("canvas");
    canvas.width = 1440;
    canvas.height = 1080;

    const context = canvas.getContext("2d", { alpha: false });
    const video = document.querySelector("video");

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
                const value = bytes[p];
                const yellow = [
                    "opt_land", "opt_step", "ora_land", "ora_abyss",
                    "ora_shadow", "ora_shadow_abyss",
                    "ora_floor_row", "ora_fl1", "ora_fl2"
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
        enter_room: [61, 391]
    };

    let state;
    let draw_count = 0;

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
            mp: 100,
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
            scroll_remaining: mode === "pc_empty" ? 0 : 28,
            pc: [
                "pc", "pc_empty", "pc_white",
                "pc_floor2", "pc_abyss_floor"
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

        mark(state.stage);
        draw();

        return snapshot();
    }

    function snapshot() {
        return {
            ...state,
            draw_count,
            frames: video.getVideoPlaybackQuality().totalVideoFrames
        };
    }

    function trigger(mode) {
        if (state.stage !== "combat") {
            throw new Error("전투존에 들어오지 않았습니다.");
        }

        state.trigger_at = Date.now();

        switch (mode) {
            case "mp":
                state.mp = 0;
                mark("mp_low");
                break;

            case "hp":
                state.hp = 20;
                mark("hp_low");
                break;

            case "death":
                state.hp = 0;
                state.ats = false;
                state.stage = "death";
                mark("death");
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

            if ((i === 1 && state.slot === 2 && state.mode === "pc_empty")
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

            let value = null;

            if (i === 1 && state.slot === 2
                && state.mode !== "no_number") {
                value = state.scroll_remaining;
            }

            if (i === 6 && state.slot === 2) {
                value = state.tele_remaining;
            }

            if (i === 7 && state.slot === 1) {
                value = 7;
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
            fill(0, 0, 1440, 790, "#314554");
            fill(120, 120, 1200, 520, "#364c61");
        }

        if (!frozen) {
            const x = 240 + (draw_count * 8) % 850;
            fill(x, 600, 65, 42, "#769a87");
        }

        if (state.stage === "book") {
            fill(10, 45, 540, 620, "#202020");
            option("bookmark");
        }

        if (state.stage === "talk_list") {
            fill(10, 45, 540, 620, "#202020");
            option("talk_inn");
        }

        if (["oracle", "oracle_dialog"].includes(state.stage)) {
            fill(700, 260, 206, 180, "#865c40");
            option("ora_npc");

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

        paste(`equip${state.equip}`, 1181, 901);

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

        window.draw_count = draw_count;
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
            ...extra
        };

        state.inputs.push(item);
        return item;
    }

    function return_inn() {
        state.ats = false;
        state.mp = 20;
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
        }, 900);
    }

    window.addEventListener("keydown", (event) => {
        event.preventDefault();

        const item = record(event);

        if (event.target !== video || !event.isTrusted) {
            state.unexpected.push(item);
            return;
        }

        if ((state.mode === "frozen" && state.tele_count > 0) || state.stage === "death") {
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

            case "F8":
                if (state.slot !== 2
                    || (!state.pc && !state.rent_mode)
                    || !["inn", "town", "combat", "outside"].includes(state.stage)) {
                    state.unexpected.push(item);
                    return;
                }

                mark("talk_key");
                change("talk_list", state.zone);
                return;

            case "F6":
                if (state.pc || state.slot !== 2 || state.mode === "no_number") {
                    state.unexpected.push(item);
                    return;
                }

                if (state.mode === "missing") {
                    mark("no_scroll");
                    return;
                }

                if (state.stage === "inn" && state.scroll_remaining > 0) {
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
                if (state.slot !== 2) {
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
        record(event);
    }, true);

    video.addEventListener("mousedown", (event) => {
        const rect = video.getBoundingClientRect();

        const x = Math.round((event.clientX - rect.left) * 1440 / rect.width);
        const y = Math.round((event.clientY - rect.top) * 1080 / rect.height);

        record(event, { x, y, count: event.detail });

        video.focus({ preventScroll: true });

        if ((state.mode === "frozen" && state.tele_count > 0) || state.stage === "death") {
            return;
        }

        function near(name, dx, dy) {
            const [left, top] = positions[name];

            return Math.abs(x - left - dx) <= 5
                && Math.abs(y - top - dy) <= 5;
        }

        if (state.stage === "talk_list") {
            if (!near("talk_inn", 27, 66)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("talk_click");
            change(state.pc ? "oracle" : "outside",
                state.pc ? "COMBAT" : "SAFE");
            return;
        }

        if (state.stage === "oracle") {
            if (!near("ora_npc", 103, 62)) {
                state.unexpected.push(state.inputs.at(-1));
                return;
            }

            mark("oracle_click");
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

        if (state.stage === "step" && inside("opt_step", x, y)) {
            mark("step_click");
            state.combat_at = Date.now();
            change("combat", "COMBAT");
        }
    });

    video.addEventListener("mouseup", (event) => {
        record(event, { count: event.detail });
    });

    window.test_token = token;
    window.hunt_game = { reset, snapshot, trigger };

    reset("normal");

    video.srcObject = canvas.captureStream(30);
    video.play().catch(() => undefined);

    setInterval(draw, 33);
}

export function fake_html(templates, token) {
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
        (${install_game.toString()})(
            ${JSON.stringify(templates)},
            ${JSON.stringify(token)}
        );
    </script>
</body>
</html>`;
}
