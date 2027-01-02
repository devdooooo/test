// 게임 화면 번호. 1번 화면은 예전 저장값을 그대로 쓴다.
export type LaneId = 1 | 2;

export function lane_key(key: string, lane: LaneId): string {
    return lane === 1 ? key : `${key}@2`;
}

// 조작 창 주소의 번호. 서비스 워커에서는 언제나 1이다.
export const page_lane: LaneId = typeof location !== "undefined"
    && new URLSearchParams(location.search).get("lane") === "2" ? 2 : 1;
