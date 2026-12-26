"""Check actual Spark sandbox frames in offline Chromium, independently of model receipts."""
import json, re, os, shutil, sys
from pathlib import Path
from playwright.sync_api import sync_playwright
from score_visual_v3 import score, score_graph, score_snapshots

# Convert displayed coordinates to root viewBox units. Include ancestor and CSS transforms.
SNAPSHOT = r"""authored => {
 const roots=document.querySelectorAll('svg');
 if(roots.length!==1)throw Error('expected one SVG');
 const svg=roots[0], children=[], box=svg.getBoundingClientRect();
 const visible=e=>e.checkVisibility({opacityProperty:true,visibilityProperty:true});
 if(!visible(svg)||box.width<1||box.height<1||(!authored&&(box.left<-.5||box.right>innerWidth+.5||
    document.documentElement.scrollWidth>innerWidth+1)))throw Error('widget outside viewport');
 const inverse=svg.getScreenCTM().inverse();
 for(const e of svg.querySelectorAll('line,polyline,path,text,circle')){
  if(!visible(e)||e.closest('defs,clipPath,mask,marker,symbol,pattern'))continue;
  const tag=e.localName, style=getComputedStyle(e), m=inverse.multiply(e.getScreenCTM());
  const point=(x,y)=>new DOMPoint(x,y).matrixTransform(m);
  const emit=(tag,attrs,text='')=>children.push({tag,attrs,text,children:[]});
  const rect=e.getBoundingClientRect();
  const stroke=style.stroke!=='none' && style.stroke!=='rgba(0, 0, 0, 0)' &&
    +style.strokeOpacity>0 && parseFloat(style.strokeWidth)>0;
  if(tag==='circle'||tag==='text'){
   if(!stroke && (style.fill==='none'||style.fill==='rgba(0, 0, 0, 0)'||+style.fillOpacity===0))continue;
   if(rect.width<=0||rect.height<=0||(!authored&&(rect.left<box.left-1||rect.right>box.right+1||
      rect.top<box.top-1||rect.bottom>box.bottom+1)))throw Error('clipped marker or label');
   if(tag==='circle'){
    const a=Math.hypot(m.a,m.b), b=Math.hypot(m.c,m.d);
    if(Math.abs(a-b)>.001||Math.abs(m.a*m.c+m.b*m.d)>.001)throw Error('distorted circle');
    const p=point(parseFloat(style.cx),parseFloat(style.cy));
    emit(tag,{cx:p.x,cy:p.y,r:a*parseFloat(style.r)});
   }else{
    const p=point(e.x.baseVal[0]?.value||0,e.y.baseVal[0]?.value||0);
    emit(tag,{x:p.x,y:p.y},e.textContent.trim());
   }
  }else if(stroke){
   const line=(p,q)=>emit('line',{x1:p.x,y1:p.y,x2:q.x,y2:q.y});
   if(tag==='line')line(point(e.x1.baseVal.value,e.y1.baseVal.value),point(e.x2.baseVal.value,e.y2.baseVal.value));
   if(tag==='polyline'){
    const pts=Array.from(e.points,p=>point(p.x,p.y));
    for(let i=1;i<pts.length;i++)line(pts[i-1],pts[i]);
   }
   if(tag==='path'){
    // Chromium serializes the computed path with explicit commands.
    // Never approximate a bent path by the chord between its endpoints.
    const d=style.d.match(/^path\("([^"]+)"\)$/)?.[1];
    if(!d || /[a-df-gi-kn-uw-z]/i.test(d))continue;
    let x=0,y=0;
    for(const segment of d.match(/[mlhv][^mlhv]*/gi)||[]){
     const cmd=segment[0], op=cmd.toUpperCase(), relative=cmd!==op;
     const values=segment.slice(1).trim().split(/[ ,]+/).map(Number);
     if(!values.every(Number.isFinite)||values.length!==('HV'.includes(op)?1:2))break;
     const start=point(x,y);
     if(op!=='V')x=values[0]+(relative?x:0);
     if(op!=='H')y=values.at(-1)+(relative?y:0);
     if(op!=='M')line(start,point(x,y));
    }
   }
  }
 }
 return {tag:'svg',attrs:{viewbox:svg.getAttribute('viewBox')},children,text:document.body.innerText};
}"""

def authored_markup(wrapped):
    # Independent copy of the exact Spark sandbox; turn off only the trusted
    # app-owned automatic fitting invocation after the rendered browser test.
    # No authored JavaScript, content, CSP, or measurement bridge is rewritten.
    hook="if(!b)return;\n  fitDiagrams();\n  const rect=b.getBoundingClientRect();"
    if wrapped.count(hook)!=1:raise ValueError("unverified authored geometry: fitting hook not unique")
    return wrapped.replace(hook,"if(!b)return;\n  /* QA: preserve authored geometry */\n  const rect=b.getBoundingClientRect();",1)

def inspect(browser,run,case,negative=False,authored=False,reverse=False):
    checks,details={},{}
    for width,dark in [(320,reverse),(411,not reverse)]:
        theme='dark' if dark else 'light'
        ctx=browser.new_context(viewport=dict(width=width,height=820),color_scheme=theme,
                                offline=True,service_workers='block',accept_downloads=False)
        try:
            ctx.route('**/*',lambda route:route.abort())
            page=ctx.new_page()
            page.set_default_timeout(12000)
            path=run/(case+('.dark' if dark else '')+'.html')
            wrapped=path.read_text()
            page.set_content(authored_markup(wrapped) if authored else wrapped)
            frame=page.locator('iframe#lumen-widget').element_handle().content_frame()
            frame.wait_for_selector('svg')
            page.wait_for_function('window.__lumenWidgetHeight > 0')
            page.add_style_tag(content='body{background:'+('#141517' if dark else '#f7f8f9')+'!important}')
            def snap():
                frame.evaluate('() => new Promise(done=>requestAnimationFrame(()=>requestAnimationFrame(()=>done(true))))')
                return frame.evaluate(SNAPSHOT,authored)
            if case=='V02':
                tree=snap()
                c,d=score_graph(tree,browser=True)
                c['static']=frame.locator('input,button,animate,animateTransform').count()==0 and frame.evaluate('document.getAnimations().length')==0
                if negative and not authored:
                    origin=frame.locator('text').filter(has_text=re.compile('^0$'))
                    origin.evaluate("(e)=>e.setAttribute('transform','translate(-50 0)')")
                    if all(score_graph(snap(),browser=True)[0].values()):raise ValueError('bad origin accepted')
                    origin.evaluate("(e)=>e.removeAttribute('transform')")
                    frame.locator('circle').nth(2).evaluate("(e)=>e.setAttribute('transform','translate(12 0)')")
                    if all(score_graph(snap(),browser=True)[0].values()):raise ValueError('bad graph accepted')
                    frame.locator('circle').nth(2).evaluate("(e)=>e.removeAttribute('transform')")
            else:
                slider=frame.locator('input[type=range]')
                if not slider.is_visible() or not slider.is_enabled():raise ValueError('slider unavailable')
                states={'slider':slider.evaluate('e=>({min:e.min,max:e.max,value:e.value})'),'initial':snap()}
                for r in (3,5,8):
                    slider.fill(str(r))
                    states['r'+str(r)]=snap()
                c,d=score_snapshots(states)
                if negative and not authored:
                    states['r5']['text']='31.42 78.55'
                    if all(score_snapshots(states)[0].values()):raise ValueError('bad area accepted')
                if negative and authored:
                    # Deliberately clip the largest r8 circle while keeping its
                    # arithmetic/geometry unchanged. App fitting is disabled in
                    # this isolated frame; the old authored viewBox gate must fail.
                    svg=frame.locator('svg')
                    original=svg.get_attribute('viewBox')
                    largest=max(states['r8']['children'],key=lambda x:float(x['attrs'].get('r',0)) if x['tag']=='circle' else 0)
                    a=largest['attrs'];side=float(a['r']);cx=float(a['cx']);cy=float(a['cy'])
                    svg.evaluate("(e,v)=>e.setAttribute('viewBox',v)",f"{cx-side/2} {cy-side/2} {side} {side}")
                    bad=dict(states,r8=snap())
                    if score_snapshots(bad)[0]['r8_all_circles_visible']:raise ValueError('authored clipping accepted')
                    svg.evaluate("(e,v)=>e.setAttribute('viewBox',v)",original)
            checks.update({f'{width}_{k}':v for k,v in c.items()})
            details[theme]=d
            height=page.evaluate('Math.min(innerHeight,window.__lumenWidgetHeight+8)')
            if not authored:page.screenshot(path=str(run/f'{case}-{theme}{width if reverse else ""}.png'),clip=dict(x=0,y=0,width=width,height=height))
        finally:
            ctx.close()
    return checks,details

def inspect_both(browser,run,case,negative=False):
    rendered,rendered_details=inspect(browser,run,case,negative)
    authored,authored_details=inspect(browser,run,case,negative,authored=True)
    return {**rendered,**{"authored_"+k:v for k,v in authored.items()}}, {"rendered":rendered_details,"authored":authored_details}

def main(run,replay):
    with sync_playwright() as pw:
        browser=pw.chromium.launch(executable_path=os.getenv('CHROMIUM') or shutil.which('chromium'))
        results=[]
        for case in ('V02','V03'):
            if replay:
                checks,details=inspect_both(browser,run,case,True)
                row={'id':case,'pass':all(checks.values()),'checks':checks,'details':details}
            else:
                row=score(run,case,lambda p,k:inspect_both(browser,p,k))
            row['verification']='Chromium '+browser.version
            print(case,row['pass'],[k for k,v in row['checks'].items() if not v])
            results.append(row)
        browser.close()
    cfg={} if replay else json.loads((run/'run-config.json').read_text())
    release=(cfg.get('effort')=='high' and cfg.get('model')=='deepseek-v4.1-flash-1214'
        and cfg.get('selected_ids')==['V02','V03'] and cfg.get('planned_tasks')==2
        and cfg.get('dataset_sha256')=='e6cd89e81b5d84286725d0b697653210db4266142cb52ae6e5e6d0e1340e235a')
    passed=all(row['pass'] for row in results)
    out=dict(release_gate_run=release,results=results,browser_verified=passed,authored_geometry_required=True,replay=replay)
    (run/'browser-results.json').write_text(json.dumps(out,indent=2))
    return 0 if passed and (release or replay) else 1

if __name__=='__main__':
    sys.exit(main(Path(sys.argv[1]),sys.argv[2:]==['--replay']))
