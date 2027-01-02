import type {
    Clock,
    InputPort,
    KeyDefinition,
    Point
} from "./ports.ts";
import { key_sequence } from "./keys.ts";
import { PAUSE_MS } from "./stream_watch.ts";
import { with_timeout } from "./timeout.ts";

export const RELEASE_MS = 700;

export type RunState = "waiting" | "running" | "stopped";

export interface GuardFacts {
    game_found: boolean;
    fully_visible: boolean;
    last_frame_at: number;
    video_live: boolean;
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
    frame: "최근 1초 안에 받은 화면이 없습니다.",
    stream: "게임 화면이 멈춰 입력을 쉬고 있습니다.",
    stalled: "게임 화면이 3초 이상 멈춰 입력을 정지했습니다.",
    missing_stream: "게임 화면이 3초 이상 보이지 않아 입력을 정지했습니다.",
    other_device: "다른 기기에서 퍼플온을 열어 멈췄습니다.",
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

        if (facts.video_live !== true) {
            return BLOCK.stream;
        }

        const age = now - facts.last_frame_at;

        if (!Number.isFinite(age)
            || facts.last_frame_at <= 0
            || age < 0
            || age > PAUSE_MS) {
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

// 화면이 둘일 때 누르기 하나가 끝날 때까지 차례를 잡는다.
export type InputTurn = <T>(work: () => Promise<T>) => Promise<T>;

export class SafeInput {
    private readonly guard: Guard;
    private readonly port: InputPort;
    private readonly clock: Clock;
    private readonly held = new Map<string, KeyDefinition>();
    private mouse: { point: Point; count: 1 | 2 } | null = null;
    private sent_count = 0;

    get sent(): number {
        return this.sent_count;
    }
    private pending: Promise<void> = Promise.resolve();
    private releasing: Promise<void> | null = null;
    private last_down = -Infinity;

    private readonly turn: InputTurn;

    constructor(
        guard: Guard,
        port: InputPort,
        clock: Clock,
        turn: InputTurn = (work) => work()
    ) {
        this.guard = guard;
        this.port = port;
        this.clock = clock;
        this.turn = turn;
    }

    private enqueue(action: () => Promise<void>): Promise<void> {
        const next = this.pending.then(action);
        this.pending = next.catch(() => undefined);
        return next;
    }

    private async release_key(key: KeyDefinition): Promise<void> {
        await this.port.key_up(key);
    }

    private async release_mouse(point: Point, count: 1 | 2): Promise<void> {
        await this.port.mouse_up(point, count);
    }

    release_all(): Promise<void> {
        if (this.releasing) {
            return this.releasing;
        }

        const keys = [...this.held.values()].reverse();
        const mouse = this.mouse;

        if (keys.length === 0 && mouse === null) {
            return Promise.resolve();
        }

        // 누름은 held에 등록한 직후 같은 실행 흐름에서 전송한다.
        // 떼기는 누름의 응답 대기열에 넣지 않는다.
        this.held.clear();
        this.mouse = null;

        const requests = keys.map((key) => this.release_key(key));

        if (mouse !== null) {
            requests.push(this.release_mouse(mouse.point, mouse.count));
        }

        const task = Promise.allSettled(requests).then((results) => {
            if (results.some((result) => result.status === "rejected")) {
                throw new Error("눌린 입력을 모두 떼지 못했습니다.");
            }
        });

        this.releasing = task.finally(() => {
            this.releasing = null;
        });

        return this.releasing;
    }

    async release_for_stop(): Promise<void> {
        const task = this.release_all();

        if (!this.releasing) {
            return task;
        }

        await with_timeout(
            task,
            this.clock,
            RELEASE_MS,
            "입력 떼기 응답이 700ms를 넘었습니다."
        );
    }

    async stop(): Promise<void> {
        this.guard.stop();
        await this.release_for_stop();
    }

    async press(
        key: KeyDefinition,
        token: number,
        validate: () => Promise<void>
    ): Promise<number> {
        this.guard.assert_current(token);

        const remaining = 100 - (this.clock.now() - this.last_down);

        if (remaining > 0) {
            await this.clock.wait(remaining);
            this.guard.assert_current(token);
        }

        // 같은 화면의 누르기 간격은 차례를 잡기 전에 기다린다.
        return this.turn(() => this.press_now(key, token, validate));
    }

    private async press_now(
        key: KeyDefinition,
        token: number,
        validate: () => Promise<void>
    ): Promise<number> {
        this.guard.assert_current(token);
        let sent_at = 0;
        const sequence = key_sequence(key);

        try {
            for (const part of sequence) {
                this.guard.assert_current(token);
                await validate();
                this.guard.assert_current(token);

                await this.enqueue(async () => {
                    this.guard.assert_current(token);

                    if (this.releasing) {
                        await this.releasing;
                        this.guard.assert_current(token);
                    }

                    sent_at = this.clock.now();
                    this.last_down = sent_at;
                    this.held.set(part.code, part);
                    // 전송을 시도한 입력은 응답이 없어도 반복하지 않는다.
                    this.sent_count++;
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
        locate: () => Promise<Point>,
        times: 1 | 2 = 1
    ): Promise<void> {
        this.guard.assert_current(token);

        if (times !== 1 && times !== 2) {
            throw new RangeError("클릭 횟수는 1 또는 2여야 합니다.");
        }

        await this.turn(async () => {
            const first = await this.click_once(token, locate, 1);

            if (times === 2) {
                await this.clock.wait(80);
                this.guard.assert_current(token);
                await this.click_once(token, locate, 2, first);
            }
        });

        this.guard.assert_current(token);
    }

    drag(
        token: number,
        locate: () => Promise<[Point, Point]>,
        move: (point: Point) => Promise<void>
    ): Promise<void> {
        return this.turn(() => this.drag_now(token, locate, move));
    }

    private async drag_now(
        token: number,
        locate: () => Promise<[Point, Point]>,
        move: (point: Point) => Promise<void>
    ): Promise<void> {
        this.guard.assert_current(token);
        const [from, to] = await locate();
        const check = async () => {
            const [a, b] = await locate();
            this.guard.assert_current(token);
            if (a.x !== from.x || a.y !== from.y || b.x !== to.x || b.y !== to.y) {
                throw new InputBlocked("게임 위치가 바뀌었어요");
            }
        };
        await this.enqueue(async () => {
            this.guard.assert_current(token);
            await this.port.mouse_move(from);
        });
        await check();
        try {
            await this.enqueue(async () => {
                this.guard.assert_current(token);
                this.mouse = { point: from, count: 1 };
                this.sent_count++;
                await this.port.mouse_down(from, 1);
            });
            // 처음 두 번은 원래 스킬 칸 안에서만 움직여 옆 칸이 선택되지 않게 한다.
            for (const ratio of [0.006, 0.015, 0.25, 0.5, 0.75, 1]) {
                await this.clock.wait(ratio === 0.006 ? 85 : ratio === 0.015 ? 65 : 24);
                await check();
                const point = { x: from.x + (to.x-from.x)*ratio, y: from.y + (to.y-from.y)*ratio };
                await this.enqueue(async () => {
                    this.guard.assert_current(token);
                    if (!this.mouse) throw new InputBlocked(BLOCK.cancelled);
                    this.mouse.point = point;
                    await move(point);
                });
            }
            await this.clock.wait(65);
            await check();
        } finally {
            await this.release_all();
        }
        this.guard.assert_current(token);
    }

    private async click_once(
        token: number,
        locate: () => Promise<Point>,
        count: 1 | 2,
        first?: Point
    ): Promise<Point> {
        this.guard.assert_current(token);

        const point = await locate();
        this.guard.assert_current(token);

        if (first && (Math.abs(first.x - point.x) > 0.5
            || Math.abs(first.y - point.y) > 0.5)) {
            throw new InputBlocked("게임 위치가 바뀌었습니다. 다시 눌러 주세요.");
        }

        await this.enqueue(async () => {
            this.guard.assert_current(token);
            await this.port.mouse_move(point);
        });

        this.guard.assert_current(token);

        const checked = await locate();
        this.guard.assert_current(token);

        if (Math.abs(checked.x - point.x) > 0.5
            || Math.abs(checked.y - point.y) > 0.5
            || (first && (Math.abs(first.x - checked.x) > 0.5
                || Math.abs(first.y - checked.y) > 0.5))) {
            throw new InputBlocked("게임 위치가 바뀌었습니다. 다시 눌러 주세요.");
        }

        try {
            await this.enqueue(async () => {
                this.guard.assert_current(token);

                if (this.releasing) {
                    await this.releasing;
                    this.guard.assert_current(token);
                }

                this.mouse = { point: checked, count };
                this.sent_count++;
                await this.port.mouse_down(checked, count);
            });

            this.guard.assert_current(token);
        } finally {
            await this.release_all();
        }

        this.guard.assert_current(token);
        return checked;
    }
}
