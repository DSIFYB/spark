"""External host Chromium, fixed synthetic archive only; not Android WebView."""
from pathlib import Path
import sys, os, zipfile
from playwright.sync_api import sync_playwright
root=Path(sys.argv[1])
game=root/'game'
game.mkdir()
with zipfile.ZipFile(root/'html-batch.zip') as archive:
    assert set(archive.namelist())=={'index.html','style.css','logic.js','game.js'}
    for name in archive.namelist():
        (game/name).write_bytes(archive.read(name))
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path=os.environ["CHROMIUM"])
    page=browser.new_page(offline=True)
    origin='https://fixture.invalid/'
    assets={origin+p.name:p for p in game.iterdir()}
    def serve(route):
        path=assets.get(route.request.url)
        return route.fulfill(path=path) if path else route.abort()
    page.route('**/*',serve)
    errors=[]
    page.on('pageerror',lambda error:errors.append(str(error)))
    page.clock.install()
    page.goto(origin+'index.html')
    page.locator('#restart').click()
    page.locator('#ball').click()
    page.locator('#ball').click()
    assert page.locator('#score').inner_text()=='2'
    page.clock.run_for(31000)
    assert page.locator('#timer').inner_text()=='0'
    page.locator('#ball').click()
    assert page.locator('#score').inner_text()=='2'
    page.locator('#restart').click()
    assert page.locator('#score').inner_text()=='0' and page.locator('#timer').inner_text()=='30'
    assert not errors,errors
    page.screenshot(path=str(root/'game.png'))
    print('PASS external Chromium actual exported HTML/CSS/JS: start, score, elapsed 30s clock, end, reset; no network')
    browser.close()
