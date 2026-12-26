#!/usr/bin/env python3
"""Validates the synthetic DOCX produced by the real ArtifactEncoding path."""
import sys
import zipfile
import xml.etree.ElementTree as ET

path = sys.argv[1]
word_ns = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"
with zipfile.ZipFile(path) as a:
    assert a.testzip() is None
    assert set(a.namelist()) == {"[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/_rels/document.xml.rels", "word/styles.xml", "word/numbering.xml", "word/footer1.xml"}
    types = ET.fromstring(a.read("[Content_Types].xml"))
    assert any(e.get("PartName") == "/word/document.xml" and "wordprocessingml" in e.get("ContentType", "") for e in types)
    relations = ET.fromstring(a.read("_rels/.rels"))
    assert any(e.get("Target") == "word/document.xml" and e.get("Type", "").endswith("/officeDocument") for e in relations)
    doc = ET.fromstring(a.read("word/document.xml"))
    paragraphs = list(doc.iter(word_ns + "p"))
    assert len(paragraphs) == 4
    contents = ["".join((e.text or "") if e.tag == word_ns + "t" else "\t" if e.tag == word_ns + "tab" else ""
                        for e in para.iter()) for para in paragraphs]
    assert contents == ["Вступление 🌙", 'Пример: 中文 <тег> & "кавычки"', "Строка\tколонка", "Конец"]
    assert doc.find(".//" + word_ns + "sectPr") is not None
print("PASS: DOCX archive integrity, relationships, namespaces and lossless Unicode XML text")
