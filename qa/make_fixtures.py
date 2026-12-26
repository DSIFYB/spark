#!/usr/bin/env python3
"""Generate synthetic fixtures, containing no private or external data."""
import argparse
import base64
import zipfile
from pathlib import Path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("out", type=Path)
    folder = parser.parse_args().out
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "test-note.txt").write_text("Проверка вложения.\nЯзык: русский / 中文.\n", encoding="utf-8")
    (folder / "test-table.csv").write_text("номер,заметка\n1,Первый элемент\n2,第二行\n", encoding="utf-8")
    (folder / "bounds.txt").write_text("Первый абзац.\n" + "Начало и конец строки.\n" * 25000,
                                       encoding="utf-8")
    with zipfile.ZipFile(folder / "test-note.docx", "w", compression=zipfile.ZIP_DEFLATED) as docx:
        docx.writestr("[Content_Types].xml",
                      '<?xml version="1.0" encoding="UTF-8"?>'
                      '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                      '<Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>'
                      '<Default Extension="xml" ContentType="application/xml"/>'
                      '<Override PartName="/word/document.xml" '
                      'ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>'
                      '</Types>')
        docx.writestr("_rels/.rels",
                      '<?xml version="1.0" encoding="UTF-8"?>'
                      '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">'
                      '<Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/'
                      'relationships/officeDocument" Target="word/document.xml"/>'
                      '</Relationships>')
        docx.writestr("word/document.xml",
                      '<?xml version="1.0" encoding="UTF-8"?>'
                      '<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">'
                      '<w:body>'
                      '<w:p><w:r><w:t>Проверка документа.</w:t></w:r></w:p>'
                      '<w:p><w:r><w:t>Язык: русский / 中文.</w:t></w:r></w:p>'
                      '</w:body></w:document>')
    (folder / "utf16.txt").write_text("Проверка Unicode 🌙", encoding="utf-16")
    (folder / "bad-encoding.txt").write_bytes(b"\xc3(")
    (folder / "unsupported.bin").write_bytes(b"fixture")
    with (folder / "too-big.txt").open("wb") as target:
        target.truncate(12 * 1024 * 1024 + 1)
    with zipfile.ZipFile(folder / "test-note.odt", "w", compression=zipfile.ZIP_DEFLATED) as odt:
        odt.writestr("content.xml",
                     '<office:document-content xmlns:office="urn:oasis:names:tc:opendocument:xmlns:office:1.0"'
                     ' xmlns:text="urn:oasis:names:tc:opendocument:xmlns:text:1.0"><office:body>'
                     '<office:text><text:p>Русский и 中文.</text:p></office:text></office:body></office:document-content>')
    with zipfile.ZipFile(folder / "test-deck.pptx", "w", compression=zipfile.ZIP_DEFLATED) as pptx:
        pptx.writestr("ppt/slides/slide1.xml",
                      '<p:sld xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"'
                      ' xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main">'
                      '<a:p><a:r><a:t>Проверочный слайд 中文</a:t></a:r></a:p></p:sld>')
    with zipfile.ZipFile(folder / "test-sheet.xlsx", "w", compression=zipfile.ZIP_DEFLATED) as xlsx:
        xlsx.writestr("xl/sharedStrings.xml",
                      '<sst xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
                      '<si><t>Заголовок</t></si></sst>')
        xlsx.writestr("xl/worksheets/sheet1.xml",
                      '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
                      '<sheetData><row><c r="A1" t="s"><v>0</v></c><c r="B1"><v>42</v></c>'
                      '</row></sheetData></worksheet>')
    (folder / "test-image.png").write_bytes(base64.b64decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a0VUAAAAASUVORK5CYII="))
    (folder / "counter.html").write_text(
        '<!doctype html><meta charset="utf-8"><title>Счётчик QA</title>'
        '<button onclick="this.textContent=Number(this.textContent)+1">0</button>', encoding="utf-8")


if __name__ == "__main__":
    main()
