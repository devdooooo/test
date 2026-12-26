import {
    scan_slots,
    SlotScanError,
    valid_slot_icons
} from "../core/slot_scan.ts";
import type {
    SlotBook,
    SlotIcons
} from "../core/slot_scan.ts";
import type { TurnTab } from "../core/turn_settings.ts";
import { InputBlocked } from "../core/guard.ts";
import type { PageCommand } from "./protocol.ts";

interface SlotScanOptions {
    session: number;
    current(): boolean;
    post(message: PageCommand): void;
    focus(): Promise<void>;
    press(tab: TurnTab): Promise<void>;
}

interface PendingIcons {
    id: number;
    timer: ReturnType<typeof setTimeout>;
    resolve(value: SlotIcons): void;
    reject(error: Error): void;
}

// 사냥 요청 번호와 겹치지 않게 큰 번호부터 내려간다.
let next_id = Number.MAX_SAFE_INTEGER;

export class SlotScanRunner {
    private readonly options: SlotScanOptions;
    private pending: PendingIcons | null = null;
    private closed = false;
    private input_failed = false;

    constructor(options: SlotScanOptions) {
        this.options = options;
    }

    private current(): boolean {
        return !this.closed
            && !this.input_failed
            && this.options.current();
    }

    private cancel_pending(message: string): void {
        const pending = this.pending;
        this.pending = null;

        if (pending) {
            clearTimeout(pending.timer);
            pending.reject(new SlotScanError(message));
        }
    }

    stop(): void {
        if (this.closed) {
            return;
        }

        this.closed = true;
        this.cancel_pending("칸 읽기를 중지했습니다.");

        try {
            this.options.post({ action: "scene", enabled: false });
        } catch {
            // 페이지가 이미 닫혔다.
        }
    }

    receive(message: Record<string, unknown>): void {
        const pending = this.pending;

        if (!pending || !this.current()
            || message.action !== "answer"
            || message.session !== this.options.session
            || message.id !== pending.id) {
            return;
        }

        this.pending = null;
        clearTimeout(pending.timer);

        const has_error = Object.hasOwn(message, "error");
        const has_value = Object.hasOwn(message, "value");

        if (has_error === has_value) {
            pending.reject(new SlotScanError("칸 읽기 응답이 올바르지 않습니다."));
            return;
        }

        if (has_error) {
            pending.reject(new SlotScanError(
                message.error === "새 화면이 없습니다."
                    ? "새 화면 대기 시간 초과"
                    : "원본 영상에서 칸을 읽지 못했습니다."
            ));
            return;
        }

        if (!valid_slot_icons(message.value)) {
            pending.reject(new SlotScanError("칸 그림 응답이 올바르지 않습니다."));
            return;
        }

        pending.resolve(message.value);
    }

    private read(timeout: number): Promise<SlotIcons> {
        if (!this.current()) {
            return Promise.reject(new SlotScanError("칸 읽기를 중지했습니다."));
        }

        if (this.pending) {
            return Promise.reject(new SlotScanError("앞선 칸 읽기가 끝나지 않았습니다."));
        }

        const id = next_id--;

        return new Promise((resolve, reject) => {
            const timer = setTimeout(() => {
                if (this.pending?.id === id) {
                    this.pending = null;
                    reject(new SlotScanError("새 화면 대기 시간 초과"));
                }
            }, Math.max(1, Math.ceil(timeout)));

            this.pending = { id, timer, resolve, reject };

            try {
                this.options.post({
                    action: "ask",
                    kind: "slot_icons",
                    id
                });
            } catch {
                this.cancel_pending("원본 영상 연결이 끊어졌습니다.");
            }
        });
    }

    private async safe_input(operation: () => Promise<void>): Promise<void> {
        if (!this.current()) {
            throw new InputBlocked("칸 읽기를 중지했습니다.");
        }

        try {
            await operation();
        } catch (error) {
            // 입력 조건 실패 뒤에는 복귀 키도 보내지 않는다.
            this.input_failed = true;
            throw error;
        }
    }

    async run(): Promise<SlotBook> {
        try {
            if (!this.current()) {
                throw new InputBlocked("원본 영상 연결을 확인해 주세요.");
            }

            this.options.post({ action: "scene", enabled: true });

            return await scan_slots({
                now: () => performance.now(),
                current: () => this.current(),
                read: (timeout) => this.read(timeout),
                focus: () => this.safe_input(() => this.options.focus()),
                press: (tab) => this.safe_input(async () => {
                    if (tab !== "F1" && tab !== "F2" && tab !== "F3") {
                        throw new InputBlocked("탭 키만 사용할 수 있습니다.");
                    }

                    await this.options.press(tab);
                })
            });
        } catch (error) {
            if (error instanceof SlotScanError) {
                throw new InputBlocked(error.message);
            }

            throw error;
        } finally {
            this.stop();
        }
    }
}
