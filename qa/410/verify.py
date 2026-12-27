from pathlib import Path
from playwright.sync_api import sync_playwright
import shutil, sys, zipfile, subprocess, xml.etree.ElementTree as ET

out=Path(sys.argv[1])
w='{http://schemas.openxmlformats.org/wordprocessingml/2006/main}'
for name in ['Course','Edited','Unnumbered']:
    with zipfile.ZipFile(out/(name+'.docx')) as z:
        assert z.testzip() is None
        doc=ET.fromstring(z.read('word/document.xml'))
        styles=ET.fromstring(z.read('word/styles.xml'))
        assert 'SPARK_PAGE' not in ''.join(doc.itertext())
        assert styles.find('.//'+w+'rFonts').get(w+'ascii')=='Times New Roman'
        assert styles.find('.//'+w+'sz').get(w+'val')=='28'
        assert styles.find('.//'+w+'spacing').get(w+'line')=='360'
        assert doc.find('.//'+w+'pgMar').get(w+'left')=='1417'
        assert (doc.find('.//'+w+'footerReference') is None)==(name=='Unnumbered')
        if name!='Unnumbered':
            assert len(doc.findall('.//'+w+'tbl'))==2
            assert len(doc.findall('.//{*}oMath'))>=1
            assert len(doc.findall('.//'+w+'br'))>=14
            assert all(t.get(w+'w')=='9072' for t in doc.findall('.//'+w+'tblW'))
    pages=subprocess.check_output(['pdftotext','-layout',str(out/(name+'.pdf')),'-']).decode().rstrip().split('\f')
    if name=='Unnumbered':
        assert len(pages)==1 and not pages[0].strip().endswith('1')
    else:
        assert len(pages)==15,len(pages)
        for i,page in enumerate(pages,1):
            assert page.strip().split()[-1]==str(i) and str(i)+'.' in page
        assert ('Методика расчёта' if name=='Edited' else 'План расчёта') in pages[5]
        assert '1,794' in pages[7] and 'График' in pages[8]
    print('PASS',name,len(pages),'pages')

with zipfile.ZipFile(out/'Game.zip') as archive:
    assert archive.testzip() is None
    assert set(archive.namelist())=={'index.html','game.js','game.css','logic.js','tests.js'}
    archive.extractall(out/'unpacked')
with sync_playwright() as pw:
    browser=pw.chromium.launch(executable_path=shutil.which('chromium'))
    for width in [320,411]:
        for name in ['Frame.html','Game.html','unpacked/index.html']:
            page=browser.new_page(viewport=dict(width=width,height=820),offline=True)
            errors=[]
            page.on('pageerror',lambda e: errors.append(str(e)))
            # Serve only the fixture via in-memory responses, with networking disabled.
            root='https://fixture.invalid/'
            assets={root+p.relative_to(out).as_posix():p for p in (out/'unpacked').iterdir()}
            assets[root+name]=out/name
            def serve(route):
                path=assets.get(route.request.url)
                if path is None:
                    return route.abort()
                route.fulfill(path=path)
            page.route('**/*',serve)
            page.goto(root+name)
            frame=page.locator('iframe').element_handle().content_frame() if name=='Frame.html' else page
            frame.wait_for_selector('#board button',timeout=4000)
            assert frame.evaluate("document.documentElement.scrollWidth <= innerWidth")
            buttons=frame.locator('#board button')
            assert buttons.count()==8
            order=frame.evaluate('round.cards.slice()')
            buttons.nth(0).click()
            buttons.nth(next(i for i,v in enumerate(order) if v!=order[0])).click()
            assert frame.locator('.open').count()==2
            frame.locator('#restart').click()
            assert 'Ходы 0' in frame.locator('#info').inner_text()
            order=frame.evaluate('round.cards.slice()')
            for symbol in dict.fromkeys(order):
                for i,v in enumerate(order):
                    if v==symbol:buttons.nth(i).click()
            assert frame.locator('.matched').count()==8
            assert 'Победа! · Ходы 4' in frame.locator('#info').inner_text()
            assert not errors,errors
            if name=='Frame.html':page.screenshot(path=str(out/f'game-{width}.png'))
            page.close()
            print('PASS',name,width)
    browser.close()

with zipfile.ZipFile(out/'Formatted.docx') as z:
    assert z.testzip() is None
    doc=ET.fromstring(z.read('word/document.xml'))
    assert any(e.get(w+'val','').startswith('Heading') for e in doc.iter(w+'pStyle'))
    assert any(r.find('.//'+w+'b') is not None and 'выдержал' in ''.join(r.itertext()) for r in doc.iter(w+'r'))
    assert len(list(doc.iter(w+'tbl')))==1 and len(list(doc.iter(w+'tr')))==3
    assert len(list(doc.iter(w+'tc')))==6
pdf=subprocess.check_output(['pdftotext','-layout',str(out/'Formatted.pdf'),'-']).decode()
for token in ['Результаты','выдержал','Сталь','750','Медь','420']:
    assert token in pdf,token
assert '**' not in pdf and '##' not in pdf
print('PASS exported heading, bold, 3x2 table and converted PDF text')
