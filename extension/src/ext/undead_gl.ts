import type { Raster } from "../core/pixels.ts";
import {
    INPUT_COLS,
    INPUT_ROWS,
    OUTPUT_COLS,
    OUTPUT_ROWS,
    output_size,
    preprocess,
    split_weights
} from "../core/undead_net.ts";
import type {
    ConvLayer,
    ProbabilityMap
} from "../core/undead_net.ts";

interface Surface {
    texture: WebGLTexture;
    framebuffer: WebGLFramebuffer;
    width: number;
    height: number;
}

interface Pass {
    program: WebGLProgram;
    weight: WebGLTexture;
    output: Surface;
}

const VERTEX = `#version 300 es
precision highp float;

void main() {
    vec2 p = vec2(
        float((gl_VertexID << 1) & 2),
        float(gl_VertexID & 2)
    );

    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
}
`;

// 채널 네 개를 한 화소에 넣고 채널 묶음을 세로로 쌓는다.
// 가중치 그림은 출력 채널마다 한 줄이다.
// 한 줄의 마지막 화소에는 편향을 넣는다.
function pack_weights(layer: ConvLayer): {
    width: number;
    height: number;
    data: Float32Array;
} {
    const { in_channels, out_channels, kh, kw, weight, bias } = layer;
    const groups = Math.ceil(in_channels / 4);
    const width = groups * kh * kw + 1;
    const height = Math.ceil(out_channels / 4) * 4;
    const data = new Float32Array(width * height * 4);

    for (let oc = 0; oc < out_channels; oc++) {
        for (let ic = 0; ic < in_channels; ic++) {
            const group = Math.floor(ic / 4);
            const lane = ic % 4;

            for (let ky = 0; ky < kh; ky++) {
                for (let kx = 0; kx < kw; kx++) {
                    const source = ((oc * in_channels + ic) * kh + ky) * kw + kx;
                    const column = (group * kh + ky) * kw + kx;
                    data[(oc * width + column) * 4 + lane] = weight[source]!;
                }
            }
        }

        data[(oc * width + width - 1) * 4] = bias[oc]!;
    }

    return { width, height, data };
}

// 반복 횟수를 실행 중에 전달해 큰 커널도 같은 길이의 셰이더로 처리한다.
function fragment_source(last: boolean): string {
    const finish = last
        ? `
    float largest = max(sum.x, sum.y);
    vec2 e = exp(sum.xy - vec2(largest));
    float probability = e.y / (e.x + e.y);

    // 마지막 결과는 16비트 확률로 나눠 저장한다.
    // 부동소수점 화면을 직접 읽지 못하는 기기에서도 같은 방법으로 읽는다.
    float value = floor(clamp(probability, 0.0, 1.0) * 65535.0 + 0.5);
    float upper = floor(value / 256.0);
    float lower = value - upper * 256.0;
    result = vec4(upper / 255.0, lower / 255.0, 0.0, 1.0);
`
        : `
    result = max(sum, vec4(0.0));
`;

    return `#version 300 es
precision highp float;
precision highp int;
precision highp sampler2D;

uniform sampler2D u_input;
uniform sampler2D u_weight;
uniform ivec2 u_size;
uniform ivec2 u_kernel;
uniform int u_groups;
uniform int u_stride;
uniform int u_pad;
uniform int u_rows;

out vec4 result;

void main() {
    ivec2 pixel = ivec2(gl_FragCoord.xy);
    int group = pixel.y / u_rows;
    int oc = group * 4;
    int y = pixel.y - group * u_rows;
    ivec2 origin = ivec2(pixel.x, y) * u_stride - ivec2(u_pad);

    int bias = u_groups * u_kernel.x * u_kernel.y;

    vec4 sum = vec4(
        texelFetch(u_weight, ivec2(bias, oc), 0).r,
        texelFetch(u_weight, ivec2(bias, oc + 1), 0).r,
        texelFetch(u_weight, ivec2(bias, oc + 2), 0).r,
        texelFetch(u_weight, ivec2(bias, oc + 3), 0).r
    );

    for (int g = 0; g < u_groups; g++) {
        for (int ky = 0; ky < u_kernel.y; ky++) {
            int iy = origin.y + ky;

            if (iy < 0 || iy >= u_size.y) {
                continue;
            }

            int row = iy + g * u_size.y;
            int base = (g * u_kernel.y + ky) * u_kernel.x;

            for (int kx = 0; kx < u_kernel.x; kx++) {
                int ix = origin.x + kx;

                if (ix < 0 || ix >= u_size.x) {
                    continue;
                }

                vec4 v = texelFetch(u_input, ivec2(ix, row), 0);
                int k = base + kx;

                sum.x += dot(v, texelFetch(u_weight, ivec2(k, oc), 0));
                sum.y += dot(v, texelFetch(u_weight, ivec2(k, oc + 1), 0));
                sum.z += dot(v, texelFetch(u_weight, ivec2(k, oc + 2), 0));
                sum.w += dot(v, texelFetch(u_weight, ivec2(k, oc + 3), 0));
            }
        }
    }
${finish}
}
`;
}

function compile_shader(
    gl: WebGL2RenderingContext,
    type: number,
    source: string
): WebGLShader {
    const shader = gl.createShader(type);

    if (!shader) {
        throw new Error("계산 셰이더를 만들 수 없습니다.");
    }

    gl.shaderSource(shader, source);
    gl.compileShader(shader);

    if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS)) {
        const reason = gl.getShaderInfoLog(shader);
        gl.deleteShader(shader);
        throw new Error(`계산 셰이더 컴파일 실패 ${reason ?? ""}`);
    }

    return shader;
}

function make_program(
    gl: WebGL2RenderingContext,
    last: boolean
): WebGLProgram {
    const program = gl.createProgram();

    if (!program) {
        throw new Error("계산 프로그램을 만들 수 없습니다.");
    }

    const shaders: WebGLShader[] = [];

    try {
        shaders.push(compile_shader(gl, gl.VERTEX_SHADER, VERTEX));
        shaders.push(compile_shader(gl, gl.FRAGMENT_SHADER, fragment_source(last)));

        for (const shader of shaders) {
            gl.attachShader(program, shader);
        }

        gl.linkProgram(program);

        if (!gl.getProgramParameter(program, gl.LINK_STATUS)) {
            throw new Error(
                `계산 프로그램 연결 실패 ${gl.getProgramInfoLog(program) ?? ""}`
            );
        }

        return program;
    } catch (error) {
        gl.deleteProgram(program);
        throw error;
    } finally {
        for (const shader of shaders) {
            gl.deleteShader(shader);
        }
    }
}

export class UndeadGl {
    private readonly gl: WebGL2RenderingContext;
    private readonly textures: WebGLTexture[] = [];
    private readonly framebuffers: WebGLFramebuffer[] = [];
    private readonly programs: WebGLProgram[] = [];
    private readonly passes: Pass[] = [];
    private readonly packed = new Float32Array(INPUT_COLS * INPUT_ROWS * 4);
    private readonly pixels = new Uint8Array(OUTPUT_COLS * OUTPUT_ROWS * 4);

    private input: WebGLTexture | null = null;
    private busy = false;
    private disposed = false;
    private readonly format: number;

    private constructor(gl: WebGL2RenderingContext, format: number) {
        this.gl = gl;
        this.format = format;
    }

    // 파일 크기나 가중치 오류는 호출자가 확인할 수 있도록 그대로 알린다.
    // GPU를 쓸 수 없을 때는 null로 그림 비교 전환을 알린다.
    static create(bytes: Uint8Array | ArrayBuffer): UndeadGl | null {
        const layers = split_weights(bytes);

        if (typeof OffscreenCanvas === "undefined") {
            return null;
        }

        let gl: WebGL2RenderingContext | null = null;

        try {
            const canvas = new OffscreenCanvas(1, 1);

            gl = canvas.getContext("webgl2", {
                alpha: false,
                antialias: false,
                depth: false,
                stencil: false,
                preserveDrawingBuffer: false
            });

            if (!gl || gl.isContextLost()) {
                return null;
            }

            const full = gl.getExtension("EXT_color_buffer_float");
            const half = gl.getExtension("EXT_color_buffer_half_float");

            if (!full && !half) {
                gl.getExtension("WEBGL_lose_context")?.loseContext();
                return null;
            }

            const formats = full
                ? [gl.RGBA32F, gl.RGBA16F]
                : [gl.RGBA16F];

            for (const format of formats) {
                const net = new UndeadGl(gl, format);

                try {
                    net._prepare(layers);
                    return net;
                } catch {
                    net._release();

                    if (gl.isContextLost()) {
                        return null;
                    }

                    // 첫 형식을 만들지 못했을 때 남은 오류를 비운다.
                    for (let i = 0; i < 16; i++) {
                        if (gl.getError() === gl.NO_ERROR) {
                            break;
                        }
                    }
                }
            }
        } catch {
            return null;
        }

        gl?.getExtension("WEBGL_lose_context")?.loseContext();
        return null;
    }

    get precision(): "float32" | "float16" {
        return this.format === this.gl.RGBA32F ? "float32" : "float16";
    }

    private _texture(
        width: number,
        height: number,
        format: number,
        data: Float32Array | null = null
    ): WebGLTexture {
        const gl = this.gl;
        const texture = gl.createTexture();

        if (!texture) {
            throw new Error("계산용 텍스처를 만들 수 없습니다.");
        }

        this.textures.push(texture);

        gl.bindTexture(gl.TEXTURE_2D, texture);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.NEAREST);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.NEAREST);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE);
        gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);

        gl.texStorage2D(gl.TEXTURE_2D, 1, format, width, height);

        if (data) {
            gl.texSubImage2D(
                gl.TEXTURE_2D, 0, 0, 0, width, height,
                gl.RGBA, gl.FLOAT, data
            );
        }

        if (gl.getError() !== gl.NO_ERROR) {
            throw new Error("계산용 텍스처를 준비하지 못했습니다.");
        }

        return texture;
    }

    private _surface(
        width: number,
        height: number,
        format: number
    ): Surface {
        const gl = this.gl;
        const texture = this._texture(width, height, format);
        const framebuffer = gl.createFramebuffer();

        if (!framebuffer) {
            throw new Error("계산 결과 화면을 만들 수 없습니다.");
        }

        this.framebuffers.push(framebuffer);

        gl.bindFramebuffer(gl.FRAMEBUFFER, framebuffer);
        gl.framebufferTexture2D(
            gl.FRAMEBUFFER,
            gl.COLOR_ATTACHMENT0,
            gl.TEXTURE_2D,
            texture,
            0
        );

        if (gl.checkFramebufferStatus(gl.FRAMEBUFFER) !== gl.FRAMEBUFFER_COMPLETE) {
            throw new Error("이 기기에서 계산 결과 형식을 지원하지 않습니다.");
        }

        return { texture, framebuffer, width, height };
    }

    private _prepare(layers: readonly ConvLayer[]): void {
        const gl = this.gl;

        gl.disable(gl.BLEND);
        gl.disable(gl.DITHER);
        gl.disable(gl.DEPTH_TEST);
        gl.disable(gl.SCISSOR_TEST);
        gl.disable(gl.CULL_FACE);

        const max_texture = gl.getParameter(gl.MAX_TEXTURE_SIZE) as number;
        const viewport = gl.getParameter(gl.MAX_VIEWPORT_DIMS) as Int32Array;

        if (max_texture < 2120 || viewport[0]! < INPUT_COLS
            || viewport[1]! < 2120) {
            throw new Error("계산용 그림을 담을 수 없습니다.");
        }

        this.input = this._texture(INPUT_COLS, INPUT_ROWS, gl.RGBA32F);

        const hidden = make_program(gl, false);
        this.programs.push(hidden);

        const final = make_program(gl, true);
        this.programs.push(final);

        let cols = INPUT_COLS;
        let rows = INPUT_ROWS;
        let channels = 3;

        for (let i = 0; i < layers.length; i++) {
            const layer = layers[i]!;
            const last = i === layers.length - 1;

            if (layer.in_channels !== channels || layer.relu === last) {
                throw new Error("모델의 층 연결이 잘못되었습니다.");
            }

            const weights = pack_weights(layer);
            const weight = this._texture(
                weights.width,
                weights.height,
                gl.RGBA32F,
                weights.data
            );

            const out_cols = output_size(cols, layer.kw, layer.stride, layer.pad);
            const out_rows = output_size(rows, layer.kh, layer.stride, layer.pad);

            const output = this._surface(
                out_cols,
                out_rows * Math.ceil(layer.out_channels / 4),
                last ? gl.RGBA8 : this.format
            );

            this.passes.push({
                program: last ? final : hidden,
                weight,
                output
            });

            cols = out_cols;
            rows = out_rows;
            channels = layer.out_channels;
        }

        if (cols !== OUTPUT_COLS || rows !== OUTPUT_ROWS || channels !== 2) {
            throw new Error("모델 출력 크기가 다릅니다.");
        }

        gl.bindFramebuffer(gl.FRAMEBUFFER, null);
        gl.bindTexture(gl.TEXTURE_2D, null);

        if (gl.isContextLost() || gl.getError() !== gl.NO_ERROR) {
            throw new Error("GPU 계산 준비에 실패했습니다.");
        }
    }

    private _upload(input: Float32Array): void {
        const gl = this.gl;
        const plane = INPUT_COLS * INPUT_ROWS;

        for (let i = 0; i < plane; i++) {
            const j = i * 4;
            this.packed[j] = input[i]!;
            this.packed[j + 1] = input[plane + i]!;
            this.packed[j + 2] = input[plane * 2 + i]!;
            this.packed[j + 3] = 0;
        }

        gl.activeTexture(gl.TEXTURE0);
        gl.bindTexture(gl.TEXTURE_2D, this.input);
        gl.texSubImage2D(
            gl.TEXTURE_2D, 0, 0, 0, INPUT_COLS, INPUT_ROWS,
            gl.RGBA, gl.FLOAT, this.packed
        );
    }

    private _draw(
        pass: Pass,
        layer: ConvLayer,
        input: WebGLTexture,
        cols: number,
        rows: number
    ): void {
        const gl = this.gl;
        const { program, weight, output } = pass;

        gl.useProgram(program);
        gl.bindFramebuffer(gl.FRAMEBUFFER, output.framebuffer);
        gl.viewport(0, 0, output.width, output.height);

        gl.activeTexture(gl.TEXTURE0);
        gl.bindTexture(gl.TEXTURE_2D, input);

        gl.activeTexture(gl.TEXTURE1);
        gl.bindTexture(gl.TEXTURE_2D, weight);

        gl.uniform1i(gl.getUniformLocation(program, "u_input"), 0);
        gl.uniform1i(gl.getUniformLocation(program, "u_weight"), 1);
        gl.uniform2i(gl.getUniformLocation(program, "u_size"), cols, rows);
        gl.uniform2i(
            gl.getUniformLocation(program, "u_kernel"),
            layer.kw,
            layer.kh
        );
        gl.uniform1i(
            gl.getUniformLocation(program, "u_groups"),
            Math.ceil(layer.in_channels / 4)
        );
        gl.uniform1i(gl.getUniformLocation(program, "u_stride"), layer.stride);
        gl.uniform1i(gl.getUniformLocation(program, "u_pad"), layer.pad);
        gl.uniform1i(
            gl.getUniformLocation(program, "u_rows"),
            output.height / Math.ceil(layer.out_channels / 4)
        );

        gl.drawArrays(gl.TRIANGLES, 0, 3);
    }

    // GPU가 끝날 때까지 자바스크립트 실행을 막지 않는다.
    private async _wait(): Promise<boolean> {
        const gl = this.gl;
        const sync = gl.fenceSync(gl.SYNC_GPU_COMMANDS_COMPLETE, 0);

        if (!sync) {
            return false;
        }

        gl.flush();

        const deadline = performance.now() + 30000;

        try {
            while (!this.disposed && !gl.isContextLost()) {
                const state = gl.clientWaitSync(sync, 0, 0);

                if (state === gl.ALREADY_SIGNALED
                    || state === gl.CONDITION_SATISFIED) {
                    return true;
                }

                if (state === gl.WAIT_FAILED || performance.now() >= deadline) {
                    return false;
                }

                await new Promise<void>((done) => setTimeout(done, 1));
            }

            return false;
        } finally {
            gl.deleteSync(sync);
        }
    }

    async run(image: Raster): Promise<ProbabilityMap | null> {
        if (this.disposed || this.busy || this.gl.isContextLost()) {
            return null;
        }

        return this.run_input(preprocess(image));
    }

    async run_input(input: Float32Array): Promise<ProbabilityMap | null> {
        const gl = this.gl;

        if (this.disposed || this.busy || gl.isContextLost() || !this.input) {
            return null;
        }

        if (input.length !== INPUT_COLS * INPUT_ROWS * 3) {
            throw new RangeError("모델 입력 크기가 다릅니다.");
        }

        this.busy = true;

        try {
            this._upload(input);

            let source = this.input;
            let cols = INPUT_COLS;
            let rows = INPUT_ROWS;

            for (let i = 0; i < this.passes.length; i++) {
                const pass = this.passes[i]!;
                const layer = UNDEAD_GL_SHAPES[i]!;

                this._draw(pass, layer, source, cols, rows);

                source = pass.output.texture;
                cols = pass.output.width;
                rows = pass.output.height / Math.ceil(layer.out_channels / 4);
            }

            if (!await this._wait() || this.disposed || gl.isContextLost()) {
                this.dispose();
                return null;
            }

            gl.readPixels(
                0, 0, OUTPUT_COLS, OUTPUT_ROWS,
                gl.RGBA, gl.UNSIGNED_BYTE, this.pixels
            );

            if (gl.isContextLost() || gl.getError() !== gl.NO_ERROR) {
                this.dispose();
                return null;
            }

            const p = new Float32Array(OUTPUT_ROWS * OUTPUT_COLS);

            for (let i = 0; i < p.length; i++) {
                p[i] = (this.pixels[i * 4]! * 256 + this.pixels[i * 4 + 1]!)
                    / 65535;
            }

            return { rows: OUTPUT_ROWS, cols: OUTPUT_COLS, p };
        } catch {
            this.dispose();
            return null;
        } finally {
            this.busy = false;
        }
    }

    private _release(): void {
        const gl = this.gl;

        gl.useProgram(null);
        gl.bindFramebuffer(gl.FRAMEBUFFER, null);

        for (const framebuffer of this.framebuffers) {
            gl.deleteFramebuffer(framebuffer);
        }

        for (const texture of this.textures) {
            gl.deleteTexture(texture);
        }

        for (const program of this.programs) {
            gl.deleteProgram(program);
        }

        this.framebuffers.length = 0;
        this.textures.length = 0;
        this.programs.length = 0;
        this.passes.length = 0;
        this.input = null;
    }

    dispose(): void {
        if (this.disposed) {
            return;
        }

        this.disposed = true;
        this._release();

        if (!this.gl.isContextLost()) {
            this.gl.getExtension("WEBGL_lose_context")?.loseContext();
        }
    }
}

// 실행 중에는 가중치 원본 배열을 보관하지 않고 층 모양만 참조한다.
import { UNDEAD_LAYERS } from "../core/undead_net.ts";

const UNDEAD_GL_SHAPES: readonly ConvLayer[] = UNDEAD_LAYERS.map((layer) => ({
    ...layer,
    weight: new Float32Array(0),
    bias: new Float32Array(0)
}));
