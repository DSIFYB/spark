"""Synthetic controls for the checker only. No Android export is exercised here."""
import tempfile
from pathlib import Path
from check import check, source, fitz


def write(path, numbered, fault):
    with fitz.open() as doc:
        for i in range(1, 16):
            p = doc.new_page(width=595, height=842)
            bad = i == 8
            x = 56 if bad and fault == "margin" else 71
            size = 12 if bad and fault == "size" else 14
            p.insert_text((x,86), f"Section {i:02} start", fontsize=size)
            if not (bad and fault == "missing"):
                p.insert_text((x,119), f"Section {i:02} end", fontsize=size,
                              color=(1,1,1) if bad and fault == "white" else (0,0,0))
            if numbered:
                text = "3" if bad and fault == "footer" else str(i)
                p.insert_text((524-fitz.get_text_length(text, fontsize=9),807), text, fontsize=9)
        doc.save(path)


with tempfile.TemporaryDirectory() as root:
    for numbered in (False, True):
        assert source(numbered).count("[PAGE_BREAK]") == 14
        path = Path(root) / f"{numbered}.pdf"
        write(path, numbered, None)
        check(path, numbered)
    for fault in ("margin","size","missing","white","footer"):
        path = Path(root) / f"{fault}.pdf"
        write(path, True, fault)
        try:
            check(path, True)
        except ValueError as exc:
            assert "page 8:" in str(exc)
        else:
            raise AssertionError(fault)
    print("PASS 2 positive and 5 negative controls, synthetic PDFs only")
