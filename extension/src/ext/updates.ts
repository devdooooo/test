import type { PanelState } from "./protocol.ts";

declare const __DUDU_TEST_ORIGIN__: string;

type Activity = Pick<PanelState, "state" | "busy" | "capturing" | "testing" | "attached" | "hunting" | "video_reader">;

export function reload_reason(state: Activity | null, pending: boolean): string {
    if (!state || pending) return "준비 중입니다. 잠시 기다려 주세요.";
    if (state.hunting) return "다시 불러오려면 사냥을 먼저 멈춰 주세요.";
    if (state.busy || state.testing) return "작업이 끝나면 다시 불러올 수 있습니다.";
    return "";
}

export function reload_notice(raw: unknown, current: string, now: number): string {
    const marker = raw as { version?: string; at?: number } | null;
    if (!marker || typeof marker.at !== "number" || !(now - marker.at >= 0 && now - marker.at < 30000)
        || typeof marker.version !== "string" || !/^\d+\.\d+\.\d+$/.test(marker.version)) return "";
    return marker.version === current ? "버전은 그대로예요 (" + current + ")"
        : marker.version + " → " + current + " 버전으로 바뀌었어요";
}

export function newer(a: string, b: string): boolean {
    const right = b.split(".").map(Number);
    for (const [i, n] of a.split(".").map(Number).entries()) {
        if (n !== right[i]) return n > right[i]!;
    }
    return false;
}

interface Release {
    tag_name: string;
    draft: boolean;
    prerelease: boolean;
}

export function highest(rows: Release[], best = ""): string {
    for (const row of rows) {
        const v = /^pc-manager-v(\d+\.\d+\.\d+)$/.exec(row.tag_name)?.[1];
        if (v && !row.draft && !row.prerelease && (!best || newer(v, best))) best = v;
    }
    return best;
}

async function latest(): Promise<string> {
    const api = "https://api.github.com/repos/devdooooo/test/releases?per_page=100&page=";
    let best = "";
    for (let page = 1; ; page++) {
        const response = await fetch(api + page, {
            credentials: "omit", referrerPolicy: "no-referrer", redirect: "error",
            signal: AbortSignal.timeout(10000)
        });
        if (!response.ok) throw new Error();
        const rows: Release[] = await response.json();
        best = highest(rows, best);
        if (rows.length < 100) return best;
    }
}

interface Cache {
    at: number;
    version: string;
    failed: boolean;
}

export async function check_version(old: Cache | undefined, manual: boolean, now: number,
    load: () => Promise<string>, save: (value: Cache) => Promise<void>): Promise<Cache> {
    if (!manual && old && now - old.at < 3600000) return old;
    // 패널을 중간에 닫아도 자동 조회를 반복하지 않는다.
    const fallback = { at: now, version: old?.version ?? "", failed: true };
    await save(fallback);
    try {
        const version = await load();
        if (!version) return fallback;
        const result = { at: now, version, failed: false };
        await save(result);
        return result;
    } catch {
        return fallback;
    }
}

export function install_updates(): void {
    if (__DUDU_TEST_ORIGIN__) return;
    const info = document.getElementById("update-info")!;
    const button = document.querySelector<HTMLButtonElement>("#check-version")!;
    const current = chrome.runtime.getManifest().version;
    const failure = "버전을 확인하지 못했습니다. 나중에 다시 시도하세요.";

    async function check(manual: boolean): Promise<void> {
        if (button.disabled) return;
        button.disabled = true;
        try {
            const result = await navigator.locks.request("pc-update", async () => {
                const data = await chrome.storage.local.get("pc_update");
                return check_version(data.pc_update as Cache | undefined, manual, Date.now(),
                    latest, (pc_update) => chrome.storage.local.set({ pc_update }));
            });
            const message = result.version && newer(result.version, current)
                ? "새 버전 " + result.version + "가 있습니다. 폴더의 update.cmd를 실행하세요"
                : result.failed ? "" : "최신 버전입니다.";
            info.textContent = result.failed ? message + " " + failure : message;
        } catch {
            info.textContent = failure;
        } finally {
            button.disabled = false;
        }
    }

    button.onclick = () => void check(true);
    void check(false);
    setInterval(() => void check(false), 3600000);
}
