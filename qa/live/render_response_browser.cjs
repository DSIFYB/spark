/* Opt-in Chromium smoke test of the actual generated sandbox wrapper.
 * Read only the temporary QA fixture, no emitted source/URLs/error messages. */
'use strict';
const fs=require('node:fs');
const {chromium}=require('playwright');
(async()=>{
  let browser,phase='launch';
  try {
    browser=await chromium.launch({
      executablePath:process.env.LUMEN_CHROMIUM||'/usr/bin/chromium',
      args:['--no-sandbox','--disable-background-networking','--no-first-run',
        '--disable-gpu','--disable-extensions','--host-resolver-rules=MAP * ~NOTFOUND']
    });
    phase='context';
    const ctx=await browser.newContext({viewport:{width:360,height:720},hasTouch:true,isMobile:true,
      deviceScaleFactor:1,offline:true,serviceWorkers:'block',acceptDownloads:false});
    let blocked=0,errors=0;
    await ctx.route('**/*',r=>{++blocked;return r.abort()});
    const page=await ctx.newPage();
    page.on('pageerror',()=>errors++);
    phase='navigation';
    await page.goto('data:text/html;base64,'+Buffer.from(fs.readFileSync(process.argv[2])).toString('base64'),
      {waitUntil:'domcontentloaded',timeout:8000});
    phase='frame';
    const host=page.locator('iframe').first();
    await host.waitFor({timeout:4000});
    const isolated=(await host.getAttribute('sandbox'))==='allow-scripts';
    const frame=page.frameLocator('iframe').first();
    const body=frame.locator('body').first();
    await body.waitFor({state:'attached',timeout:4000});
    phase='measure';
    for(let i=0;i<30&&!(await page.evaluate(()=>window.__lumenWidgetHeight>0));i++)await page.waitForTimeout(100);
    const height=await page.evaluate(()=>window.__lumenWidgetHeight||0);
    const slider=frame.locator('input[type=range]').first();
    const sliders=await frame.locator('input[type=range]').count();
    const svg=await frame.locator('svg').count();
    const canvases=await frame.locator('canvas').count();
    let valueChanged=false,outputChanged=false,touchChecked=false;
    // Do not count the native slider value itself as a model widget's response.
    const snapshot=()=>body.evaluate(el=>{
      const text=el.innerText.slice(0,20000);
      const attrs=[...el.querySelectorAll('svg *')].slice(0,2000).map(e=>
        [...e.attributes].map(a=>[a.name,a.value.slice(0,5000)]));
      let canvas='';
      for(const c of [...el.querySelectorAll('canvas')].slice(0,2)){
        try {
          if(c.width*c.height<=2_000_000)canvas+=c.toDataURL();
        }catch{}
      }
      return JSON.stringify([text,attrs,canvas]);
    });
    phase='touch';
    if(sliders){
      await slider.waitFor({timeout:3000});
      await slider.scrollIntoViewIfNeeded();
      const bounds=await slider.boundingBox();
      if(bounds&&bounds.width>8&&bounds.height>0){
        touchChecked=true;
        const before=await slider.inputValue();
        const visual=await snapshot();
        const tap=async(pos)=>{const b=await slider.boundingBox();if(b)await page.touchscreen.tap(b.x+b.width*pos,b.y+b.height/2);await page.waitForTimeout(250);};
        await tap(.89);
        valueChanged=before!==(await slider.inputValue());
        outputChanged=visual!==(await snapshot());
        // A pre-positioned high/low slider needs a second direction.
        await tap(.11);
        valueChanged=valueChanged||before!==(await slider.inputValue());
        outputChanged=outputChanged||visual!==(await snapshot());
      }
    }
    const success=isolated&&height>0&&sliders>0&&touchChecked&&valueChanged&&outputChanged&&errors===0&&blocked===0;
    console.log(`BROWSER isolated=${isolated} height_px=${height} sliders=${sliders} svg=${svg} canvases=${canvases} touch_checked=${touchChecked} range_changed=${valueChanged} output_changed=${outputChanged} script_errors=${errors} external_requests_blocked=${blocked} success=${success}`);
    if(!success)process.exitCode=1;
  }catch(e){console.log(`RESULT browser_success=false phase=${phase} failure_type=${e?.name==='TimeoutError'?'TimeoutError':'Error'}`);process.exitCode=1;}
  finally{if(browser)await browser.close();}
})().catch(()=>{console.log('RESULT browser_success=false');process.exitCode=1;});
