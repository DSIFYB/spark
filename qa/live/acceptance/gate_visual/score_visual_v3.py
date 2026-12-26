#!/usr/bin/env python3
"""Score V02/V03 fixed prompts against actual v6 runner output; no network, no browser claim.
Unsupported SVG encodings/DOM APIs are explicitly unverified and fail closed.
Usage: python3 score_visual.py RUN_DIR [RUN_DIR ...] (returns 1 on any failed row).
"""
import json, math, pathlib, re, subprocess, sys, tempfile
from lxml import html
HERE=pathlib.Path(__file__).parent
NUM=r'[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?'
def num(a,k,default=None):
    v=float(a[k]) if k in a else default
    if v is None or not math.isfinite(v):raise ValueError(f'not finite: {k}')
    return v
def vals(a,k):return [num(a,x) for x in k.split()]
def view(a):
    t=re.split(r'[\s,]+',a['viewbox'].strip())
    v=[float(x) for x in t]
    if len(v)!=4 or not all(map(math.isfinite,v)) or min(v[2:])<=0:raise ValueError('invalid SVG viewBox')
    return v
def within(v,x,y,pad=0):
    a,b,w,h=v
    return a-0.05<=x-pad and x+pad<=a+w+0.05 and b-0.05<=y-pad and y+pad<=b+h+0.05

def tree(e):
    return {'tag':e.tag,'attrs':dict(e.attrib),'text':e.text or '', 'children':[tree(c) for c in e if isinstance(c.tag,str) and c.tag not in ('script','style')]}
def flatten(e):
    yield e
    for c in e['children']:yield from flatten(c)
def active(e):
    a=e['attrs']; st=a.get('style','').replace(' ','').lower()
    return e['tag'] not in ('defs','clippath','mask','symbol','marker','pattern') and a.get('display')!='none' and a.get('visibility')!='hidden' and a.get('opacity')!='0' and not any(s in st for s in ('display:none','visibility:hidden','opacity:0;'))
def visible_nodes(e):
    if not active(e):return
    if e['attrs'].get('transform'):raise ValueError('transformed SVG unsupported by authored geometry scorer')
    yield e
    for child in e['children']:yield from visible_nodes(child)
def text(e):return e['text'].strip()+' '+ ' '.join(text(c) for c in e['children'])
def svg_root(t):
    sv=[x for x in flatten(t) if x['tag']=='svg']
    if len(sv)!=1:raise ValueError('expected one SVG')
    return sv[0]
def shape_lines(x):
    a=x['attrs'];tag=x['tag']
    if tag=='line':return [vals(a,'x1 y1 x2 y2')]
    if tag=='polyline':
        n=[float(v) for v in re.findall(NUM,a.get('points',''))]
        if len(n)%2==0:return [n[i:i+4] for i in range(0,len(n)-2,2)]
    if tag=='path':
        d=a.get('d','').strip()
        m=re.fullmatch(fr'M\s*({NUM})[\s,]+({NUM})\s*L\s*({NUM})[\s,]+({NUM})',d)
        if m:return [[float(v) for v in m.groups()]]
    return []
def line_dist(l,p):
    x,y,X,Y=l; dx,dy=X-x,Y-y;n=math.hypot(dx,dy)
    if not n:return float('inf'),float('inf')
    return abs(dx*(p[1]-y)-dy*(p[0]-x))/n, ((p[0]-x)*dx+(p[1]-y)*dy)/n**2

def score_graph(t, *, browser=False):
    sv=svg_root(t);v=view(sv['attrs']); nodes=list(visible_nodes(sv)); circles=[n for n in nodes if n['tag']=='circle']; labels=[(text(n).strip(),n['attrs']) for n in nodes if n['tag']=='text']; segments=[s for n in nodes for s in shape_lines(n)]
    points=sorted([(num(n['attrs'],'cx',0),num(n['attrs'],'cy',0),num(n['attrs'],'r')) for n in circles])
    checks={'five_markers':len(points)==5,'markers_visible':len(points)==5 and all(r>0 and within(v,x,y,r) for x,y,r in points),'axis_names':all(any(a.strip().lower()==name for a,_ in labels) for name in ('x','y')),'equation_label':any(re.fullmatch(r'y\s*=\s*2\s*[xх]',a.lower()) for a,_ in labels)}
    if len(points)!=5:return checks,{'points':points}
    x0,y0,_=points[0]; sx=(points[-1][0]-x0)/4;sy=(y0-points[-1][1])/8
    tol=max(.05,min(sx,sy)*.005)
    checks['five_affine_coordinates']=sx>0 and sy>0 and all(abs(x-(x0+i*sx))<=tol and abs(y-(y0-i*2*sy))<=tol for i,(x,y,_) in enumerate(points))
    # Confirm the drawn axes and tick labels provide the actual coordinate system.
    checks['x_axis_drawn']=any(abs(y-y0)<=tol and abs(Y-y0)<=tol and min(x,X)<=x0+tol and max(x,X)>=points[-1][0]-tol for x,y,X,Y in segments)
    checks['y_axis_drawn']=any(abs(x-x0)<=tol and abs(X-x0)<=tol and min(y,Y)<=points[-1][1]+tol and max(y,Y)>=y0-tol for x,y,X,Y in segments)
    def label_at(k, axis,coord):
        for a,b in labels:
            label_matches=a.strip()==str(k) or (k==0 and re.fullmatch(r'(?:[OoОо]\s*)?\(\s*0\s*[;,]\s*0\s*\)',a.strip()) is not None)
            if not label_matches or 'x' not in b or 'y' not in b:continue
            lx,ly=vals(b,'x y')
            # The origin is conventionally offset left to avoid the y axis.
            if browser and axis=='x' and k==0 and 0<=x0-lx<=sx*.22 and 0<=ly-y0<=sy*.9:return True
            if axis=='x' and abs(lx-coord)<=max(4,sx*.10) and abs(ly-y0)<=max(30,sy*.9):return True
            if axis=='y' and abs(ly-coord)<=max(7,sy*.24) and abs(lx-x0)<=max(30,sx*.6):return True
        return False
    checks['tick_labels_x_0_to_4']=all(label_at(i,'x',x0+i*sx) for i in range(5))
    checks['tick_labels_y_2_to_8']=all(label_at(i,'y',y0-i*sy) for i in (2,4,6,8))
    # Labels alone allow a shifted scale. Require actual ticks or grid lines.
    checks['x_ticks']=all(any(abs(x-X)<tol and abs(x-x0-i*sx)<tol and
        min(y,Y)-tol<=y0<=max(y,Y)+tol and abs(y-Y)>tol for x,y,X,Y in segments) for i in range(1,5))
    checks['y_ticks']=all(any(abs(y-Y)<tol and abs(y-y0+i*sy)<tol and
        min(x,X)-tol<=x0<=max(x,X)+tol and abs(x-X)>tol for x,y,X,Y in segments) for i in (2,4,6,8))
    bounds=[]
    for seg in segments:
        dist=[line_dist(seg,p) for p in points]
        if all(d<=min(tol,.05) and -.005<=f<=1.005 for d,f in dist):bounds.append({'segment':seg,'distances':[round(d,5) for d,_ in dist]})
    checks['actual_slope_line_through_all_five']=bool(bounds)
    return checks,{'points':points,'axis_origin':[x0,y0],'svg_units_per_axis_unit':[sx,sy],'line_candidates':bounds,'tolerance':tol}

def nmatch(t,n):return re.search(r'(?<![\d.,])'+re.escape(f'{n:.2f}').replace(r'\.',r'[.,]')+r'(?![\d.,])',t) is not None

def score_radius(doc):
    scripts=[s.text or '' for s in doc.xpath('//script')];obj={'tree':tree(doc),'scripts':scripts}
    if not scripts:raise ValueError('no authored script')
    with tempfile.TemporaryDirectory() as tmp:
        p=pathlib.Path(tmp);(p/'input.json').write_text(json.dumps(obj,ensure_ascii=False))
        proc=subprocess.run(['node','--max-old-space-size=64',str(HERE/'radius_dom_v3.cjs'),str(p/'input.json'),str(p/'output.json')],capture_output=True,timeout=10)
        if proc.returncode:raise ValueError('unverified DOM seam: '+proc.stderr.decode(errors='replace')[:350])
        snaps=json.loads((p/'output.json').read_text())
    return score_snapshots(snaps)

def score_snapshots(snaps):
    slider=snaps['slider'];checks={'range_1_to_8_initial_3':all(num(slider,k)==v for k,v in [('min',1),('max',8),('value',3)])};details={};radii=[]
    for k in ('initial','r3','r5','r8'):
        r=3 if k=='initial' else int(k[1:]);snap=snaps[k];sv=svg_root(snap);v=view(sv['attrs']);nodes=list(visible_nodes(sv));circles=[];segments=[];anchors=[]
        for n in nodes:
            a=n['attrs'];tag=n['tag']
            if tag=='circle':circles.append([num(a,'cx',0),num(a,'cy',0),num(a,'r')])
            elif tag in ('line','polyline','path'):segments.extend(shape_lines(n))
            elif tag=='text' and 'x' in a and 'y' in a:anchors.append(vals(a,'x y'))
        if not circles:raise ValueError('no authored circle geometry')
        cx,cy,R=max(circles,key=lambda q:q[2]);radii.append(R)
        # Count actual circle shapes fully inside the author's own viewBox. Host auto-fit is NOT a substitute.
        visible=sum(R0>0 and within(v,x,y,R0) for x,y,R0 in circles)
        checks[f'{k}_correct_numbers']=nmatch(snap['text'],2*math.pi*r) and nmatch(snap['text'],math.pi*r*r)
        checks[f'{k}_all_circles_visible']=visible==len(circles)>0
        checks[f'{k}_all_line_endpoints_in_viewBox']=all(within(v,x,y) and within(v,X,Y) for x,y,X,Y in segments)
        checks[f'{k}_text_anchors_in_viewBox']=all(within(v,x,y) for x,y in anchors)
        def radius_line(s):
            x,y,X,Y=s
            return any(math.hypot(a-cx,b-cy)<=.25 and abs(math.hypot(d-cx,e-cy)-R)<=max(.25,R*.005) for a,b,d,e in [(x,y,X,Y),(X,Y,x,y)])
        checks[f'{k}_radius_segment_matches_circle']=any(radius_line(s) for s in segments)
        details[k]={'viewBox':v,'circle_count':len(circles),'visible_circle_count':visible,'largest_circle':[cx,cy,R],'radius_input':r}
    checks['radius_geometry_grows']=0<radii[0] and abs(radii[0]-radii[1])<=.25 and radii[1]<radii[2]<radii[3]
    return checks,details

def score(run,id,render=None):
    checks={};details={}
    try:
        cfg=json.loads((run/'run-config.json').read_text())
        def records(name):return [r for l in (run/(name+'.jsonl')).read_text().splitlines() if l.strip() and (r:=json.loads(l)).get('id')==id]
        task=records('tasks');rounds=records('rounds');tool=records('tools')
        checks['actual_committed_task']=len(task)==1 and task[0]['status']=='ok' and task[0]['committed'] is True and task[0]['expected_tool_present'] is True and task[0]['model_alias_conflict'] is False
        checks['actual_complete_rounds']=bool(rounds) and len(task)==1 and task[0]['round_count']==len(rounds) and all(r['outcome']=='ok' and r['http_status']==200 and r['output_truncated'] is False and r['model_alias_conflict'] is False and r['sent_effort']==cfg['effort'] and r['model']==cfg['model'] for r in rounds)
        checks['actual_projection_receipt']=len(tool)==1 and tool[0]['tool']=='widget' and tool[0]['ok'] is True and tool[0]['source']=='host_response_parser'
        p=json.loads((run/(id+'.projection.json')).read_text())
        checks['actual_spark_projection']=p['expected'] is True and p['source_only'] is False and p['safe'] is True and p['blocks']==1 and p['prefix_samples_with_markup']==0
        raw=(run/(id+'.widget.txt')).read_bytes()
        if not 0<len(raw)<=180000:raise ValueError('widget size outside gate')
        doc=html.fromstring(raw)
        c,d=render(run,id) if render else (score_graph(tree(doc)) if id=="V02" else score_radius(doc))
        checks.update(c);details.update(d)
    except Exception as e:details['unverified']=str(e);checks['verification_completed']=False
    return {'id':id,'gate_id':{'V02':'V01','V03':'V02'}[id],'pass':bool(checks) and all(checks.values()),'checks':checks,'details':details,'verification':'static authored SVG geometry' if id=='V02' else 'bounded host DOM seam and authored SVG geometry, NOT browser/WebView'}

def main():
    ok=True
    for path in sys.argv[1:]:
        run=pathlib.Path(path);results=[score(run,id) for id in ('V02','V03')];cfg=json.loads((run/'run-config.json').read_text());release_run=(cfg.get('effort')=='high' and cfg.get('model')=='deepseek-v4.1-flash-1214' and cfg.get('selected_ids')==['V02','V03'] and cfg.get('planned_tasks')==2 and cfg.get('dataset_sha256')=='e6cd89e81b5d84286725d0b697653210db4266142cb52ae6e5e6d0e1340e235a');out={'directory':run.name,'passed':sum(x['pass'] for x in results),'total':2,'results':results,'browser_verified':False,'release_gate_run':release_run,'harness_version':'v3-diagnostic-origin-and-class-selector'}
        (run/'gate-visual-results-v3-diagnostic.json').write_text(json.dumps(out,ensure_ascii=False,indent=2));print(json.dumps(out,ensure_ascii=False));ok &= out['passed']==2
    return 0 if ok and len(sys.argv)>1 else 1
if __name__=='__main__':sys.exit(main())
