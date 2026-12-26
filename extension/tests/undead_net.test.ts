import assert from "node:assert/strict";
import test from "node:test";

import {
    INPUT_COLS,
    INPUT_ROWS,
    OUTPUT_COLS,
    OUTPUT_ROWS,
    THRESHOLD,
    UNDEAD_LAYERS,
    conv,
    float16,
    model_bytes,
    output_size,
    preprocess,
    reference_net,
    softmax_1,
    spots,
    split_weights
} from "../src/core/undead_net.ts";

import type {
    ConvLayer,
    ConvShape,
    Tensor
} from "../src/core/undead_net.ts";

function close(actual: number, expected: number, tolerance = 0.000001): void {
    assert.ok(
        Math.abs(actual - expected) <= tolerance,
        `기댓값 ${expected}, 실제 ${actual}`
    );
}

test("float16의 부호, 정규수, 비정규수와 특수값", () => {
    assert.equal(float16(0x0000), 0);
    assert.ok(Object.is(float16(0x8000), -0));
    assert.equal(float16(0x3c00), 1);
    assert.equal(float16(0xbc00), -1);
    assert.equal(float16(0x3800), 0.5);
    assert.equal(float16(0xc000), -2);
    assert.equal(float16(0x7bff), 65504);
    assert.equal(float16(0x0400), 2 ** -14);
    assert.equal(float16(0x0001), 2 ** -24);
    assert.equal(float16(0x8001), -(2 ** -24));
    assert.equal(float16(0x03ff), 1023 * 2 ** -24);
    assert.equal(float16(0x7c00), Infinity);
    assert.equal(float16(0xfc00), -Infinity);
    assert.ok(Number.isNaN(float16(0x7e00)));
});

test("작은 모델을 층마다 가중치와 편향으로 나눈다", () => {
    const shapes: ConvShape[] = [
        {
            out_channels: 2,
            in_channels: 1,
            kh: 1,
            kw: 2,
            stride: 1,
            pad: 0,
            relu: true
        },
        {
            out_channels: 1,
            in_channels: 2,
            kh: 1,
            kw: 1,
            stride: 1,
            pad: 0,
            relu: false
        }
    ];

    const bits = [
        0x3c00, 0x4000, 0x4200, 0x4400,
        0xbc00, 0xc000,
        0x3800, 0xb800,
        0x0000
    ];

    const storage = new Uint8Array(bits.length * 2 + 6);
    const bytes = storage.subarray(3, storage.length - 3);
    const view = new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength);

    bits.forEach((value, i) => view.setUint16(i * 2, value, true));

    assert.equal(model_bytes(shapes), 18);

    const layers = split_weights(bytes, shapes);

    assert.equal(layers.length, 2);
    assert.deepEqual(Array.from(layers[0]!.weight), [1, 2, 3, 4]);
    assert.deepEqual(Array.from(layers[0]!.bias), [-1, -2]);
    assert.deepEqual(Array.from(layers[1]!.weight), [0.5, -0.5]);
    assert.deepEqual(Array.from(layers[1]!.bias), [0]);

    assert.throws(() => split_weights(bytes.subarray(1), shapes), RangeError);
    assert.throws(() => split_weights(storage, shapes), RangeError);

    view.setUint16(0, 0x7e00, true);
    assert.throws(() => split_weights(bytes, shapes), /가중치 값/);
});

test("실제 모델의 파일 크기와 아홉 층 출력 크기", () => {
    const expected = [
        [20, 424, 720],
        [32, 212, 360],
        [40, 212, 360],
        [64, 106, 180],
        [64, 106, 180],
        [96, 53, 90],
        [96, 53, 90],
        [96, 44, 83],
        [2, 44, 83]
    ];

    let rows = INPUT_ROWS;
    let cols = INPUT_COLS;
    let channels = 3;

    assert.equal(UNDEAD_LAYERS.length, expected.length);

    UNDEAD_LAYERS.forEach((layer, i) => {
        assert.equal(layer.in_channels, channels);
        assert.equal(layer.relu, i !== 8);

        rows = output_size(rows, layer.kh, layer.stride, layer.pad);
        cols = output_size(cols, layer.kw, layer.stride, layer.pad);
        channels = layer.out_channels;

        assert.deepEqual([channels, rows, cols], expected[i]);
    });

    assert.equal(rows, OUTPUT_ROWS);
    assert.equal(cols, OUTPUT_COLS);

    const values = (20 * 3 * 9 + 20)
        + (32 * 20 * 9 + 32)
        + (40 * 32 * 9 + 40)
        + (64 * 40 * 9 + 64)
        + (64 * 64 * 9 + 64)
        + (96 * 64 * 9 + 96)
        + (96 * 96 * 9 + 96)
        + (96 * 96 * 80 + 96)
        + (2 * 96 + 2);

    assert.equal(model_bytes(), values * 2);
    assert.throws(() => split_weights(new Uint8Array(values * 2 - 2)), RangeError);
    assert.throws(() => split_weights(new Uint8Array(values * 2 + 2)), RangeError);
});

test("RGB 화면 왼쪽 위를 자르고 2×2 평균을 BGR 순서로 정규화한다", () => {
    const width = 1442;
    const height = 850;
    const data = new Uint8Array(width * height * 3);

    function put(x: number, y: number, r: number, g: number, b: number): void {
        const i = (y * width + x) * 3;
        data[i] = r;
        data[i + 1] = g;
        data[i + 2] = b;
    }

    put(0, 0, 255, 0, 0);
    put(1, 0, 255, 1, 0);
    put(0, 1, 255, 2, 0);
    put(1, 1, 255, 3, 0);

    for (let y = 846; y < 848; y++) {
        for (let x = 1438; x < 1440; x++) {
            put(x, y, 10, 20, 30);
        }
    }

    put(1440, 847, 255, 255, 255);
    put(0, 848, 255, 255, 255);

    const input = preprocess({ width, height, channels: 3, data });
    const plane = INPUT_COLS * INPUT_ROWS;

    assert.equal(input.length, plane * 3);
    assert.equal(input[0], -1);
    close(input[plane]!, (2 - 127.5) / 127.5);
    assert.equal(input[plane * 2], 1);
    assert.equal(input[1], -1);

    close(input[plane - 1]!, (30 - 127.5) / 127.5);
    close(input[plane * 2 - 1]!, (20 - 127.5) / 127.5);
    close(input[plane * 3 - 1]!, (10 - 127.5) / 127.5);
});

test("RGBA 화면은 알파를 무시하고 작은 화면은 거절한다", () => {
    const width = 1440;
    const height = 848;
    const data = new Uint8ClampedArray(width * height * 4);

    for (let y = 0; y < 2; y++) {
        for (let x = 0; x < 2; x++) {
            const i = (y * width + x) * 4;
            data[i] = 0;
            data[i + 1] = 128;
            data[i + 2] = 255;
            data[i + 3] = x === 0 ? 0 : 255;
        }
    }

    const input = preprocess({ width, height, channels: 4, data });
    const plane = INPUT_COLS * INPUT_ROWS;

    assert.equal(input[0], 1);
    close(input[plane]!, 0.5 / 127.5);
    assert.equal(input[plane * 2], -1);

    assert.throws(() => preprocess({
        width: width - 1,
        height,
        channels: 4,
        data
    }), RangeError);

    assert.throws(() => preprocess({
        width,
        height: height - 1,
        channels: 4,
        data
    }), RangeError);

    assert.throws(() => preprocess({
        width,
        height,
        channels: 4,
        data: data.subarray(1)
    }), RangeError);
});

test("확률 기준과 자리 좌표, 가까운 자리 합치기", () => {
    const p = new Float32Array(OUTPUT_ROWS * OUTPUT_COLS);

    p[0] = 0.9;
    p[1] = 0.89;
    p[10] = 0.95;
    p[14] = 0.96;
    p[19] = 0.94;
    p[5 * OUTPUT_COLS + 14] = 0.93;
    p[6 * OUTPUT_COLS + 14] = 0.92;

    const result = spots(p);

    assert.deepEqual(result, [
        { x: 288, y: 80, prob: Math.fround(0.96) },
        { x: 368, y: 80, prob: Math.fround(0.94) },
        { x: 288, y: 176, prob: Math.fround(0.92) },
        { x: 64, y: 80, prob: THRESHOLD }
    ]);
});

test("확률이 같으면 앞선 칸을 먼저 고른다", () => {
    const p = new Float32Array(12);

    p[1] = 0.95;
    p[2] = 0.95;
    p[8] = 0.95;

    assert.deepEqual(spots(p, 12).map(({ x, y }) => [x, y]), [
        [80, 80],
        [192, 80]
    ]);
});

test("내 캐릭터는 가까운 자리 합치기를 마친 뒤 제외한다", () => {
    const p = new Float32Array(OUTPUT_ROWS * OUTPUT_COLS);

    // (720, 384)는 내 캐릭터이고 (784, 384)는 그 옆이다.
    p[19 * OUTPUT_COLS + 41] = 0.99;
    p[19 * OUTPUT_COLS + 45] = 0.98;

    assert.deepEqual(spots(p), []);

    p[19 * OUTPUT_COLS + 41] = 0;

    assert.deepEqual(spots(p), [
        { x: 784, y: 384, prob: Math.fround(0.98) }
    ]);
});

test("내 캐릭터 제외 범위의 세로 경계는 엄격하게 비교한다", () => {
    const p = new Float32Array(OUTPUT_ROWS * OUTPUT_COLS);

    // y가 320이면 내 캐릭터와 정확히 70 차이다.
    p[15 * OUTPUT_COLS + 41] = 0.97;

    assert.deepEqual(spots(p), [
        { x: 720, y: 320, prob: Math.fround(0.97) }
    ]);

    assert.deepEqual(spots(new Float32Array(0)), []);
    assert.throws(() => spots(p, 0), RangeError);
});

test("작은 합성곱은 커널을 뒤집지 않고 편향을 더한다", () => {
    const input: Tensor = {
        channels: 1,
        rows: 3,
        cols: 3,
        data: Float32Array.of(
            1, 2, 3,
            4, 5, 6,
            7, 8, 9
        )
    };

    const layer: ConvLayer = {
        out_channels: 1,
        in_channels: 1,
        kh: 2,
        kw: 2,
        stride: 1,
        pad: 0,
        relu: false,
        weight: Float32Array.of(1, 2, 3, 4),
        bias: Float32Array.of(-1)
    };

    const output = conv(input, layer);

    assert.equal(output.rows, 2);
    assert.equal(output.cols, 2);
    assert.deepEqual(Array.from(output.data), [36, 46, 66, 76]);
});

test("합성곱의 이동 간격, 가장자리 0 채우기와 ReLU", () => {
    const input: Tensor = {
        channels: 1,
        rows: 3,
        cols: 3,
        data: Float32Array.of(
            1, 2, 3,
            4, 5, 6,
            7, 8, 9
        )
    };

    const layer: ConvLayer = {
        out_channels: 1,
        in_channels: 1,
        kh: 3,
        kw: 3,
        stride: 2,
        pad: 1,
        relu: true,
        weight: new Float32Array(9).fill(1),
        bias: Float32Array.of(-15)
    };

    assert.deepEqual(Array.from(conv(input, layer).data), [0, 1, 9, 13]);

    const raw = conv(input, { ...layer, relu: false });
    assert.deepEqual(Array.from(raw.data), [-3, 1, 9, 13]);
});

test("입력과 출력 채널별 가중치 순서", () => {
    const input: Tensor = {
        channels: 2,
        rows: 1,
        cols: 2,
        data: Float32Array.of(1, 2, 10, 20)
    };

    const layer: ConvLayer = {
        out_channels: 2,
        in_channels: 2,
        kh: 1,
        kw: 1,
        stride: 1,
        pad: 0,
        relu: false,
        weight: Float32Array.of(1, 2, -1, 3),
        bias: Float32Array.of(1, -2)
    };

    const output = conv(input, layer);

    assert.deepEqual(Array.from(output.data), [22, 43, 27, 56]);

    const map = reference_net(input, [layer]);

    close(map.p[0]!, 1 / (1 + Math.exp(-5)));
    close(map.p[1]!, 1 / (1 + Math.exp(-13)));

    assert.throws(() => conv(input, {
        ...layer,
        weight: new Float32Array(3)
    }), RangeError);
});

test("큰 값에서도 두 번째 채널 확률을 계산한다", () => {
    const result = softmax_1({
        channels: 2,
        rows: 1,
        cols: 3,
        data: Float32Array.of(1000, -1000, 3, 1000, -999, 1)
    });

    close(result.p[0]!, 0.5);
    close(result.p[1]!, 1 / (1 + Math.exp(-1)));
    close(result.p[2]!, 1 / (1 + Math.exp(2)));
});
