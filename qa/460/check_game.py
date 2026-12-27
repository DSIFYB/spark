"""Run only with the supplied synthetic test game. Tests desktop Chromium, not WebView."""
from pathlib import Path
import shutil, zipfile
from playwright.sync_api import sync_playwright

root = Path(__file__).parent
with zipfile.ZipFile(root / 'Game-v2.apk') as archive:
    assert archive.testzip() is None
    data = archive.read('assets/game.html')
assert data == (root / 'Game.html').read_bytes()
with sync_playwright() as pw:
    browser = pw.chromium.launch(executable_path=shutil.which("chromium"))
    for width in (320, 411):
        for theme in ("light", "dark"):
            page = browser.new_page(viewport={"width":width,"height":740}, offline=True, color_scheme=theme)
            failures = []
            page.on('pageerror', lambda e: failures.append(str(e)))
            page.set_content(data.decode('utf-8'))
            assert page.evaluate('document.documentElement.scrollWidth <= innerWidth')
            cards = page.evaluate('round.cards.slice()')
            assert len(cards)==8
            for symbol in dict.fromkeys(cards):
                for i, card in enumerate(cards):
                    if symbol==card:
                        page.locator('#board button').nth(i).click(timeout=3000)
            assert 'Победа!' in page.locator('#info').inner_text()
            page.locator('#restart').click()
            assert 'Ходы 0' in page.locator('#info').inner_text()
            assert not failures, failures
            page.close()
            print('PASS Chromium embedded HTML',width,theme)
    browser.close()
