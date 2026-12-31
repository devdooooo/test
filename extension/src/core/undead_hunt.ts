import { TOWNS } from "./place.ts";
import type { Look } from "./eyes.ts";
import type { Point } from "./ports.ts";
import { UndeadRate } from "./undead_rate.ts";
import { AtsRate } from "./ats_rate.ts";
import { CooldownRate } from "./cooldown.ts";
import type { AtsSample } from "./ats_rate.ts";
import type { UndeadSample } from "./undead_rate.ts";

export interface UndeadIo {
    now(): number;
    gap(): number;
    range?(): number;
    enabled(): boolean;
    due(): boolean;
    read(): Promise<Look>;
    pause(ms: number): Promise<Look>;
    sample?(point: Point): Promise<UndeadSample | null>;
    passive?(): Promise<AtsSample | null>;
    useCooldown?: boolean;
    prepare(): Promise<void>;
    press(): Promise<void | boolean>;
    click(point: Point): Promise<void>;
}

const inner = [
    [0, -75], [60, -32], [108, 0], [60, 32],
    [0, 75], [-60, 32], [-108, 0], [-60, -32]
];
const wide = [
    ...inner,
    [0, -108], [108, -54], [216, 0], [108, 54],
    [0, 108], [-108, 54], [-216, 0], [-108, -54],
    ...inner,
    [54, -81], [162, -27], [162, 27], [54, 81],
    [-54, 81], [-162, 27], [-162, -27], [-54, -81]
];

function available(r: Look): boolean {
    return r.place !== "INN" && (r.place == null || !TOWNS.has(r.place))
        && r.ats && !r.town_combat && r.zone !== "SAFE"
        && (r.zone === "COMBAT" || r.zone === "UNKNOWN" || r.ats_time)
        && r.hp !== null && r.hp > 3;
}

export class UndeadHunt {
    private readonly io: UndeadIo;
    private last = -Infinity;
    private index = 0;
    private ring = 1;
    private busy = false;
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
        this.index = 0;
        this.busy = false;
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
                this.busy = false;
                const sample = await this.io.passive?.();
                this.busy = sample?.cooldown === true;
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

    /** 지금까지의 판정. 세는 중인 값은 건드리지 않는다. */
    live(): { hit: number; miss: number } {
        const { hit = 0, miss = 0 } = this.cooldown.total(0) ?? {};
        return { hit, miss };
    }

    delay(): number {
        if (!this.io.enabled() || this.io.due()) return 500;
        if (this.busy) return 120;
        return Math.max(0, this.last + this.io.gap() - this.io.now());
    }

    async step(enough: (r: Look) => boolean = () => true): Promise<boolean> {
        const io = this.io;
        const ready = (r: Look) => io.enabled() && !io.due()
            && available(r) && r.mp !== null && enough(r);
        if (this.delay() > 0 || !ready(await io.read())) return false;

        await io.prepare();
        const r = await io.read();
        if (!ready(r)) return false;
        await this.observe_ats(r);
        if (this.delay() > 0 || !ready(await io.read())) return false;

        const at = io.now();
        if (await io.press() === false) return false;
        this.last = at;
        if (!ready(await io.pause(100))) return false;

        const ring = io.range?.() ?? 1;
        if (this.ring !== ring) {
            this.index = 0;
            this.ring = ring;
        }
        const points = ring === 1 ? inner : wide;
        const [dx, dy] = points[this.index]!;
        await io.click({ x: 720 + dx!, y: 390 + dy! });
        this.index = (this.index + 1) % points.length;
        return true;
    }
}
