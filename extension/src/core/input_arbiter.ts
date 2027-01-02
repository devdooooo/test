import { InputBlocked } from "./guard.ts";

// 누르기 하나(키 한 번, 클릭 한 번, 끌기 한 번)가 순서를 잡을 수 있는 가장 긴 시간
export const TURN_LIMIT_MS = 2500;

// 긴급 귀환, 포탈, 위험 텔, 일반 순서
export type Priority = 0 | 1 | 2 | 3;

export interface TurnInfo {
    priority?(): Priority;
    // 기다리는 동안 급해질 수 있어 차례를 고를 때마다 묻는다.
    urgent(): boolean;
    hp(): number | null;
}

export type Timer = (ms: number, action: () => void) => () => void;

interface Waiter {
    owner: number;
    info: TurnInfo;
    since: number;
    passed: boolean;
    start(): void;
    cancel(): void;
}

// 두 화면의 누르기가 겹치지 않게 한 번에 하나씩 차례를 준다.
export class InputArbiter {
    private readonly timer: Timer;
    private readonly waiting: Waiter[] = [];
    private current: { owner: number } | null = null;
    private last = 0;

    private readonly now: () => number;
    private portal = false;

    constructor(timer: Timer, now = Date.now) {
        this.now = now;
        this.timer = timer;
    }

    holds(owner: number): boolean {
        return this.current?.owner === owner;
    }

    cancel(owner: number): void {
        for (const item of this.waiting.filter((w) => w.owner === owner)) {
            item.cancel();
        }
    }

    run<T>(owner: number, info: TurnInfo, work: () => Promise<T>): Promise<T> {
        if (this.current === null && this.waiting.length === 0) {
            this.portal = info.priority?.() === 1;
            return this.hold(owner, work);
        }

        return new Promise<T>((resolve, reject) => {
            const remove = () => {
                const index = this.waiting.indexOf(item);

                if (index >= 0) {
                    this.waiting.splice(index, 1);
                }
            };

            const item: Waiter = {
                owner,
                info,
                since: this.now(),
                passed: this.portal,
                start: () => {
                    remove();
                    this.hold(owner, work).then(resolve, reject);
                },
                cancel: () => {
                    remove();
                    reject(new InputBlocked("진행하던 입력을 취소했습니다."));
                }
            };

            this.waiting.push(item);
            this.next();
        });
    }

    private async hold<T>(owner: number, work: () => Promise<T>): Promise<T> {
        const turn = { owner };
        this.current = turn;
        this.last = owner;

        const done = () => {
            stop_timer();

            if (this.current === turn) {
                this.current = null;
                this.next();
            }
        };

        // 응답이 없는 누르기가 다른 화면까지 막지 않게 한다.
        const stop_timer = this.timer(TURN_LIMIT_MS, done);

        try {
            return await work();
        } finally {
            done();
        }
    }

    private next(): void {
        if (this.current !== null || this.waiting.length === 0) {
            return;
        }

        const rank = (item: Waiter): number[] => {
            const level = item.info.priority?.() ?? (item.info.urgent() ? 0 : 3);
            const urgent = level === 0 || level === 2;
            const aged = level === 2 && item.passed && this.now() - item.since >= 600;

            return [
                aged ? 0.5 : level,
                urgent ? item.info.hp() ?? 101 : 0,
                !urgent && item.owner === this.last ? 1 : 0
            ];
        };

        // 같은 순위면 먼저 온 쪽이 앞에 남는다.
        let best = this.waiting[0]!;
        let best_rank = rank(best);

        for (const item of this.waiting.slice(1)) {
            const value = rank(item);
            const index = value.findIndex((v, i) => v !== best_rank[i]);

            if (index >= 0 && value[index]! < best_rank[index]!) {
                best = item;
                best_rank = value;
            }
        }

        this.portal = best_rank[0] === 1;
        if (this.portal) {
            for (const item of this.waiting) item.passed = true;
        }
        best.start();
    }
}
