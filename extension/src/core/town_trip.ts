import type { Eyes, ImageName } from "./eyes.ts";
import type { Point } from "./ports.ts";
import type { Shop } from "./shop.ts";

// 켄트에서 어스 요정이 서 있는 자리와 기란의 새해 깃발
const ELF: Point = { x: 988, y: 360 };
const FLAG: Point = { x: 720, y: 240 };

export interface TripIo {
    eyes: Pick<Eyes, "find">;
    shop: Pick<Shop, "to_event" | "close">;
    now(): number;
    pause(ms: number): Promise<unknown>;
    click(point: Point): Promise<void>;
    invite(): Promise<void>;
    status(message: string): void;
    log(message: string): void;
}

// 채팅은 새 줄이 아래에 생기고 위로 밀린다.
function is_new(now: readonly number[], base: readonly number[]): boolean {
    return now.length > 0 && (base.length === 0 || now.length > base.length
        || Math.max(...now) > Math.max(...base) + 6);
}

async function lines(io: TripIo, name: ImageName): Promise<number[]> {
    return (await io.eyes.find(name)).map((hit) => hit.top);
}

/** 켄트에서 파티를 맺고 어스를 받는다. 안 되면 건너뛰고 출발한다 */
export async function earth_party(io: TripIo, wait_sec: number): Promise<boolean> {
    io.status("어스 · 말하는 두루마리 → 켄트");

    if (!await io.shop.to_event("KENT")) {
        io.log("어스 건너뜀 · 켄트에 가지 못했어요. 즐겨찾기에 '[켄트] 잡화 상인'이 있는지 확인해 주세요");
        return false;
    }

    const join = await lines(io, "party_join");
    const left = await lines(io, "party_left");
    const ended = await lines(io, "party_end");
    const blessed = await lines(io, "party_earth");
    let joined = false;

    for (let n = 1; n <= 3 && !joined; n++) {
        io.status(`어스 · 파티 초대 (${n}/3)`);
        await io.invite();
        await io.pause(500);

        const seen = io.now() + 1500;
        let elf = (await io.eyes.find("party_elf"))[0];

        while (!elf && io.now() < seen) {
            await io.pause(150);
            elf = (await io.eyes.find("party_elf"))[0];
        }

        await io.click(elf ?? ELF);
        await io.pause(400);
        const end = io.now() + 3000;

        while (!joined && io.now() < end) {
            joined = is_new(await lines(io, "party_join"), join);
            if (!joined) await io.pause(250);
        }
    }

    if (!joined) {
        io.log("어스 요정이 파티를 3번 안 받음 → 건너뜀");
        return false;
    }

    io.log("어스 요정 파티 참가");
    let earth = false;
    let kicked = false;
    const end = io.now() + wait_sec * 1000;

    while (!kicked && io.now() < end) {
        io.status(earth ? "어스 받음 · 파티 종료 대기" : "어스 대기");
        earth ||= is_new(await lines(io, "party_earth"), blessed);
        kicked = is_new(await lines(io, "party_left"), left)
            || is_new(await lines(io, "party_end"), ended);
        if (!kicked) await io.pause(400);
    }

    // 어스와 강퇴 안내가 거의 함께 나오면 어스 줄을 놓칠 수 있어 한 번 더 본다.
    earth ||= is_new(await lines(io, "party_earth"), blessed);

    io.log(`${earth ? "어스 받음" : "어스 못 봄"} · `
        + (kicked ? "강퇴됨 → 출발" : `${wait_sec}초 동안 강퇴 안 됨 → 그냥 출발`));
    return earth;
}

/** 기란의 새해 깃발을 한 번 누른다 */
export async function new_year(io: TripIo): Promise<boolean> {
    io.status("새해 버프 · 말하는 두루마리 → 기란");

    if (!await io.shop.to_event("GIRAN")) {
        io.log("새해 버프 못 받음 · 기란에 가지 못했어요. 말하는 두루마리 즐겨찾기를 확인해 주세요");
        return false;
    }

    await io.click(FLAG);
    await io.pause(700);
    io.log("새해 버프 · 깃발 누름");
    return true;
}
