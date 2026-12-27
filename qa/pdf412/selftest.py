"""Synthetic controls for the checker only. No Android export is exercised here."""
import tempfile
from pathlib import Path
from check import check, source, fitz, CASES


def write(path, numbered, fault, align="right", cover=False):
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
            if numbered and not (cover and i==1):
                text = "3" if bad and fault == "footer" else str(i)
                width = fitz.get_text_length(text, fontsize=9)
                x = {"left":71, "center":(595-width)/2, "right":524-width}[align]
                p.insert_text((x,807), text, fontsize=9)
        doc.save(path)


with tempfile.TemporaryDirectory() as root:
    for numbered, name, align, cover in CASES:
        assert source(numbered, align, cover).count("[PAGE_BREAK]") == 14
        path = Path(root) / f"{name}.pdf"
        write(path, numbered, None, align, cover)
        check(path, numbered, align, cover)
    for fault in ("margin","size","missing","white","footer"):
        path = Path(root) / f"{fault}.pdf"
        write(path, True, fault)
        try:
            check(path, True)
        except ValueError as exc:
            assert "page 8:" in str(exc)
        else:
            raise AssertionError(fault)
    print("PASS 4 positive and 5 negative controls, synthetic PDFs only")
