import { build } from "esbuild";
import { cp, mkdir, writeFile } from "node:fs/promises";
import { deflateSync } from "node:zlib";
import { fileURLToPath } from "node:url";
import { join } from "node:path";

const root = fileURLToPath(new URL(".", import.meta.url));
const output = join(root, "dist");

function uint32(value) {
    const bytes = Buffer.alloc(4);
    bytes.writeUInt32BE(value >>> 0);
    return bytes;
}

function crc32(bytes) {
    let crc = 0xffffffff;
    for (const byte of bytes) {
        crc ^= byte;
        for (let bit = 0; bit < 8; bit++) {
            crc = (crc >>> 1) ^ ((crc & 1) ? 0xedb88320 : 0);
        }
    }
    return (crc ^ 0xffffffff) >>> 0;
}

function chunk(name, data) {
    const type = Buffer.from(name, "ascii");
    return Buffer.concat([
        uint32(data.length),
        type,
        data,
        uint32(crc32(Buffer.concat([type, data])))
    ]);
}

function make_icon(size) {
    const header = Buffer.concat([
        uint32(size),
        uint32(size),
        Buffer.from([8, 6, 0, 0, 0])
    ]);
    const pixels = Buffer.alloc(size * (1 + size * 4));

    for (let y = 0; y < size; y++) {
        for (let x = 0; x < size; x++) {
            const offset = y * (1 + size * 4) + 1 + x * 4;
            pixels[offset] = 28;
            pixels[offset + 1] = 132;
            pixels[offset + 2] = 112;
            pixels[offset + 3] = 255;
        }
    }

    return Buffer.concat([
        Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]),
        chunk("IHDR", header),
        chunk("IDAT", deflateSync(pixels)),
        chunk("IEND", Buffer.alloc(0))
    ]);
}

await mkdir(output, { recursive: true });
await cp(join(root, "static"), output, { recursive: true });

await build({
    absWorkingDir: root,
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
        ".bin": "binary"
    }
});

await writeFile(join(output, "icon.png"), make_icon(128));
console.log("두두 PC 매니저 빌드 완료");
