/* Local KaTeX smoke using bundled bytes, not Android WebView. */
const assert = require("node:assert/strict");
const fs = require("node:fs");
const { createHash } = require("node:crypto");
const path = require("node:path");
const root = path.resolve(__dirname, "../app/src/main/assets");
const local = path.join(root, "math");
const katex = require(path.join(local, "katex.min.js"));
const css = fs.readFileSync(path.join(local, "katex.min.css"), "utf8");
const bootstrap = fs.readFileSync(path.join(local, "render.js"), "utf8");

const fonts = [...css.matchAll(/url\(fonts\/([^)'"]+\.woff2)\)/g)].map(m => m[1]);
assert.ok(new Set(fonts).size >= 18, "expected bundled WOFF2 font family references");
for (const name of fonts) assert.ok(fs.statSync(path.join(local, "fonts", name)).size > 1000, name);
assert.ok(fs.statSync(path.join(root, "third-party/KaTeX-LICENSE.txt")).size > 500);
assert.match(bootstrap, /trust\s*:\s*false/);
const page = fs.readFileSync(path.join(process.env.LUMEN_MATH_FIXTURES || path.join(__dirname, ".tmp/math"), "qa-math.html"), "utf8");
const script = page.match(/<script>([\s\S]*)<\/script>/);
assert.ok(script, "bundled exact script present");
const digest = createHash("sha256").update(script[1], "utf8").digest("base64");
assert.ok(page.includes("script-src 'sha256-" + digest + "'"), "actual in-page script must match CSP hash");
assert.ok(!page.includes("url(fonts/") && !page.includes('<script src='));

const html = katex.renderToString("\\frac{x}{y}=\\sqrt{2}", {throwOnError: true, trust: false});
assert.match(html, /katex-mathml/);
assert.match(html, /<mfrac>/);
assert.match(html, /<msqrt>/);
process.stdout.write("PASS: bundled KaTeX renders real MathML offline; fonts and license present\n");
