#!/usr/bin/env python3
"""Makes the two public pages of Buddy Code, its guide and its privacy policy, from docs/GUIDE-CODE.md and
docs/PRIVACY-CODE.md. The website (branch gh-pages) serves files as they are, so the .md files would show as raw text.

  site_pages.py <folder>            writes <folder>/code/guide.html and code/privacy.html, and lists both in
                                    <folder>/sitemap.xml when there is one; <folder> is a checkout of gh-pages
  site_pages.py <folder> --draft    also while something in the documents is still marked TO FILL IN; the pages then
                                    say that they are drafts
  site_pages.py --self-test

It commits and pushes nothing. The addresses are the ones in play's Edition (GUIDE_URL, PRIVACY_URL); a page that
moves away from them stops the script. It knows the Markdown these two files use (headings, paragraphs, lists, tables,
quotes, code, bold, italic, links) and stops at anything else, rather than print it wrong.
"""
import datetime
import html
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
SITE = "https://ghorbelhamdi.github.io/buddy-android/"
PAGES = (("docs/GUIDE-CODE.md", "code/guide.html", "GUIDE_URL", "How to use Buddy Code: AI agents in chats on your Android phone."),
         ("docs/PRIVACY-CODE.md", "code/privacy.html", "PRIVACY_URL", "What data Buddy Code handles, where it goes and why."))
EDITION = "app/src/play/java/app/buddy/assistant/Edition.java"
OPEN = "TO FILL IN"

PAGE = """<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>%(title)s</title>
<meta name="description" content="%(about)s">
<link rel="canonical" href="%(url)s">
<style>
:root{--bg:#f7f7fa;--card:#fff;--text:#16161d;--muted:#5d5d6e;--line:#e3e3ea;--accent:#a84a2b}
@media (prefers-color-scheme:dark){:root{--bg:#121218;--card:#1c1c24;--text:#ececf1;--muted:#a3a3b3;--line:#2c2c37;--accent:#e38a6b}}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font:17px/1.6 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif}
main{max-width:760px;margin:0 auto;padding:32px 16px 64px}
h1{font-size:clamp(28px,6vw,38px);line-height:1.2;margin:0 0 16px}
h2{font-size:24px;line-height:1.3;margin:40px 0 8px}
h3{font-size:19px;margin:28px 0 8px}
a{color:var(--accent);overflow-wrap:anywhere}
li{margin:6px 0}
code{background:var(--card);border:1px solid var(--line);border-radius:5px;padding:1px 5px;font-size:.88em;overflow-wrap:anywhere}
pre{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:12px;overflow-x:auto}
pre code{border:0;padding:0}
.table{overflow-x:auto}
table{border-collapse:collapse;width:100%%;font-size:16px}
th,td{border:1px solid var(--line);padding:8px 10px;text-align:left;vertical-align:top}
th{background:var(--card)}
blockquote{margin:16px 0;padding:2px 16px;border-left:3px solid var(--line);color:var(--muted)}
.draft{background:#b3261e;color:#fff;padding:10px 16px;text-align:center}
nav{margin-bottom:24px;font-size:15px}
</style>
</head>
<body>
%(draft)s<main>
<nav>%(nav)s</nav>
%(body)s
</main>
</body>
</html>
"""


class Unknown(Exception):
    pass


def slug(text):
    """A heading's anchor, as GitHub makes it: the table of contents in the .md file links to these."""
    text = re.sub(r"[`*]", "", text).strip().lower()
    return re.sub(r"[^\w\- ]", "", text).replace(" ", "-")


def inline(text, source):
    """Bold, italic, code and links in one line of text."""
    kept = []

    def keep(s):
        kept.append(s)
        return "\0%d\0" % (len(kept) - 1)

    def link(label, url):
        if not re.match(r"https?://|#[\w-]+$|mailto:[\w.+-]+@[\w-]+(\.[\w-]+)+$", url):
            raise Unknown("%s: a link that the page can't have: %s" % (source, url))
        return '<a href="%s">%s</a>' % (html.escape(url), label)

    text = re.sub(r"`([^`]+)`", lambda m: keep("<code>%s</code>" % html.escape(m.group(1))), text)
    text = html.escape(text, quote=False)
    text = re.sub(r"\[([^\]]+)\]\(([^)\s]+)\)", lambda m: keep(link(m.group(1), html.unescape(m.group(2)))), text)
    text = re.sub(r"https?://[^\s<>()]*[^\s<>().,;:]", lambda m: keep(link(m.group(0), html.unescape(m.group(0)))), text)
    text = re.sub(r"\*\*(.+?)\*\*", r"<strong>\1</strong>", text)
    text = re.sub(r"(?<![\w*])\*([^*\s][^*]*?)\*(?![\w*])", r"<em>\1</em>", text)
    if "**" in text or "![" in text:
        raise Unknown("%s: can't read this line: %s" % (source, text[:100]))
    while "\0" in text:
        text = re.sub("\0(\\d+)\0", lambda m: kept[int(m.group(1))], text)
    return text


def render(md, source):
    """The document as HTML, and its first heading."""
    out, title, lines, i = [], None, md.split("\n"), 0
    lists = []  # the indents of the lists that are open

    def close(to=0):
        while len(lists) > to:
            out.append("</li></ul>")
            lists.pop()

    while i < len(lines):
        line = lines[i]
        item = re.match(r"( *)- (.*)$", line)
        if item:
            depth = len(item.group(1))
            while lists and depth < lists[-1]:
                close(len(lists) - 1)
            if lists and depth == lists[-1]:
                out.append("</li>")
            else:
                out.append("<ul>")
                lists.append(depth)
            out.append("<li>" + inline(item.group(2), source))
            i += 1
            continue
        if not line.strip():
            i += 1
            continue
        close()
        head = re.match(r"(#{1,3}) (.+)$", line)
        if head:
            level, text = len(head.group(1)), head.group(2)
            title = title or re.sub(r"[`*]", "", text)
            out.append('<h%d id="%s">%s</h%d>' % (level, slug(text), inline(text, source), level))
            i += 1
        elif line.startswith("|"):
            rows = []
            while i < len(lines) and lines[i].startswith("|"):
                rows.append([c.strip() for c in lines[i].strip().strip("|").split("|")])
                i += 1
            if len(rows) < 2 or not all(re.match(r":?-+:?$", c) for c in rows[1]):
                raise Unknown("%s: a table without its line under the heading: %s" % (source, line[:80]))
            if any(len(r) != len(rows[0]) for r in rows):
                raise Unknown("%s: a table with rows of different lengths: %s" % (source, line[:80]))
            out.append('<div class="table"><table><tr>%s</tr>' % "".join("<th>%s</th>" % inline(c, source) for c in rows[0]))
            out += ["<tr>%s</tr>" % "".join("<td>%s</td>" % inline(c, source) for c in r) for r in rows[2:]]
            out.append("</table></div>")
        elif line.startswith("```"):
            end = next((n for n in range(i + 1, len(lines)) if lines[n].startswith("```")), None)
            if end is None:
                raise Unknown("%s: code that doesn't end" % source)
            out.append("<pre><code>%s</code></pre>" % html.escape("\n".join(lines[i + 1:end])))
            i = end + 1
        else:
            quote, text = line.startswith("> "), []
            if re.match(r"(\d+\. |#|\* |\+ |---|<|    )", line):
                raise Unknown("%s: can't read this line: %s" % (source, line[:100]))
            while i < len(lines) and lines[i].strip() and lines[i].startswith("> ") == quote \
                    and not re.match(r"(#|\||```| *- )", lines[i]):
                text.append(lines[i][2:] if quote else lines[i])
                i += 1
            p = "<p>%s</p>" % inline(" ".join(text), source)
            out.append("<blockquote>%s</blockquote>" % p if quote else p)
    close()
    body = "\n".join(out)
    ids = set(re.findall(r' id="([^"]*)"', body))
    for a in re.findall(r'href="#([^"]*)"', body):
        if a not in ids:
            raise Unknown("%s: a link to a part that isn't there: #%s" % (source, a))
    return body, title


def sitemap(text, urls, day):
    """The site's list of pages with these in it, each dated."""
    for url in urls:
        entry = "<url><loc>%s</loc><lastmod>%s</lastmod></url>" % (url, day)
        text, n = re.subn(r"<url>\s*<loc>%s</loc>.*?</url>" % re.escape(url), lambda m: entry, text, flags=re.S)
        if not n:
            text = text.replace("</urlset>", entry + "</urlset>")
    return text


def make(folder, draft):
    with open(os.path.join(ROOT, EDITION), encoding="utf-8") as f:
        edition = f.read()
    ready = []
    for source, target, name, about in PAGES:
        if '%s = "%s"' % (name, SITE + target) not in edition:
            raise Unknown("play's Edition.%s isn't %s" % (name, SITE + target))
        with open(os.path.join(ROOT, source), encoding="utf-8") as f:
            md = f.read()
        if OPEN in md and not draft:
            raise Unknown("%s: something is still marked %s: %s" % (
                source, OPEN, "; ".join(re.findall(r"\[(%s[^\]]*)\]" % OPEN, md))))
        body, title = render(md, source)
        other = [("Buddy Code guide", "guide.html"), ("Privacy policy", "privacy.html")]
        nav = " · ".join("<span>%s</span>" % t if target.endswith(u) else '<a href="%s">%s</a>' % (u, t) for t, u in other)
        ready.append((target, PAGE % {
            "title": html.escape(title), "about": html.escape(about), "url": SITE + target, "body": body, "nav": nav,
            "draft": '<p class="draft">Draft: not the published text.</p>\n' if draft else ""}))
    os.makedirs(os.path.join(folder, "code"), exist_ok=True)
    for target, page in ready:
        with open(os.path.join(folder, target), "w", encoding="utf-8") as f:
            f.write(page)
        print("wrote " + os.path.join(folder, target))
    path = os.path.join(folder, "sitemap.xml")
    if os.path.isfile(path):
        with open(path, encoding="utf-8") as f:
            text = f.read()
        with open(path, "w", encoding="utf-8") as f:
            f.write(sitemap(text, [SITE + t for t, _ in ready], datetime.date.today().isoformat()))
        print("listed both in " + path)


def self_test():
    body, title = render("# A *b*\n\nText **bold *and* more** `x<y` & [a](https://e.org/a_b_c) https://e.org/c.\nsame line [m](mailto:a.b@e.org)\n\n"
                         "- one\n  - inner\n- two [x](#part-two)\n\n## Part two\n\n| H | I |\n|---|---|\n| `a` | b |\n\n> said\n", "test")
    assert title == "A b", title
    for part in ('<h1 id="a-b">A <em>b</em></h1>', "<strong>bold <em>and</em> more</strong>", "<code>x&lt;y</code> &amp; ",
                 '<a href="https://e.org/a_b_c">a</a>', '<a href="https://e.org/c">https://e.org/c</a>.', 'same line <a href="mailto:a.b@e.org">m</a></p>',
                 "<ul>\n<li>one\n<ul>\n<li>inner\n</li></ul>\n</li>\n<li>two ", '<h2 id="part-two">', "<td><code>a</code></td><td>b</td>",
                 "<blockquote><p>said</p></blockquote>"):
        assert part in body, part + "\n" + body
    for bad in ("1. one", "[a](docs/x.md)", "| a |\n| b |", "<b>x</b>", "[a](#none)", "**open"):
        try:
            render(bad, "test")
        except Unknown:
            continue
        raise AssertionError("read without a word: " + bad)
    once = sitemap("<urlset><url><loc>s/</loc><lastmod>1</lastmod></url></urlset>", ["s/a"], "2")
    assert once == sitemap(once, ["s/a"], "2") and once.count("<url>") == 2, once
    print("site_pages self-test passed")


def main():
    args = sys.argv[1:]
    if args == ["--self-test"]:
        return self_test()
    draft = "--draft" in args
    args = [a for a in args if a != "--draft"]
    if len(args) != 1 or args[0].startswith("-") or not os.path.isdir(args[0]):
        sys.exit("usage: site_pages.py <checkout of gh-pages> [--draft] | --self-test")
    try:
        make(args[0], draft)
    except Unknown as e:
        sys.exit("site_pages: %s" % e)


if __name__ == "__main__":
    main()
