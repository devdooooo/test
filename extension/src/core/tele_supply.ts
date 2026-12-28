import type { SlotValue } from "./slots.ts";

export type TeleKind = "unknown" | "spell" | "scroll";

export const TELE_SPELL_LOG = "순간이동: 마법(개수 없음)";
export const SPELL_MP_MS = 1500;

// 한 실행 안에서 주문서로 확인한 칸은 마법으로 바꾸지 않는다.
export class TeleSupply {
    private kind_value: TeleKind = "unknown";
    private empty_count = 0;
    private cast_at = -Infinity;

    get kind(): TeleKind {
        return this.kind_value;
    }

    get spell(): boolean {
        return this.kind_value === "spell";
    }

    get depleted(): boolean {
        return this.kind_value === "scroll" && this.empty_count >= 2;
    }

    // 숫자는 한 번만 보여도 주문서였다는 사실을 기억한다.
    observe_number(value: SlotValue): void {
        if (typeof value === "number") {
            this.kind_value = "scroll";
        }
    }

    // 서로 다른 두 화면에서 같은 값으로 확인한 결과다.
    confirm(value: SlotValue): TeleKind {
        this.observe_number(value);

        if (value === "none" && this.kind_value !== "scroll") {
            this.kind_value = "spell";
        }

        return this.kind_value;
    }

    confirm_scroll_icon(): void {
        this.kind_value = "scroll";
    }

    cast(at: number): void {
        this.cast_at = at;
        this.empty_count = 0;
    }

    after_cast(value: SlotValue): boolean {
        this.observe_number(value);

        if (this.kind_value !== "scroll") {
            this.empty_count = 0;
            return false;
        }

        if (value === 0 || value === "none" || value === "empty") {
            this.empty_count++;
        } else {
            this.empty_count = 0;
        }

        return this.depleted;
    }

    combat_drop(
        previous: number | null,
        current: number,
        at: number
    ): boolean {
        if (previous === null || current >= previous) {
            return false;
        }

        const elapsed = at - this.cast_at;

        return !this.spell || elapsed < 0 || elapsed > SPELL_MP_MS;
    }

    // 턴이 끝나도 주문서인지 마법인지는 기억한다.
    reset_turn(): void {
        this.empty_count = 0;
        this.cast_at = -Infinity;
    }
}
