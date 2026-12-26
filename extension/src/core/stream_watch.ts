export const PAUSE_MS = 1000;
export const STOP_MS = 3000;

export type StreamState = "unknown" | "live" | "paused" | "stalled";

export interface StreamStatus {
    state: StreamState;
    live: boolean;
    stalled: boolean;
    last_change_at: number | null;
    longest_gap_ms: number;
}

export class StreamWatch {
    private previous: number | null = null;
    private observed_at: number | null = null;
    private baseline_at: number | null = null;
    private changed_at: number | null = null;
    private valid = false;
    private maximum = 0;

    reset(): void {
        this.previous = null;
        this.observed_at = null;
        this.baseline_at = null;
        this.changed_at = null;
        this.valid = false;
        this.maximum = 0;
    }

    observe(frames: number | null, now: number): StreamStatus {
        if (!Number.isFinite(now)) {
            this.reset();
            return this.status(now);
        }

        if (this.observed_at !== null && now < this.observed_at) {
            this.reset();
        }

        this.observed_at = now;
        this.baseline_at ??= now;

        if (frames === null || !Number.isSafeInteger(frames) || frames < 0) {
            this.valid = false;
            this.previous = null;
            return this.status(now);
        }

        if (this.previous === null) {
            this.previous = frames;
            this.valid = false;
            return this.status(now);
        }

        if (frames !== this.previous) {
            const last = this.changed_at ?? this.baseline_at;

            this.maximum = Math.max(this.maximum, now - last);
            this.changed_at = now;
            this.previous = frames;
            this.valid = true;
        }

        return this.status(now);
    }

    status(now: number): StreamStatus {
        const last = this.changed_at ?? this.baseline_at;

        if (!Number.isFinite(now)
            || last === null
            || this.observed_at === null
            || now < this.observed_at) {
            return {
                state: "unknown",
                live: false,
                stalled: false,
                last_change_at: null,
                longest_gap_ms: this.maximum
            };
        }

        const gap = now - last;
        const stalled = gap >= STOP_MS;
        const live = this.valid && this.changed_at !== null
            && gap <= PAUSE_MS;

        const state: StreamState = stalled ? "stalled"
            : gap > PAUSE_MS ? "paused"
            : live ? "live"
            : "unknown";

        return {
            state,
            live,
            stalled,
            last_change_at: this.changed_at,
            longest_gap_ms: Math.max(this.maximum, gap)
        };
    }
}
