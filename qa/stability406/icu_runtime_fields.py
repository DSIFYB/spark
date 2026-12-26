#!/usr/bin/env python3
"""Compile actual candidate static/expanded Regex fields and match synthetic short turns.
Host ICU is not Android device proof; function-local dynamic regex excluded."""
import ctypes as C, ctypes.util, re, sys, base64
name=ctypes.util.find_library('icui18n')
assert name,'host ICU runtime required'
lib=C.CDLL(name); version=re.search(r'\.so\.(\d+)',name)
def sym(n):return getattr(lib,n+('_'+version.group(1) if version else ''))
def f(n,args,ret=None):
 fn=sym(n);fn.argtypes=args;fn.restype=ret;return fn
U=C.POINTER(C.c_uint16);E=C.POINTER(C.c_int32)
open_re=f('uregex_open',[U,C.c_int32,C.c_uint32,C.c_void_p,E],C.c_void_p)
close_re=f('uregex_close',[C.c_void_p])
set_text=f('uregex_setText',[C.c_void_p,U,C.c_int32,E])
find=f('uregex_find',[C.c_void_p,C.c_int32,E],C.c_int8)
time_limit=f('uregex_setTimeLimit',[C.c_void_p,C.c_int32,E])
def utf(s):
 b=s.encode('utf-16-le');return (C.c_uint16*(len(b)//2)).from_buffer_copy(b)
prompts=[
 'Нарисуй уютный домик у лесного озера с тёплым вечерним светом и маленькой лодкой на спокойной воде',
 'Оставь всё как было, но сделай фон светлее и добавь маленькое дерево возле лодки у берега',
 'Объясни обычными словами почему осенью листья меняют цвет, приведи два коротких примера и сделай небольшой вывод',
 'Please draw a small cabin beside a quiet lake with warm evening sunshine and a wooden boat nearby.'
]
count=0
for line in open(sys.argv[1],encoding='utf-8'):
 label,flags,b64=line.rstrip('\n').split('\t');flags=int(flags)
 # Java flags mapped to identical ICU flag values; Unicode case (64) is intrinsic.
 # Reject unsupported Java flags rather than silently translate them to new meaning.
 assert flags&~(1|2|4|8|16|32|64)==0,(label,flags)
 p=utf(base64.b64decode(b64).decode('utf-8')); status=C.c_int32()
 h=open_re(p,len(p),flags&~64,None,C.byref(status))
 assert h and status.value<=0,(label,status.value)
 try:
  status=C.c_int32();time_limit(h,200,C.byref(status));assert status.value<=0,(label,status.value)
  for prompt in prompts:
   t=utf(prompt);status=C.c_int32();set_text(h,t,len(t),C.byref(status));assert status.value<=0,(label,status.value)
   find(h,0,C.byref(status));assert status.value<=0,(label,status.value)
 finally:close_re(h)
 count+=1
assert count>=100,count
print(f'PASS {count} actual initialized static/expanded Regex fields; {count*len(prompts)} host ICU short-turn finds ({name}); function-local dynamic/device NOT_RUN')
