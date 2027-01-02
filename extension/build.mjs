import { build } from "esbuild";
import { cp, mkdir, readdir, readFile, writeFile } from "node:fs/promises";
import { fileURLToPath } from "node:url";
import { join, relative } from "node:path";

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

const output = join(root, // 시험을 나눠 함께 돌릴 때는 dist-test 안의 폴더를 따로 쓴다.
    test_origin ? join("dist-test", process.env.DUDU_TEST_PART ?? "") : "dist");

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

const main = await build({
    metafile: true,
    absWorkingDir: root,
    define,
    minifySyntax: true,
    loader: { ".ppm": "binary" },
    entryPoints: {
        background: "src/ext/background.ts",
        offscreen: "src/ext/offscreen.ts",
        panel: "src/ext/panel.ts",
        screens: "src/ext/screens.ts"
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

const page = await build({
    metafile: true,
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
    }
});

// 오래된 dist 파일을 제외하고 이번 빌드에서 설치하는 파일만 기록한다.
const source = join(root, "static");
const items = await readdir(source, { recursive: true, withFileTypes: true });
const names = items.filter((item) => item.isFile()).map((item) =>
    relative(source, join(item.parentPath, item.name))
);
for (const result of [main, page]) {
    for (const file of Object.keys(result.metafile.outputs)) {
        names.push(relative(output, join(root, file)));
    }
}
const script = join(output, "update.ps1");
const list = names.map((name) =>
    "    '" + name.replaceAll("\\", "/").replaceAll("'", "''") + "'"
).sort().join(",\n");
await writeFile(script, (await readFile(script, "utf8"))
    .replace("    # PACKAGE_FILES", () => list));

console.log(test_origin
    ? "두두 PC 매니저 시험 빌드 완료 · dist-test"
    : "두두 PC 매니저 빌드 완료 · dist");
