import type { DamageView, Eyes } from "./eyes.ts";
import type { Point } from "./ports.ts";

// 폰 화면 자리에서 450을 뺀 값
const WEAPON: Point = { x: 1132, y: 72 };
const BAR_TOP: Point = { x: 1411, y: 80 };
const BAR_ARROW: Point = { x: 1412, y: 53 };
// 무기를 짧게 두 번 누르면 벗겨진다.
const WEAPON_GAP = 1500;

export interface WeaponIo {
    eyes: Pick<Eyes, "find" | "damage" | "meat">;
    now(): number;
    pause(ms: number): Promise<unknown>;
    key(name: string): Promise<void>;
    click(point: Point): Promise<void>;
    status(message: string): void;
    log(message: string): void;
}

/** 인벤토리 첫 칸의 무기 손상도를 보고 숫돌로 고친다 */
export class Weapon {
    private readonly io: WeaponIo;
    private tapped = -Infinity;
    /** 인벤토리를 연 채로 끊겼을 수 있다 */
    opened = false;

    constructor(io: WeaponIo) {
        this.io = io;
    }

    private async is_open(): Promise<Point | null> {
        return (await this.io.eyes.find("inv_close"))[0] ?? null;
    }

    private async wait(open: boolean, ms: number): Promise<boolean> {
        const end = this.io.now() + ms;

        while (Boolean(await this.is_open()) !== open) {
            if (this.io.now() >= end) return false;
            await this.io.pause(150);
        }

        return true;
    }

    private async open(): Promise<boolean> {
        this.opened = true;
        if (await this.is_open()) return true;

        for (let n = 0; n < 2; n++) {
            await this.io.key("Tab");
            await this.io.pause(400);
            if (await this.wait(true, 1500)) return true;
        }

        this.opened = false;
        this.io.log("인벤토리가 안 열려 무기를 확인하지 못했어요");
        return false;
    }

    async close(): Promise<void> {
        if (await this.is_open()) {
            await this.io.key("Tab");
            await this.io.pause(300);

            for (let n = 0; n < 2 && !await this.wait(false, n ? 0 : 1200); n++) {
                const close = await this.is_open();
                if (!close) break;
                await this.io.click(close);
                await this.io.pause(400);
            }

            if (await this.is_open()) {
                return;
            }
        }

        this.opened = false;
    }

    private async scroll(): Promise<number | null> {
        return (await this.io.eyes.meat?.())?.scroll ?? null;
    }

    // 막대 위쪽을 누르고, 더 안 움직일 때까지 위 화살표를 누른다.
    private async top(): Promise<void> {
        await this.io.click(BAR_TOP);
        await this.io.pause(300);
        let before = await this.scroll();

        for (let n = 0, still = 0; still < 2 && n < 14; n++) {
            await this.io.click(BAR_ARROW);
            await this.io.pause(500);
            const after = await this.scroll();
            const same = before === after
                || (before !== null && after !== null && Math.abs(before - after) <= 1);
            still = same ? still + 1 : 0;
            before = after;
        }
    }

    private async gap(): Promise<void> {
        const left = this.tapped + WEAPON_GAP - this.io.now();
        if (left > 0) await this.io.pause(left);
    }

    private async tap(): Promise<void> {
        await this.gap();
        await this.io.click(WEAPON);
        this.tapped = this.io.now();
    }

    private async view(ms: number): Promise<DamageView> {
        const end = this.io.now() + ms;
        let label = false;

        do {
            const view = await this.io.eyes.damage?.() ?? { label: false, value: null };
            if (view.value !== null) return view;
            label ||= view.label;
            await this.io.pause(200);
        } while (this.io.now() < end);

        return { label, value: null };
    }

    private async read(): Promise<DamageView> {
        await this.top();
        await this.tap();
        return this.view(2500);
    }

    /** 손상도. 글자가 없으면 0, 글자는 있는데 숫자를 못 읽었거나 인벤토리가 안 열리면 null */
    async check(): Promise<number | null> {
        if (!await this.open()) return null;
        const view = await this.read();
        await this.close();
        if (!view.label && view.value === null) return 0;
        if (view.value === null) this.io.log("무기 손상도 숫자를 못 읽었어요");
        return view.value;
    }

    /** 숫돌을 손상이 없어질 때까지 쓴다. 남은 손상도를 돌려주고, 확인하지 못했으면 null */
    async repair(want: number, whet: () => Promise<void>): Promise<number | null> {
        this.io.status(`숫돌로 무기 수리 (손상도 ${want})`);
        if (!await this.open()) return null;

        const first = await this.read();
        let left = first.value ?? (first.label ? want : 0);
        const start = left;
        let used = 0;
        let unread = 0;

        while (left > 0 && used < want + 5) {
            used++;
            this.io.status(`숫돌로 무기 수리 · 손상도 ${left} (${used}번째)`);
            // 숫돌을 누르면 대상을 고르는 상태가 된다. 기다림은 누르기 전에 끝낸다.
            await this.gap();
            await whet();
            await this.io.pause(700);
            await this.tap();
            await this.io.pause(950);

            let view = await this.view(2000);
            if (view.value === null) view = await this.read();

            if (view.value === null) {
                if (!view.label) {
                    left = 0;
                    unread = 0;
                    break;
                }

                if (++unread >= 2) break;
                continue;
            }

            unread = 0;
            if (view.value >= left && used >= 3) break;
            left = view.value;
        }

        await this.close();

        if (unread > 0) {
            this.io.log("숫돌 수리 · 남은 손상도를 못 읽었어요");
            return null;
        }

        this.io.log(left < start ? `숫돌 수리 · 손상도 ${start} → ${left} (숫돌 ${used}개)`
            : `숫돌 수리가 안 됐어요 · 손상도 ${start} 그대로`);
        return left;
    }
}
