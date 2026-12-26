#!/usr/bin/env python3
"""Compile complete literal Kotlin Regex patterns using host ICU (Android-compatible engine).
Static preflight, not Android device proof. Interpolated/concatenated patterns are
reported as skipped; runtime tests still required. ICU version may differ from device.
"""
import ctypes, ctypes.util, json, pathlib, re, sys
root=pathlib.Path(__file__).resolve().parent.parent/'app/src/main/java'
libname=ctypes.util.find_library('icui18n')
if not libname:
 print('BLOCKED: host ICU library unavailable'); sys.exit(2)
lib=ctypes.CDLL(libname)
version=re.search(r'\.so\.(\d+)',libname)
def symbol(name):
 return getattr(lib,name+'_'+version.group(1) if version else name)
open_re=symbol('uregex_open'); close_re=symbol('uregex_close')
open_re.argtypes=[ctypes.POINTER(ctypes.c_uint16),ctypes.c_int32,ctypes.c_uint32,ctypes.c_void_p,ctypes.POINTER(ctypes.c_int32)]
open_re.restype=ctypes.c_void_p; close_re.argtypes=[ctypes.c_void_p]
pattern=re.compile(r'\bRegex\s*\(\s*(?:"""(.*?)"""|("(?:\\.|[^"\\])*"))',re.S)
checked=skipped=0; failures=[]
for p in sorted(root.rglob('*.kt')):
 s=p.read_text(encoding='utf-8')
 for m in pattern.finditer(s):
  # Only full first argument literals: further concatenation or modifiers
  # are dynamic, so do not feed a fragment into ICU as if it were complete.
  if s[m.end():].lstrip()[:1] not in {')',','}:skipped+=1;continue
  raw=m.group(1)
  if raw is None:
   try:raw=json.loads(m.group(2).replace('\\$','$'))
   except (ValueError,TypeError):skipped+=1;continue
  if re.search(r'(?<!\\)\$(?:\{|[A-Za-z_])',raw):skipped+=1;continue
  if not raw:skipped+=1;continue
  b=raw.encode('utf-16-le','surrogatepass'); a=(ctypes.c_uint16*(len(b)//2)).from_buffer_copy(b)
  err=ctypes.c_int32(); handle=open_re(a,len(a),0,None,ctypes.byref(err))
  if handle:close_re(handle)
  checked+=1
  if err.value>0:failures.append((str(p.relative_to(root)),s.count('\n',0,m.start())+1,err.value))
print(f'ICU={libname}; complete literal Regex checked={checked}; dynamic/incomplete skipped={skipped}; errors={len(failures)}')
for filename,line,code in failures:print(f'FAIL {filename}:{line}: ICU error {code}')
if failures:sys.exit(1)
print('PASS all complete literal Regex patterns compile on host ICU')
