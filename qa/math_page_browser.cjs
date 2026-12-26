/* Chromium verifies the actual generated math page while every request is intercepted locally.
 * No DNS, certificate exchange or external response is used.
 */
const assert = require("node:assert/strict");
const fs = require("node:fs");
const path = require("node:path");
const { chromium } = require("playwright");

(async () => {
  const root = path.resolve(__dirname, "../app/src/main/assets");
  const documentUrl = "https://appassets.androidplatform.net/lumen-math/index.html";
  const scriptDir = path.join(root, "math");
  const doc = fs.readFileSync(path.resolve(__dirname, ".tmp/math/qa-math.html"), "utf8");
  const browser = await chromium.launch({executablePath: process.env.LUMEN_CHROMIUM || "/usr/bin/chromium",
    args: ["--no-sandbox", "--disable-background-networking", "--no-first-run"]});
  try {
    const page = await browser.newPage({viewport: {width: 390, height: 844}});
    const blocked = [];
    await page.route("**/*", async r => {
      const url = r.request().url();
      if (url === documentUrl) return r.fulfill({status: 200, contentType: "text/html; charset=utf-8", body: doc});
      blocked.push(url); return r.abort();
    });
    await page.goto(documentUrl, {waitUntil: "load", timeout: 10000});
    await page.waitForFunction(() => window.__lumenMathReady === true, null, {timeout: 5000});
    assert.equal(await page.locator(".tex .katex").count(), 2);
    assert.equal(await page.locator("math mfrac").count(), 1);
    assert.equal(await page.locator("math msqrt").count(), 1);
    assert.match(await page.locator("#answer").textContent(), /<условие> & "текст"/);
    assert.deepEqual(blocked, []);
    console.log("PASS: generated mobile math page renders fraction and radical in Chromium, all allowed resources local");
  } finally {
    await browser.close();
  }
})().catch(err => { console.error(err); process.exitCode = 1; });
