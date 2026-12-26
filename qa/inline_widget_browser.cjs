const assert = require('node:assert/strict');
const fs=require('node:fs');
const {chromium}=require('playwright');
;(async()=>{
let b=await chromium.launch({executablePath:process.env.LUMEN_CHROMIUM || '/usr/bin/chromium', args:['--no-sandbox','--disable-background-networking','--disable-gpu']})
try{
  let page=await b.newPage({viewport:{width:340,height:390}, isMobile:true, hasTouch:true});
  let ext=[];
  await page.route('**/*',r=>{ext.push(r.request().url());r.abort()})
  page.on('console',m=>{ if(m.type()==='error') console.log('browser:',m.text().slice(0,200))});
  let p=async n=>page.goto('data:text/html;base64,'+fs.readFileSync('.tmp/inline/'+n+'.html').toString('base64'))
  await p('radius');
  const w=page.frameLocator('iframe').first();
  assert.equal(await w.locator('#result').textContent(),'50');
  // Opaque child only reports its intrinsic height; it does not gain access to host/native.
  await page.waitForFunction(()=>window.__lumenWidgetHeight>0);
  const initialHeight=await page.evaluate(()=>window.__lumenWidgetHeight);
  assert.ok((await w.locator('#radius').boundingBox()).height>=48,'default mobile slider target');
  await page.emulateMedia({reducedMotion:'reduce'});
  const motionFrame=page.frames().find(frame=>frame.parentFrame());
  const duration=await motionFrame.evaluate(()=>{
    const slider=document.querySelector('#radius');slider.style.transitionDuration='5s';
    const value=getComputedStyle(slider).transitionDuration;
    slider.style.removeProperty('transition-duration');return value;
  });
  assert.ok(parseFloat(duration)<0.001,'reduced motion overrides ordinary authored transition: '+duration);
  await page.emulateMedia({reducedMotion:'no-preference'});
  console.log('PASS mobile default 48px slider and reduced-motion transition policy');
  assert(initialHeight>200 && initialHeight<390,'intrinsic height: '+initialHeight);
  assert.equal(await page.locator("body").evaluate(el=>getComputedStyle(el).backgroundColor),'rgba(0, 0, 0, 0)');
  assert.equal(await w.locator("body").evaluate(el=>getComputedStyle(el).backgroundColor),'rgba(0, 0, 0, 0)');
  assert.equal(await w.locator("body").evaluate(el=>getComputedStyle(el).marginTop),'0px');
  // Native-side analogue: resize the outer viewport to measured content, then touch slider.
  await page.setViewportSize({width:340,height:Math.ceil(initialHeight)+2});
  console.log('PASS intrinsic height',initialHeight,'vs 390px initial; transparent, zero-margin presentation');
  // Simulate touch with actual browser tap on a point on the visible slider.
  const box=await w.locator('#radius').boundingBox();
  await page.touchscreen.tap(box.x+box.width*.82, box.y+box.height/2);
  let result=await w.locator('#result').textContent();
  assert.ok(+result>60, 'touch moved the slider: '+result);
  assert.equal(await w.locator('#circle').getAttribute('r'),result);
  console.log('PASS actual mobile viewport touch slider',50,'→',result,'and SVG radius changed');
  // Dynamic content should enlarge the layout hint; app clamps the native viewport and permits
  // internal scrolling for tall generated documents (native ScrollView/WebView separately tested).
  const iframe=page.frames().find(frame=>frame.parentFrame());
  await iframe.evaluate(()=>{let extra=document.createElement('div');extra.style.height='500px';extra.textContent='Длинный результат';document.body.append(extra);});
  await page.waitForFunction(()=>window.__lumenWidgetHeight>500);
  let tall=await page.evaluate(()=>window.__lumenWidgetHeight);
  console.log('PASS dynamic intrinsic height',initialHeight,'→',tall);
  // Forged host messages or non-numeric child messages cannot alter the accepted size.
  await page.evaluate(()=>window.postMessage(123456,'*'));
  await iframe.evaluate(()=>parent.postMessage('123456','*'));
  await page.waitForTimeout(100);
  assert.equal(await page.evaluate(()=>window.__lumenWidgetHeight),tall);
  // The actual child can report only a bounded finite integer, then Android clamps again.
  await iframe.evaluate(()=>parent.postMessage(1e9,'*'));
  await page.waitForFunction(()=>window.__lumenWidgetHeight===16384);
  console.log('PASS height channel source/type validation and clamp');
  await page.setViewportSize({width:340,height:390});
  await p('dark');
  await page.waitForFunction(()=>window.__lumenWidgetHeight>0);
  assert.equal(await w.locator("body").evaluate(el=>getComputedStyle(el).color),'rgb(242, 242, 241)');
  assert.equal(await w.locator("body").evaluate(el=>getComputedStyle(el).backgroundColor),'rgba(0, 0, 0, 0)');
  assert.equal(await w.locator("html").evaluate(el=>getComputedStyle(el).colorScheme),'dark');
  // Browser's OS media query may still report light; the app's selected theme is the
  // default text/color-scheme, not a rewrite of explicit model CSS.
  console.log('PASS manual dark default ink, transparent background and color-scheme');
  await page.setViewportSize({width:320,height:500});
  await p('overlap');
  await page.waitForFunction(()=>window.__lumenWidgetHeight>0);
  assert.equal(await w.locator('#icon').getAttribute('viewBox'),'0 0 24 24','small icon is not reframed');
  const initialViewBox=await w.locator('#diagram').getAttribute('viewBox');
  assert.equal(initialViewBox,'0 0 300 220','ordinary fitted geometry retains authored viewport');
  assert.equal(await w.locator('.controls').evaluate(el=>getComputedStyle(el).flexWrap),'wrap');
  const rangeBox=await w.locator('#leg').boundingBox();
  await page.touchscreen.tap(rangeBox.x+rangeBox.width*.93,rangeBox.y+rangeBox.height/2);
  const overlapFrame=page.frames().find(frame=>frame.parentFrame());
  await overlapFrame.waitForFunction(()=>Number(document.querySelector('#actual').textContent)>75&&document.querySelector('#diagram').viewBox.baseVal.y<0);
  const fitted=await overlapFrame.evaluate(()=>{
    const svg=document.querySelector('#diagram'),sq=document.querySelector('#square'),reset=document.querySelector('#reset');
    const v=svg.viewBox.baseVal,b=sq.getBBox(),ctm=sq.getScreenCTM(),r=svg.getBoundingClientRect();
    const corners=[[b.x,b.y],[b.x+b.width,b.y+b.height]].map(([x,y])=>new DOMPoint(x,y).matrixTransform(ctm));
    const resetBox=reset.getBoundingClientRect(),hit=document.elementFromPoint(resetBox.x+resetBox.width/2,resetBox.y+resetBox.height/2);
    return {view:[v.x,v.y,v.width,v.height],local:[b.x,b.y,b.width,b.height],
      fit:corners.every(p=>p.x>=r.left-1&&p.x<=r.right+1&&p.y>=r.top-1&&p.y<=r.bottom+1),
      overflow:getComputedStyle(svg).overflow,hit:hit&&hit.id,aspect:svg.getAttribute('preserveAspectRatio'),
      controlAbove:resetBox.bottom<=r.top+1,rangeWidth:document.querySelector('#leg').getBoundingClientRect().width,viewport:document.documentElement.clientWidth};
  });
  assert(fitted.fit,'grown square wholly within SVG viewport: '+JSON.stringify(fitted));
  assert.equal(fitted.overflow,'hidden'); assert.equal(fitted.hit,'reset','grown shape cannot cover reset');
  assert.equal(fitted.aspect,'xMidYMid meet','fitted diagram preserves geometry ratio');
  assert(fitted.controlAbove&&fitted.rangeWidth<=fitted.viewport,'controls wrap above drawing');
  await w.locator('#reset').click();
  await overlapFrame.waitForFunction(()=>document.querySelector('#diagram').getAttribute('viewBox')==='0 0 300 220');
  assert.equal(await w.locator('#actual').textContent(),'0');assert.equal(await w.locator('#diagram').getAttribute('preserveAspectRatio'),'none');
  console.log('PASS mobile dynamic SVG fit, control wrap and hit target, small icon unchanged, reset restores authored viewport');
  await page.setViewportSize({width:340,height:390});
  await p('attack');
  const results=await w.locator('#results').textContent();
  console.log('security result:',results)
  assert.match(results,/parent=blocked;/); assert.match(results,/storage=blocked;/);
  for(let n of ['rtc','xhr','fetch','open']) assert.match(results,new RegExp(n+'=undefined;'))
  assert.match(results,/nested=(blocked|undefined);/);
  assert.deepEqual(ext,[]);
  console.log('PASS no actual external requests, origin/storage and common transports unavailable');
  await p('quotes');
  assert.match(await w.locator('#s').textContent(),/Hello & <script> "onload"/);
  console.log('PASS quotes and escaped text rendered intact, no host injection')
}finally{await b.close()}
})().catch(err=>{console.error(err);process.exit(1)});
