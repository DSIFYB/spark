#!/usr/bin/env python3
"""Verify named, visible target geometry on a genuine UIAutomator dump.

Bounds are viewport-clipped pixel rectangles. This is a geometry/transcript
check, not a rendered text, contrast, frame-rate, or physical-device claim.
"""
import argparse
import re
import sys
import xml.etree.ElementTree as ET
from itertools import combinations


def rectangle(node):
    value = node.get("bounds", "")
    match = re.fullmatch(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", value)
    if not match:
        return None
    bounds = tuple(map(int, match.groups()))
    return bounds if bounds[2] > bounds[0] and bounds[3] > bounds[1] else None


def same_label(node, label):
    return label in (node.get("text"), node.get("content-desc"))


def audit(root, *, package, density, viewport, targets=(), absent=(), spans=(), min_dp=48):
    """Return (observations, failures). No input tree mutation or device action."""
    if density <= 0 or min(viewport) <= 0:
        raise ValueError("positive real density and viewport required")
    parents = {child: parent for parent in root.iter() for child in parent}
    nodes = [n for n in root.iter("node") if n.get("package") == package]
    errors, facts, selected = [], [], {}
    def actionable(node):
        while node is not None and node.get("package") == package:
            if node.get("enabled") == "true" and (
                node.get("clickable") == "true"
                or node.get("long-clickable") == "true"
                or (node.get("focusable") == "true" and node.get("class", "").endswith("EditText"))
            ):
                return node
            node = parents.get(node)
        return None

    def pick(label):
        matches = [n for n in nodes if same_label(n, label) and rectangle(n)]
        candidates = set(filter(lambda n: n is not None, map(actionable, matches)))
        # A visible label and its actionable ancestor may share the same name.
        if not candidates:
            errors.append(f"{label!r}: no enabled actionable visible target")
            return None
        if len(candidates) != 1:
            errors.append(f"{label!r}: ambiguous {len(candidates)} actionable matches")
            return None
        return candidates.pop()

    # Distinct exact labels named by a caller must be measurable even when only
    # referenced in a span rule. Duplicate labels are not quietly resolved.
    labels = list(dict.fromkeys(list(targets) + [l for _, group in spans for l in group]))
    for label in labels:
        node = pick(label)
        if node is None:
            continue
        bounds = rectangle(node)
        if bounds is None:
            errors.append(f"{label!r}: actionable ancestor has no visible bounds")
            continue
        x1,y1,x2,y2 = bounds
        if not(0 <= x1 < x2 <= viewport[0] and 0 <= y1 < y2 <= viewport[1]):
            errors.append(f"{label!r}: target outside given viewport: {bounds}")
        w,h = (x2-x1)/density, (y2-y1)/density
        facts.append(f"{label}: {w:.1f}×{h:.1f}dp at {bounds}")
        # ±0.5px supports legitimate odd density rounding. This cannot measure
        # invisible TouchDelegate areas: if present, device interaction required.
        if (x2-x1)+.5 < min_dp*density or (y2-y1)+.5 < min_dp*density:
            errors.append(f"{label!r}: visible hit bounds below {min_dp:g}dp")
        selected[label]=(node,bounds)

    def ancestor(a,b):
        while b in parents:
            b=parents[b]
            if b is a:
                return True
        return False
    for (name,(a,ar)),(other,(b,br)) in combinations(selected.items(), 2):
        if a is b or ancestor(a,b) or ancestor(b,a):
            continue
        intersection=min(ar[2],br[2])-max(ar[0],br[0]),min(ar[3],br[3])-max(ar[1],br[1])
        if min(intersection)>0:
            errors.append(f"{name!r} and {other!r}: independent interactive bounds overlap")

    for label in absent:
        if any(same_label(node,label) and rectangle(node) for node in nodes):
            errors.append(f"{label!r}: prohibited visible label found")
    for limit, group in spans:
        found = [selected[label][1] for label in group if label in selected]
        if len(found)==len(group):
            span = (max(b[3] for b in found)-min(b[1] for b in found))/density
            facts.append(f"vertical span {group}: {span:.1f}dp (max {limit:g})")
            if span > limit + .5/density:
                errors.append(f"{group}: named target span exceeds {limit:g}dp")
    return facts,errors


def main(argv=None):
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("xml")
    p.add_argument("--pkg",default="dev.lumen.chat.preview")
    p.add_argument("--density",type=float,required=True,help="actual device density factor, not dpi")
    p.add_argument("--viewport",type=int,nargs=2,required=True,metavar=("WIDTH_PX","HEIGHT_PX"))
    p.add_argument("--target",action="append",default=[])
    p.add_argument("--absent",action="append",default=[])
    p.add_argument("--max-span",action="append",nargs="+",default=[],metavar="MAX_DP_OR_LABEL")
    a=p.parse_args(argv)
    spans=[]
    for entry in a.max_span:
        if len(entry)<3:
            p.error("--max-span requires a maximum dp and ≥2 named targets")
        try:
            n=float(entry[0])
        except ValueError:
            p.error("--max-span maximum must be numeric")
        if not n>0:
            p.error("--max-span maximum must be positive")
        spans.append((n,entry[1:]))
    if not(a.target or a.absent or spans):
        p.error("name at least one actual target, span or prohibited label")
    try:
        facts,errors=audit(ET.parse(a.xml).getroot(), package=a.pkg, density=a.density,
                          viewport=a.viewport, targets=a.target, absent=a.absent, spans=spans)
    except (OSError,ValueError,ET.ParseError) as e:
        p.error(str(e))
    for fact in facts:
        print(fact)
    for error in errors:
        print("FAIL:",error,file=sys.stderr)
    if errors:
        return 1
    print("PASS named hierarchy geometry only; visually inspect text and behavior on the device")
    return 0


if __name__=="__main__":
    sys.exit(main())
