import type { Look, UndeadSpot } from "./eyes.ts";
import type { Point } from "./ports.ts";
import { pick_undead } from "./undead.ts";
import { UndeadRate } from "./undead_rate.ts";
import { AtsRate } from "./ats_rate.ts";
import { CooldownRate } from "./cooldown.ts";
import type { AtsSample } from "./ats_rate.ts";
import type { UndeadSample } from "./undead_rate.ts";

export interface UndeadIo {
    now(): number;
    gap(): number;
    range(): number;
    enabled(): boolean;
    due(): boolean;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    find(): Promise<UndeadSpot[]>;
    sample?(point: Point): Promise<UndeadSample | null>;
    passive?(): Promise<AtsSample | null>;
    useCooldown?: boolean;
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
    private auto = new AtsRate();
    private cooldown = new CooldownRate();

    constructor(io: UndeadIo) {
        this.io = io;
    }

    reset(): void {
        this.cooldown = new CooldownRate();
        this.auto = new AtsRate();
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
        if (this.io.useCooldown) return;
        const point = this.rate.waiting(this.io.now());
        if (!point) return;
        if (!available(r)) {
            this.close();
            return;
        }
        const sample = await this.sample(point);
        this.rate.look(this.io.now(), r.mp, sample);
    }

    async observe_ats(r: Look): Promise<void> {
        const at = this.io.now();
        if (this.io.useCooldown) {
            if (!available(r)) { this.cooldown.resetEdge(); return; }
            try {
                const sample = await this.io.passive?.();
                this.cooldown.observe(at, sample?.cooldown ?? null, sample?.exp ?? null);
            } catch {
                // 통계 판독 실패로 사냥을 중단하지 않는다.
            }
            return;
        }
        if (!available(r) || !r.mp || at - this.last < 1700) {
            this.auto.interrupt(at);
            return;
        }
        try {
            const sample = await this.io.passive?.();
            if (sample) this.auto.observe(at, r.mp, sample);
        } catch {
            // 통계용 판독 지연은 사냥을 중단시키지 않는다.
            this.auto.interrupt(at);
        }
    }

    close(): void {
        this.auto.interrupt(this.io.now());
        this.rate.close(this.io.now());
    }

    finish(end: number) {
        if (this.io.useCooldown) {
            const result = this.cooldown.total(end);
            this.cooldown = new CooldownRate();
            return result;
        }
        const result = this.auto.combine(this.rate.total(this.io.now(), end), end);
        this.auto = new AtsRate();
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

        const target = pick_undead(await io.find(), this.tried, io.range());

        if (!target || !io.enabled() || io.due()
            || !available(await io.read())) {
            return false;
        }

        await io.prepare();
        const before = io.useCooldown ? null : await this.sample(target);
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
        this.auto.interrupt(this.last);
        if (!io.useCooldown) this.rate.tap(this.last, target, ready.mp, before);

        this.tried.push({
            x: target.x,
            y: target.y,
            at: this.last
        });

        const after = await io.pause(250);
        if (io.useCooldown) await this.observe_ats(after);
        else await this.observe(after);
        return true;
    }
}
