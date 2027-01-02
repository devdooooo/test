import { AtsWarning } from "../core/ats_off.ts";
import type { LiveTurn } from "../core/report.ts";
import { TurnCycle } from "../core/cycle.ts";
import type { CycleResult, Hands, HuntEvents } from "../core/cycle.ts";
import type { Clock, Point } from "../core/ports.ts";
import type { TurnSettings } from "../core/turn_settings.ts";
import { BLOCK, InputBlocked } from "../core/guard.ts";

import { RemoteEyes } from "./remote_eyes.ts";
import { HuntEyes } from "./hunt_eyes.ts";
import { retry_hunt_input } from "./hunt_retry.ts";
import { lane_key } from "./lane_id.ts";
import type { LaneId } from "./lane_id.ts";
import type { PageCommand } from "./protocol.ts";

export interface HuntOptions {
    lane?: LaneId;
    observed?: RemoteEyes["observed"];
    warn?(message: string): void;
    clock: Clock;
    settings: TurnSettings;
    events?: HuntEvents;
    bius_point?: Point;
    current(): boolean;
    sent(): number;
    post(message: PageCommand): void;
    press(name: string): Promise<number>;
    click(ratio: Point, times: 1 | 2): Promise<void>;
    close_chat?(): Promise<void>;
    focus(): Promise<boolean>;
    report(message: string, kind: "status" | "log"): void;
    finish(result: CycleResult): void;
}

export class HuntRunner {
    readonly warning = new AtsWarning();
    private readonly options: HuntOptions;
    private readonly eyes: RemoteEyes;
    private readonly cycle: TurnCycle;
    private stopped = false;
    private started = false;

    constructor(options: HuntOptions) {
        this.options = options;

        this.eyes = new RemoteEyes((message) => {
            this.check();
            options.post(message);
        });

        this.eyes.observed = options.observed;

        const retry = (
            action: () => Promise<void>,
            still_open?: () => Promise<boolean>,
            kind?: "click" | "cursor"
        ) => retry_hunt_input({
            cursor: kind === "cursor",
            covered: kind === "click" ? options.close_chat : undefined,
            clock: options.clock,
            current: () => !this.stopped && options.current(),
            sent: options.sent,
            still_open,
            focus: options.focus
        }, action);

        const hands: Hands = {
            finish_purchase: async () => { if (options.current()) await options.close_chat?.(); },
            press: async (name, still_open) => {
                // Enter는 게임 채팅을 연다.
                if (/Enter|Return/i.test(name)) {
                    throw new InputBlocked("Enter 입력은 보내지 않아요");
                }

                // 개수 칸을 누르면 퍼플온 채팅 입력칸이 열리며 포커스를 가져간다.
                // 글자도 보내기 전에 막혔을 때만 포커스를 되돌려 한 번 더 누른다.
                // 이미 보낸 글자는 retry가 다시 보내지 않고, 개수는 합계로 확인한다.
                await retry(async () => {
                    this.check();
                    await options.press(name);
                }, still_open);
            },

            click: async (point, times = 1, cursor = false) => {
                if (!Number.isFinite(point.x)
                    || !Number.isFinite(point.y)
                    || point.x < 0 || point.x >= 1440
                    || point.y < 0 || point.y >= 1080) {
                    throw new RangeError("사냥 클릭 위치가 화면 밖입니다.");
                }

                const ratio = {
                    x: point.x / 1440,
                    y: point.y / 1080
                };

                await retry(async () => {
                    this.check();
                    await options.click(ratio, times);
                }, undefined, cursor ? "cursor" : "click");
            }
        };

        const eyes = new HuntEyes({
            eyes: this.eyes,
            clock: options.clock,
            current: () => !this.stopped && options.current()
        });

        this.cycle = new TurnCycle({
            priority: (level, remaining) => {
                if (!this.stopped && options.current()) {
                    try {
                        options.post({ action: "priority", level, remaining });
                    } catch {
                        // 연결 종료 때도 입력 취소와 귀환 예외를 덮어쓰지 않는다.
                    }
                }
            },
            stock: {
                icons: true,
                warn: message => { if (options.current()) options.warn?.(message); },
                memory: {
                    async get(action) {
                        const key = lane_key("empty_purchase_" + action, options.lane ?? 1);
                        try {
                            const value = (await chrome.storage.local.get(key))[key];
                            return typeof value === "string" ? value : null;
                        } catch {
                            return null;
                        }
                    },
                    async set(action, value) {
                        const key = lane_key("empty_purchase_" + action, options.lane ?? 1);
                        try {
                            if (value === null) await chrome.storage.local.remove(key);
                            else await chrome.storage.local.set({ [key]: value });
                        } catch {
                            options.report("구매 후 빈 칸 기록을 저장하지 못했어요", "log");
                        }
                    }
                }
            },
            eyes,
            hands,
            clock: options.clock,
            settings: options.settings,
            ...(options.events ? { events: options.events } : {}),
            ...(options.bius_point ? { bius_point: options.bius_point } : {}),
            report: (message, kind) => {
                if (!this.stopped && options.current()) {
                    options.report(message, kind);
                }
            }
        });
    }

    private check(): void {
        if (this.stopped || !this.options.current()) {
            throw new InputBlocked(BLOCK.cancelled);
        }
    }

    // 다른 화면보다 먼저 눌러야 하는 때
    priority(): TurnCycle["priority"] {
        return this.stopped ? 3 : this.cycle.priority;
    }

    urgent(): boolean {
        return !this.stopped && this.cycle.urgent;
    }

    start(): void {
        this.check();

        if (this.started) {
            throw new InputBlocked("이미 사냥을 하고 있습니다.");
        }

        this.started = true;
        this.options.post({ action: "scene", enabled: true });

        void this.run();
    }

    private async run(): Promise<void> {
        try {
            // 첫 판독 전에는 사냥 입력을 시작하지 않는다.
            const first = await this.eyes.next(0, 3000);

            this.check();

            if (!first) {
                this.options.finish({
                    ok: false,
                    message: "사냥 화면을 3초 동안 읽지 못했습니다.",
                    turns: 0
                });
                return;
            }

            const result = await this.cycle.run();

            if (!this.stopped && this.options.current()) {
                this.options.finish(result);
            }
        } catch (error) {
            if (!this.stopped && this.options.current()) {
                this.options.finish({
                    ok: false,
                    message: error instanceof InputBlocked
                        ? error.message
                        : "사냥을 진행하지 못했습니다.",
                    turns: 0
                });
            }
        }
    }

    update(settings: Partial<TurnSettings>): void {
        if (!this.stopped && this.options.current()) {
            this.cycle.update(settings);
        }
    }

    clear_pickups(): void {
        this.cycle.clear_pickups();
    }

    live(): LiveTurn | null {
        return this.stopped ? null : this.cycle.live();
    }

    receive(message: unknown): void {
        if (!this.stopped && this.options.current()) {
            this.eyes.receive(message);
            this.warning.observe(this.eyes.look());
        }
    }

    stop(): void {
        if (this.stopped) {
            return;
        }

        this.stopped = true;
        this.cycle.stop();
        this.eyes.disconnect();

        try {
            this.options.post({ action: "scene", enabled: false });
        } catch {
            // 페이지 연결이 먼저 끊어진 경우다.
        }
    }
}
