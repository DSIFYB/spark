"""Package the design demo and exercise it in Chromium. No Android claims."""
from pathlib import Path
from base64 import b64encode
from shutil import which
from sys import argv
from playwright.sync_api import sync_playwright

root = Path(__file__).resolve().parents[2]
fonts = root/'app/src/main/assets/fonts'
out = Path(argv[1])
out.mkdir(parents=True, exist_ok=True)
font = b64encode((fonts/'golos.ttf').read_bytes()).decode()
html = Path(__file__).with_suffix('.html').read_text().replace(
    '../../app/src/main/assets/fonts/golos.ttf', 'data:font/ttf;base64,' + font)
html += '\n<!--\n' + (fonts/'OFL-Golos-Text.txt').read_text() + '\n-->\n'
(out/'Monolith-6.0-preview.html').write_text(html)
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=which('chromium'))
    for width in (320,411):
        for theme in ('light','dark'):
            page = browser.new_page(viewport=dict(width=width,height=844))
            page.set_content(html)
            page.evaluate('document.fonts.ready')
            assert page.evaluate('document.fonts.check("790 36px Golos")')
            if theme=='dark':
                page.click('#theme')
            for index,name in enumerate(('home','code','search')):
                page.locator('nav button').nth(index).click()
                assert page.locator('.item').count()==3
                assert page.evaluate('document.documentElement.scrollWidth<=innerWidth && document.documentElement.scrollHeight<=innerHeight')
                page.screenshot(path=out/f'{name}-{theme}-{width}.png')
            assert page.inner_text('header').strip()=='Monolith'
            page.fill('aside input','Мой черновик')
            page.click('#model')
            page.screenshot(path=out/f'model-{theme}-{width}.png')
            page.get_by_text('Kimi',exact=True).click()
            assert 'Kimi' in page.get_attribute('#model','title')
            assert page.input_value('aside input')=='Мой черновик'
            assert page.inner_text('header').strip()=='Monolith'
            page.click('#studio')
            assert page.locator('dialog div button').count()==7
            page.keyboard.press('Escape')
            page.click('#effort')
            page.locator('#rail').press('Home')
            assert page.inner_text('strong')=='Низкий'
            page.locator('#rail').press('ArrowRight')
            page.screenshot(path=out/f'reasoning-{theme}-{width}.png')
            page.close()
            print('PASS HTML preview',width,theme)
    browser.close()
