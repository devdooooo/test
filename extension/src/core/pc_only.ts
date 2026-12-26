// 폰의 PcOnly.kt와 같은 규칙. 누르기 전부터 채팅에 남아 있던 안내 줄은 뺀다.
export function pc_only_at_bottom(tops: readonly number[]): boolean {
    return tops.some((y) => y >= 1005);
}

export class PcOnly {
    private count: number;
    private bottom: number | null;

    constructor(before: readonly number[]) {
        this.count = before.length;
        this.bottom = before.length > 0 ? Math.max(...before) : null;
    }

    is_new(tops: readonly number[]): boolean {
        if (tops.length === 0) {
            return false;
        }

        const y = Math.max(...tops);
        const previous = this.bottom;
        const fresh = previous === null || y > previous + 6
            || (tops.length > this.count && pc_only_at_bottom(tops));

        // 같은 자리에서 윗줄만 잠깐 안 읽히면 예전 줄 수를 유지한다.
        this.count = previous !== null && Math.abs(y - previous) <= 6
            ? Math.max(this.count, tops.length) : tops.length;
        this.bottom = y;

        return fresh;
    }
}
