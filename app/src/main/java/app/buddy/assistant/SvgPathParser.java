package app.buddy.assistant;

import android.graphics.Path;
import android.graphics.RectF;

/**
 * Lightweight zero-dependency SVG path {@code d="..."} parser for Android {@link Path}.
 * Supports M/m, L/l, H/h, V/v, C/c, S/s, Q/q, T/t, A/a, and Z/z commands.
 */
final class SvgPathParser {
    private final String data;
    private final int len;
    private int pos;

    private SvgPathParser(String data) {
        this.data = data == null ? "" : data;
        this.len = this.data.length();
    }

    static Path parse(String pathData) {
        Path path = new Path();
        if (pathData == null || pathData.isEmpty()) return path;
        new SvgPathParser(pathData).parseInto(path);
        return path;
    }

    private void parseInto(Path path) {
        float curX = 0f, curY = 0f;
        float startX = 0f, startY = 0f;
        float lastCtrlX = 0f, lastCtrlY = 0f;
        char lastCmd = 0;
        char cmd = 0;

        while (true) {
            skipSeparators();
            if (pos >= len) break;
            char ch = data.charAt(pos);
            if (isCommand(ch)) {
                cmd = ch;
                pos++;
            } else if (cmd == 0) {
                break;
            } else {
                // Implicit repeat: after M/m, subsequent coordinate pairs are L/l
                if (cmd == 'M') cmd = 'L';
                else if (cmd == 'm') cmd = 'l';
            }

            boolean rel = Character.isLowerCase(cmd);
            char upper = Character.toUpperCase(cmd);

            switch (upper) {
                case 'M': {
                    float x = nextFloat();
                    float y = nextFloat();
                    if (rel) {
                        x += curX;
                        y += curY;
                    }
                    path.moveTo(x, y);
                    curX = x;
                    curY = y;
                    startX = x;
                    startY = y;
                    lastCtrlX = curX;
                    lastCtrlY = curY;
                    break;
                }
                case 'L': {
                    float x = nextFloat();
                    float y = nextFloat();
                    if (rel) {
                        x += curX;
                        y += curY;
                    }
                    path.lineTo(x, y);
                    curX = x;
                    curY = y;
                    lastCtrlX = curX;
                    lastCtrlY = curY;
                    break;
                }
                case 'H': {
                    float x = nextFloat();
                    if (rel) x += curX;
                    path.lineTo(x, curY);
                    curX = x;
                    lastCtrlX = curX;
                    lastCtrlY = curY;
                    break;
                }
                case 'V': {
                    float y = nextFloat();
                    if (rel) y += curY;
                    path.lineTo(curX, y);
                    curY = y;
                    lastCtrlX = curX;
                    lastCtrlY = curY;
                    break;
                }
                case 'C': {
                    float x1 = nextFloat(), y1 = nextFloat();
                    float x2 = nextFloat(), y2 = nextFloat();
                    float x = nextFloat(), y = nextFloat();
                    if (rel) {
                        x1 += curX; y1 += curY;
                        x2 += curX; y2 += curY;
                        x += curX; y += curY;
                    }
                    path.cubicTo(x1, y1, x2, y2, x, y);
                    lastCtrlX = x2;
                    lastCtrlY = y2;
                    curX = x;
                    curY = y;
                    break;
                }
                case 'S': {
                    float x1 = (lastCmd == 'C' || lastCmd == 'c' || lastCmd == 'S' || lastCmd == 's')
                            ? 2 * curX - lastCtrlX : curX;
                    float y1 = (lastCmd == 'C' || lastCmd == 'c' || lastCmd == 'S' || lastCmd == 's')
                            ? 2 * curY - lastCtrlY : curY;
                    float x2 = nextFloat(), y2 = nextFloat();
                    float x = nextFloat(), y = nextFloat();
                    if (rel) {
                        x2 += curX; y2 += curY;
                        x += curX; y += curY;
                    }
                    path.cubicTo(x1, y1, x2, y2, x, y);
                    lastCtrlX = x2;
                    lastCtrlY = y2;
                    curX = x;
                    curY = y;
                    break;
                }
                case 'Q': {
                    float x1 = nextFloat(), y1 = nextFloat();
                    float x = nextFloat(), y = nextFloat();
                    if (rel) {
                        x1 += curX; y1 += curY;
                        x += curX; y += curY;
                    }
                    path.quadTo(x1, y1, x, y);
                    lastCtrlX = x1;
                    lastCtrlY = y1;
                    curX = x;
                    curY = y;
                    break;
                }
                case 'T': {
                    float x1 = (lastCmd == 'Q' || lastCmd == 'q' || lastCmd == 'T' || lastCmd == 't')
                            ? 2 * curX - lastCtrlX : curX;
                    float y1 = (lastCmd == 'Q' || lastCmd == 'q' || lastCmd == 'T' || lastCmd == 't')
                            ? 2 * curY - lastCtrlY : curY;
                    float x = nextFloat(), y = nextFloat();
                    if (rel) {
                        x += curX; y += curY;
                    }
                    path.quadTo(x1, y1, x, y);
                    lastCtrlX = x1;
                    lastCtrlY = y1;
                    curX = x;
                    curY = y;
                    break;
                }
                case 'A': {
                    float rx = nextFloat(), ry = nextFloat();
                    float xAxisRot = nextFloat();
                    boolean largeArc = nextFlag();
                    boolean sweep = nextFlag();
                    float x = nextFloat(), y = nextFloat();
                    if (rel) {
                        x += curX;
                        y += curY;
                    }
                    drawArc(path, curX, curY, x, y, rx, ry, xAxisRot, largeArc, sweep);
                    curX = x;
                    curY = y;
                    lastCtrlX = curX;
                    lastCtrlY = curY;
                    break;
                }
                case 'Z': {
                    path.close();
                    curX = startX;
                    curY = startY;
                    lastCtrlX = curX;
                    lastCtrlY = curY;
                    break;
                }
                default:
                    return;
            }
            lastCmd = cmd;
        }
    }

    private static void drawArc(Path p, float x0, float y0, float x, float y,
                                float a, float b, float thetaDeg, boolean isMoreThanHalf, boolean isPositiveArc) {
        if (x0 == x && y0 == y) return;
        if (a == 0f || b == 0f) {
            p.lineTo(x, y);
            return;
        }
        double theta = Math.toRadians(thetaDeg);
        double cosTheta = Math.cos(theta);
        double sinTheta = Math.sin(theta);

        double x0p = (x0 * cosTheta + y0 * sinTheta) / a;
        double y0p = (-x0 * sinTheta + y0 * cosTheta) / b;
        double x1p = (x * cosTheta + y * sinTheta) / a;
        double y1p = (-x * sinTheta + y * cosTheta) / b;

        double dx = x0p - x1p;
        double dy = y0p - y1p;
        double xm = (x0p + x1p) / 2.0;
        double ym = (y0p + y1p) / 2.0;

        double dsq = dx * dx + dy * dy;
        if (dsq == 0.0) return;

        double disc = 1.0 / dsq - 0.25;
        if (disc < 0.0) {
            float adjust = (float) (Math.sqrt(dsq) / 1.99999);
            drawArc(p, x0, y0, x, y, a * adjust, b * adjust, thetaDeg, isMoreThanHalf, isPositiveArc);
            return;
        }
        double s = Math.sqrt(disc);
        double sdx = s * dx;
        double sdy = s * dy;
        double cx, cy;
        if (isMoreThanHalf == isPositiveArc) {
            cx = xm - sdy;
            cy = ym + sdx;
        } else {
            cx = xm + sdy;
            cy = ym - sdx;
        }

        double eta0 = Math.atan2(y0p - cy, x0p - cx);
        double eta1 = Math.atan2(y1p - cy, x1p - cx);
        double sweep = eta1 - eta0;
        if (isPositiveArc != (sweep >= 0)) {
            if (sweep > 0) sweep -= 2 * Math.PI;
            else sweep += 2 * Math.PI;
        }

        cx *= a;
        cy *= b;
        double tcx = cx;
        cx = cx * cosTheta - cy * sinTheta;
        cy = tcx * sinTheta + cy * cosTheta;

        arcToBezier(p, cx, cy, a, b, x0, y0, theta, eta0, sweep);
    }

    private static void arcToBezier(Path p, double cx, double cy, double a, double b,
                                    double e1x, double e1y, double theta, double start, double sweep) {
        int numSegments = (int) Math.ceil(Math.abs(sweep * 4.0 / Math.PI));
        if (numSegments == 0) numSegments = 1;
        double eta1 = start;
        double cosTheta = Math.cos(theta);
        double sinTheta = Math.sin(theta);
        double cosEta1 = Math.cos(eta1);
        double sinEta1 = Math.sin(eta1);
        double ep1x = (-a * cosTheta * sinEta1) - (b * sinTheta * cosEta1);
        double ep1y = (-a * sinTheta * sinEta1) + (b * cosTheta * cosEta1);
        double anglePerSegment = sweep / numSegments;

        for (int i = 0; i < numSegments; i++) {
            double eta2 = eta1 + anglePerSegment;
            double sinEta2 = Math.sin(eta2);
            double cosEta2 = Math.cos(eta2);
            double e2x = cx + (a * cosTheta * cosEta2) - (b * sinTheta * sinEta2);
            double e2y = cy + (a * sinTheta * cosEta2) + (b * cosTheta * sinEta2);
            double ep2x = -a * cosTheta * sinEta2 - b * sinTheta * cosEta2;
            double ep2y = -a * sinTheta * sinEta2 + b * cosTheta * cosEta2;
            double tanDiff2 = Math.tan((eta2 - eta1) / 2.0);
            double alpha = Math.sin(eta2 - eta1) * (Math.sqrt(4.0 + (3.0 * tanDiff2 * tanDiff2)) - 1.0) / 3.0;
            double q1x = e1x + alpha * ep1x;
            double q1y = e1y + alpha * ep1y;
            double q2x = e2x - alpha * ep2x;
            double q2y = e2y - alpha * ep2y;

            p.cubicTo((float) q1x, (float) q1y, (float) q2x, (float) q2y, (float) e2x, (float) e2y);
            eta1 = eta2;
            e1x = e2x;
            e1y = e2y;
            ep1x = ep2x;
            ep1y = ep2y;
        }
    }

    private static boolean isCommand(char ch) {
        return (ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z');
    }

    private void skipSeparators() {
        while (pos < len) {
            char c = data.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == ',') pos++;
            else break;
        }
    }

    private boolean nextFlag() {
        skipSeparators();
        if (pos >= len) return false;
        char c = data.charAt(pos++);
        return c == '1';
    }

    private float nextFloat() {
        skipSeparators();
        if (pos >= len) return 0f;
        int start = pos;
        char c = data.charAt(pos);
        if (c == '+' || c == '-') pos++;
        boolean seenDot = false;
        boolean seenExp = false;
        while (pos < len) {
            c = data.charAt(pos);
            if (c >= '0' && c <= '9') {
                pos++;
            } else if (c == '.' && !seenDot && !seenExp) {
                seenDot = true;
                pos++;
            } else if ((c == 'e' || c == 'E') && !seenExp) {
                seenExp = true;
                pos++;
                if (pos < len && (data.charAt(pos) == '+' || data.charAt(pos) == '-')) pos++;
            } else {
                break;
            }
        }
        if (pos == start) return 0f;
        try {
            return Float.parseFloat(data.substring(start, pos));
        } catch (NumberFormatException e) {
            return 0f;
        }
    }

    /** Convenience helper for rectangles/circles/lines in JSON storyboards. */
    static Path rect(float x, float y, float w, float h, float rx) {
        Path p = new Path();
        if (rx > 0f) p.addRoundRect(new RectF(x, y, x + w, y + h), rx, rx, Path.Direction.CW);
        else p.addRect(x, y, x + w, y + h, Path.Direction.CW);
        return p;
    }

    static Path circle(float cx, float cy, float r) {
        Path p = new Path();
        p.addCircle(cx, cy, r, Path.Direction.CW);
        return p;
    }

    static Path line(float x1, float y1, float x2, float y2) {
        Path p = new Path();
        p.moveTo(x1, y1);
        p.lineTo(x2, y2);
        return p;
    }
}
