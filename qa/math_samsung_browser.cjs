/* Exact Samsung screenshot fixture. Chromium checks generated HTML; Android WebView is not this test. */
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');
(async()=>{
 const docURL='https://appassets.androidplatform.net/lumen-math/index.html';
 const body=fs.readFileSync(path.resolve(__dirname,'.tmp/math/qa-samsung-math.html'),'utf8');
 const browser=await chromium.launch({executablePath:process.env.LUMEN_CHROMIUM || '/usr/bin/chromium', args:['--no-sandbox','--disable-background-networking','--disable-gpu']});
 try {
  const page=await browser.newPage({viewport:{width:390,height:844},deviceScaleFactor:2,isMobile:true});
  const requests=[]; const errors=[];
  page.on('pageerror',e=>errors.push(String(e)));
  await page.route('**/*',async r=>{
   if(r.request().url()===docURL) return r.fulfill({status:200,contentType:'text/html; charset=utf-8',body});
   requests.push(r.request().url());return r.abort();
  });
  await page.goto(docURL,{waitUntil:'load'});
  await page.waitForFunction(()=>window.__lumenMathReady===true);
  await page.evaluate(()=>document.fonts.ready);
  assert.equal(await page.locator('.tex .katex').count(),8);
  assert.equal(await page.locator('.math-block .katex-display').count(),2);
  assert.ok(await page.locator('math mfrac').count()>=5);
  assert.ok(await page.locator('math msup').count()>=4);
  assert.match(await page.locator('math').allTextContents().then(x=>x.join(' ')),/∫/);
  assert.equal(await page.locator('strong').count(),2);
  assert.deepEqual(requests,[]); assert.deepEqual(errors,[]);
  const dims=await page.locator('#answer').boundingBox(); assert.ok(dims.height>100 && dims.width<=392);
  if(process.env.LUMEN_MATH_SHOT) await page.screenshot({path:process.env.LUMEN_MATH_SHOT,fullPage:true});
  console.log('PASS: all eight Samsung screenshot expressions, fraction/integral/box and bold Markdown, zero network requests, mobile layout (Chromium, not Android)');
 } finally {await browser.close();}
})().catch(err=>{console.error(err);process.exitCode=1;});
