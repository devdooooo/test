import { build } from "esbuild";
import { cp, mkdir, readFile, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { join } from "node:path";

const root = fileURLToPath(new URL(".", import.meta.url));
const test_args = process.argv.slice(2).filter((arg) =>
    arg.startsWith("--test-urls")
);

if (test_args.length > 1) {
    throw new Error("시험 서버 주소는 하나만 지정해 주세요.");
}

let test_origin = "";

if (test_args.length === 1) {
    const match = /^--test-urls=(http:\/\/127\.0\.0\.1:([1-9]\d{0,4}))$/
        .exec(test_args[0]);

    if (!match || Number(match[2]) > 65535) {
        throw new Error("시험 서버는 http://127.0.0.1:포트만 허용합니다.");
    }

    test_origin = new URL(match[1]).origin;
}

const output = join(root, test_origin ? "dist-test" : "dist-ats");

const define = {
    __DUDU_TEST_ORIGIN__: JSON.stringify(test_origin)
};

await mkdir(output, { recursive: true });
await cp(join(root, "static"), output, { recursive: true });

if (test_origin) {
    const path = join(output, "manifest.json");
    const manifest = JSON.parse(await readFile(path, "utf8"));

    manifest.host_permissions = [...new Set([
        ...(manifest.host_permissions ?? []),
        "http://127.0.0.1/*"
    ])];

    manifest.name = `${manifest.name} (시험용)`;

    await writeFile(path, JSON.stringify(manifest, null, 4) + "\n");
}

await build({
    absWorkingDir: root,
    define,
    minifySyntax: true,
    entryPoints: {
        background: "src/ext/background.ts",
        offscreen: "src/ext/offscreen.ts",
        panel: "src/ext/panel.ts"
    },
    outdir: output,
    bundle: true,
    format: "esm",
    platform: "browser",
    target: "chrome118",
    charset: "utf8",
    legalComments: "none",
    sourcemap: false
});

await build({
    absWorkingDir: root,
    entryPoints: ["src/ext/page_reader.ts"],
    outfile: join(output, "page_reader.js"),
    bundle: true,
    format: "iife",
    platform: "browser",
    target: "chrome118",
    charset: "utf8",
    legalComments: "none",
    sourcemap: false,
    loader: {
        ".pgm": "binary",
        ".ppm": "binary",
        ".bin": "binary",
        ".f16": "binary"
    }
});

console.log(test_origin
    ? "두두 PC ATS 매니저 시험 빌드 완료 · dist-test"
    : "두두 PC ATS 매니저 빌드 완료 · dist-ats");
