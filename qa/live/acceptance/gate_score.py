"""Frozen 13-case acceptance gate. Never treats absent/duplicate/skipped/unverified results as successes."""
import argparse, json, pathlib
IDS=tuple([f"C{i:02d}" for i in range(1,4)]+[f"D{i:02d}" for i in range(1,4)]+[f"T{i:02d}" for i in range(1,6)]+["V01","V02"])
def score(entries,candidate):
    if not isinstance(candidate,str) or not __import__('re').fullmatch(r'[0-9a-f]{64}',candidate):raise ValueError('candidate SHA256 required')
    results={}
    for e in entries:
        k=e.get("id")
        if k not in IDS or k in results:raise ValueError(f'unknown or duplicate case {k}')
        if e.get("candidate_sha256")!=candidate:raise ValueError(f'mixed candidate {k}')
        status=e.get("status")
        if status not in {"PASS","FAIL","BLOCKED","NOT_RUN"}:raise ValueError(f'invalid status {k}')
        if status=="PASS" and (not e.get("evidence") or e.get("all_required_checks_pass") is not True):
            raise ValueError(f'unproven pass {k}')
        results[k]=e
    for k in IDS:
        if k not in results:results[k]={"id":k,"candidate_sha256":candidate,"status":"NOT_RUN","all_required_checks_pass":False,"evidence":[]}
    ordered=[results[k] for k in IDS]
    passes=sum(x["status"]=="PASS" for x in ordered)
    return {"candidate_sha256":candidate,"mandatory":len(IDS),"passed":passes,"percent":round(passes/len(IDS)*100,2),"host_gate_pass":passes==len(IDS),"release_ready":False,"release_note":"Physical Android/WebView and APK acceptance independent; not asserted by host gate.", "cases":ordered}
def main():
    p=argparse.ArgumentParser()
    p.add_argument('--candidate-sha',required=True)
    p.add_argument('records',type=pathlib.Path)
    p.add_argument('--out',type=pathlib.Path)
    a=p.parse_args()
    entries=json.loads(a.records.read_text())
    output=score(entries,a.candidate_sha)
    t=json.dumps(output,ensure_ascii=False,indent=2)
    if a.out:a.out.write_text(t)
    print(t)
if __name__=="__main__":main()
