# JLaTeXMath (Android port), as kept in Buddy

Buddy draws formulas in the chat (issue #110) with JLaTeXMath, a Java library that lays out LaTeX maths, in its
Android port by noties: https://github.com/noties/jlatexmath-android, tag `v0.2.0` (the repository is archived).
JLaTeXMath itself comes from the Scilab project (DENIZET Calixte and others), and before that from JMathTeX.

Licence: GNU GPL version 2 or later with a linking exception ([`LICENSE`](LICENSE), [`COPYING`](COPYING)). The fonts
have their own licences, in `res/org/scilab/forge/jlatexmath/fonts/licences/`: Knuth's licence (Computer Modern),
the dsrom licence and the SIL Open Font License 1.1 (the AMS fonts). All of them are also in
[`../jlatexmath-LICENSE.txt`](../jlatexmath-LICENSE.txt), which Buddy shows in Settings with the other licences.

## What is here

- `java/`: the library's source from the tag's `jlatexmath/src/main/java`, built into Buddy by `build.sh` and Gradle.
- `res/`: the tag's `jlatexmath/src/main/assets` (fonts, symbol and font tables), unchanged. The whole of
  `third_party/` is packed into the APK's assets, so this source ships with the app too.
- `LICENSE`, `COPYING`: from the tag.

Left out: `JLatexMathView.java` (it needs the library's own Android resources), `JLatexMathDrawable.java` and
`JLatexMathInitProvider.java` (a ContentProvider; Buddy starts the library itself), the `res/` attributes they used,
and the tests and examples.

## Changes made for Buddy (2026-12-01)

Each changed file says so in its first line.

1. `ru/noties/jlatexmath/JLatexMathAndroid.java`: the fonts and tables are read from
   `third_party/jlatexmath/res/org/scilab/forge/jlatexmath/` in the app's assets.
2. `JLatexMathAndroid.java`, `org/scilab/forge/jlatexmath/DefaultTeXFontParser.java`, `ru/noties/jlatexmath/awt/Font.java`
   and `ru/noties/jlatexmath/awt/geom/AffineTransform.java`: the `androidx.annotation` `@NonNull`/`@Nullable`
   annotations and their imports are removed (Buddy has no AndroidX).
3. Commands that change the library's shared state are removed, so a formula in one reply can't change how any other
   one draws (and a recursive definition can't run forever):
   - `PredefinedCommands.java`: `\newcommand`, `\renewcommand`, `\newenvironment`, `\renewenvironment`,
     `\definecolor`, `\DeclareMathSizes`, `\magnification` and `\jlmExternalFont` (it set the font of every later
     formula) are no longer registered (they are unknown commands now);
   - `PredefMacros.java`: `\DeclareMathOperator` is no longer defined;
   - `TeXParser.java`: the first pass no longer handles `\newcommand` and `\renewcommand` itself.
4. `MatrixAtom.java`: a table's column spec (`\begin{array}{*{3}{c}}`) may be at most 2,000 characters once its
   `*{n}{...}` repeats are written out, so repeats inside repeats can't multiply into millions of columns; past that
   the formula fails with "Too many columns in the array".

Buddy also checks every formula before the library sees it (`app/.../MathText.java`) and lays formulas out on a
thread of their own with a deadline (`app/.../MathEngine.java`).
