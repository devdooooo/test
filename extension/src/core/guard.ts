import type {
    Clock,
    InputPort,
    KeyDefinition,
    Point
} from "./ports.ts";
import { key_sequence } from "./keys.ts";

export type RunState = "waiting" | "running" | "stopped";

export interface GuardFacts {
    game_found: boolean;
    fully_visible: boolean;
    last_frame_at: number;
    video_focused: boolean;
    disconnected: boolean;
    click_on_video: boolean;
}

export type InputKind = "key" | "focus" | "click";

export const BLOCK = {
    waiting: "시작을 먼저 눌러 주세요.",
    stopped: "멈춤 상태입니다.",
    cancelled: "진행하던 입력을 취소했습니다.",
    missing: "게임 화면을 찾지 못했습니다.",
    clipped: "게임 화면 전체가 보이지 않습니다.",
    frame: "최근 2초 안에 받은 화면이 없습니다.",
    focus: "게임에 포커스가 없습니다. 포커스 옮기기를 눌러 주세요.",
    disconnected: "스트리밍 연결이 끊어졌습니다.",
    covered: "클릭할 곳을 다른 화면이 가리고 있습니다."
} as const;

export class InputBlocked extends Error {
    constructor(message: string) {
        super(message);
        this.name = "InputBlocked";
    }
}

export class Guard {
    private state_value: RunState = "waiting";
    private generation = 0;

    get state(): RunState {
        return this.state_value;
    }

    get token(): number {
        return this.generation;
    }

    start(): number {
        this.generation++;
        this.state_value = "running";
        return this.generation;
    }

    stop(): void {
        this.generation++;
        this.state_value = "stopped";
    }

    current(token: number): boolean {
        return this.state_value === "running"
            && token === this.generation;
    }

    assert_current(token: number): void {
        if (this.state_value === "stopped") {
            throw new InputBlocked(BLOCK.stopped);
        }

        if (this.state_value !== "running") {
            throw new InputBlocked(BLOCK.waiting);
        }

        if (token !== this.generation) {
            throw new InputBlocked(BLOCK.cancelled);
        }
    }

    reason(
        facts: GuardFacts,
        now: number,
        kind: InputKind = "key",
        token: number = this.generation
    ): string | null {
        if (this.state_value === "stopped") {
            return BLOCK.stopped;
        }

        if (this.state_value !== "running") {
            return BLOCK.waiting;
        }

        if (token !== this.generation) {
            return BLOCK.cancelled;
        }

        if (facts.disconnected) {
            return BLOCK.disconnected;
        }

        if (!facts.game_found) {
            return BLOCK.missing;
        }

        if (!facts.fully_visible) {
            return BLOCK.clipped;
        }

        const age = now - facts.last_frame_at;

        if (!Number.isFinite(age)
            || facts.last_frame_at <= 0
            || age < 0
            || age > 2000) {
            return BLOCK.frame;
        }

        if (kind !== "focus" && !facts.video_focused) {
            return BLOCK.focus;
        }

        if (kind !== "key" && !facts.click_on_video) {
            return BLOCK.covered;
        }

        return null;
    }

    check(
        facts: GuardFacts,
        now: number,
        kind: InputKind,
        token: number
    ): void {
        const reason = this.reason(facts, now, kind, token);

        if (reason) {
            throw new InputBlocked(reason);
        }
    }
}

export class SafeInput {
    private readonly guard: Guard;
    private readonly port: InputPort;
    private readonly clock: Clock;
    private readonly held = new Map<string, KeyDefinition>();
    private mouse: Point | null = null;
    private pending: Promise<void> = Promise.resolve();
    private last_down = -Infinity;

    constructor(guard: Guard, port: InputPort, clock: Clock) {
        this.guard = guard;
        this.port = port;
        this.clock = clock;
    }

    private enqueue(action: () => Promise<void>): Promise<void> {
        const next = this.pending.then(action);
        this.pending = next.catch(() => undefined);
        return next;
    }

    private async release_key(key: KeyDefinition): Promise<void> {
        if (!this.held.has(key.code)) {
            return;
        }

        await this.port.key_up(key);
        this.held.delete(key.code);
    }

    private async release_mouse(): Promise<void> {
        if (this.mouse) {
            await this.port.mouse_up(this.mouse);
            this.mouse = null;
        }
    }

    async release_all(): Promise<void> {
        await this.enqueue(async () => {
            let failed = false;

            for (const key of [...this.held.values()].reverse()) {
                try {
                    await this.release_key(key);
                } catch {
                    failed = true;
                }
            }

            try {
                await this.release_mouse();
            } catch {
                failed = true;
            }

            if (failed) {
                throw new Error("눌린 입력을 모두 떼지 못했습니다.");
            }
        });
    }

    async stop(): Promise<void> {
        this.guard.stop();
        await this.release_all();
    }

    async press(
        key: KeyDefinition,
        token: number,
        validate: () => Promise<void>
    ): Promise<number> {
        this.guard.assert_current(token);
        let sent_at = 0;

        const remaining = 100 - (this.clock.now() - this.last_down);

        if (remaining > 0) {
            await this.clock.wait(remaining);
            this.guard.assert_current(token);
        }

        const sequence = key_sequence(key);

        try {
            for (const part of sequence) {
                this.guard.assert_current(token);
                await validate();
                this.guard.assert_current(token);

                await this.enqueue(async () => {
                    this.guard.assert_current(token);
                    this.held.set(part.code, part);
                    sent_at = this.clock.now();
                    this.last_down = sent_at;
                    await this.port.key_down(part);
                });

                this.guard.assert_current(token);
            }

            await this.clock.wait(50);
            this.guard.assert_current(token);
        } finally {
            await this.release_all();
        }

        this.guard.assert_current(token);
        return sent_at;
    }

    async click(
        token: number,
        locate: () => Promise<Point>
    ): Promise<void> {
        this.guard.assert_current(token);

        const point = await locate();
        this.guard.assert_current(token);

        await this.enqueue(async () => {
            this.guard.assert_current(token);
            await this.port.mouse_move(point);
        });

        this.guard.assert_current(token);

        const checked = await locate();
        this.guard.assert_current(token);

        if (Math.abs(checked.x - point.x) > 0.5
            || Math.abs(checked.y - point.y) > 0.5) {
            throw new InputBlocked("게임 위치가 바뀌었습니다. 다시 눌러 주세요.");
        }

        try {
            await this.enqueue(async () => {
                this.guard.assert_current(token);
                this.mouse = checked;
                await this.port.mouse_down(checked);
            });

            this.guard.assert_current(token);
        } finally {
            await this.release_all();
        }
    }
}
