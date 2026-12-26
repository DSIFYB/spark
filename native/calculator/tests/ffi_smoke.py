#!/usr/bin/env python3
"""Validate the real exported host C ABI with caller-owned buffers and JSON parsing."""
import ctypes
from fractions import Fraction
import json
from pathlib import Path
import random
import sys

path=Path(sys.argv[1] if len(sys.argv)>1 else 'target/release/libspark_calculator.so').resolve()
lib=ctypes.CDLL(str(path))
fn=lib.spark_calc_json_utf8
ptr=ctypes.POINTER(ctypes.c_uint8)
fn.argtypes=[ptr,ctypes.c_size_t,ptr,ctypes.c_size_t]
fn.restype=ctypes.c_size_t

def calc(text):
    data=text.encode('utf-8') if isinstance(text,str) else text
    inp=(ctypes.c_uint8*len(data)).from_buffer_copy(data)
    n=fn(inp,len(data),None,0)
    assert 0<n<512,n
    short=(ctypes.c_uint8*(n-1))(*([0xA5]*(n-1)))
    assert fn(inp,len(data),short,n-1)==n
    assert bytes(short)==bytes([0xA5])*(n-1)
    out=(ctypes.c_uint8*(n+1))(*([0xA5]*(n+1)))
    assert fn(inp,len(data),out,n+1)==n
    assert out[n]==0xA5
    return json.loads(bytes(out[:n]))

rng=random.Random(236)
for _ in range(500):
    a,b,c,d=(rng.randint(-1000,1000),rng.randint(1,1000),rng.randint(-1000,1000),rng.randint(1,1000))
    lhs,rhs=Fraction(a,b),Fraction(c,d)
    for op,expect in [('+',lhs+rhs),('-',lhs-rhs),('*',lhs*rhs)]+([('/',lhs/rhs)] if rhs else []):
        data=calc(f'({a}/{b}){op}({c}/{d})')
        assert data['ok'] and Fraction(int(data['numerator']),int(data['denominator']))==expect,data
        assert isinstance(data['numerator'],str) and isinstance(data['decimal'],str)
assert calc('0.1+0.2')['decimal']=='0.3'
third=calc('1/3');assert third['decimal']=='0.333333333333333333333333' and third['decimal_exact'] is False
for expr,code in [('1/0','division_by_zero'),('2^0.5','domain'),('1e39','overflow'),('', 'empty_input'),('sin(1)','syntax'),(b'\xff','invalid_utf8'),('1+'*300+'1','limit')]:
    data=calc(expr);assert data['ok'] is False and data['error']['code']==code,data
print('PASS: exported host C ABI, JSON contract, buffer boundaries, ~2,000 exact Fraction cross-checks, domain/overflow/syntax/limit/UTF-8 errors')
