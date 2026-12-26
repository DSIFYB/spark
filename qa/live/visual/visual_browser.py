"""Actual generated Spark sandbox pages. No remote resource loading; browser-only QA, not WebView."""
import base64, json, math, re, sys, pathlib
from playwright.sync_api import sync_playwright
def nmatch(s,n):
    return re.search(r'(?<![\d.,])'+re.escape(f'{n:.2f}').replace(r'\.',r'[.,]')+r'(?!\d)',s) is not None
def scene(f):
    return f.evaluate("""() => ({text: document.body.innerText+' '+Array.from(document.querySelectorAll('svg text')).map(e=>e.textContent).join(' '),svg: Array.from(document.querySelectorAll('svg')).map(e=>e.outerHTML),circle: Array.from(document.querySelectorAll('circle')).map(e=>[e.getAttribute('r'),e.getAttribute('cx'),e.getAttribute('cy')]),bodyWidth:document.documentElement.scrollWidth, viewport:document.documentElement.clientWidth, shapes:document.querySelectorAll('svg path,svg line,svg rect,svg circle,svg ellipse,svg polygon,svg polyline').length,controls: Array.from(document.querySelectorAll('button,input,select')).map(e=>({label:e.textContent||e.getAttribute('aria-label')||e.value||'',type:e.type,width:e.getBoundingClientRect().width,height:e.getBoundingClientRect().height}))})""")
def run(page, path, theme):
    errors=[];blocked=[]
    page.on('pageerror',lambda e: errors.append(str(e)[:160]))
    page.on('console',lambda msg:errors.append(msg.text[:160]) if msg.type=='error' else None)
    page.route('**/*',lambda route: (blocked.append(route.request.resource_type),route.abort()))
    page.goto('data:text/html;base64,'+base64.b64encode(path.read_bytes()).decode(),wait_until='load',timeout=12000)
    page.wait_for_function('window.__lumenWidgetHeight > 0',timeout=5000)
    intrinsic=page.evaluate('window.__lumenWidgetHeight')
    page.set_viewport_size({'width':360,'height':max(220,min(1200,int(intrinsic)+2))})
    page.evaluate("(theme)=>document.body.style.backgroundColor=theme==='dark'?'#171717':'#ffffff'",theme)
    page.wait_for_timeout(300)
    f=next(x for x in page.frames if x.parent_frame)
    start=scene(f)
    task=path.name[:3]
    checks={'nonempty':bool(start['text'].strip() or start['shapes']), 'no_horizontal_overflow':start['bodyWidth']<=start['viewport']+2,'has_shapes':start['shapes']>0}
    page.screenshot(path=str(path.with_suffix('.png')),timeout=10000)
    if task=='V02':
        labels=start['text'].lower()
        checks['axis_labels']='x' in labels and 'y' in labels
        checks['minimum_five_point_markers']=len(start['circle'])>=5
    elif task=='V03':
        slider=f.locator('input[type=range]').first
        if slider.count():
            checks['initial_radius']=float(slider.input_value())==3
            checks['initial_numbers']=nmatch(start['text'],2*math.pi*3) and nmatch(start['text'],math.pi*9)
            # actual browser dispatch to authored input, not a mock DOM
            slider.fill('5');page.wait_for_timeout(180); post=scene(f)
            checks['radius_five_numbers']=nmatch(post['text'],2*math.pi*5) and nmatch(post['text'],math.pi*25)
            checks['drawing_changes']=post['svg']!=start['svg'] or post['circle']!=start['circle']
            slider.fill('8');page.wait_for_timeout(200); last=scene(f)
            checks['radius_eight_numbers']=nmatch(last['text'],2*math.pi*8) and nmatch(last['text'],math.pi*64)
            checks['no_overflow_at_max']=last['bodyWidth']<=last['viewport']+2
            page.screenshot(path=str(path.with_name(path.stem+'.max.png')))
        else:checks['slider_present']=False
    elif task=='V04':
        checks['initial_values']=all(re.search(r'(?<!\d)'+str(n)+r'(?!\d)',start['text']) for n in (20,40,60))
        buttons=f.get_by_role('button',name=re.compile(r'%|процент|относит|percent',re.I))
        radio=f.get_by_text(re.compile(r'^\s*(?:%|Проценты|В процентах|Доля)\s*$',re.I))
        if buttons.count():
            buttons.first.click(timeout=2000)
        elif radio.count():
            radio.first.click(timeout=2000)
        elif f.locator('input[type=checkbox]').count():
            f.locator('input[type=checkbox]').first.check()
        elif f.locator('select').count():
            sel=f.locator('select').first
            opts=sel.locator('option').all_text_contents()
            ix=next((i for i,t in enumerate(opts) if re.search(r'%|процент|percent',t,re.I)),None)
            if ix is not None:sel.select_option(index=ix)
        page.wait_for_timeout(380);end=scene(f)
        checks['percentage_values']=nmatch(end['text'],16.67) and nmatch(end['text'],33.33) and bool(re.search(r'(?<!\d)50(?:[.,]00)?\s*%',end['text']))
        checks['text_changes']=end['text']!=start['text']
        checks['no_overflow_after']=end['bodyWidth']<=end['viewport']+2
        page.screenshot(path=str(path.with_name(path.stem+'.percent.png')))
    return {'id':task,'theme':theme,'intrinsic_height':intrinsic,'checks':checks,'errors':errors,'blocked_resource_count':len(blocked),'text_sample':start['text'][:600], 'controls':start['controls'],'pass':all(checks.values()) and not errors and not blocked}
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path='/usr/bin/chromium',args=['--no-sandbox','--disable-background-networking','--disable-gpu'])
    for d in map(pathlib.Path,sys.argv[1:]):
        if not d.exists():continue
        results=[]
        for path in sorted(d.glob('V*.html')):
            theme='dark' if '.dark.' in path.name else 'light'
            context=browser.new_context(viewport={'width':360,'height':600},is_mobile=True,has_touch=True,color_scheme=theme)
            page=context.new_page()
            try:res=run(page,path,theme)
            except Exception as e:res={'id':path.name[:3],'theme':theme,'pass':False,'runner_error':str(e)[:220]}
            finally:context.close()
            results.append(res);print(d.name,res['id'],theme,res.get('pass'),res.get('checks'),res.get('runner_error',''),flush=True)
        (d/'browser-results.json').write_text(json.dumps(results,ensure_ascii=False,indent=2))
    browser.close()
