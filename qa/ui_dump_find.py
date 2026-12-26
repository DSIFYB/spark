#!/usr/bin/env python3
"""Find a harmless QA action target by exact label in a saved UIAutomator dump."""
import argparse
import re
import sys
import xml.etree.ElementTree as ET

p = argparse.ArgumentParser(description=__doc__)
p.add_argument("xml")
p.add_argument("label", nargs="+")
p.add_argument("--pkg", default="dev.lumen.chat.preview")
p.add_argument("--password", action="store_true")
p.add_argument("--absent", action="store_true")
p.add_argument("--x-fraction", type=float, default=0.5)
args = p.parse_args()
root = ET.parse(args.xml)
for wanted in args.label:
    for node in root.iter("node"):
        value = node.attrib
        if value.get("package") != args.pkg:
            continue
        if value.get("text") != wanted and value.get("content-desc") != wanted:
            continue
        if args.password and value.get("password") != "true":
            continue
        if args.absent:
            sys.exit(1)
        rect = tuple(map(int, re.findall(r"-?\d+", value.get("bounds", ""))))
        if len(rect) == 4 and rect[2] > rect[0] and rect[3] > rect[1]:
            fraction = max(0.0, min(0.99, args.x_fraction))
            print(int(rect[0] + fraction * (rect[2] - rect[0])), (rect[1]+rect[3])//2)
            sys.exit(0)
sys.exit(0 if args.absent else 1)
