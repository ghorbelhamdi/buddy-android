#!/usr/bin/env python3
"""The colours Buddy writes small text in (Theme.java) reach 4.5:1 on every ground text stands on, in both themes and each
surface: the page, a card and what lies on a card. Reads the numbers from the source; needs no phone.

  tools/contrast-test.py
"""
import os
import re
import sys

SOURCE = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../app/src/main/java/app/buddy/assistant/Theme.java")
GROUNDS = ("page", "card", "inner card")
INKS = ("TEXT", "TEXT2", "MUTED", "OK", "ERR", "WARN")


def luminance(c):
    parts = [((c >> s) & 0xFF) / 255 for s in (16, 8, 0)]
    r, g, b = [p / 12.92 if p <= 0.03928 else ((p + 0.055) / 1.055) ** 2.4 for p in parts]
    return 0.2126 * r + 0.7152 * g + 0.0722 * b


def contrast(a, b):
    hi, lo = sorted((luminance(a), luminance(b)), reverse=True)
    return (hi + 0.05) / (lo + 0.05)


code = open(SOURCE, encoding="utf-8").read()
body = code[code.index("static boolean load("):code.index("Ui.ACCENT = accent;")]
at = body.index("} else {")
failed = checked = 0
for theme, part in (("dark", body[:at]), ("light", body[at:])):
    grounds = [[int(x, 16) for x in m] for m in re.findall(r"set\(0xFF(\w{6}), 0xFF(\w{6}), 0xFF(\w{6}),", part)]
    inks = {n: int(v, 16) for n, v in re.findall(r"Ui\.(\w+) = 0xFF(\w{6});", part)}
    missing = [n for n in INKS if n not in inks]
    if len(grounds) < 2 or missing:
        sys.exit("contrast-test: can't read the %s theme in Theme.java (%s)" % (theme, ", ".join(missing) or "surfaces"))
    for ground in grounds:
        for name, g in zip(GROUNDS, ground):
            for ink in INKS:
                checked += 1
                c = contrast(inks[ink], g)
                if c < 4.5:
                    failed += 1
                    print("%s: Ui.%s #%06X on the %s #%06X is %.2f:1" % (theme, ink, inks[ink], name, g, c))
print("contrast-test: %d of %d pairs under 4.5:1" % (failed, checked) if failed else "contrast-test OK (%d pairs)" % checked)
sys.exit(1 if failed else 0)
