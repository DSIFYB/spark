/* Independent visual bounds check for exact Samsung equation and variants.
 * Uses actual packaged KaTeX/assets; every URL is intercepted locally. Not Android. */
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const {chromium}=require('playwright');
(async()=>{
 const dir=path.resolve(__dirname,'.tmp/long-equation');
 const url='https://appassets.androidplatform.net/lumen-math/index.html';
 const browser=await chromium.launch({executablePath:process.env.LUMEN_CHROMIUM||'/usr/bin/chromium', args:['--no-sandbox','--disable-background-networking','--disable-gpu']});
 try{
  let count=0;
  for(const size of [18,24,30]) {
   const body=fs.readFileSync(path.join(dir,`long-equation-${size}.html`),'utf8');
   for(const width of [280,320,360,390]){
    const page=await browser.newPage({viewport:{width,height:840},isMobile:true,hasTouch:true,deviceScaleFactor:1});
    const external=[]; const errors=[];
    page.on('pageerror',err=>errors.push(String(err)));
    await page.route('**/*',r=>r.request().url()===url?r.fulfill({status:200,contentType:'text/html; charset=utf-8',body}):(external.push(r.request().url()),r.abort()));
    await page.goto(url); await page.waitForFunction(()=>window.__lumenMathReady===true); await page.evaluate(()=>document.fonts.ready); await page.waitForTimeout(100);
    assert.equal(await page.locator('.math-block .katex-display').count(),2);
    const bounds=await page.locator('.math-block').evaluateAll(nodes=>nodes.map(node=>{
      const p=node.getBoundingClientRect();const html=node.querySelector('.katex-html');
      const spans=[...html.querySelectorAll('.katex-base,.base')].map(e=>e.getBoundingClientRect());
      const b=html.getBoundingClientRect();
      return {p:{left:p.left,right:p.right},b:{left:b.left,right:b.right,width:b.width},spans:spans.map(s=>({left:s.left,right:s.right,width:s.width})),cssOverflow:getComputedStyle(node).overflowX,scrollWidth:node.scrollWidth,clientWidth:node.clientWidth}
    }));
    for(const b of bounds){
      assert.ok(b.b.left>=b.p.left-2&&b.b.right<=b.p.right+2,JSON.stringify({size,width,...b}));
      assert.ok(b.spans.length>0&&b.spans.every(s=>s.left>=b.p.left-2&&s.right<=b.p.right+2),JSON.stringify({size,width,...b}));
      assert.ok(!['auto','scroll'].includes(b.cssOverflow)||b.scrollWidth<=b.clientWidth+2,JSON.stringify({size,width,...b}));
    }
    assert.ok(await page.evaluate(()=>document.documentElement.scrollWidth<=document.documentElement.clientWidth+2));
    assert.deepEqual(external,[]);assert.deepEqual(errors,[]);
    if(size===24 && width===360)await page.screenshot({path:path.join(dir,'long-equation-360.png'),fullPage:true});
    count++;
    await page.close();
   }
  }
  console.log(`PASS ${count} size/width combinations, both displayed equivalences visible, no horizontal overflow/scroll or external network requests`);
 } finally {await browser.close()}
})().catch(err=>{console.error(err);process.exitCode=1;});
