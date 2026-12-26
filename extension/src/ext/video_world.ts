import {
    choose_video,
    same_video_layout,
    video_candidates
} from "../core/video_selection.ts";
import type {
    VideoCandidate,
    VideoSide
} from "../core/video_selection.ts";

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
    configure: (
        revision: number,
        side: VideoSide,
        lock: boolean,
        expected: number
    ) => VideoTarget | null;
}

export interface VideoWorld {
    dudu_video_selector?: VideoSelector;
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
    initial_revision: number
): VideoSelector {
    let side = initial_side;
    let locked = false;
    let lost = false;
    let selected: HTMLVideoElement | null = null;
    let layout: Candidate[] = [];
    let identity = 0;

    // 연결 당시 다른 요소였던 영상으로 단일 화면을 대체하지 않는다.
    let known_videos = new WeakSet<HTMLVideoElement>();

    function select(video: HTMLVideoElement | null): void {
        if (video !== selected) {
            selected = video;
            identity++;
        }
    }

    function result(count: number): VideoTarget {
        return {
            video: lost ? null : selected,
            count,
            identity,
            lost
        };
    }

    function read(): VideoTarget {
        const candidates = collect_videos();
        const count = candidates.length;

        if (!locked) {
            select(choose_video(candidates, side)?.element ?? null);
            layout = candidates;
            return result(count);
        }

        if (lost) {
            return result(count);
        }

        if (layout.length >= 2) {
            // 한쪽이 사라져 남은 영상이 첫 번째가 되어도 바꾸지 않는다.
            if (!same_video_layout(layout, candidates)
                || !candidates.some((item) => item.element === selected)) {
                lost = true;
            }

            return result(count);
        }

        // 단일 화면 사용 중 두 번째 게임이 나타나면 다시 연결한다.
        if (count >= 2) {
            lost = true;
            return result(count);
        }

        const next = candidates[0]?.element;

        if (!next) {
            return {
                video: null,
                count,
                identity,
                lost: false
            };
        }

        if (next !== selected) {
            // 단일 스트리밍이 끊겼다가 새 요소로 재연결되는 경우만 허용한다.
            if (selected?.isConnected || known_videos.has(next)) {
                lost = true;
                return result(count);
            }

            select(next);
            known_videos.add(next);
        }

        layout = candidates;
        return result(count);
    }

    const selector: VideoSelector = {
        session,
        revision: initial_revision,
        read,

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

                locked = true;
            } else {
                locked = false;
                lost = false;
                side = next_side;
                layout = [];
            }

            selector.revision = revision;
            return read();
        }
    };

    return selector;
}
