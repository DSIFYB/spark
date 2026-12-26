#!/usr/bin/env python3
"""Synthetic saved-chat fixtures for UI regression; no credentials or provider requests."""
import json, sys, pathlib, uuid
out=pathlib.Path(sys.argv[1]); out.mkdir(parents=True, exist_ok=True)
math=r'''**Задача:** найти площадь фигуры под графиком \(y = x^2\) на отрезке от \(0\) до \(1\).

Эта площадь вычисляется определённым интегралом:

\[
S = \int_{0}^{1} x^2\,dx
\]

Первообразная для \(x^2\) — это \(\frac{x^3}{3}\), поэтому:

\[
S=\left[\frac{x^3}{3}\right]_{0}^{1}
=\frac{1^3}{3}-\frac{0^3}{3}
=\frac{1}{3}
\]

**Ответ:** площадь равна \(\boxed{\frac{1}{3}}\) квадратной единицы.'''
html='''<!doctype html>
<html lang="ru"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1"><style>
body{font-family:system-ui,sans-serif;margin:0;padding:16px;color:#1b3050;text-align:center;background:#f8fafc}
svg{width:100%;height:160px} #slider{width:100%;} label{display:block;font-weight:600} output{display:block;padding:10px}
</style></head><body><label for="slider">Радиус окружности</label><svg viewBox="0 0 220 160" role="img" aria-label="Окружность"><circle id="disk" cx="110" cy="80" r="44" fill="#dbeafe" stroke="#2563eb" stroke-width="2"/><line id="radius" x1="110" y1="80" x2="154" y2="80" stroke="#1d4ed8"/><circle cx="110" cy="80" r="3" fill="#1d4ed8"/></svg><input id="slider" aria-label="Радиус окружности" type="range" min="1" max="10" value="6"><output id="measure" for="slider">Радиус: 6</output><script>var input=document.getElementById('slider'), disk=document.getElementById('disk'), rad=document.getElementById('radius'), display=document.getElementById('measure');function update(){var n=Number(input.value),r=n*7+2;disk.setAttribute('r',r);rad.setAttribute('x2',110+r);display.textContent='Радиус: '+n;}input.addEventListener('input',update);input.addEventListener('change',update);update();</script></body></html>'''
# Maths as displayed on the user's screenshot, and a generated circle response in the expected protocol.
fixtures=[('00000000-0000-4000-8000-000000000001','QA — интеграл',1710000000002,'покажи пример вычисления интеграла',math),('00000000-0000-4000-8000-000000000002','QA — интерактив',1710000000001,'покажи мне интерактивный круг с изменением радиуса','Изменяй радиус прямо здесь.\n\n```html\n'+html+'\n```')]
for chat_id,title,timestamp,prompt,response in fixtures:
    messages=[dict(id=str(uuid.uuid5(uuid.NAMESPACE_URL,chat_id+role)),role=role,text=value,createdAt=timestamp,attachments=[]) for role,value in [('user',prompt),('assistant',response)]]
    chat=dict(title=title,updatedAt=timestamp,draft='',draftAttachments=[],messages=messages)
    (out/(chat_id+'.json')).write_text(json.dumps(chat,ensure_ascii=False),encoding='utf-8')
(out/'integral.md').write_text(math,encoding='utf-8')
(out/'circle.html').write_text(html,encoding='utf-8')
