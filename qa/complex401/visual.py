"""Check the real app frame at all four theme/width combinations."""
import os, shutil, sys
from pathlib import Path
from playwright.sync_api import sync_playwright
sys.path.insert(0,"qa/live/acceptance/gate_visual")
from browser_score import inspect

out=Path(sys.argv[1])
variants={
    "hv": [('line x1="43" y1="346" x2="326" y2="346"', 'path d="M43 346 H326"'),
           ('line x1="60" y1="359" x2="60" y2="38"', 'path d="M60 359 v-321"')],
    "slope": [('x2="300" y2="58"', 'x2="300" y2="57.1504"')],
    "bent": [('line x1="60" y1="346" x2="300" y2="58"', 'path d="M60 346 H300 V58"')]
}
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path=os.getenv('CHROMIUM') or shutil.which('chromium'))
    for reverse in [False,True]:
        for case in ["V02","V03"]:
            checks,_=inspect(browser,out,case,reverse=reverse)
            assert all(checks.values()),checks
            print("PASS",case, "320 dark / 411 light" if reverse else "320 light / 411 dark")
    for name,pairs in variants.items():
        dest=out/name
        dest.mkdir(exist_ok=True)
        for file in ("V02.html","V02.dark.html"):
            s=(out/file).read_text()
            for a,b in pairs:
                a,b=(v.replace(chr(34),"&quot;") for v in (a,b))
                assert a in s,a
                s=s.replace(a,b)
            (dest/file).write_text(s)
        checks,_=inspect(browser,dest,"V02")
        if name=="hv":
            assert all(checks.values()),checks
        else:
            assert all(not checks[f"{w}_actual_slope_line_through_all_five"] for w in (320,411)),checks
        print("PASS",name)
    browser.close()
