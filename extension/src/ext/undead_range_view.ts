import {
    CHARACTER_HEIGHT, MAX_X, MAX_Y, ME_X, ME_Y, MIN_X, MIN_Y, RANGE
} from "../core/undead_range.ts";

export const EXAMPLES = [
    { x: 448, y: 304 },
    { x: 1056, y: 592 },
    { x: 1312, y: 208 }
];

function monster(x: number, y: number, first: boolean): string {
    const inside = Math.hypot(x - ME_X, y - ME_Y) <= RANGE;
    return `<g transform="translate(${x} ${y})" opacity="${inside ? 1 : 0.38}">
        <path fill="var(--sub)" d="M-49 38V0Q-49-55 0-55T49 0V38L25 26 0 45-25 26Z"/>
        <path stroke="white" stroke-width="13" d="M-26-16l18 9m16 0 18-9"/>
        ${first ? `<path fill="none" stroke="var(--accent)" stroke-width="10"
            d="M-74-34v-40h40m68 0h40v40m0 68v40h-40m-68 0h-40v-40"/>
        <text y="164">먼저</text>` : ""}
    </g>`;
}

export function undead_range_view(): HTMLElement {
    const figure = document.createElement("figure");
    figure.className = "undead-range";
    figure.hidden = true;
    figure.innerHTML = `
        <svg viewBox="0 0 1440 1080" role="img"
            aria-label="턴 언데드 사정거리 안의 두 마리 중 왼쪽의 가까운 몬스터를 먼저 선택해요."
            fill="var(--dark)" text-anchor="middle" font-size="76" font-weight="700">
            <rect width="1440" height="1080" rx="56" fill="var(--field)"/>
            <path fill="var(--line)" d="M0 848H1440V1024Q1440 1080 1384 1080H56Q0 1080 0 1024Z"/>
            <defs>
                <clipPath id="undead-centers">
                    <rect x="${MIN_X}" y="${MIN_Y}" width="${MAX_X - MIN_X}" height="${MAX_Y - MIN_Y}"/>
                </clipPath>
            </defs>
            <g clip-path="url(#undead-centers)" stroke="var(--accent)" stroke-width="9">
                <circle cx="${ME_X}" cy="${ME_Y}" r="${RANGE}" fill="var(--accent)" fill-opacity=".13"/>
                ${[MIN_Y, MAX_Y].map(y => {
                    const dx = Math.sqrt(RANGE ** 2 - (y - ME_Y) ** 2);
                    return `<path d="M${ME_X - dx} ${y}h${2 * dx}"/>`;
                }).join("")}
            </g>
            <g transform="translate(${ME_X} ${ME_Y})">
                <g transform="scale(${CHARACTER_HEIGHT / 100})" fill="var(--accent)">
                    <circle cy="-30" r="20"/>
                    <path d="M-36 24Q-36-6 0-6T36 24H20V50H6V26H-6V50H-20V24Z"/>
                </g>
                <text y="144">나</text>
            </g>
            ${EXAMPLES.map(({ x, y }, i) => monster(x, y, i === 0)).join("")}
        </svg>
        <figcaption>초록 칸 안에서 가까운 몬스터부터 써요.<br>사정거리는 내 캐릭터 키의 5배예요.</figcaption>`;
    return figure;
}
