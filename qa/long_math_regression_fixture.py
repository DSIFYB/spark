#!/usr/bin/env python3
"""Synthetic saved chats for the 0.6 long-equation and inline-widget Android regression."""
import json, pathlib, subprocess, sys
out=pathlib.Path(sys.argv[1]); out.mkdir(parents=True,exist_ok=True)
subprocess.run([sys.executable,str(pathlib.Path(__file__).with_name('inline_regression_fixture.py')),str(out)],check=True)
long_math=r'''**Решение.** Вынесем \(x\) за скобку:

\[
x^3−3ax^2+3x=0 \Longleftrightarrow x(x^2−3ax+3)=0
\]

Проверка с обычным математическим минусом:

\[
x^3-3ax^2+3x=0 \Longleftrightarrow x(x^2-3ax+3)=0
\]

Следовательно, \(x=0\) или \(x^2-3ax+3=0\).'''
file=out/'00000000-0000-4000-8000-000000000001.json'
chat=json.loads(file.read_text(encoding='utf-8')); chat['title']='QA — длинная формула'
chat['messages'][0]['text']='Реши длинное уравнение'
chat['messages'][1]['text']=long_math
file.write_text(json.dumps(chat,ensure_ascii=False),encoding='utf-8')
(out/'long-equation.md').write_text(long_math,encoding='utf-8')
