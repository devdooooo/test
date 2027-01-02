import {
    choose_video,
    video_candidates
} from "../core/video_selection.ts";
import type {
    VideoCandidate,
    VideoSide
} from "../core/video_selection.ts";
import type { LaneId } from "./lane_id.ts";

type Candidate = VideoCandidate<HTMLVideoElement>;

export interface VideoTarget {
    video: HTMLVideoElement | null;
    count: number;
    identity: number;
    lost: boolean;
}

export interface VideoSelector {
    session: number;
    revision: number;
    read: () => VideoTarget;
    // 입력을 연결해 이 번호만 쓰는 영상
    owned: () => HTMLVideoElement | null;
    configure: (
        revision: number,
        side: VideoSide,
        lock: boolean,
        expected: number
    ) => VideoTarget | null;
}

export interface VideoWorld {
    dudu_video_selectors?: Partial<Record<LaneId, VideoSelector>>;
}

function collect_videos(): Candidate[] {
    const items = Array.from(document.querySelectorAll("video"), (video) => {
        const rect = video.getBoundingClientRect();
        const style = getComputedStyle(video);

        let visible = video.isConnected
            && video.readyState >= 2
            && !video.ended
            && style.visibility === "visible"
            && style.display !== "none"
            && Number(style.opacity) > 0;

        // 부모가 투명하거나 숨겨진 영상도 제외한다.
        for (let parent = video.parentElement;
            visible && parent;
            parent = parent.parentElement) {
            const parent_style = getComputedStyle(parent);

            if (parent_style.display === "none"
                || Number(parent_style.opacity) === 0) {
                visible = false;
            }
        }

        return {
            element: video,
            x: rect.x,
            y: rect.y,
            width: rect.width,
            height: rect.height,
            source_width: video.videoWidth,
            source_height: video.videoHeight,
            visible
        };
    });

    return video_candidates(items, innerWidth, innerHeight);
}

export function create_video_selector(
    session: number,
    initial_side: VideoSide,
    initial_revision: number,
    lane: LaneId = 1,
    other_owned: () => HTMLVideoElement | null = () => null
): VideoSelector {
    let side = initial_side;
    let locked = false;
    let lost = false;
    let several = false;
    let selected: HTMLVideoElement | null = null;
    let identity = 0;

    // 연결 뒤 이미 있던 다른 영상으로 내 화면을 대체하지 않는다.
    let known_videos = new WeakSet<HTMLVideoElement>();

    function select(video: HTMLVideoElement | null): void {
        if (video !== selected) {
            selected = video;
            identity++;
        }
    }

    function result(
        count: number,
        video: HTMLVideoElement | null = selected
    ): VideoTarget {
        return { video: lost ? null : video, count, identity, lost };
    }

    function read(): VideoTarget {
        const candidates = collect_videos();
        const count = candidates.length;

        // 다른 번호가 입력에 쓰는 영상은 절대 고르지 않는다.
        const taken = other_owned();
        const free = candidates.filter((item) => item.element !== taken);

        if (!locked) {
            // 2번 화면은 게임이 둘일 때만 있다.
            select(lane === 2 && count < 2
                ? null : choose_video(free, side)?.element ?? null);
            return result(count);
        }

        if (lost) {
            return result(count);
        }

        several ||= count >= 2;

        // 위치가 바뀌거나 다른 게임이 켜지고 꺼져도 같은 영상이면 이어 간다.
        if (free.some((item) => item.element === selected)) {
            for (const item of candidates) {
                known_videos.add(item.element);
            }

            return result(count);
        }

        if (selected?.isConnected) {
            // 잠깐 가려지거나 쉬는 중이다. 오래 가면 영상 멈춤으로 정지한다.
            return result(count, null);
        }

        const next = free[0]?.element;

        // 게임이 둘이었으면 새 영상이 어느 게임인지 알 수 없다.
        if (several || free.length > 1 || (next && known_videos.has(next))) {
            lost = true;
            return result(count);
        }

        if (!next) {
            return result(count, null);
        }

        // 단일 스트리밍이 끊겼다가 새 요소로 재연결되는 경우만 허용한다.
        select(next);
        known_videos.add(next);
        return result(count);
    }

    const selector: VideoSelector = {
        session,
        revision: initial_revision,
        read,
        owned: () => locked && !lost ? selected : null,

        configure(revision, next_side, lock, expected) {
            if (!Number.isSafeInteger(revision)
                || revision < selector.revision) {
                return null;
            }

            if (revision === selector.revision) {
                if (side !== next_side || locked !== lock) {
                    return null;
                }

                return read();
            }

            if (lock) {
                if (locked || side !== next_side) {
                    return null;
                }

                const current = read();

                if (!current.video || current.identity !== expected) {
                    return null;
                }

                known_videos = new WeakSet(
                    Array.from(document.querySelectorAll("video"))
                );

                several = current.count >= 2;
                locked = true;
            } else {
                locked = false;
                lost = false;
                several = false;
                side = next_side;
            }

            selector.revision = revision;
            return read();
        }
    };

    return selector;
}
