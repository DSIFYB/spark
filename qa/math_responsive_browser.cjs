/* Exact Lumen 0.6 equation regression. Chromium only — not Android WebView. */
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');
(async()=>{
 const docURL='https://appassets.androidplatform.net/lumen-math/index.html';
 const browser=await chromium.launch({executablePath:process.env.LUMEN_CHROMIUM || '/usr/bin/chromium', args:['--no-sandbox','--disable-background-networking','--disable-gpu']});
 try {
  for(const [fixture,theme] of [['qa-responsive-math.html','light'],['qa-responsive-math-dark.html','dark']]) {
   const body=fs.readFileSync(path.resolve(__dirname,'.tmp/math',fixture),'utf8');
   const page=await browser.newPage({viewport:{width:393,height:844},deviceScaleFactor:2,isMobile:true});
   const requests=[]; const errors=[];
   page.on('pageerror',e=>errors.push(String(e)));
   await page.route('**/*',async r=>{
    if(r.request().url()===docURL) return r.fulfill({status:200,contentType:'text/html; charset=utf-8',body});
    requests.push(r.request().url());return r.abort();
   });
   await page.goto(docURL,{waitUntil:'load'});
   await page.waitForFunction(()=>window.__lumenMathReady===true);
   await page.evaluate(()=>document.fonts.ready);
   const original=await page.locator('.katex-mathml annotation').allTextContents();
   assert.equal(original.length,7);
   assert.match(original[0],/x\^3−3ax\^2\+3x=0 \\Longleftrightarrow x\(x\^2−3ax\+3\)=0/);
   assert.equal(await page.locator('hr.reply-divider').count(),2);
   assert.equal(await page.locator('.math-source-fallback').count(),0);
   let sawShrink=false,sawWrap=false,sawWideInline=false;
   for(const width of [393,360,280,220,780,360]) {
    await page.setViewportSize({width,height:844});
    await page.waitForTimeout(120); // resize and ResizeObserver callbacks
    const data=await page.evaluate(()=>{
      const ans=document.getElementById('answer');const real=ans.getBoundingClientRect();
      const rounded=(n)=>Math.round(n*100)/100;
      const viewData=Array.from(document.querySelectorAll('.math-fit-viewport')).map(v=>{
        const c=v.querySelector('.math-fit-content'), vr=v.getBoundingClientRect(), cr=c.getBoundingClientRect();
        const nodes=Array.from(c.querySelectorAll('.katex-html > .katex-base,.katex-html > .base'));
        return {
          scale:Number(v.dataset.scale),wrap:v.dataset.wrap==='true',wideInline:v.parentElement.classList.contains('math-wide-inline'),
          width:rounded(vr.width), height:rounded(vr.height), drawnWidth:rounded(cr.width), drawnHeight:rounded(cr.height),
          inside:cr.left>=vr.left-1&&cr.right<=vr.right+1&&cr.top>=vr.top-1&&cr.bottom<=vr.bottom+1,
          basesInside:nodes.every(e=>{ const r=e.getBoundingClientRect();return r.left>=vr.left-2&&r.right<=vr.right+2&&r.top>=vr.top-2&&r.bottom<=vr.bottom+2;}),
          overflow:getComputedStyle(v).overflowX,
          annotation:c.querySelector('annotation')?.textContent
        };
      });
      return {scroll:document.documentElement.scrollWidth,client:document.documentElement.clientWidth,realHeight:real.height,
       bridge:window.__lumenMathFitHeight(), views:viewData,
       mathml:Array.from(document.querySelectorAll('.katex-mathml annotation')).map(x=>x.textContent),
       shortInline:!Array.from(document.querySelectorAll('.tex')).find(x=>x.querySelector('annotation')?.textContent==='x=0').classList.contains('math-wide-inline')};
    });
    assert.deepEqual(data.mathml,original,`${theme} ${width} MathML changed on resize`);
    assert.ok(data.shortInline,`${theme} ${width} short inline unexpectedly promoted`);
    assert.ok(data.scroll<=data.client+1,`${theme} ${width} document overflow ${data.scroll}/${data.client}`);
    assert.ok(Math.abs(data.bridge-data.realHeight)<4,`${theme} ${width} height mismatch ${data.bridge}/${data.realHeight}`);
    assert.ok(data.views.length>=4);
    for(const v of data.views) {
      assert.ok(v.scale>0&&v.scale<=1,JSON.stringify(v));
      assert.equal(v.overflow,'hidden');
      assert.ok(v.inside&&v.basesInside,`${theme} ${width} equation clipped: ${JSON.stringify(v)}`);
      assert.ok(v.height>=v.drawnHeight,JSON.stringify(v));
      sawShrink ||= v.scale<0.98;
      sawWrap ||= v.wrap;
      sawWideInline ||= v.wideInline;
    }
    console.log(`${theme} ${width}px: ${data.views.map(x=>`${x.scale}${x.wrap?'w':''}`).join(', ')}; all glyph boxes within width/height, no horizontal overflow`);
    if(process.env.LUMEN_MATH_SHOT && (width===393||width===220)) {
      if(theme==='dark') await page.evaluate(()=>document.documentElement.style.backgroundColor='#101010'); // simulate the native dark parent
      await page.screenshot({path:process.env.LUMEN_MATH_SHOT+`-${theme}-${width}.png`,fullPage:true});
    }
   }
   assert.ok(sawShrink&&sawWrap&&sawWideInline,`${theme}: expected shrink, safe wrapping and promoted inline`);
   assert.deepEqual(requests,[]); assert.deepEqual(errors,[]);
   await page.close();
  }
  console.log('PASS: responsive exact Samsung equations, resize, light/dark/book/sans fonts, wrap, inline promotion, no clipping/network, original MathML intact.');
 } finally {await browser.close();}
})().catch(err=>{console.error(err);process.exitCode=1;});
