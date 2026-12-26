import type { Look, UndeadSpot } from "./eyes.ts";
import type { Point } from "./ports.ts";
import { pick_undead } from "./undead.ts";

export interface UndeadIo {
    now(): number;
    gap(): number;
    enabled(): boolean;
    due(): boolean;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    find(): Promise<UndeadSpot[]>;
    prepare(): Promise<void>;
    press(): Promise<void>;
    click(point: Point): Promise<void>;
}

interface Tried extends Point {
    at: number;
}

function available(r: Look): boolean {
    return r.ats && !r.town_combat && r.zone !== "SAFE"
        && (r.zone === "COMBAT" || r.zone === "UNKNOWN" || r.ats_time)
        && r.hp !== null && r.hp > 3;
}

export class UndeadHunt {
    private readonly io: UndeadIo;
    private last = -Infinity;
    private tried: Tried[] = [];

    constructor(io: UndeadIo) {
        this.io = io;
    }

    reset(): void {
        this.last = -Infinity;
        this.tried = [];
    }

    async step(): Promise<boolean> {
        const io = this.io;

        if (!io.enabled() || io.due() || io.now() - this.last < io.gap()
            || !available(await io.read())) {
            return false;
        }

        this.tried = this.tried.filter((p) => io.now() - p.at <= 3000);

        const target = pick_undead(await io.find(), this.tried);

        if (!target || !io.enabled() || io.due()
            || !available(await io.read())) {
            return false;
        }

        await io.prepare();

        if (!io.enabled() || io.due() || !available(await io.read())) {
            return false;
        }

        await io.press();

        const r = await io.pause(100);

        if (!io.enabled() || io.due() || !available(r)) {
            return false;
        }

        await io.click(target);
        this.last = io.now();

        this.tried.push({
            x: target.x,
            y: target.y,
            at: this.last
        });

        await io.pause(250);
        return true;
    }
}
