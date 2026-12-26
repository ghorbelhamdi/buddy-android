#!/usr/bin/env python3
"""Vector icons for Android 6: its path reader takes the points after a first "m x y" for more moves instead of lines, and
it knows no fillType. So the watch app's icons carry plain paths: absolute, one letter per step.

  plain_paths.py --fix FILE...    rewrites the pathData of these drawables
  plain_paths.py FILE...          says which ones old Android would draw wrong (exit 1)
"""
import re
import sys

N = {'M': 2, 'L': 2, 'H': 1, 'V': 1, 'C': 6, 'S': 4, 'Q': 4, 'T': 2, 'A': 7, 'Z': 0}
TOKEN = re.compile(r'[MmLlHhVvCcSsQqTtAaZz]|[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?')


def steps(d):
    """[(letter, numbers)] with every repeated step spelled out."""
    out, i, t = [], 0, TOKEN.findall(d)
    if any(c in 'Aa' for c in t):  # (the two flags may be glued to the next number)
        t = []
        for part in re.findall(r'[A-Za-z][^A-Za-z]*', d):
            if part[0] in 'Aa':
                t.append(part[0])
                rest = part[1:]
                k = 0
                while rest.strip(' ,'):
                    rest = rest.lstrip(' ,\n\t')
                    m = re.match(r'[01]', rest) if k % 7 in (3, 4) else TOKEN.match(rest)
                    t.append(m.group())
                    rest = rest[m.end():]
                    k += 1
            else:
                t += TOKEN.findall(part)
    while i < len(t):
        c = t[i]
        i += 1
        n = N[c.upper()]
        if n == 0:
            out.append((c, []))
            continue
        first = True
        while i < len(t) and not t[i].isalpha():
            out.append((c if first or c not in 'Mm' else 'Ll'[c == 'm'], [float(x) for x in t[i:i + n]]))
            i += n
            first = False
    return out


def num(x):
    s = ('%.3f' % x).rstrip('0').rstrip('.')
    return '0' if s == '-0' else s


def plain(d):
    x = y = sx = sy = 0.0
    last, ctrl, out = '', None, []
    for c, v in steps(d):
        u, rel = c.upper(), c.islower()
        if u == 'Z':
            out.append('Z')
            x, y = sx, sy
        else:
            if u == 'H':
                u, v = 'L', [v[0] + (x if rel else 0), y]
            elif u == 'V':
                u, v = 'L', [x, v[0] + (y if rel else 0)]
            elif u == 'A':
                v = v[:5] + [v[5] + (x if rel else 0), v[6] + (y if rel else 0)]
            elif rel:
                v = [a + (x if k % 2 == 0 else y) for k, a in enumerate(v)]
            if u == 'S':
                v = ([2 * x - ctrl[0], 2 * y - ctrl[1]] if last in 'CS' and ctrl else [x, y]) + v
                u, was = 'C', 'S'
            elif u == 'T':
                v = ([2 * x - ctrl[0], 2 * y - ctrl[1]] if last in 'QT' and ctrl else [x, y]) + v
                u, was = 'Q', 'T'
            else:
                was = u
            ctrl = v[-4:-2] if u in 'CQ' else None
            out.append(u + ','.join(num(a) for a in v))
            x, y = v[-2], v[-1]
            if u == 'M':
                sx, sy = x, y
            last = was
            continue
        last, ctrl = 'Z', None
    return ''.join(out)


def bad(text):
    why = []
    if 'fillType' in text:
        why.append('fillType')
    for d in re.findall(r'pathData="([^"]+)"', text):
        for part in re.findall(r'[Mm][^A-Za-z]*', d):
            if len(TOKEN.findall(part)) > 3:
                why.append('points after a move')
                break
    return why


def main(a):
    fix = a[:1] == ['--fix']
    wrong = 0
    for f in a[fix:]:
        text = open(f, encoding='utf-8').read()
        if fix:
            new = re.sub(r'(pathData=")([^"]+)(")', lambda m: m[1] + plain(m[2]) + m[3], text)
            if new != text:
                open(f, 'w', encoding='utf-8').write(new)
        elif bad(text):
            wrong += 1
            print('%s: old Android draws it wrong (%s): tools/plain_paths.py --fix' % (f, ', '.join(sorted(set(bad(text))))))
    return 1 if wrong else 0


if __name__ == '__main__':
    sys.exit(main(sys.argv[1:]))
