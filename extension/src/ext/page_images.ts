import { is_user_template_name } from "../core/eyes.ts";
import type { UserTemplates } from "../core/eyes.ts";
import { valid_template } from "../core/user_templates.ts";
import type { Point } from "../core/ports.ts";
import { RemoteEyes } from "./remote_eyes.ts";
import type { PageCommand, StoredImage } from "./protocol.ts";

export const IMAGE_STORAGE = "turn_images";

// 저장소의 등록 그림에서 읽을 수 있는 것만 골라 화면 읽기에 넘긴다.
export function page_templates(raw: unknown): UserTemplates {
    const items: UserTemplates = {};

    if (!raw || typeof raw !== "object" || Array.isArray(raw)) {
        return items;
    }

    for (const [name, value] of Object.entries(raw)) {
        const image = value as Partial<StoredImage> | null;

        if (!is_user_template_name(name) || !image
            || typeof image.pixels !== "string") {
            continue;
        }

        try {
            const item = {
                w: image.w,
                h: image.h,
                v: Array.from(atob(image.pixels), (c) => c.charCodeAt(0))
            };

            if (valid_template(item)) {
                items[name] = item;
            }
        } catch {
            // 깨진 그림은 기본 그림을 쓴다.
        }
    }

    return items;
}

interface CropOptions {
    current(): boolean;
    post(message: PageCommand): void;
}

// 사냥하지 않을 때만 잠깐 화면 읽기를 켜서 그림 한 장을 자른다.
export class ImageCrop {
    private readonly options: CropOptions;
    private readonly eyes: RemoteEyes;
    private closed = false;

    constructor(options: CropOptions) {
        this.options = options;
        this.eyes = new RemoteEyes((message) => {
            if (this.closed || !options.current()) {
                throw new Error("원본 영상 연결이 끊어졌어요.");
            }

            options.post(message);
        });
    }

    receive(message: unknown): void {
        if (!this.closed && this.options.current()) {
            this.eyes.receive(message);
        }
    }

    async run(name: string, ratio: Point): Promise<StoredImage> {
        if (!is_user_template_name(name)) {
            throw new RangeError("등록할 수 없는 그림이에요.");
        }

        if (!(ratio.x >= 0 && ratio.x < 1 && ratio.y >= 0 && ratio.y < 1)) {
            throw new RangeError("게임 화면 안을 눌러 주세요.");
        }

        try {
            this.options.post({ action: "scene", enabled: true });

            if (!await this.eyes.next(0, 3000)) {
                throw new Error("게임 화면을 읽지 못했어요.");
            }

            const item = await this.eyes.crop_template(name, {
                x: ratio.x * 1440,
                y: ratio.y * 1080
            });

            if (!item) {
                throw new Error("화면 끝이라 자를 수 없어요. 조금 안쪽을 눌러 주세요.");
            }

            return {
                w: item.w,
                h: item.h,
                pixels: btoa(String.fromCharCode(...item.v))
            };
        } finally {
            this.stop();
        }
    }

    stop(): void {
        if (this.closed) {
            return;
        }

        this.closed = true;
        this.eyes.disconnect();

        try {
            this.options.post({ action: "scene", enabled: false });
        } catch {
            // 페이지가 이미 닫혔다.
        }
    }
}
