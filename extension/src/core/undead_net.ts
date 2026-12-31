import { MIN_X, MIN_Y, OUTPUT_COLS, STEP } from "./undead_range.ts";
import type { Raster } from "./pixels.ts";

export interface ConvShape {
    out_channels: number;
    in_channels: number;
    kh: number;
    kw: number;
    stride: number;
    pad: number;
    relu: boolean;
}

export interface ConvLayer extends ConvShape {
    weight: Float32Array;
    bias: Float32Array;
}

export interface Tensor {
    channels: number;
    rows: number;
    cols: number;
    data: Float32Array;
}

export interface ProbabilityMap {
    rows: number;
    cols: number;
    p: Float32Array;
}

export interface Spot {
    x: number;
    y: number;
    prob: number;
}

export const INPUT_COLS = 720;
export const INPUT_ROWS = 424;
export { OUTPUT_COLS, OUTPUT_ROWS } from "./undead_range.ts";

// 폰의 0.9f와 같은 값으로 비교한다.
export const THRESHOLD = Math.fround(0.9);

function shape(
    out_channels: number,
    in_channels: number,
    kh: number,
    kw: number,
    stride: number,
    pad: number,
    relu = true
): ConvShape {
    return { out_channels, in_channels, kh, kw, stride, pad, relu };
}

export const UNDEAD_LAYERS: readonly ConvShape[] = [
    shape(20, 3, 3, 3, 1, 1),
    shape(32, 20, 3, 3, 2, 1),
    shape(40, 32, 3, 3, 1, 1),
    shape(64, 40, 3, 3, 2, 1),
    shape(64, 64, 3, 3, 1, 1),
    shape(96, 64, 3, 3, 2, 1),
    shape(96, 96, 3, 3, 1, 1),
    shape(96, 96, 10, 8, 1, 0),
    shape(2, 96, 1, 1, 1, 0, false)
];

export function weight_count(layer: ConvShape): number {
    return layer.out_channels * layer.in_channels * layer.kh * layer.kw;
}

export function model_bytes(
    shapes: readonly ConvShape[] = UNDEAD_LAYERS
): number {
    return shapes.reduce(
        (sum, layer) => sum + (weight_count(layer) + layer.out_channels) * 2,
        0
    );
}

export function output_size(
    size: number,
    kernel: number,
    stride: number,
    pad: number
): number {
    return Math.floor((size + pad * 2 - kernel) / stride) + 1;
}

// 부호 1비트, 지수 5비트, 가수 10비트를 푼다.
export function float16(bits: number): number {
    const sign = (bits & 0x8000) === 0 ? 1 : -1;
    const exponent = (bits >>> 10) & 31;
    const fraction = bits & 1023;

    if (exponent === 0) {
        return sign * fraction * 2 ** -24;
    }

    if (exponent === 31) {
        return fraction === 0 ? sign * Infinity : NaN;
    }

    return sign * (1024 + fraction) * 2 ** (exponent - 25);
}

// 각 층의 가중치는 출력, 입력, 높이, 너비 순서다.
export function split_weights(
    bytes: Uint8Array | ArrayBuffer,
    shapes: readonly ConvShape[] = UNDEAD_LAYERS
): ConvLayer[] {
    const expected = model_bytes(shapes);

    if (bytes.byteLength !== expected) {
        throw new RangeError(
            `가중치 파일 크기가 다릅니다. 필요 ${expected}바이트, 실제 ${bytes.byteLength}바이트`
        );
    }

    const view = bytes instanceof Uint8Array
        ? new DataView(bytes.buffer, bytes.byteOffset, bytes.byteLength)
        : new DataView(bytes);

    let offset = 0;

    function take(count: number): Float32Array {
        const values = new Float32Array(count);

        for (let i = 0; i < count; i++) {
            const value = float16(view.getUint16(offset, true));

            if (!Number.isFinite(value)) {
                throw new Error(`가중치 값이 잘못되었습니다. 위치 ${offset}`);
            }

            values[i] = value;
            offset += 2;
        }

        return values;
    }

    return shapes.map((layer) => ({
        ...layer,
        weight: take(weight_count(layer)),
        bias: take(layer.out_channels)
    }));
}

// 게임 화면 왼쪽 위 1440×848을 절반으로 줄인다.
// 8비트 그림을 줄인 뒤 정규화하므로 평균을 먼저 반올림한다.
// 결과는 B, G, R 순서의 채널별 연속 배열이다.
export function preprocess(image: Raster): Float32Array {
    const { width, height, channels, data } = image;

    if (!Number.isSafeInteger(width) || !Number.isSafeInteger(height)
        || width < INPUT_COLS * 2 || height < INPUT_ROWS * 2
        || (channels !== 3 && channels !== 4)
        || data.length < width * height * channels) {
        throw new RangeError("게임 화면 1440×848을 읽을 수 없습니다.");
    }

    const plane = INPUT_ROWS * INPUT_COLS;
    const result = new Float32Array(plane * 3);
    const row_step = width * channels;

    for (let y = 0; y < INPUT_ROWS; y++) {
        let source = y * 2 * row_step;
        let target = y * INPUT_COLS;

        for (let x = 0; x < INPUT_COLS; x++) {
            for (let c = 0; c < 3; c++) {
                const i = source + 2 - c;
                const sum = data[i]!
                    + data[i + channels]!
                    + data[i + row_step]!
                    + data[i + row_step + channels]!;

                const value = (sum + 2) >> 2;
                result[c * plane + target] = (value - 127.5) / 127.5;
            }

            source += channels * 2;
            target++;
        }
    }

    return result;
}

// 작은 모델과 계산 결과 대조용이다. 실제 사냥에서는 GPU를 쓴다.
export function conv(input: Tensor, layer: ConvLayer): Tensor {
    const {
        in_channels, out_channels, kh, kw, stride, pad,
        weight, bias, relu
    } = layer;

    const rows = output_size(input.rows, kh, stride, pad);
    const cols = output_size(input.cols, kw, stride, pad);

    if (![input.rows, input.cols, in_channels, out_channels, kh, kw, stride]
        .every((v) => Number.isSafeInteger(v) && v > 0)
        || !Number.isSafeInteger(pad) || pad < 0
        || input.channels !== in_channels
        || input.data.length !== input.channels * input.rows * input.cols
        || weight.length !== weight_count(layer)
        || bias.length !== out_channels
        || rows <= 0 || cols <= 0) {
        throw new RangeError("합성곱 입력이나 가중치 크기가 다릅니다.");
    }

    const data = new Float32Array(out_channels * rows * cols);
    const plane = input.rows * input.cols;

    for (let oc = 0; oc < out_channels; oc++) {
        for (let y = 0; y < rows; y++) {
            const top = y * stride - pad;

            for (let x = 0; x < cols; x++) {
                const left = x * stride - pad;
                let sum = bias[oc]!;

                for (let ic = 0; ic < in_channels; ic++) {
                    const base = (oc * in_channels + ic) * kh * kw;

                    for (let ky = 0; ky < kh; ky++) {
                        const iy = top + ky;

                        if (iy < 0 || iy >= input.rows) {
                            continue;
                        }

                        const row = ic * plane + iy * input.cols;

                        for (let kx = 0; kx < kw; kx++) {
                            const ix = left + kx;

                            if (ix < 0 || ix >= input.cols) {
                                continue;
                            }

                            sum += input.data[row + ix]!
                                * weight[base + ky * kw + kx]!;
                        }
                    }
                }

                data[(oc * rows + y) * cols + x] = relu
                    ? Math.max(0, sum)
                    : sum;
            }
        }
    }

    return { channels: out_channels, rows, cols, data };
}

// 두 채널의 소프트맥스 중 두 번째 채널만 구한다.
export function softmax_1(input: Tensor): ProbabilityMap {
    const { rows, cols, data } = input;
    const count = rows * cols;

    if (input.channels !== 2 || data.length !== count * 2 || count <= 0) {
        throw new RangeError("확률 계산에는 두 채널이 필요합니다.");
    }

    const p = new Float32Array(count);

    for (let i = 0; i < count; i++) {
        const a = data[i]!;
        const b = data[count + i]!;
        const largest = Math.max(a, b);
        const first = Math.exp(a - largest);
        const second = Math.exp(b - largest);
        p[i] = second / (first + second);
    }

    return { rows, cols, p };
}

export function reference_net(
    input: Tensor,
    layers: readonly ConvLayer[]
): ProbabilityMap {
    let current = input;

    for (const layer of layers) {
        current = conv(current, layer);
    }

    return softmax_1(current);
}

// 폰과 같은 순서로 가까운 자리를 합친 다음 내 캐릭터를 뺀다.
export function spots(
    p: Float32Array,
    cols = OUTPUT_COLS
): Spot[] {
    if (!Number.isSafeInteger(cols) || cols <= 0 || p.length % cols !== 0) {
        throw new RangeError("확률 지도 너비가 잘못되었습니다.");
    }

    const indices: number[] = [];

    for (let i = 0; i < p.length; i++) {
        if (p[i]! >= THRESHOLD) {
            indices.push(i);
        }
    }

    indices.sort((a, b) => p[b]! - p[a]! || a - b);

    const found: Spot[] = [];

    for (const i of indices) {
        const x = (i % cols) * STEP + MIN_X;
        const y = Math.floor(i / cols) * STEP + MIN_Y;

        if (!found.some((spot) =>
            Math.abs(spot.x - x) < 70 && Math.abs(spot.y - y) < 90
        )) {
            found.push({ x, y, prob: p[i]! });
        }
    }

    return found.filter((spot) =>
        !(Math.abs(spot.x - 720) < 50 && Math.abs(spot.y - 390) < 70)
    );
}
