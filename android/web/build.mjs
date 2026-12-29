// JSX の変換と React の同梱を前もって済ませ、APK の assets に置く（起動時に変換しない・CDN を読まない）
import { build } from "esbuild";
import { cpSync, mkdirSync, rmSync } from "node:fs";
import { fileURLToPath } from "node:url";

const here = p => fileURLToPath(new URL(p, import.meta.url));
const out = here("../app/src/main/assets/");
rmSync(out, { recursive: true, force: true });
mkdirSync(out, { recursive: true });
cpSync(here("src/index.html"), out + "index.html");
await build({
  entryPoints: [here("src/app.jsx")],
  outfile: out + "app.js",
  bundle: true, minify: true, charset: "utf8", target: "chrome80",
  define: { "process.env.NODE_ENV": '"production"' },
});
