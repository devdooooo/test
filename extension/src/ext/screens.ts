import { ONE_SCREEN, TWO_SCREENS } from "./lane_id.ts";

localStorage.setItem(TWO_SCREENS, "1");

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
    localStorage.removeItem(TWO_SCREENS);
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

const aside = document.querySelector("aside")!;
const toggle = document.querySelector<HTMLButtonElement>("#toggle-log")!;
const rail = document.querySelector<HTMLButtonElement>("#rail")!;
const logs = Array.from(document.querySelectorAll("iframe"), frame => {
    const section = document.createElement("section");
    const head = document.createElement("h4");
    const title = document.createElement("span");
    const copy = document.createElement("button");
    const box = document.createElement("pre");
    copy.textContent = "복사";
    copy.onclick = async () => {
        try {
            const lines = [...box.children].map(row => row.getAttribute("data-original") ?? row.textContent);
            await navigator.clipboard.writeText(lines.join("\n"));
            copy.textContent = "복사됨";
        } catch {
            copy.textContent = "복사 실패";
        }
        setTimeout(() => copy.textContent = "복사", 1600);
    };
    head.append(title, copy);
    section.append(head, box);
    aside.append(section);
    const log = { frame, title, box, product: "", video_side: "", follow: true };
    box.onscroll = () => {
        if (!aside.hidden) log.follow = box.scrollHeight - box.scrollTop - box.clientHeight <= 2;
    };
    return log;
});

function display_logs(open: boolean): void {
    aside.hidden = !open;
    rail.hidden = open;
    toggle.textContent = open ? "로그 접기" : "로그 펼치기";
    toggle.setAttribute("aria-expanded", String(open));
    for (const log of logs) {
        if (open && log.follow) log.box.scrollTop = log.box.scrollHeight;
    }
}

display_logs(innerWidth >= 1180 && localStorage.getItem("logs-folded") !== "1");
toggle.onclick = rail.onclick = async () => {
    const open = Boolean(aside.hidden);
    display_logs(open);
    localStorage.setItem("logs-folded", open ? "0" : "1");
    if (open && innerWidth < 1180 && screen.availWidth >= 1200) {
        const win = await chrome.windows.getCurrent();
        if (win.type === "popup" && win.id !== undefined) {
            await chrome.windows.update(win.id, { width: 1200 }).catch(() => undefined);
        }
    }
};

window.addEventListener("message", event => {
    const log = logs.find(item => item.frame.contentWindow === event.source);
    if (!log || event.origin !== location.origin || event.data?.kind !== "lane-log") return;
    log.product = event.data.product;
    log.video_side = event.data.video_side;
    const same = logs.every(item => item.product === log.product);
    logs.forEach(item => {
        item.title.textContent = (same ? (item.video_side === "right" ? "오른쪽 " : "왼쪽 ") : "") + item.product + " 로그";
    });
    const box = log.box;
    if (!aside.hidden) log.follow = box.scrollHeight - box.scrollTop - box.clientHeight <= 2;
    box.replaceChildren(...event.data.lines.split("\n").map((line: string) => {
        const row = document.createElement("div");
        row.className = /멈춤|정지|중단|실패|오류/.test(line) ? "error"
            : /주의|경고|부족|못했|확인 필요/.test(line) ? "warn" : "";
        const match = /^(\d+시 \d+분 \d+초|\d+:\d+:\d+)  /.exec(line);
        if (match) {
            const time = document.createElement("time");
            time.textContent = match[1]!.replace(/시 |분 /g, ":").replace("초", "");
            row.append(time, "  ", line.slice(match[0].length));
        } else {
            row.textContent = line;
        }
        const original = row.lastChild;
        if (original && line.includes("클릭 ")) {
            row.dataset.original = row.textContent;
            original.textContent = original.textContent?.replace(
                /클릭 \d+회차 \([\d.]+, [\d.]+\)/g,
                click => click.replace(/\d+\.\d{2,}/g, value => Number(value).toFixed(1))
            ) ?? "";
        }
        return row;
    }));
    if (log.follow) box.scrollTop = box.scrollHeight;
});
