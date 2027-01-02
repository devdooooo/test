import type { Priority } from "../core/input_arbiter.ts";

export interface ReaderLane {
    level: Priority;
    expires: number;
    hp: number | null;
    completed: number;
}

interface Slice {
    lane: ReaderLane;
    look: boolean;
    queued: number;
    resume(): void;
}

function level(lane: ReaderLane, now: number): number {
    return lane.level === 1 && now >= lane.expires ? 3 : lane.level;
}

function rank(lane: ReaderLane, now: number): number {
    const value = level(lane, now);
    return value * 102 + (value === 0 || value === 2 ? lane.hp ?? 101 : 0);
}

// 한 번에 한 조각만 실행한다. 다음 메시지 전에 영상 프레임도 처리할 수 있다.
export class SceneSchedule {
    readonly lanes = new Set<ReaderLane>();
    private queue: Slice[] = [];
    private last?: ReaderLane;
    private pending = false;
    private readonly wake: (run: () => void) => void;
    private readonly now: () => number;

    constructor(wake: (run: () => void) => void, now = () => performance.now()) {
        this.wake = wake;
        this.now = now;
    }

    lower(lane: ReaderLane): boolean {
        const now = this.now();
        for (const other of this.lanes) {
            if (rank(other, now) < rank(lane, now)) return true;
        }
        return false;
    }

    wait(lane: ReaderLane, look = false): Promise<void> {
        return new Promise(resume => {
            this.queue.push({ lane, look, queued: this.now(), resume });
            this.schedule();
        });
    }

    private schedule(): void {
        if (this.pending || !this.queue.length) return;
        this.pending = true;
        this.wake(() => {
            this.pending = false;
            const now = this.now();
            const score = (s: Slice) => {
                // 200ms 중 마지막 80ms는 HP와 구역 판독 완료에 남긴다.
                if (s.look && now - s.lane.completed >= 120) return -2;
                if (now - s.queued >= 100) return -1;
                return rank(s.lane, now) * 4 + (s.lane === this.last ? 2 : 0)
                    + (s.look ? 0 : 1);
            };
            this.queue.sort((a, b) => score(a) - score(b));
            const next = this.queue.shift()!;
            this.last = next.lane;
            next.resume();
            this.schedule();
        });
    }
}
