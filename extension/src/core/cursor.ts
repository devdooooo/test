import { BLOCK, InputBlocked } from "./guard.ts";

export async function try_clear_cursor(
    clear: () => Promise<void>,
    log: (message: string) => void
): Promise<boolean> {
    try {
        await clear();
        return true;
    } catch (error) {
        if (!(error instanceof InputBlocked) || error.message !== BLOCK.covered) throw error;
        log("채팅창 자리를 다른 화면이 가려 커서를 치우지 못했어요 · 그대로 계속해요");
        return false;
    }
}
