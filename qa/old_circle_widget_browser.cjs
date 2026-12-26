/* Exact pre-0.6 circle from the prior Android fixture; actual current wrapper in Chromium. */
const assert=require('node:assert/strict');const fs=require('node:fs');const path=require('node:path');const {chromium}=require('playwright');
(async()=>{
 const dir=path.resolve(__dirname,'.tmp/long-equation');
 const browser=await chromium.launch({executablePath:process.env.LUMEN_CHROMIUM||'/usr/bin/chromium', args:['--no-sandbox','--disable-background-networking','--disable-gpu']});
 try{
  const page=await browser.newPage({viewport:{width:340,height:380},isMobile:true,hasTouch:true,deviceScaleFactor:1});
  const external=[];const errors=[];page.on('pageerror',e=>errors.push(String(e)));await page.route('**/*',r=>{external.push(r.request().url());r.abort()});
  const html=fs.readFileSync(path.join(dir,'old-circle-wrapper.html'),'utf8');await page.goto('data:text/html;base64,'+Buffer.from(html).toString('base64'));
  const frame=page.frameLocator('iframe').first();await frame.locator('#slider').waitFor();
  // Playwright's waitForFunction compiles a string with eval on some versions;
  // the actual CSP intentionally blocks unsafe-eval. Poll using direct CDP function
  // evaluation instead, without weakening product CSP or bypassing it.
  let height=0;
  for(let i=0;i<60&&!(height>0);i++){
   height=await page.evaluate(()=>window.__lumenWidgetHeight);
   if(!(height>0))await page.waitForTimeout(50);
  }
  assert.ok(height>100&&height<380,`unexpected widget intrinsic height=${height}`);
  await page.setViewportSize({width:340,height:height+2});
  const before=await frame.locator('#measure').textContent(); const b=await frame.locator('#slider').boundingBox();
  assert.equal(before,'Радиус: 6');
  await page.touchscreen.tap(b.x+b.width*.9,b.y+b.height/2);
  assert.equal(await frame.locator('#measure').textContent(),'Радиус: 9');
  assert.equal(await frame.locator('#disk').getAttribute('r'),'65');
  assert.equal(await page.locator('iframe').evaluate(el=>getComputedStyle(el).borderWidth),'0px');
  assert.deepEqual(external,[]);assert.deepEqual(errors,[]);
  await page.screenshot({path:path.join(dir,'old-circle-frameless.png')});
  console.log(`PASS old circle intrinsic height ${height}px, frameless, actual touch 6→9 and radius=65, zero external requests`);
 }finally{await browser.close()}
})().catch(err=>{console.error(err);process.exitCode=1;});
