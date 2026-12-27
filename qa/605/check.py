from pathlib import Path
from base64 import b64encode
from shutil import which
from sys import argv
from playwright.sync_api import sync_playwright
out=Path(argv[1])
out.mkdir(exist_ok=True,parents=True)
font=Path('app/src/main/assets/fonts/golos.ttf')
html=Path('qa/605/editor.html').read_text().replace('../../'+str(font),'data:font/ttf;base64,'+b64encode(font.read_bytes()).decode())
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
            assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
            page.screenshot(path=out/f'{theme}-{width}.png')
            page.click('#bold')
            page.click('#heading')
            page.click('#source')
            assert '**' not in page.inner_text('article') and '##' not in page.inner_text('article')
            page.click('#undo')
            page.click('#undo')
            assert '**выдержал**' in page.inner_text('article') and '##' in page.inner_text('article')
            page.click('#doc')
            page.click('#table')
            page.screenshot(path=out/f'grid-{theme}-{width}.png')
            page.click('#add')
            assert page.locator('table').count()==2
            page.click('#undo')
            assert page.locator('table').count()==1
            page.click('#redo')
            assert page.locator('table').count()==2
            page.close()
            print('PASS demo',width,theme)
    browser.close()
