export function ms_text(ms: number): string {
    const text = (ms / 1000).toFixed(3);
    return text.replace(/0{1,2}$/, "");
}

export function read_seconds(text: string): number | null {
    const value = text.trim();

    if (!/^(?:\d+(?:\.\d{0,3})?|\.\d{1,3})$/.test(value)) {
        return null;
    }

    const ms = Math.round(Number(value) * 1000);
    return Number.isSafeInteger(ms) ? ms : null;
}

export function read_integer(text: string): number | null {
    const value = text.trim();

    if (!/^\d+$/.test(value)) {
        return null;
    }

    const number = Number(value);
    return Number.isSafeInteger(number) ? number : null;
}

export function range_text(min: number, max: number, seconds: boolean): string {
    const low = seconds ? min / 1000 : min;
    const high = seconds ? max / 1000 : max;

    return `${low}부터 ${high}까지 입력해 주세요.`;
}
