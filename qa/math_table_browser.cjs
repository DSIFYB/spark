/* Actual bundled KaTeX in Chromium, NOT a test of Android WebView or a phone. */
const assert=require("node:assert/strict");
const fs=require("node:fs");
const path=require("node:path");
const { chromium }=require("playwright");
const dir=path.resolve(__dirname,".tmp/math-table");
const url="https://appassets.androidplatform.net/lumen-math/index.html";
(async()=>{
 const browser=await chromium.launch({executablePath:process.env.LUMEN_CHROMIUM||"/usr/bin/chromium", args:["--no-sandbox","--disable-background-networking","--disable-gpu"]});
 try {
  let checked=0;
  for (const [file, widths] of [
    ...[17,22,28,34].flatMap(n=>["light","dark"].map(theme=>[`table-${n}-${theme}.html`,[390,320,280,620,360]])),
    ["table-ragged.html",[390,280]]
  ]) {
   const page=await browser.newPage({viewport:{width:widths[0],height:840},isMobile:true,hasTouch:true,deviceScaleFactor:1});
   const external=[],errors=[];
   const body=fs.readFileSync(path.join(dir,file),"utf8");
   page.on("pageerror",error=>errors.push(String(error)));
   await page.route("**/*",route=>route.request().url()===url?route.fulfill({status:200,contentType:"text/html; charset=utf-8",body}):(external.push(route.request().url()),route.abort()));
   await page.goto(url);
   await page.waitForFunction(()=>window.__lumenMathReady===true);
   await page.evaluate(()=>document.fonts.ready);
   for(const width of widths){
    await page.setViewportSize({width,height:840});
    await page.waitForTimeout(100);
    const r=await page.evaluate(()=>{
      const h=window.__lumenMathFitHeight();
      const bounds=e=>{const b=e.getBoundingClientRect();return {left:b.left,right:b.right,top:b.top,bottom:b.bottom,width:b.width,height:b.height};};
      const table=document.querySelector(".math-table");
      const compact=table.classList.contains("math-table-compact");
      const rows=[...table.querySelectorAll(compact?"tbody tr":"tr")].map(tr=>({b:bounds(tr),cells:[...tr.cells].map(td=>({b:bounds(td),lines:[...td.querySelectorAll(".math-cell-line")].filter(line=>line.getBoundingClientRect().height>0).map(line=>({b:bounds(line),glyphs:[...line.querySelectorAll(".katex-html .katex-base,.katex-html .base")].map(bounds),texts:[...line.querySelectorAll(".math-cell-text")].flatMap(text=>[...text.getClientRects()].map(b=>({left:b.left,right:b.right,top:b.top,bottom:b.bottom,height:b.height}))),scale:[...line.querySelectorAll(".math-fit-viewport")].map(el=>Number(el.dataset.scale))}))}))}));
      return {h,compact,documentWidth:document.documentElement.clientWidth,scrollWidth:document.documentElement.scrollWidth,
        table:bounds(table),rows,tableFallback:table.querySelectorAll(".math-source-fallback").length,
        allFallback:document.querySelectorAll(".math-source-fallback").length,
        boxes:document.querySelectorAll(".fbox").length,mathmlBoxes:document.querySelectorAll('menclose[notation="box"]').length,
        mathmlTable:!!document.querySelector(".math-block mtable"),cellText:[...table.querySelectorAll(".math-cell-text")].map(el=>el.textContent),
        actualWidth:window.innerWidth};
    });
    const label=`${file} width=${width}`;
    assert.equal(r.actualWidth,width,label);
    assert.ok(r.h>0,label+" measured height");
    if(file==="table-17-light.html"&&width===360)assert.equal(r.compact,false,label+" ordinary phone uses proper columns");
    if(file==="table-34-light.html"&&width===360)assert.equal(r.compact,true,label+" accessible large font uses labeled records");
    assert.ok(r.table.left>=0&&r.table.right<=width+1,label+" table width");
    assert.ok(r.scrollWidth<=r.documentWidth+2,label+" no viewport overflow");
    assert.equal(r.tableFallback,0,label+" no raw table syntax");
    assert.equal(r.allFallback,0,label+" no raw formulas");
    assert.equal(r.rows.length,(file==="table-ragged.html"?7:6)-(r.compact?1:0),label+" exact row count");
    assert.equal(r.boxes,1,label+" only intentional nested math box is drawn");
    assert.equal(r.mathmlBoxes,1,label+" final answer has no MathML box either");
    assert.ok(r.mathmlTable,label+" numerical array retains proper KaTeX matrix MathML");
    assert.ok(r.cellText.some(s=>s.includes("в типе ниже")),label+" exact screenshot row text");
    for(let i=0;i<r.rows.length;i++){
      const row=r.rows[i];
      if(i)assert.ok(row.b.top>=r.rows[i-1].b.bottom-1,label+" disjoint rows");
      for(const cell of row.cells){
        for(let l=0;l<cell.lines.length;l++){
          const line=cell.lines[l];
          if(l)assert.ok(line.b.top>=cell.lines[l-1].b.bottom-1,label+" disjoint multiline label");
          assert.ok(line.b.top>=cell.b.top-1&&line.b.bottom<=cell.b.bottom+1,label+" cell contains row line");
          for(const glyph of [...line.glyphs,...line.texts]){
            assert.ok(glyph.left>=cell.b.left-1&&glyph.right<=cell.b.right+1,label+" glyph within cell "+JSON.stringify({glyph,cell:cell.b}));
            assert.ok(glyph.top>=cell.b.top-2&&glyph.bottom<=cell.b.bottom+2,label+" glyph height within cell");
          }
        }
      }
    }
    assert.deepEqual(external,[]);assert.deepEqual(errors,[]);
    if(width===360&&[17,22,34].some(n=>file===`table-${n}-light.html`))await page.screenshot({path:path.join(dir,file.replace(".html","-360.png")),fullPage:true});
    if(width===280&&file==="table-22-dark.html")await page.screenshot({path:path.join(dir,"table-22-dark-280.png"),fullPage:true});
    checked++;
   }
   await page.close();
  }
  console.log(`PASS: ${checked} Chromium width/font/theme/resize configurations; all cells and rows disjoint, no horizontal overflow/raw formulas, only nested box and original numerical array retained.`);
 } finally {await browser.close();}
})().catch(err=>{console.error(err);process.exitCode=1;});
