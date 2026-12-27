import type { Look, UndeadSpot } from "./eyes.ts";
import type { Point } from "./ports.ts";
import { pick_undead } from "./undead.ts";
import { UndeadRate } from "./undead_rate.ts";
import type { UndeadSample } from "./undead_rate.ts";

export interface UndeadIo {
    now(): number;
    gap(): number;
    enabled(): boolean;
    due(): boolean;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    find(): Promise<UndeadSpot[]>;
    sample?(point: Point): Promise<UndeadSample | null>;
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
    private rate = new UndeadRate();

    constructor(io: UndeadIo) {
        this.io = io;
    }

    reset(): void {
        this.rate = new UndeadRate();
        this.last = -Infinity;
        this.tried = [];
    }

    private async sample(point: Point): Promise<UndeadSample | null> {
        try {
            return await this.io.sample?.(point) ?? null;
        } catch {
            // 통계 판독 실패가 사냥을 중단시키지 않게 한다.
            return null;
        }
    }

    async observe(r: Look): Promise<void> {
        const point = this.rate.waiting(this.io.now());
        if (!point) return;
        if (!available(r)) {
            this.close();
            return;
        }
        const sample = await this.sample(point);
        this.rate.look(this.io.now(), r.mp, sample);
    }

    close(): void {
        this.rate.close(this.io.now());
    }

    finish(end: number) {
        const result = this.rate.total(this.io.now(), end);
        this.rate = new UndeadRate();
        return result;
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
        const before = await this.sample(target);
        const ready = await io.read();

        if (!io.enabled() || io.due() || !available(ready)) {
            return false;
        }

        await io.press();

        const r = await io.pause(100);

        if (!io.enabled() || io.due() || !available(r)) {
            return false;
        }

        await io.click(target);
        this.last = io.now();
        this.rate.tap(this.last, target, ready.mp, before);

        this.tried.push({
            x: target.x,
            y: target.y,
            at: this.last
        });

        await this.observe(await io.pause(250));
        return true;
    }
}
