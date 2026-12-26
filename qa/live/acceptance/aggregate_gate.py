"""Aggregate frozen lane reports. Manual semantic audits must be recorded explicitly."""
import argparse,json,pathlib,hashlib
MODEL="deepseek-v4.1-flash-1214"

def index(rows,key):
    result={}
    for row in rows:
        if row[key] in result:raise ValueError("duplicate "+row[key])
        result[row[key]]=row
    return result

def clean_rounds(path,count):
    if not path.is_file() or count<=0:return False
    rows=[json.loads(line) for line in path.read_text().splitlines()]
    return len(rows)==count and all(x.get("sent_effort")=="high" and x.get("truncated") is False
        and x.get("model_conflict") is False and x.get("success") is True for x in rows)
from gate_score import score

def visual_required(gate_id):
    common={"actual_committed_task","actual_complete_rounds","actual_projection_receipt","actual_spark_projection"}
    graph={"five_markers","markers_visible","axis_names","equation_label","five_affine_coordinates",
        "x_axis_drawn","y_axis_drawn","tick_labels_x_0_to_4","tick_labels_y_2_to_8","actual_slope_line_through_all_five","static"}
    radius={"range_1_to_8_initial_3","radius_geometry_grows"} | {
        f"{state}_{check}" for state in ("initial","r3","r5","r8") for check in (
        "correct_numbers","all_circles_visible","all_line_endpoints_in_viewBox","text_anchors_in_viewBox","radius_segment_matches_circle")}
    cases=graph if gate_id=="V01" else radius if gate_id=="V02" else set()
    return common | {f"{authored}{width}_{case}" for authored in ("","authored_") for width in (320,411) for case in cases}

def visual_checks_pass(gate_id,checks):
    # A true flag without both complete geometrical check sets is not evidence.
    return isinstance(checks,dict) and visual_required(gate_id)<=checks.keys() and all(v is True for v in checks.values())
def read(p):
    try:return json.loads(p.read_text())
    except FileNotFoundError:return None
def records(prefix,sha,manual):
    p=pathlib.Path(prefix)
    def f(lane,name):return pathlib.Path(str(p)+'-'+lane)/name
    def case(id,ok,evidence,reason=None):
        if ok and not all(e.is_file() and e.stat().st_size>0 for e in evidence):
            ok=False
            reason="missing evidence"
        status="NOT_RUN" if ok is None else "PASS" if ok else "FAIL"
        return dict(id=id,candidate_sha256=sha,status=status,all_required_checks_pass=ok is True,evidence=[str(e) for e in evidence],reason=reason)
    out=[]
    manifest=read(p.parent/"live-run.json")
    if manifest!=dict(candidate_sha256=sha,model=MODEL,effort="high",prefix=p.name):
        raise ValueError("missing or mixed live run")
    if hashlib.sha256((p.parent/"app.jar").read_bytes()).hexdigest()!=sha:
        raise ValueError("candidate mismatch")
    c=read(f("code","summary.json")); cs=index(c.get("cases",[]),"scenario") if c else {}
    for id,scenario in [('C01','C1_new_run'),('C02','C2_read_patch_run'),('C03','C3_multifile_run')]:
        x=cs.get(scenario)
        ok=None if x is None else c.get("mode")=="live" and x==read(f("code",scenario+"/result.json")) and x.get("model")==MODEL and x.get("pass") is True and x.get("effort")=="high" and bool(x.get("checks")) and all(x['checks'].values()) and x.get('rounds',0)>0 and x.get('actual_high_rounds')==x.get('rounds')
        out.append(case(id,ok,[f("code",scenario+"/result.json")],None if ok else "code file/run/functional oracle"))
    for id,lane,field in [('D01','blind','automated_pass'),('D02','format','full_strict_pass'),('D03','retrieval','strict_pass')]:
        score_name='score-v4b.json' if id=='D03' else 'score.json'
        x=read(f(lane,score_name));r=read(f(lane,'result.json'))
        ok=None if not x or not r else x.get(field) is True and r.get('model')==MODEL and r.get('model_conflict') is False and r.get('timeout') is False and clean_rounds(f(lane,'rounds.jsonl'),r.get('rounds',0)) and r.get('committed') is True and not r.get('failed') and r.get('effort')=='high' and r.get('rounds',0)>0 and r['rounds']==r.get('confirmed_effort_rounds') and (id=='D02' or manual.get(id) is True)
        out.append(case(id,ok,[f(lane,score_name),f(lane,'result.json')],None if ok else "document evidence/content/format or manual audit"))
    tf=f('tools','tasks.jsonl')
    ts=index(map(json.loads,tf.read_text().splitlines()),'id') if tf.exists() else {}
    for id in ('T01','T02','T03','T04','T05'):
        x=ts.get(id)
        ok=None if not x else x.get('model')==MODEL and x.get('round_count',0)>0 and x.get('committed') is True and x.get('model_alias_conflict') is False and x.get('answer_check') is True and x.get('status')=='ok' and x.get('all_rounds_clean') is True and x.get('expected_tool_present') is True and x.get('actual_high_rounds')==x.get('round_count') and (id not in ('T01','T02') or manual.get(id) is True)
        out.append(case(id,ok,[tf,f('tools','rounds.jsonl'),f('tools','tools.jsonl')],None if ok else "tool/result/fact exactness or manual source check"))
    visual_name='browser-results.json'
    v=read(f('visual',visual_name))
    vs=index(v.get("results",[]),"gate_id") if v else {}
    for id in ("V01","V02"):
        x=vs.get(id)
        ok=None if not x else v.get('release_gate_run') is True and v.get('browser_verified') is True and v.get('authored_geometry_required') is True and v.get('replay') is False and x.get('pass') is True and visual_checks_pass(id,x.get('checks'))
        out.append(case(id,ok,[f('visual',visual_name)],None if ok else "widget semantic/geometry/receipt oracle"))
    return out
def main():
    p=argparse.ArgumentParser();p.add_argument('prefix');p.add_argument('candidate_sha');p.add_argument('manual',type=pathlib.Path);p.add_argument('out',type=pathlib.Path);a=p.parse_args()
    x=score(records(a.prefix,a.candidate_sha,json.loads(a.manual.read_text())),a.candidate_sha)
    a.out.write_text(json.dumps(x,ensure_ascii=False,indent=2))
    print(json.dumps({k:x[k] for k in ('passed','mandatory','percent','host_gate_pass','release_ready')},ensure_ascii=False))
    print(' '.join(f"{e['id']}={e['status']}" for e in x['cases']))
    if not x['host_gate_pass']:raise SystemExit(1)
if __name__=='__main__':main()
