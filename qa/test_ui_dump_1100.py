#!/usr/bin/env python3
"""Synthetic self-test of the dump verifier's measurement logic, not the app."""
import xml.etree.ElementTree as ET
import unittest
from verify_ui_dump_1100 import audit

PKG="dev.lumen.chat.preview"

def node(rect, *, text="", desc="", pkg=PKG, clickable=True, enabled=True):
    x=ET.Element("node",package=pkg,text=text,**{"content-desc":desc,
        "clickable":str(clickable).lower(),"enabled":str(enabled).lower(),
        "focusable":"true","class":"android.widget.TextView","bounds":rect})
    return x

def root(*children):
    x=ET.Element("hierarchy");x.extend(children);return x


class Check(unittest.TestCase):
    def run_audit(self, tree, **opts):
        return audit(tree,package=PKG,density=3,viewport=(1080,2400),**opts)

    def test_exact_target_and_parent_span(self):
        h=node("[0,60][144,204]",desc="Меню")
        plus=node("[936,60][1080,204]")
        plus.append(node("[984,95][1028,140]",desc="Новый чат",clickable=False))
        send=node("[936,2100][1080,2244]",desc="Отправить")
        facts, errors = self.run_audit(root(h,plus,send),targets=["Меню","Новый чат","Отправить"],
                                     spans=[(64,["Меню","Новый чат"])])
        self.assertEqual(errors,[])
        self.assertEqual(len(facts),4)
        self.assertTrue(all("48.0×48.0dp" in v for v in facts[:3]))

    def test_detect_shrunken_and_overlapping(self):
        a=node("[0,60][96,204]",desc="Маленькая")
        b=node("[50,60][194,204]",desc="Перекрыта")
        _, errors=self.run_audit(root(a,b),targets=["Маленькая","Перекрыта"])
        self.assertTrue(any("below" in e for e in errors))
        self.assertTrue(any("overlap" in e for e in errors))

    def test_outside_span_duplicate_and_prohibited(self):
        a=node("[0,-1][144,143]",desc="Меню")
        b=node("[936,200][1080,344]",desc="Новый чат")
        c=node("[50,400][194,544]",text="Нельзя")
        d=node("[50,600][194,744]",text="Дубликат")
        e=node("[200,600][344,744]",text="Дубликат")
        _, errors=self.run_audit(root(a,b,c,d,e),targets=["Меню","Новый чат","Дубликат"],absent=["Нельзя"],
                                  spans=[(64,["Меню","Новый чат"])])
        self.assertTrue(any("outside" in e for e in errors))
        self.assertTrue(any("exceeds" in e for e in errors))
        self.assertTrue(any("ambiguous" in e for e in errors))
        self.assertTrue(any("prohibited" in e for e in errors))

    def test_disabled_and_other_package(self):
        a=node("[0,0][144,144]",desc="Отправить",enabled=False)
        b=node("[936,60][1080,204]",desc="Отправить",pkg="android")
        _, errors=self.run_audit(root(a,b),targets=["Отправить"])
        self.assertTrue(any("no enabled" in e for e in errors))


if __name__=="__main__":
    unittest.main()
