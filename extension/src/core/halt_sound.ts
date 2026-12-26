export type SoundState = "ok" | "blocked" | "off";

export interface SoundHalt {
    kind: "emergency" | "auto";
    at: number;
}

// undefined는 조작 창에서 아직 첫 상태를 받지 않은 경우다.
// null은 첫 상태를 받았고 이전 정지 기록이 없는 경우다.
export function halt_beeps(
    previous_at: number | null | undefined,
    halt: SoundHalt | null,
    enabled: boolean
): 0 | 1 | 3 {
    if (!enabled
        || previous_at === undefined
        || halt === null
        || !Number.isSafeInteger(halt.at)
        || halt.at <= 0
        || (previous_at !== null && halt.at <= previous_at)) {
        return 0;
    }

    return halt.kind === "emergency" ? 1
        : halt.kind === "auto" ? 3
        : 0;
}
