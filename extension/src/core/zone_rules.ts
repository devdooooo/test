import type { Look } from "./eyes.ts";

export class NormalStay {
    private readonly limit_ms: number;
    private since: number | null = null;

    constructor(limit_ms = 3000) {
        this.limit_ms = limit_ms;
    }

    feed(r: Look | null, t: number): boolean {
        if (r === null || r.zone !== "NORMAL" || (r.ats && r.ats_time)) {
            this.reset();
            return false;
        }

        if (!r.zone_seen) {
            return false;
        }

        this.since ??= t;
        return t - this.since >= this.limit_ms;
    }

    reset(): void {
        this.since = null;
    }
}

export class StrayNormal {
    private known_at: number | null = null;
    private since: number | null = null;
    private last_at: number | null = null;
    private count = 0;
    private confirmed = false;

    feed(r: Look | null, t: number): boolean {
        if (r !== null && r.place !== null) {
            this.known_at = t;
        }

        if (r !== null && !r.zone_seen) {
            return false;
        }

        if (r === null || r.zone !== "NORMAL" || !r.other_place
            || (r.ats && r.ats_time) || this.known_at === null
            || t < this.known_at || t - this.known_at > 1_800_000) {
            this.reset();
            return false;
        }

        if (this.last_at === r.at) {
            return this.confirmed;
        }

        this.last_at = r.at;
        this.since ??= t;
        this.count++;
        this.confirmed = this.count >= 3 && t - this.since >= 600;

        return this.confirmed;
    }

    reset(): void {
        this.since = null;
        this.last_at = null;
        this.count = 0;
        this.confirmed = false;
    }

    start(): void {
        this.known_at = null;
        this.reset();
    }
}

export function town_fight(r: Look | null): boolean {
    return r !== null && r.zone_seen && r.town_combat;
}

export class TownFight {
    private readonly limit_ms: number;
    private since: number | null = null;

    constructor(limit_ms = 1000) {
        this.limit_ms = limit_ms;
    }

    feed(r: Look | null, t: number): boolean {
        if (r !== null && !r.zone_seen) {
            return false;
        }

        if (!town_fight(r)) {
            this.reset();
            return false;
        }

        this.since ??= t;
        return t - this.since >= this.limit_ms;
    }

    reset(): void {
        this.since = null;
    }
}

export class TeleGate {
    private home_at: number | null = null;

    home(t: number): void {
        this.home_at = t;
    }

    allow(r: Look | null, t: number): boolean {
        const elapsed = this.home_at === null ? null : t - this.home_at;

        if (elapsed !== null && elapsed >= 10_000) {
            this.home_at = null;
        }

        if (r === null || r.zone === "SAFE" || r.town_combat || r.place === "INN") {
            return false;
        }

        if (elapsed === null || elapsed >= 10_000) {
            return true;
        }

        if (elapsed < 3000) {
            return false;
        }

        return r.zone === "COMBAT" || r.zone === "NORMAL";
    }
}
