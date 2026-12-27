"""Generate a known Spark input and check device exports independently with PyMuPDF."""
import argparse
from pathlib import Path
import fitz


def source(numbered):
    body = "\n[PAGE_BREAK]\n".join(f"Section {i:02} start\n\nSection {i:02} end" for i in range(1, 16))
    return f"[SPARK_PAGE serif 14 25 150 {int(numbered)}]\n" + body


def check(path, numbered):
    def require(ok, message):
        if not ok:
            raise ValueError(f"{path}: {message}")

    with fitz.open(path) as doc:
        require(doc.is_pdf and not doc.needs_pass and not doc.is_repaired and len(doc) == 15, "expected intact 15-page PDF")
        for i, page in enumerate(doc, 1):
            w, h = page.rect.width, page.rect.height
            require(abs(w-595)<1 and abs(h-842)<1, f"page {i}: expected portrait A4")
            lines = [line for block in page.get_text("dict", flags=0)["blocks"] for line in block.get("lines", [])]
            text = ["".join(s["text"] for s in line["spans"]).strip() for line in lines]
            expected = [f"Section {i:02} start", f"Section {i:02} end"] + ([str(i)] if numbered else [])
            require(text == expected, f"page {i}: wrong markers or footer")
            for line in lines[:2]:
                require(abs(line["bbox"][0]-71)<2, f"page {i}: wrong left margin")
                require(all(abs(s["size"]-14)<0.2 for s in line["spans"]), f"page {i}: wrong font size")
            require(lines[0]["bbox"][3] <= lines[1]["bbox"][1], f"page {i}: overlapping text")
            if numbered:
                x, y = lines[-1]["spans"][-1]["origin"]
                require(x > w/2 and abs(lines[-1]["bbox"][2]-(w-71))<2 and abs(y-807)<2, f"page {i}: footer position")
            for line in lines:
                pix = page.get_pixmap(clip=fitz.Rect(line["bbox"]), colorspace=fitz.csGRAY)
                require(any(v < 200 for v in pix.samples), f"page {i}: empty rendered region")
    print("PASS", path, "15 pages, markers, left margin, size, footer, rendered regions")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("directory", type=Path)
    parser.add_argument("--prepare", action="store_true")
    args = parser.parse_args()
    for flag, name in [(True, "numbered"), (False, "plain")]:
        if args.prepare:
            args.directory.mkdir(exist_ok=True, parents=True)
            with (args.directory / (name+".txt")).open("x", encoding="utf-8") as f:
                f.write(source(flag))
        else:
            check(args.directory / (name+".pdf"), flag)
