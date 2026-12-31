import type { Look } from "./eyes.ts";
import { TOWNS } from "./place.ts";

export const OREN_RESULT = "그 뒤 말하는 두루마리로 오렌에 옮기고 멈췄어요";
export const ATS_TITLE = "⚠ ATS 꺼짐 · 바로 확인";
export const ATS_WARNING = "마지막으로 본 화면에서 ATS가 꺼져 있었어요. 캐릭터를 바로 확인해 주세요.";

export function ats_off_outside(r: Look): boolean {
    return r.ats === false && r.zone !== "SAFE" && !r.town_combat
        && r.place !== "INN" && (r.place === null || !TOWNS.has(r.place));
}

export class AtsWarning {
    private sequence = -1;
    private count = 0;

    observe(r: Look | null): void {
        if (!r || r.sequence <= this.sequence) return;
        this.sequence = r.sequence;
        this.count = ats_off_outside(r) ? this.count + 1 : 0;
    }

    get danger(): boolean {
        return this.count >= 2;
    }
}
