import type { TurnSettings } from "./turn_settings.ts";

export function schedule_change(before: TurnSettings, next: TurnSettings, now: number): void {
    if (!next.stop_on) {
        next.stop_at = 0;
    } else if (!before.stop_on || before.stop_min !== next.stop_min || !before.stop_at) {
        next.stop_at = now + next.stop_min * 60_000;
    } else {
        next.stop_at = before.stop_at;
    }
}

export function schedule_label(s: TurnSettings): string {
    const slot = `귀환 퀵슬롯 ${s.home_tab} 탭 ${s.home}`;
    if (!s.stop_on) return `예약 꺼짐 · ${slot}`;
    const time = new Date(s.stop_at || Date.now() + s.stop_min * 60_000);
    const local = time.toLocaleString("ko-KR", {
        month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit",
        second: "2-digit", hourCycle: "h23"
    });
    return `종료 예정 ${local} (PC 시각) · ${slot}`;
}
