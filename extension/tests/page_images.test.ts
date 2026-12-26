import test from "node:test";
import assert from "node:assert/strict";
import { ImageCrop, page_templates } from "../src/ext/page_images.ts";

test("저장한 그림에서 등록할 수 있는 것만 화면 읽기에 넘긴다", () => {
    const pixels = btoa(String.fromCharCode(0, 128, 200, 255));

    assert.deepEqual(page_templates({
        bookmark: { w: 2, h: 2, pixels },
        portal: { w: 3, h: 2, pixels },
        rent: { w: 2, h: 2, pixels: "%%%" },
        shadow_hdr: { w: 2, h: 2, pixels }
    }), { bookmark: { w: 2, h: 2, v: [0, 128, 200, 255] } });

    for (const bad of [null, undefined, [], 1, { bookmark: null }]) {
        assert.deepEqual(page_templates(bad), {});
    }
});

test("그림 등록은 모르는 이름과 화면 밖을 거절하고 읽기를 끈다", async () => {
    const sent: unknown[] = [];
    const make = () => new ImageCrop({
        current: () => true,
        post: (message) => sent.push(message)
    });

    await assert.rejects(make().run("shadow_hdr", { x: 0.5, y: 0.5 }));
    await assert.rejects(make().run("bookmark", { x: 1, y: 0.5 }));
    assert.equal(sent.length, 0);
});
