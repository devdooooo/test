import type { Clock } from "./ports.ts";

export class TimeoutError extends Error {
    constructor(message: string) {
        super(message);
        this.name = "TimeoutError";
    }
}

// 이미 시작한 작업의 응답만 기다린다.
// 시간 제한 뒤 도착하는 응답으로 결과를 바꾸지 않는다.
export async function with_timeout<T>(
    task: Promise<T>,
    clock: Clock,
    ms: number,
    message: string
): Promise<T> {
    if (!Number.isFinite(ms) || ms <= 0) {
        throw new TimeoutError(message);
    }

    const timeout = clock.wait(ms).then((): never => {
        throw new TimeoutError(message);
    });

    return Promise.race([task, timeout]);
}
