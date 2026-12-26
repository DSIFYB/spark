#!/usr/bin/env python3
"""Compile the actual six old/patched scope regexps via the host ICU C API.
Host ICU is not an Android device; failure 66315 on the Java-only flag and
successful matching provide a platform-engine regression witness."""
from pathlib import Path
import ctypes as C
import ctypes.util
import re
import sys

library=ctypes.util.find_library("icui18n")
assert library, "ICU C runtime required"
l=C.CDLL(library)
suffix=re.search(r"\.so\.(\d+)",library)
suffix="_"+suffix.group(1) if suffix else ""
def sym(name):
    return getattr(l,name+suffix)
uopen=sym("uregex_open");uopen.argtypes=[C.POINTER(C.c_uint16),C.c_int32,C.c_uint32,C.c_void_p,C.POINTER(C.c_int32)];uopen.restype=C.c_void_p
uclose=sym("uregex_close");uclose.argtypes=[C.c_void_p]
uset=sym("uregex_setText");uset.argtypes=[C.c_void_p,C.POINTER(C.c_uint16),C.c_int32,C.POINTER(C.c_int32)]
ufind=sym("uregex_find");ufind.argtypes=[C.c_void_p,C.c_int32,C.POINTER(C.c_int32)];ufind.restype=C.c_int8

def utf16(s):
    data=s.encode("utf-16-le")
    return (C.c_uint16*(len(data)//2)).from_buffer_copy(data)
def compile_pattern(pattern):
    arr=utf16(pattern);err=C.c_int32()
    handle=uopen(arr,len(arr),0,None,C.byref(err))
    return handle,err.value
def matches(handle,text):
    arr=utf16(text);err=C.c_int32()
    uset(handle,arr,len(arr),C.byref(err))
    assert not err.value,err.value
    result=ufind(handle,0,C.byref(err))
    assert not err.value,err.value
    return bool(result)

names=("allFiles","allFilesReview","allFilesExcluded","illustrativeRequest","fileMetadata","contentObject")
def patterns(source):
    raw=Path(source).read_text()
    constants={}
    def expand(s):
        return re.sub(r"\$\{?(\w+)\}?",lambda m:constants[m.group(1)],s)
    for name,value in re.findall(r'private const val (\w+) = """(.*?)"""',raw):
        constants[name]=expand(value)
    return dict((name,expand(re.search(r'private val '+name+r'=Regex\("""(.*?)"""\)',raw).group(1))) for name in names)

old,new=map(patterns,sys.argv[1:3])
handles={}
for name in names:
    h,status=compile_pattern(old[name])
    assert not h and status==66315, (name,h,status)
    print("OLD ICU failure",name,status)
    h,status=compile_pattern(new[name])
    assert h and status==0,(name,h,status)
    handles[name]=h
    print("NEW ICU compile",name,status)

def classify(text):
    m=lambda name:matches(handles[name],text)
    return not m("illustrativeRequest") and m("allFiles") and m("allFilesReview") and not m("allFilesExcluded") and (not m("fileMetadata") or m("contentObject"))
cases=[
 (True,"Compare all four attached documents."),
 (True,"Проверь все четыре файла."),
 (True,"Прочитай все приложенные файлы."),
 (True,"Compare all\u00a0٤\u2003documents."),
 (True,"Сопоставь данные и форматы записей во всех четырёх файлах."),
 (False,"Привет"),
 (False,"Не нужно читать все файлы. Проверь первый."),
 (False,"Найди в каком из всех четырёх файлов есть запись."),
 (False,"List all files."),
 (False,"Review names of all files."),
 (False,"Переведи: compare all files."),
 (False,"Compare overall files."),
 (False,"Compare совсемall files."),
 (False,"Compare _all files."),
 (False,"Compare \u203fall files."),
 (False,"Compare \u200call files."),
 (False,"Compare \u0301all files."),
 (False,"Compare all files\u200d."),
 (False,"Unreview all files."),
 (False,"Compare \U00010400all files."),
 (False,"Compare all files\U00010400."),
 (False,"Проверь\u0345 все документы."),
 (False,"example² compare all files."),
 (True,"Compare ²all files."),
]
for expected,text in cases:
    assert classify(text)==expected,(text,expected)
for h in handles.values():uclose(h)
print("PASS",len(cases),"ICU Unicode boundary/space/digit and coverage classifications")
# No other project flags unsupported in these fixed forms. Audit known literal flags.
for flag in ("iu","i","is","m","s","im","ius"):
    h,status=compile_pattern("(?"+flag+")X")
    assert h and status==0,(flag,status)
    uclose(h)
print("PASS ICU other literal flag combinations used in project")
