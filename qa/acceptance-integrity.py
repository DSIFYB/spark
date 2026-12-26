"""Meta-tests for result aggregation. No real model results are synthesized."""
from hashlib import sha256
from pathlib import Path
import tempfile, json, sys

sys.path.insert(0,str(Path(__file__).parent/'live/acceptance'))
from aggregate_gate import MODEL, records, score, visual_required, visual_checks_pass

def must_reject(action):
    try:
        action()
    except ValueError:
        return
    raise AssertionError("invalid results counted")

with tempfile.TemporaryDirectory() as directory:
    root=Path(directory)
    (root/'app.jar').write_bytes(b'test-only')
    key=sha256(b'test-only').hexdigest()
    prefix=root/'live'
    must_reject(lambda:records(prefix,key,{}))
    (root/'live-run.json').write_text(json.dumps(dict(prefix='live',model=MODEL,effort='high',candidate_sha256=key)))
    assert score(records(prefix,key,{}),key)['passed']==0
    code=root/'live-code'
    (code/'C1_new_run').mkdir(parents=True)
    row=dict(scenario='C1_new_run',model=MODEL,effort='high',rounds=1,actual_high_rounds=1,
             checks={'ok':True},**{'pass':True})
    (code/'C1_new_run/result.json').write_text(json.dumps(row))
    def write(mode,rows):
        (code/'summary.json').write_text(json.dumps(dict(mode=mode,cases=rows)))
    write('controlled_offline',[row])
    assert score(records(prefix,key,{}),key)['passed']==0
    write('live',[row,row])
    must_reject(lambda:records(prefix,key,{}))
    write('live',[])
    must_reject(lambda:records(root/'offline',key,{}))
    (root/'app.jar').write_bytes(b'changed')
    must_reject(lambda:records(prefix,key,{}))
print("PASS missing results, offline mode, duplicate rows, prefix and JAR mismatches")

for gate_id in ("V01","V02"):
    valid={k:True for k in visual_required(gate_id)}
    assert visual_checks_pass(gate_id,valid)
    assert not visual_checks_pass(gate_id,{k:v for k,v in valid.items() if not k.startswith("authored_")})
    assert not visual_checks_pass(gate_id,{"authored_320_only":True})
    missing=dict(valid);missing.pop(next(k for k in valid if k.startswith("authored_411")))
    assert not visual_checks_pass(gate_id,missing)
    invalid=dict(valid);invalid[next(k for k in valid if k.startswith("authored_320"))]=False
    assert not visual_checks_pass(gate_id,invalid)
print("PASS complete rendered + authored geometry evidence required, missing and clipped rejected")
