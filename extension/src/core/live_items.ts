export function live_buy_hint(
    less: number,
    keep: number,
    floor: number = 0
): string | null {
    const limit = Math.max(less, floor);

    if (limit <= 0) {
        return "구매 기준이 0이면 구매하지 않아요.";
    }

    if (keep < limit) {
        return `${limit}개 이상 채우도록 정해 주세요.`;
    }

    return null;
}
