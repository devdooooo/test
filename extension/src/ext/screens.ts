import { ONE_SCREEN } from "./lane_id.ts";

const main = document.querySelector("main")!;
const buttons = document.querySelectorAll<HTMLButtonElement>("#lanes button");

for (const button of buttons) {
    button.addEventListener("click", () => {
        main.dataset.lane = button.dataset.lane!;

        for (const item of buttons) {
            item.setAttribute("aria-pressed", String(item === button));
        }
    });
}

document.getElementById("stop-all")!.addEventListener("click", () => {
    // 창 안쪽 화면이 늦게 떠도 눌리도록 여기서 바로 보낸다.
    void chrome.runtime.sendMessage({ to: "background", action: "stop_all" })
        .catch(() => undefined);
});

document.getElementById("one-screen")!.addEventListener("click", () => {
    sessionStorage.setItem(ONE_SCREEN, "1");
    location.replace("panel.html");
});

// 두 칸이 나란히 보이게만 넓힌다. 게임 창을 덮지 않게 더 키우지는 않는다.
void (async () => {
    const window_info = await chrome.windows.getCurrent();

    if (window_info.type === "popup" && window_info.id !== undefined
        && (window_info.width ?? 0) < 960 && screen.availWidth >= 1200) {
        await chrome.windows.update(window_info.id, { width: 960 });
    }
})().catch(() => undefined);
