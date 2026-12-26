import type { UserTemplateName } from "../core/eyes.ts";
import { IMAGE_STORAGE } from "./page_images.ts";
import type { StoredImage } from "./protocol.ts";
import {
    button,
    by_id,
    card,
    confirm_window,
    el,
    failed,
    hint,
    modal,
    notice,
    send
} from "./ui.ts";

export { IMAGE_STORAGE };

// 판독기에서 실제 지원하는 이름과 표시 이름을 전달받는다.
export interface ImageEntry {
    name: string;
    label: string;
}

// 폰 앱의 이미지 등록 상태와 같은 이름
export const IMAGE_ENTRIES: readonly (ImageEntry & { name: UserTemplateName })[] = [
    { name: "bookmark", label: "축순 기억 목록 첫 줄" },
    { name: "portal", label: "공간의 일그러짐" },
    { name: "opt_land", label: "대화: 버림받은 자들의 땅" },
    { name: "opt_abyss", label: "대화: 버림받은 자들의 땅:심연" },
    { name: "opt_step", label: "대화: 발을 내딛는다" },
    { name: "talk_inn", label: "말하는 두루마리 목록: 말하는 섬 여관" },
    { name: "innkeeper", label: "여관 주인 셀레나" },
    { name: "rent", label: "대화: 방을 대여한다" },
    { name: "enter_room", label: "대화: 방 또는 홀로 들어간다" },
    { name: "talk_tria", label: "말하는 두루마리 목록: 트리아 시장" },
    { name: "talk_town", label: "말하는 두루마리 목록: 오렌" }
];

type Images = Record<string, StoredImage>;

function valid_name(name: string): boolean {
    return /^[a-zA-Z0-9_-]{1,80}$/.test(name)
        && name !== "__proto__"
        && name !== "constructor"
        && name !== "prototype";
}

function valid_image(value: unknown): value is StoredImage {
    if (!value || typeof value !== "object") {
        return false;
    }

    const image = value as StoredImage;

    if (!Number.isSafeInteger(image.w)
        || !Number.isSafeInteger(image.h)
        || image.w < 1 || image.h < 1
        || image.w > 1440 || image.h > 1080
        || typeof image.pixels !== "string"
        || image.pixels.length > 2073604) {
        return false;
    }

    try {
        return atob(image.pixels).length === image.w * image.h;
    } catch {
        return false;
    }
}

async function read_images(): Promise<Images> {
    const stored = await chrome.storage.local.get(IMAGE_STORAGE);
    const raw: unknown = stored[IMAGE_STORAGE];
    const images: Images = Object.create(null);

    if (raw && typeof raw === "object" && !Array.isArray(raw)) {
        for (const [key, image] of Object.entries(raw)) {
            if (valid_name(key) && valid_image(image)) {
                images[key] = image;
            }
        }
    }

    return images;
}

export async function save_image(name: string, image: StoredImage): Promise<void> {
    if (!valid_name(name) || !valid_image(image)) {
        throw new Error("저장할 이미지 형식을 확인해 주세요.");
    }

    await navigator.locks.request("dudu-turn-images", async () => {
        const images = await read_images();

        images[name] = {
            w: image.w,
            h: image.h,
            pixels: image.pixels
        };

        await chrome.storage.local.set({ [IMAGE_STORAGE]: images });
    });
}

export async function remove_image(name: string): Promise<void> {
    if (!valid_name(name)) {
        throw new Error("이미지 이름을 확인해 주세요.");
    }

    await navigator.locks.request("dudu-turn-images", async () => {
        const images = await read_images();

        delete images[name];

        await chrome.storage.local.set({ [IMAGE_STORAGE]: images });
    });
}

function draw_image(canvas: HTMLCanvasElement, image: StoredImage): void {
    canvas.width = image.w;
    canvas.height = image.h;

    const context = canvas.getContext("2d");

    if (!context) {
        return;
    }

    const pixels = atob(image.pixels);
    const frame = context.createImageData(image.w, image.h);

    for (let index = 0; index < pixels.length; index++) {
        const value = pixels.charCodeAt(index);
        const offset = index * 4;

        frame.data[offset] = value;
        frame.data[offset + 1] = value;
        frame.data[offset + 2] = value;
        frame.data[offset + 3] = 255;
    }

    context.putImageData(frame, 0, 0);
}

function register_window(
    entry: ImageEntry,
    refresh: () => Promise<void>
): void {
    const popup = modal(`${entry.label} 등록`);
    const preview = el("canvas", "image-preview");
    const crop = el("canvas", "image-crop");
    const source = by_id<HTMLCanvasElement>("preview");
    const error = el("p", "field-error");

    let selected: StoredImage | null = null;
    let revision = 0;

    preview.width = source.width;
    preview.height = source.height;
    preview.getContext("2d")?.drawImage(source, 0, 0);
    crop.hidden = true;

    popup.body.append(
        hint("게임 화면에서 등록할 그림의 가운데를 눌러 주세요."),
        preview,
        crop,
        error
    );

    const save = popup.actions("취소", "저장", async () => {
        if (!selected) {
            return;
        }

        await save_image(entry.name, selected);
        await refresh();

        popup.close();
        notice("이미지를 저장했어요.");

        await send({ action: "images" });
    })!;

    save.disabled = true;

    preview.addEventListener("click", (event) => {
        const rect = preview.getBoundingClientRect();
        const x = (event.clientX - rect.left) / rect.width;
        const y = (event.clientY - rect.top) / rect.height;

        if (x < 0 || x >= 1 || y < 0 || y >= 1) {
            return;
        }

        const id = ++revision;

        selected = null;
        save.disabled = true;
        crop.hidden = true;
        error.textContent = "";

        void send({
            action: "crop_image",
            name: entry.name,
            ratio: { x, y }
        }).then((reply) => {
            if (id !== revision || !popup.dialog.open) {
                return;
            }

            if (!valid_image(reply.image)) {
                throw new Error("자른 이미지를 확인하지 못했어요.");
            }

            selected = reply.image;
            draw_image(crop, selected);
            crop.hidden = false;
            save.disabled = false;
        }).catch((reason: unknown) => {
            if (id === revision) {
                error.textContent = reason instanceof Error
                    ? reason.message : "아직 준비 중이에요";
            }
        });
    });
}

export function install_images(entries: readonly ImageEntry[]): void {
    const view = card(by_id("images"), "이미지 등록 상태", true);
    const list = el("div");

    view.body.append(
        hint("등록할 그림을 선택하고 게임 화면에서 가운데를 눌러 주세요."),
        list
    );

    async function refresh(): Promise<void> {
        const images = await read_images();
        const available = new Map(entries.map((item) => [item.name, item]));

        for (const name of Object.keys(images)) {
            if (!available.has(name)) {
                available.set(name, { name, label: name });
            }
        }

        list.replaceChildren();

        for (const entry of available.values()) {
            const line = el("div", "image-line");
            const info = el("div");
            const registered = Boolean(images[entry.name]);

            info.append(
                el("strong", "", entry.label),
                hint(registered ? "★ 등록한 이미지" : "기본 이미지")
            );

            const register = button("등록", () => register_window(entry, refresh));
            const reset = button("기본으로 되돌리기", () => {
                confirm_window(
                    "기본 이미지로 되돌리기",
                    `${entry.label}에 등록한 이미지를 지울까요?`,
                    "되돌리기",
                    async () => {
                        await remove_image(entry.name);
                        await refresh();
                        notice("기본 이미지로 되돌렸어요.");
                        void send({ action: "images" }).catch(failed);
                    },
                    true
                );
            });

            reset.disabled = !registered;
            line.dataset.image = entry.name;
            line.append(info, register, reset);
            list.append(line);
        }

        if (!available.size) {
            list.append(hint("PC 판독기의 이미지 목록 연결을 기다리고 있어요."));
        }
    }

    void refresh().catch(failed);
}
