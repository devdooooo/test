import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import { once } from "node:events";
import {
    access,
    mkdtemp,
    readFile,
    rm
} from "node:fs/promises";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import { setTimeout as delay } from "node:timers/promises";
import { build } from "esbuild";

import { silence } from "./silent.mjs";

// 기존 빌드 도구와 Node 내장 기능만 사용한다.
// 실제 모델과 기준 파일이 있는 환경에서 실행해야 한다.
// 작성 단계에서는 브라우저 실행과 수치 대조를 하지 않았다.

const ROOT = fileURLToPath(new URL("../", import.meta.url));
const BROWSER = process.env.E2E_BROWSER
    || "C:/Program Files (x86)/Microsoft/Edge/Application/msedge.exe";

const MODEL = join(ROOT, "static", "reader", "undead.f16");
const REFERENCE = join(ROOT, "tests", "data", "undead_ref.json");

const ROWS = 44;
const COLS = 83;
const LIMIT = 0.02;
const WAIT_MS = 120000;

class Cdp {
    constructor(socket) {
        this.socket = socket;
        this.next_id = 0;
        this.pending = new Map();

        socket.addEventListener("message", (event) => {
            const message = JSON.parse(event.data);
            const request = this.pending.get(message.id);

            if (!request) {
                return;
            }

            this.pending.delete(message.id);
            clearTimeout(request.timer);

            if (message.error) {
                request.reject(new Error(
                    `${request.method} 실패 ${message.error.message}`
                ));
            } else {
                request.resolve(message.result);
            }
        });

        socket.addEventListener("close", () => {
            this._reject_all("브라우저 연결이 닫혔습니다.");
        });

        socket.addEventListener("error", () => {
            this._reject_all("브라우저 통신 오류입니다.");
        });
    }

    static async connect(url) {
        const address = new URL(url);

        assert.equal(address.protocol, "ws:");
        assert.ok(["localhost", "127.0.0.1", "[::1]"].includes(address.hostname));

        const socket = new WebSocket(url);

        await new Promise((resolve_open, reject) => {
            const timer = setTimeout(() => {
                socket.close();
                reject(new Error("브라우저 연결 시간 초과"));
            }, 5000);

            socket.addEventListener("open", () => {
                clearTimeout(timer);
                resolve_open();
            }, { once: true });

            socket.addEventListener("error", () => {
                clearTimeout(timer);
                reject(new Error("브라우저 연결 실패"));
            }, { once: true });
        });

        return new Cdp(socket);
    }

    _reject_all(reason) {
        for (const request of this.pending.values()) {
            clearTimeout(request.timer);
            request.reject(new Error(reason));
        }

        this.pending.clear();
    }

    send(method, params = {}, timeout = 5000) {
        if (this.socket.readyState !== WebSocket.OPEN) {
            return Promise.reject(new Error("브라우저 연결이 없습니다."));
        }

        const id = ++this.next_id;

        return new Promise((resolve, reject) => {
            const timer = setTimeout(() => {
                this.pending.delete(id);
                reject(new Error(`${method} 응답 시간 초과`));
            }, timeout);

            this.pending.set(id, { method, timer, resolve, reject });

            try {
                this.socket.send(JSON.stringify({ id, method, params }));
            } catch (error) {
                clearTimeout(timer);
                this.pending.delete(id);
                reject(error);
            }
        });
    }

    close() {
        this._reject_all("시험 연결을 종료했습니다.");
        this.socket.close();
    }
}

async function wait_for_port(profile, browser) {
    const deadline = Date.now() + 20000;

    while (Date.now() < deadline) {
        if (browser.exitCode !== null || browser.signalCode !== null) {
            throw new Error("시험 브라우저가 먼저 종료됐습니다.");
        }

        try {
            const text = await readFile(
                join(profile, "DevToolsActivePort"),
                "utf8"
            );

            const [port_text, path] = text.trim().split(/\r?\n/);
            const port = Number(port_text);

            if (Number.isInteger(port) && port > 0 && port <= 65535
                && path?.startsWith("/devtools/browser/")) {
                return {
                    port,
                    url: `ws://127.0.0.1:${port}${path}`
                };
            }
        } catch (error) {
            if (error.code !== "ENOENT") {
                throw error;
            }
        }

        await delay(100);
    }

    throw new Error("시험 브라우저 준비 시간 초과");
}

async function find_page(port) {
    const deadline = Date.now() + 10000;

    while (Date.now() < deadline) {
        try {
            const response = await fetch(
                `http://127.0.0.1:${port}/json/list`,
                { signal: AbortSignal.timeout(2000) }
            );

            if (response.ok) {
                const targets = await response.json();
                const page = targets.find((target) =>
                    target.type === "page"
                    && target.url === "about:blank"
                    && target.webSocketDebuggerUrl
                );

                if (page) {
                    return page.webSocketDebuggerUrl;
                }
            }
        } catch {
            // 브라우저가 페이지 목록을 준비할 때까지 기다린다.
        }

        await delay(100);
    }

    throw new Error("빈 시험 페이지를 찾지 못했습니다.");
}

async function make_bundle() {
    const result = await build({
        absWorkingDir: ROOT,
        stdin: {
            contents: `
                import { UndeadGl } from "./src/ext/undead_gl.ts";
                import { preprocess } from "./src/core/undead_net.ts";

                globalThis.undead_test = { UndeadGl, preprocess };
            `,
            resolveDir: ROOT,
            sourcefile: "undead_gl_test.ts",
            loader: "ts"
        },
        bundle: true,
        write: false,
        platform: "browser",
        format: "iife",
        target: "chrome118",
        charset: "utf8",
        legalComments: "none"
    });

    return result.outputFiles[0].text;
}

async function evaluate(page, expression, timeout = WAIT_MS) {
    const reply = await page.send("Runtime.evaluate", {
        expression,
        awaitPromise: true,
        returnByValue: true
    }, timeout);

    if (reply.exceptionDetails) {
        throw new Error(
            reply.exceptionDetails.exception?.description
                ?? reply.exceptionDetails.text
                ?? "브라우저 계산에 실패했습니다."
        );
    }

    return reply.result?.value;
}

// 이 함수 전체를 빈 시험 페이지에 전달한다.
async function browser_test(encoded) {
    const { UndeadGl, preprocess } = globalThis.undead_test;
    const binary = atob(encoded);
    const bytes = new Uint8Array(binary.length);

    for (let i = 0; i < binary.length; i++) {
        bytes[i] = binary.charCodeAt(i);
    }

    const width = 1440;
    const height = 848;
    const data = new Uint8Array(width * height * 3);

    for (let y = 0; y < height; y++) {
        const yy = Math.floor(y / 2) * 2;

        for (let x = 0; x < width; x++) {
            const xx = Math.floor(x / 2) * 2;
            const i = (y * width + x) * 3;

            data[i] = (xx * 7 + yy * 3) % 256;
            data[i + 1] = Math.floor((xx * xx / 64 + yy * 5) % 256);
            data[i + 2] = Math.floor((xx * 2 + yy * yy / 32) % 256);
        }
    }

    const image = { width, height, channels: 3, data };

    const start = performance.now();
    const net = UndeadGl.create(bytes);
    const prepare_ms = performance.now() - start;

    if (!net) {
        return {
            available: false,
            prepare_ms,
            reason: "WebGL2 계산을 준비하지 못했습니다."
        };
    }

    try {
        const before_input = performance.now();
        const input = preprocess(image);
        const input_ms = performance.now() - before_input;

        const before_first = performance.now();
        const first = await net.run_input(input);
        const first_ms = performance.now() - before_first;

        if (!first) {
            return {
                available: false,
                prepare_ms,
                input_ms,
                first_ms,
                reason: "첫 GPU 계산에 실패했습니다."
            };
        }

        const before_second = performance.now();
        const second = await net.run(image);
        const second_ms = performance.now() - before_second;

        if (!second) {
            return {
                available: false,
                prepare_ms,
                input_ms,
                first_ms,
                second_ms,
                reason: "두 번째 GPU 계산에 실패했습니다."
            };
        }

        return {
            available: true,
            precision: net.precision,
            prepare_ms,
            input_ms,
            first_ms,
            second_ms,
            rows: second.rows,
            cols: second.cols,
            first: Array.from(first.p),
            p: Array.from(second.p)
        };
    } finally {
        net.dispose();
    }
}

function validate_reference(reference) {
    assert.equal(reference.input, "ramp", "기준 입력 이름이 다릅니다.");
    assert.equal(reference.rows, ROWS, "기준 지도 높이가 다릅니다.");
    assert.equal(reference.cols, COLS, "기준 지도 너비가 다릅니다.");
    assert.ok(Array.isArray(reference.p), "기준 확률 배열이 없습니다.");
    assert.equal(reference.p.length, ROWS * COLS);

    for (const value of reference.p) {
        assert.ok(
            Number.isFinite(value) && value >= 0 && value <= 1,
            "기준 확률 값이 잘못되었습니다."
        );
    }
}

function compare(actual, reference) {
    assert.equal(actual.length, reference.length);

    let max = 0;
    let sum = 0;
    let worst = 0;
    let exceeded = 0;

    for (let i = 0; i < reference.length; i++) {
        const value = actual[i];

        assert.ok(
            Number.isFinite(value) && value >= 0 && value <= 1,
            `계산 확률이 잘못되었습니다. 위치 ${i}`
        );

        const difference = Math.abs(value - reference[i]);

        if (difference > max) {
            max = difference;
            worst = i;
        }

        if (difference > LIMIT) {
            exceeded++;
        }

        sum += difference;
    }

    return {
        max,
        mean: sum / reference.length,
        row: Math.floor(worst / COLS),
        col: worst % COLS,
        actual: actual[worst],
        expected: reference[worst],
        exceeded
    };
}

function print_difference(name, difference) {
    console.log(
        `${name} 최대 차이 ${difference.max.toFixed(7)}, `
        + `평균 차이 ${difference.mean.toFixed(7)}, `
        + `허용 차이 초과 ${difference.exceeded}칸`
    );

    console.log(
        `가장 큰 차이의 위치 행 ${difference.row}, 열 ${difference.col}, `
        + `기준 ${difference.expected.toFixed(7)}, `
        + `계산 ${difference.actual.toFixed(7)}`
    );
}

async function main() {
    await access(BROWSER);

    const [model, reference_text, bundle] = await Promise.all([
        readFile(MODEL),
        readFile(REFERENCE, "utf8"),
        make_bundle()
    ]);

    const reference = JSON.parse(reference_text);
    validate_reference(reference);

    const profile = await mkdtemp(join(tmpdir(), "dudu-undead-gl-"));

    let browser = null;
    let control = null;
    let page = null;

    try {
        browser = spawn(BROWSER, [
            `--user-data-dir=${profile}`,
            "--remote-debugging-port=0",
            "--remote-debugging-address=127.0.0.1",
            "--headless=new",
            "--mute-audio",
            "--disable-notifications",
            "--disable-extensions",
            "--disable-background-networking",
            "--disable-default-apps",
            "--no-first-run",
            "--no-default-browser-check",
            "--disable-sync",
            "about:blank"
        ], {
            windowsHide: true,
            stdio: "ignore"
        });

        await once(browser, "spawn");

        const endpoint = await wait_for_port(profile, browser);
        control = await Cdp.connect(endpoint.url);

        const page_url = await find_page(endpoint.port);
        page = await Cdp.connect(page_url);

        await silence(page);
        await evaluate(page, bundle);

        const encoded = model.toString("base64");
        const expression = `(${browser_test.toString()})(${JSON.stringify(encoded)})`;
        const result = await evaluate(page, expression);

        assert.ok(result, "브라우저 계산 결과가 없습니다.");

        console.log(`모델 준비 ${result.prepare_ms.toFixed(1)}ms`);

        if (result.input_ms !== undefined) {
            console.log(`전처리 ${result.input_ms.toFixed(1)}ms`);
        }

        if (result.first_ms !== undefined) {
            console.log(`첫 GPU 계산 ${result.first_ms.toFixed(1)}ms`);
        }

        if (result.second_ms !== undefined) {
            console.log(`두 번째 계산과 전처리 ${result.second_ms.toFixed(1)}ms`);
        }

        assert.ok(result.available, result.reason ?? "GPU 계산을 사용할 수 없습니다.");
        assert.equal(result.rows, ROWS);
        assert.equal(result.cols, COLS);

        console.log(`중간 계산 정밀도 ${result.precision}`);
        console.log(`확률 지도 ${result.rows}×${result.cols}`);

        const first = compare(result.first, reference.p);
        const second = compare(result.p, reference.p);

        print_difference("첫 계산", first);
        print_difference("두 번째 계산", second);

        assert.ok(
            first.max <= LIMIT && second.max <= LIMIT,
            `기준 확률과의 최대 차이가 ${LIMIT}을 넘었습니다.`
        );

        console.log("두두 PC 언데드 모델 브라우저 시험 통과");
    } finally {
        page?.close();

        if (control) {
            try {
                await control.send("Browser.close", {}, 3000);
            } catch {
                // 브라우저가 응답을 보내기 전에 종료될 수 있다.
            }

            control.close();
        }

        if (browser && browser.exitCode === null && browser.signalCode === null) {
            const exited = once(browser, "exit").catch(() => undefined);

            await Promise.race([exited, delay(3000)]);

            if (browser.exitCode === null && browser.signalCode === null) {
                browser.kill();
                await Promise.race([exited, delay(3000)]);
            }
        }

        await rm(profile, {
            recursive: true,
            force: true,
            maxRetries: 8,
            retryDelay: 250
        });
    }
}

await main();
