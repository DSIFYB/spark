from pathlib import Path
from base64 import b64encode
from shutil import which
from sys import argv
from playwright.sync_api import sync_playwright
out=Path(argv[1])
out.mkdir(exist_ok=True,parents=True)
font=Path('app/src/main/assets/fonts/golos.ttf')
html=Path('qa/604/editor.html').read_text().replace('../../'+str(font),'data:font/ttf;base64,'+b64encode(font.read_bytes()).decode())
html+='<!--'+(font.parent/'OFL-Golos-Text.txt').read_text()+'-->'
(out/'Monolith-editor.html').write_text(html)
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path=which('chromium'))
    for width in (320,411):
        for theme in ('light','dark'):
            page=browser.new_page(viewport=dict(width=width,height=844))
            page.set_content(html)
            page.evaluate("document.fonts.ready")
            if theme=='dark':
                page.click('#theme')
            assert page.inner_text('output')=='2 / 4'
            assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
            page.screenshot(path=out/f'{theme}-{width}.png')
            page.click('#prev')
            page.click('#prev')
            assert page.inner_text('output')=='4 / 4'
            page.click('#next')
            assert page.inner_text('output')=='1 / 4'
            page.click('#change')
            page.fill('input','Освещение')
            page.click('#ok')
            assert page.text_content('article').startswith('1. Свет')
            page.click('#ok')
            assert page.text_content('article').startswith('1. Освещение')
            assert page.inner_text('output')=='1 / 3'
            page.close()
            print('PASS demo',width,theme)
    browser.close()
