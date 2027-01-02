import type { Product } from "../core/turn_settings.ts";

// 게임 화면 번호. 1번 화면은 예전 저장값을 그대로 쓴다.
export type LaneId = 1 | 2;

export function lane_key(key: string, lane: LaneId): string {
    return lane === 1 ? key : `${key}@2`;
}

// 조작 창 주소의 번호. 서비스 워커에서는 언제나 1이다.
export const page_lane: LaneId = typeof location !== "undefined"
    && new URLSearchParams(location.search).get("lane") === "2" ? 2 : 1;

// 사용자가 [한 화면으로 보기]를 눌렀다는 표시. 조작 창을 닫으면 사라진다.
export const ONE_SCREEN = "one-screen";

// 마지막에 두 화면 모양으로 썼다는 표시. 게임 화면을 받기 전에도 같은 모양으로 연다.
export const TWO_SCREENS = "two-screens";

// 프로그램마다 따로 두는 저장 이름. 턴사냥은 예전 이름을 그대로 쓴다.
export function product_key(key: string, product: Product, lane: LaneId): string {
    return lane_key(product === "ats" ? `ats_${key}` : key, lane);
}
