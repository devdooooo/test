import type { LaneId } from "./lane_id.ts";
import type { VideoWorld } from "./video_world.ts";

// 격리된 페이지에서 실행되므로 외부 함수나 전역 설정을 참조하지 않는다.
export function close_purple_chat(lane: LaneId, session: number, revision: number, identity: number) {
    const selector = (globalThis as typeof globalThis & VideoWorld).dudu_video_selectors?.[lane];
    if (!selector || selector.session !== session || selector.revision !== revision
        || location.origin !== "https://purpleon.plaync.com"
        || !/^\/webplay\/linclassic\/?$/.test(location.pathname)
        || !document.hasFocus() || document.hidden) return "skip";

    const target = selector.read();
    const video = target.video;
    if (!video?.isConnected || target.lost || target.identity !== identity
        || video.readyState < 2) return "skip";

    const rect = video.getBoundingClientRect();
    const others = [...document.querySelectorAll("video")].filter(item => item !== video);
    function visible(item: HTMLElement) {
        const box = item.getBoundingClientRect();
        const x = box.left + box.width / 2;
        const y = box.top + box.height / 2;
        return box.width > 0 && box.height > 0 && box.left >= rect.left - 1
            && box.right <= rect.right + 1 && box.top >= rect.top && box.bottom <= rect.bottom + 1
            && item.checkVisibility({ opacityProperty: true, visibilityProperty: true })
            && item.contains(document.elementFromPoint(x, y))
            && !others.some(other => {
                const r = other.getBoundingClientRect();
                return box.left < r.right && box.right > r.left && box.top < r.bottom && box.bottom > r.top;
            });
    }

    const inputs = [...document.querySelectorAll<HTMLInputElement | HTMLTextAreaElement>(
        "input[placeholder], textarea[placeholder]"
    )].filter(item => item.placeholder.startsWith("대화를 입력해 주세요") && visible(item));
    if (inputs.length !== 1) return "skip";
    const field = inputs[0]!;
    if (field.value !== "") return "typing";

    for (let group = field.parentElement; group && group !== document.body; group = group.parentElement) {
        if (group.querySelector("video") || group.querySelectorAll("input, textarea").length !== 1) break;
        const buttons = [...group.querySelectorAll<HTMLElement>('button, [role="button"]')];
        const close = buttons.filter(item => item.innerText.trim() === "닫기");
        if (!close.length) continue;
        const button = close[0]!;
        const box = button.getBoundingClientRect();
        const row = field.getBoundingClientRect();
        if (close.length !== 1 || !visible(button) || box.bottom <= row.top || box.top >= row.bottom
            || button.matches(":disabled, [aria-disabled=true], button[type=submit]")
            || (button.closest("form") && button.getAttribute("type") !== "button")) break;
        if (field.value !== "") return "typing";
        button.click();
        if (video.isConnected && selector.read().video === video) video.focus({ preventScroll: true });
        return document.activeElement === video ? "closed" : "blocked";
    }
    return "blocked";
}
