import type { Raster } from "../core/pixels.ts";
import { valid_slot_icon } from "../core/slot_scan.ts";

const SIZE = 70;

export class SlotIconReader {
    private readonly source = document.createElement("canvas");
    private readonly output = document.createElement("canvas");
    private readonly source_context: CanvasRenderingContext2D;
    private readonly output_context: CanvasRenderingContext2D;

    constructor() {
        this.source.width = SIZE;
        this.source.height = SIZE;
        this.output.width = 56;
        this.output.height = 56;

        const source = this.source.getContext("2d", { alpha: false });
        const output = this.output.getContext("2d", { alpha: false });

        if (!source || !output) {
            throw new Error("단축키 그림을 준비하지 못했습니다.");
        }

        this.source_context = source;
        this.output_context = output;
    }

    read(image: Raster): string[] {
        if (image.width !== 1440 || image.height !== 1080
            || image.channels !== 4) {
            throw new Error("원본 영상 크기를 확인해 주세요.");
        }

        const icons: string[] = [];
        const pixels = this.source_context.createImageData(SIZE, SIZE);

        for (let i = 0; i < 8; i++) {
            // 칸 사이 테두리를 빼고 안쪽 그림만 자른다. 실제 게임 화면에서 잰 자리다.
            const x = 1130 + 75 * (i % 4);
            const y = 866 + 75 * Math.floor(i / 4);

            for (let row = 0; row < SIZE; row++) {
                const start = ((y + row) * image.width + x) * 4;

                pixels.data.set(
                    image.data.subarray(start, start + SIZE * 4),
                    row * SIZE * 4
                );
            }

            this.source_context.putImageData(pixels, 0, 0);

            let icon = "";

            for (const size of [56, 48, 40]) {
                if (this.output.width !== size) {
                    this.output.width = size;
                    this.output.height = size;
                }

                this.output_context.imageSmoothingEnabled = true;
                this.output_context.imageSmoothingQuality = "high";
                this.output_context.drawImage(
                    this.source,
                    0, 0, SIZE, SIZE,
                    0, 0, size, size
                );

                icon = this.output.toDataURL("image/png");

                if (valid_slot_icon(icon)) {
                    break;
                }
            }

            if (!valid_slot_icon(icon)) {
                throw new Error("단축키 그림 크기를 줄이지 못했습니다.");
            }

            icons.push(icon);
        }

        return icons;
    }

    close(): void {
        this.source.width = 1;
        this.source.height = 1;
        this.output.width = 1;
        this.output.height = 1;
    }
}
