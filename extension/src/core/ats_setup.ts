import type { Raster } from "./pixels.ts";

// 1440×1080 게임 화면에서 글자와 아이콘의 명암을 4비트로 표본화한다.
type Pattern = [number, number, number, number, string];
export const patterns: Record<string, Pattern> = {
    "buff":[14,360,21,2,"55555666555555555656556665666bc7566667666658c959c87d7567bcccccc56ba56c86c7556788889855ab78ca8d75557a779da55adccedcd755558b77b955aa66c86c76567ac9bc855ab99d85c7557bbbbbcb558bbaa75c75566566666555665555d756999aaaa9555555555c756aaaaaaaa455555545865555555555"],
    "items":[16,217,38,3,"6666666766676766766666565566666667676567777c878c76666666666656c6667769b69dc66abc9a867caaa6666658bb85a66abb66d66da766699a8667877666665a66b5a66b6a66d76c76666c6a86bbbbbb85655a65b6ab8b5a65c66dba67a7798677998666555988a5a76b8a65c667999c7669866a99a55565558865a6689755c667c966666976599aa56655555556b7575566c677ba"],
    "shield":[1250,47,13,4,"323345564433243668abaa864333ca9abdaa9c123b9941fffac0329c222fffca1238c346affb91237b52e2efa81223881a6ff742221cb33efb90222278a3fe69122231b69e6d02222321d67e1123322221dc21233"],
    "armor":[1110,400,13,4,"3232348432222322346c93222223366effa23222225ceddc43223444dcfde82334676d2c36a6654565eeb7fb6652217fed5fe2112223ed54fb02222331ca380222223212831222232222262223331222223222233"],
    "haste":[1250,329,13,4,"5232222322222442223433222247543474432223de754ce85432219ed727ee9432213efd52dfe92344bffb39ffd358ef923dfc204bf7208eb20122820129301222212222112222232232222232332222222222333"],
    "sShield":[27,400,13,4,"323345744332243669b8ca753233e6abbca8e2223bb423ffe73232ac123ffe82223ac14bdfe812238b23d5fea02225772cdfcb12321cc24ff561222256d4f8c0222231c4d8c212222221d3d41232332221d412332"],
    "sArmor":[97,400,13,4,"32222344322224232248432222322346c83222223365eff933222225dedec22223444ebece72334887e2d277b762232eeb7fb322222bfed6fe0122230de94f212222310ba44122222222192122323223226222332"],
    "sHaste":[168,400,13,4,"3222222432222323223222222244322443222228b5548b54322229eb54aea5432215eea35eea532222cfe92cfe9246bfe73bfe7157ee504ee51127f5018f401122111221112222222222222222323323222222332"],
    "action":[1381,1031,9,4,"688885888988bb5aa79a65232a69aa2566397364766579874625569aa5535889968346759a9a688aa9bbb85c9a"],
    "magic":[1207,1031,9,4,"889933888aab5237a9aba825a9ba32824833823234334945545554a86725798aaa8248aaabba248aaabb52479a"],
    "settings":[1172,326,14,4,"4648a7598786773ab5c3b677777737a5c387636687234645304841283787743a777851377851988678741777377151132427762762757148377624121466a23777379555b75a37774277768875347874278777613777677135425a26777668655988"],
    "tab":[128,11,20,3,"444444444444444444444344433444444443344443333434454444433333434349987c4489997433444435975b445b765334344348988b444b8863333334a6494b444bbb8333333434433a36bbccba33333338a3323333573333233334cbb93233463322"],
    "combat":[24,60,38,4,"576655655655555556555556554554655556556686a59bda66659cc7c5d5c66555558965687666c755589a66555767c5acec65545c45954675abbbb5b55665566777e88aa566558bbcb65a956aaa555a9a66555996c56cbb75555a6766a55758ba65565666556665c56bbb76555bbb655556"],
    "condition":[24,262,38,4,"566656676665656655555556676655655555566898b5acca76669cc7c5c6c8766659bc657cc766c88569aa66676777c6acec7765567c5555acbcdcc6c78866677877ea9cc776665c66a57c6569bb566bcc66566bb6d55d99766655585559656aaa66667776667656c65baa76658bbbb65999"],
    "save":[393,615,24,2,"22111321222221211111111122159ca12211211111121111214c76511121111111111311216ec84117d618b47b53ad712127aee715dd35da6c5abc41211535d65abf918ea63da411216eb882bd99c33d812bd941213775115733511521136611221111111111111111111111"],
    "book":[1088,614,26,3,"344444445554555555465454516444444445445545545554544234433333333333333433444542b33e9b4d7d3c5d39ca87448452a22d3cb598b6c7665953533441384d43d94463934d8844448451"],
    "first":[1121,50,12,4,"23444322222024898322222034eff322222054eff323222077eff6763220ffffffff4210ffffffff3220ffffffff322001eff200122012eff222222031fff2222220221111223220"],
    "turn":[1181,327,13,4,"3222223444222232344469a222234559a9fe122459d943dfea125c51119b31182c212222111294912222222234872222322334b2d3355454457d1337bdb347c81225fffdcd93122219f4110112222216012223333"],
    "slot":[100,106,13,4,"3232222333322423223445a322322444678f8122458cb89ffe1244b7111cb72243d2122221113c581222222223c752222322334c2d145553344b41437bd8359d41226fffcdd5112221de211012223221212222332"],
    "menu":[95,436,18,2,"111111111111111111111121375111122212112771277111588873112591157111344593111481157111111383113851157111123642114972157112378521347347357115842211783114657112233211221111257111179411111111157111128644111111145111126888"],
    "time":[97,302,23,2,"2222222453222222223532233346437c6323566655c9223335b833a73339aabb3892233338922a73333336b27b6433348633a73333337827da63237c533a7332378722792233589853a7337887322792249963595a7337732222793247623355a7222398322452233322222a732238b433332333233223a732225cbbbb733"],
    "one":[95,339,21,2,"332453232333333333333334bd6232333333333333237de6332233333333333223be6333333333333333223be6333333333333333333be6333333333333333337dea433333333333333336887433333333333333"],
    "off":[1104,324,15,2,"333111111111112432123133223212421113232123212412112233223212313212232123113312211122112133221221121111121322112212321001344334343320135"]
};

export const places = Array.from({ length: 16 }, (_, i) => i < 8
    ? { x: 126 + (i % 4) * 70, y: i < 4 ? 133 : 203 }
    : { x: 53 + (i % 2) * 219, y: 328 + Math.floor((i - 8) / 2) * 79 });

export const buffs = Array.from({ length: 18 }, (_, i) => ({
    x: 53 + (i % 6) * 70, y: 426 + Math.floor(i / 6) * 70
}));

export interface AtsView {
    flags: string[];
    slots: string;
}

export function read_ats(image: Raster): AtsView {
    if (image.width !== 1440 || image.height !== 1080) throw new Error("게임 화면 크기를 확인하세요.");
    function gray(x: number, y: number): number {
        const i = (y * image.width + x) * image.channels;
        return (image.data[i]! * 77 + image.data[i + 1]! * 150 + image.data[i + 2]! * 29) >> 8;
    }
    function match(key: string, cx?: number, cy?: number): boolean {
        const [x, y, w, step, data] = patterns[key]!;
        const left = cx === undefined ? x : cx - 26;
        const top = cy === undefined ? y : cy - 26;
        const threshold = key === "one" ? 0.81 : key === "turn" ? 0.68 : 0.70;
        for (let dy = -4; dy <= 4; dy++) for (let dx = -4; dx <= 4; dx++) {
            let a = 0, b = 0, aa = 0, bb = 0, ab = 0;
            const n = data.length;
            for (let i = 0; i < n; i++) {
                const px = left + dx + i % w * step;
                const py = top + dy + Math.floor(i / w) * step;
                const u = parseInt(data[i]!, 16);
                const v = gray(px, py) + gray(px + 1, py) + gray(px, py + 1) + gray(px + 1, py + 1);
                a += u; b += v; aa += u * u; bb += v * v; ab += u * v;
            }
            if (ab - a*b/n > threshold * Math.sqrt((aa - a*a/n)*(bb - b*b/n))) return true;
        }
        return false;
    }
    const flags = Object.keys(patterns).filter(k => !["slot", "sShield", "sArmor", "sHaste"].includes(k) && match(k));
    const buff = flags.includes("buff") && flags.includes("items");
    if (!buff && (!flags.includes("combat") || !flags.includes("condition"))) return { flags, slots: "" };
    const slots = (buff ? buffs : places).map(({ x, y }, index) => {
        let bright = 0;
        for (let j = -24; j < 24; j++) for (let i = -24; i < 24; i++) {
            if (gray(x+i, y+j) > 76) bright++;
        }
        if (bright < 10) return "-";
        if (!buff) return match("slot", x, y) ? "T" : "X";
        const icon = ["sShield", "sArmor", "sHaste"][index];
        return icon && match(icon, x, y) ? "SAH"[index] : "X";
    }).join("");
    return { flags, slots };
}

// 매 입력 뒤 새 화면에서 기대한 변화가 확인될 때만 진행한다.
export interface SetupPort {
    read(): Promise<AtsView>;
    tap(x: number, y: number, twice?: boolean): Promise<void>;
    drag(x: number, y: number, fromX: number, fromY: number): Promise<void>;
    number(): Promise<void>;
    wait(ms: number): Promise<void>;
}

export async function setup_turn(io: SetupPort): Promise<void> {
    let view = await io.read();
    let buffSaved = false;
    const has = (...flags: string[]) => flags.every(f => view.flags.includes(f));
    const combat = () => has("combat", "condition", "save") && view.slots.length === 16;
    async function verify(test: () => boolean, name: string): Promise<void> {
        for (let i = 0; i < 9; i++) {
            await io.wait(i ? 140 : 125);
            view = await io.read();
            if (test()) return;
        }
        throw new Error(name + " 확인 실패 · " + (buffSaved
            ? "버프 저장을 요청했어요. 전투 설정을 확인하세요."
            : "저장 전이에요. 변경한 칸을 확인하세요."));
    }
    const buff = () => has("buff", "items", "save") && view.slots.length === 18;
    if (!combat() && !buff() && !has("tab")) {
        if (!has("settings")) {
            if (!has("action")) throw new Error("액션 아이콘을 찾지 못했어요");
            await io.tap(1399, 1051);
            await verify(() => has("settings"), "ATS 설정 아이콘");
        }
        if (!has("off")) throw new Error("ATS를 끄고 다시 시도하세요");
        await io.tap(1200, 355, true);
        await verify(() => has("tab") || combat() || buff(), "ATS 설정창");
    }
    if (!buff()) {
        await io.tap(54, 27);
        await verify(buff, "버프 탭");
    }
    for (let i = 17; i >= 0; i--) {
        if (view.slots[i] === "-") continue;
        const p = buffs[i]!;
        await io.tap(p.x, p.y, true);
        await verify(() => buff() && view.slots[i] === "-", "버프 " + (i+1) + "번 지우기");
    }
    if (!has("book")) {
        if (!has("magic")) throw new Error("마법 아이콘을 찾지 못했어요");
        await io.tap(1225, 1051);
        await verify(() => buff() && has("book"), "마법 창");
    }
    await io.tap(1065, 89);
    await verify(() => buff() && has("book", "first", "shield", "armor") && view.slots === "-".repeat(18), "쉴드·아머");
    await io.drag(53, 426, 1277, 74);
    await verify(() => buff() && has("book", "armor") && view.slots === "S" + "-".repeat(17), "쉴드");
    await io.drag(123, 426, 1137, 424);
    await verify(() => buff() && has("book") && view.slots === "SA" + "-".repeat(16), "아머");
    await io.tap(1065, 225);
    await verify(() => buff() && has("book", "haste") && !has("first"), "헤이스트 위치");
    await io.drag(193, 426, 1277, 354);
    await verify(() => buff() && view.slots === "SAH" + "-".repeat(15), "버프 3개");
    await io.tap(418, 625);
    buffSaved = true;
    await verify(buff, "버프 저장 후 화면");
    await io.tap(160, 27);
    await verify(combat, "전투 탭");
    const empty = "-".repeat(16);
    for (let i = 15; i >= 0; i--) {
        if (view.slots[i] === "-") continue;
        const p = places[i]!;
        await io.tap(p.x, p.y, true);
        await verify(() => combat() && view.slots[i] === "-", "기존 스킬 " + (i + 1));
    }
    if (view.slots !== empty) throw new Error("비어 있지 않은 슬롯이 있어요");
    if (!has("book")) {
        if (!has("magic")) throw new Error("마법 아이콘을 찾지 못했어요");
        await io.tap(1225, 1051);
        await verify(() => combat() && has("book"), "마법 창");
    }
    await io.tap(1065, 89);
    await verify(() => combat() && has("book", "first", "turn") && view.slots === empty, "1단계 마법과 턴 언데드");
    for (let i = 0; i < 9; i++) {
        const p = places[i]!;
        await io.drag(p.x, p.y, 1214, 353);
        const expected = "T".repeat(i + 1) + empty.slice(i + 1);
        await verify(() => combat() && has("book", "first", "turn") && view.slots === expected,
            i < 8 ? "순차 " + (i + 1) + "번" : "조건 첫 칸");
    }
    const complete = () => combat() && view.slots === "TTTTTTTTT-------";
    if (!has("time")) {
        await io.tap(203, 315);
        await verify(() => combat() && has("menu"), "시간 메뉴");
        await io.tap(115, 449);
        await verify(() => complete() && has("time"), "시간 조건");
    }
    if (!has("one")) {
        await io.tap(134, 348);
        await io.wait(350);
        await io.number();
    }
    await verify(() => complete() && has("time", "one") && !has("menu"), "턴 8칸과 시간 1초");
    await io.tap(418, 625);
}
