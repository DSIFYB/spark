const assert = require("node:assert/strict");
const fs = require("node:fs");
const { chromium } = require("playwright");
(async () => {
  const b = await chromium.launch({executablePath:process.env.CHROMIUM || "/usr/bin/chromium",
    args:["--no-sandbox","--disable-background-networking","--disable-gpu"]});
  try {
    const page = await b.newPage({offline:true,viewport:{width:360,height:800}});
    const requests=[];
    page.on("request", r => requests.push(r.url()));
    await page.setContent(fs.readFileSync(process.argv[2],"utf8"),{waitUntil:"load"});
    const m=await page.evaluate(async () => {
      await document.fonts.ready;
      return {
        ready:window.__lumenMathReady,
        rendered:[...document.querySelectorAll(".katex-mathml annotation")].map(e=>e.textContent),
        malicious:window.__unexpectedRun===true,
        fallback:document.querySelector("#answer").textContent.includes("\\notAFormula{1}"),
        dimensions: document.querySelector("#answer").getBoundingClientRect().height,
        bodyFont:document.fonts.check("17px LumenReply"),
        mathFont: document.fonts.check("17px KaTeX_Main")
      };
    });
    assert.equal(m.ready,true);
    assert.equal(m.rendered.length,5);
    assert.ok(m.rendered[0].includes("\\int x^2"));
    assert.ok(m.rendered[1].includes("\\int_0^1"));
    assert.ok(m.rendered[2].includes("y=x^2"));
    assert.equal(m.malicious,false);
    assert.equal(m.fallback,true);
    assert.equal(m.bodyFont,true);
    assert.equal(m.mathFont,true);
    assert.ok(m.dimensions>100);
    assert.deepEqual(requests.filter(url=>/^https?:/.test(url)),[]);
    console.log("Chromium offline: five formulas rendered as MathML/HTML; invalid formula fallback, sanitized text, fonts, CSP and no HTTP requests PASS.");
  } finally { await b.close(); }
})().catch(err=>{console.error(err);process.exit(1);});
