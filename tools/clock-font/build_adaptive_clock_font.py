#!/usr/bin/env python3
"""Builds OULG Adaptive Clock from original outlines: ten tall, condensed figures and a round colon,
with the Samsung DZIF stretch contract (fvar wght + HEGT). No font file is read.

Run: python3 -I build_adaptive_clock_font.py out.ttf

Design (round 11): owner-supplied references (iOS lock screen 9:41 and 19:04, KWGT "Reflection"
board) are used as visual targets only; no proprietary measurement or outline is copied. Every
figure is a constant-width stroke drawn along a centreline of straight segments joined by circular
fillets, offset on both sides into TrueType quadratics:
  - 0 and 8 are stadiums with long straight sides; 6 and 9 a loop and a straight stem with a hook;
  - 1 is a stem with a flag and no base; 4 is open, with its diagonal stopping short of the stem;
  - 9 ends in a long tail, 2/3/5/7 keep straight verticals so height adds straight stroke only;
  - the colon is two independent round dots centred on the figures.

HEGT contract, measured on the AOD 8.9.67.3 asset fonts/9_One_Stretch_Clock_H.ttf (slot types
804/805): axis HEGT 1..1000, default 1, height linear in the axis, the top of every figure fixed and
the figure extending below the baseline, 2.189 em taller at 1000; figures are 0.80 em tall at 1.
The tall master is the same drawing with a longer centreline: curves keep their radius and the
stroke its width, so heights never thin or bloat the figure. Every master has the same contours
and point structure (fillets always emit the same number of quadratic segments), so wght x HEGT
interpolate. Masters: wght 100 / 700 / 900 at HEGT 1 and 1000.
"""
import math
import os
import sys
import tempfile

from fontTools import varLib
from fontTools.designspaceLib import AxisDescriptor, DesignSpaceDocument, SourceDescriptor
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.reverseContourPen import ReverseContourPen
from fontTools.pens.ttGlyphPen import TTGlyphPen

UPM = 1000
TOP = 800                    # 0.80 em figures at HEGT 1
GROWTH = 2189                # 2.189 em more at HEGT 1000, below the baseline
WIDTH = 400                  # outer ink width of the figures (condensed)
SIDE = 50                    # side bearing of the tabular advance
ADVANCE = WIDTH + 2 * SIDE
ONE_ADVANCE = 0.72           # the 1 sits on a narrower advance
STROKE = {100: 24, 700: 70, 900: 96}
DEFAULT_WEIGHT = 700
DOT = 1.55                   # colon dot diameter, x stroke
DOTS = {1: (0.27, 0.73), 1000: (0.41, 0.59)}   # dot centres, fractions of the figure box
SOFT_CAPS = True             # round ("soft") open terminals, see the round-12 comparison
ARC_SEGMENTS = 3             # quadratic segments per fillet (any sweep up to 180 degrees)
GLYPHS = [".notdef", "space", "zero", "one", "two", "three", "four", "five", "six", "seven", "eight",
          "nine", "colon"]
CMAP = {0x20: "space", 0x3A: "colon", **{0x30 + i: n for i, n in enumerate(GLYPHS[2:12])}}


# ---- centreline geometry ----------------------------------------------------------------------

def sub(a, b): return (a[0] - b[0], a[1] - b[1])
def add(a, b): return (a[0] + b[0], a[1] + b[1])
def mul(a, k): return (a[0] * k, a[1] * k)
def norm(a):
    n = math.hypot(*a)
    return (a[0] / n, a[1] / n)
def left(d): return (-d[1], d[0])
def cross(a, b): return a[0] * b[1] - a[1] * b[0]


def chain(points, radii, closed):
    """Centreline as straight pieces and fillet arcs.

    points: vertices; radii: fillet radius per vertex (0 = sharp corner). Returns a list of elements
    ('L', p0, p1) and ('A', centre, radius, a0, sweep, turn) in travel order."""
    n = len(points)
    corners = []
    idx = range(n) if closed else range(1, n - 1)
    info = {}
    for i in idx:
        a, p, c = points[i - 1], points[i], points[(i + 1) % n]
        u, v = norm(sub(p, a)), norm(sub(c, p))
        turn = 1 if cross(u, v) > 0 else -1
        theta = math.acos(max(-1.0, min(1.0, u[0] * v[0] + u[1] * v[1])))
        r = radii[i]
        if r <= 0 or theta < 1e-6:
            info[i] = ("sharp", p, p, None)
            continue
        t = r * math.tan(theta / 2)
        if t > math.hypot(*sub(p, a)) + 1e-6 or t > math.hypot(*sub(c, p)) + 1e-6:
            raise ValueError("fillet does not fit at vertex %d" % i)
        ta, tb = sub(p, mul(u, t)), add(p, mul(v, t))
        centre = add(ta, mul(left(u), r * turn))
        a0 = math.atan2(ta[1] - centre[1], ta[0] - centre[0])
        info[i] = ("arc", ta, tb, (centre, r, a0, theta * turn, turn))
    els = []
    order = list(range(n)) if closed else list(range(n))
    for k in range(len(order) - (0 if closed else 1)):
        i, j = order[k], order[(k + 1) % n]
        start = info[i][2] if i in info else points[i]
        end = info[j][1] if j in info else points[j]
        els.append(("L", start, end))
        if j in info and info[j][0] == "arc":
            els.append(("A",) + info[j][3])
        elif j in info:
            els.append(("S", points[j]))
    return els


def offset(els, d, closed):
    """One side of the stroke (d > 0: left of travel). Returns [('on', p) | ('q', ctrl, p)]."""
    lines = [e for e in els if e[0] == "L"]
    out = []

    def shifted(e):
        _, p0, p1 = e
        nrm = left(norm(sub(p1, p0)))
        return add(p0, mul(nrm, d)), add(p1, mul(nrm, d))

    def meet(l1, l2):
        (a, b), (c, e) = l1, l2
        r, s = sub(b, a), sub(e, c)
        den = cross(r, s)
        if abs(den) < 1e-9:
            return b
        t = cross(sub(c, a), s) / den
        return add(a, mul(r, t))

    count = len(els)
    for k, e in enumerate(els):
        if e[0] == "L":
            p0, p1 = shifted(e)
            if not out:
                out.append(("on", p0))
            out.append(("on", p1))
        elif e[0] == "A":
            centre, r, a0, sweep, turn = e[1:]
            rr = r - turn * d
            if rr <= 0:
                raise ValueError("offset radius collapses")
            step = sweep / ARC_SEGMENTS
            for s in range(1, ARC_SEGMENTS + 1):
                am, a1 = a0 + step * (s - 0.5), a0 + step * s
                rc = rr / math.cos(step / 2)
                out.append(("q", (centre[0] + rc * math.cos(am), centre[1] + rc * math.sin(am)),
                            (centre[0] + rr * math.cos(a1), centre[1] + rr * math.sin(a1))))
        else:  # sharp corner: miter of the neighbouring offset lines
            prev = els[k - 1]
            nxt = els[(k + 1) % count]
            corner = meet(shifted(prev), shifted(nxt))
            out[-1] = ("on", corner)
    if closed:
        # The chain of a closed centreline starts at a straight piece: drop the duplicated end and
        # resolve a sharp corner at the seam.
        if els[-1][0] == "S":
            corner = meet(shifted(els[-2]), shifted(els[0]))
            out[0] = ("on", corner)
            out.pop()
        else:
            out.pop()
    return out


def stroke(points, radii, s, closed=False):
    """Contours of a constant-width stroke: one for an open stroke, outer + inner for a loop."""
    els = chain(points, radii, closed)
    h = s / 2
    if closed:
        return [offset(els, h, True), offset(els, -h, True)]
    a = offset(els, h, False)
    b = offset(els, -h, False)
    if not SOFT_CAPS:
        # Butt caps: left side forward, then the right side backwards.
        return [a + reverse_open(b)]
    # Soft (round) terminals: a half circle of the stroke's half width at each open end, same point
    # structure in every master.
    first, last = els[0], els[-1]
    end_dir = norm(sub(last[2], last[1]))
    start_dir = norm(sub(first[2], first[1]))
    return [a + cap(last[2], end_dir, h) + reverse_open(b)[1:] + cap(first[1], (-start_dir[0], -start_dir[1]), h)[:-1]]


def cap(centre, direction, r):
    """Half circle from the left side point to the right side point, bulging along direction."""
    n = left(direction)
    a0 = math.atan2(n[1], n[0])
    out = []
    step = -math.pi / ARC_SEGMENTS
    for s in range(1, ARC_SEGMENTS + 1):
        am, a1 = a0 + step * (s - 0.5), a0 + step * s
        rc = r / math.cos(step / 2)
        out.append(("q", (centre[0] + rc * math.cos(am), centre[1] + rc * math.sin(am)),
                    (centre[0] + r * math.cos(a1), centre[1] + r * math.sin(a1))))
    return out


def reverse_open(seq):
    """Reverses an open point sequence of on/q items, keeping each quadratic's control."""
    pts = []
    for item in seq:
        if item[0] == "on":
            pts.append((item[1], None))
        else:
            pts.append((item[2], item[1]))
    out = []
    for k in range(len(pts) - 1, -1, -1):
        p, ctrl_to_here = pts[k]
        if not out:
            out.append(("on", p))
        nxt_ctrl = pts[k + 1][1] if k + 1 < len(pts) else None
        if k < len(pts) - 1:
            out.append(("q", nxt_ctrl, p) if nxt_ctrl is not None else ("on", p))
    return out


def polygon(points):
    return [[("on", p) for p in points]]


def area(contour):
    pts = [it[-1] for it in contour]
    return sum(cross(pts[i], pts[(i + 1) % len(pts)]) for i in range(len(pts))) / 2


# ---- figures -------------------------------------------------------------------------------------

class Box:
    def __init__(self, s, bottom):
        self.s, self.h = s, s / 2
        self.top, self.bottom = TOP, bottom
        self.cx = WIDTH / 2
        self.R = (WIDTH - s) / 2              # centreline radius of a full-width round end
        self.L, self.Rx = self.cx - self.R, self.cx + self.R
        self.yt, self.yb = TOP - s / 2, bottom + s / 2

    def y(self, f):
        return self.yb + (self.yt - self.yb) * f

    def loop(self, y0, y1, inset=0.0):
        """Closed stadium-like loop between centreline rows y0 < y1."""
        L, R = self.L + inset, self.Rx - inset
        rad = min((R - L) / 2, (y1 - y0) / 2 - 0.5)
        ymid = (y0 + y1) / 2
        pts = [(R, ymid), (R, y1), (L, y1), (L, y0), (R, y0)]
        # Start mid right side (a long straight piece): no seam point can coincide.
        return stroke(pts, [0, rad, rad, rad, rad], self.s, closed=True)


def zero(b):
    return b.loop(b.yb, b.yt)


def one(b):
    s = b.s
    xr = b.cx + s * 0.9
    xl = xr - s
    fw, fh = WIDTH * 0.30, WIDTH * 0.42
    t = s / math.cos(math.atan2(fh, fw + s))
    t2 = fh + t - fh * fw / (fw + s)
    return polygon([(xl, b.bottom), (xl, TOP - t2), (xl - fw, TOP - fh - t), (xl - fw, TOP - fh),
                    (xr, TOP), (xr, b.bottom)])


def term(b, f):
    """Terminal stub length: proportional to the figure height (long, flat-cut stubs of the
    reference), never shorter than the fillet it ends."""
    return max(b.R * 1.05, f * (b.yt - b.yb))


def two(b):
    # Arch, straight right side, a smooth reverse curve (two fillets, no angular diagonal) into a
    # straight left side, then the base bar.
    R, L, Rx, h = b.R, b.L, b.Rx, b.h
    y1, y2 = b.y(0.47), b.y(0.28)
    pts = [(L, b.yt - term(b, .30)), (L, b.yt), (Rx, b.yt), (Rx, y1), (L, y2), (L, b.bottom + h)]
    a = stroke(pts, [0, R, R, R, R, 0], b.s)
    bar = polygon([(L - h, b.bottom), (L - h, b.bottom + b.s), (Rx + h, b.bottom + b.s),
                   (Rx + h, b.bottom)])
    return a + bar


def three(b):
    R, L, Rx, s = b.R, b.L, b.Rx, b.s
    ym = b.y(0.54)
    rm = R * 0.62
    xm = b.cx - WIDTH * 0.06
    upper = stroke([(L, b.yt - term(b, .28)), (L, b.yt), (Rx, b.yt), (Rx, ym), (xm, ym)], [0, R, R, rm, 0], s)
    lower = stroke([(xm, ym), (Rx, ym), (Rx, b.yb), (L, b.yb), (L, b.yb + term(b, .26))], [0, rm, R, R, 0], s)
    return upper + lower


def four(b):
    s, h, L, Rx = b.s, b.h, b.L, b.Rx
    xs = b.cx + WIDTH * 0.20
    yc = b.y(0.28)
    stem = polygon([(xs - h, b.bottom), (xs - h, TOP), (xs + h, TOP), (xs + h, b.bottom)])
    # Open top: the diagonal stops a gap short of the stem; its top cut is horizontal at the top.
    gap = s * 0.55
    xt = xs - h - gap - s * 0.5
    diag = stroke([(xt, b.yt), (L, yc), (Rx + h, yc)], [0, 0, 0], s)
    return stem + diag


def five(b):
    # Flat top bar and stem down to mid-height; the bowl leaves the stem in a rounded shoulder (an
    # arch, not a square corner), straight right side, round bottom, long flat-cut terminal.
    R, L, Rx, s, h = b.R, b.L, b.Rx, b.s, b.h
    yj = b.y(0.44)
    ya = yj + R * 1.15
    top = stroke([(Rx + h, b.yt), (L, b.yt), (L, yj)], [0, 0, 0], s)
    bowl = stroke([(L, yj), (L, ya), (Rx, ya), (Rx, b.yb), (L, b.yb), (L, b.yb + term(b, .26))],
                  [0, R, R, R, R, 0], s)
    return top + bowl


def six(b, tail=.28):
    R, L, Rx = b.R, b.L, b.Rx
    yl = b.y(0.55)
    hook = stroke([(Rx, b.yt - term(b, tail)), (Rx, b.yt), (L, b.yt), (L, b.yb + R)], [0, R, R, 0], b.s)
    return hook + b.loop(b.yb, yl)


def seven(b):
    s, h, L, Rx = b.s, b.h, b.L, b.Rx
    xe = b.cx - WIDTH * 0.12
    # A round terminal sits on the baseline: its centre is half a stroke above it.
    return stroke([(L - h, b.yt), (Rx, b.yt), (xe, b.bottom + (h if SOFT_CAPS else h * 0.35))], [0, 0, 0], s)


def eight(b):
    ym = b.y(0.47)
    return b.loop(b.yb, ym) + b.loop(ym, b.yt, inset=WIDTH * 0.03)


def nine(b):
    # A 6 turned half a turn, with a longer tail.
    contours = six(b, tail=.30)
    flip = lambda p: (WIDTH - p[0], (TOP + b.bottom) - p[1])
    return [[(it[0],) + tuple(flip(q) for q in it[1:]) for it in c] for c in contours]


def colon(b, hegt):
    d = b.s * DOT
    adv = round(d * 2.2)
    out = []
    for f in DOTS[hegt]:
        cy = b.bottom + (TOP - b.bottom) * f
        r = d / 2
        k = math.tan(math.pi / 8)
        c = []
        for a in range(8):
            ang = a * math.pi / 4
            nxt = (a + 1) * math.pi / 4
            ctrl = (adv / 2 + r / math.cos(math.pi / 8) * math.cos(ang + math.pi / 8),
                    cy + r / math.cos(math.pi / 8) * math.sin(ang + math.pi / 8))
            end = (adv / 2 + r * math.cos(nxt), cy + r * math.sin(nxt))
            c.append(("q", ctrl, end))
        out.append(c)
    return out, adv


FIGURES = [zero, one, two, three, four, five, six, seven, eight, nine]


def draw(contours, glyph_set, advance, centre=True):
    pen = TTGlyphPen(glyph_set)
    xs = [q[0] for c in contours for it in c for q in it[1:]]
    shift = (advance - (max(xs) - min(xs))) / 2 - min(xs) if centre and xs else 0
    for c in contours:
        target = pen
        pts = [(it[0],) + tuple((round(q[0] + shift), round(q[1])) for q in it[1:]) for it in c]
        start = pts[-1][-1]
        target.moveTo(start)
        for it in pts:
            if it[0] == "on":
                target.lineTo(it[1])
            else:
                target.qCurveTo(it[1], it[2])
        target.closePath()
    glyph = pen.glyph()
    return glyph


def orient(contours):
    """Outer contours clockwise, counters (contained in another contour) counter-clockwise."""
    out = []
    for c in contours:
        want_cw = getattr(c, "counter_of", None) is None
        cw = area(c) < 0
        out.append(c if cw == want_cw else reverse_closed(c))
    return out


def reverse_closed(c):
    """Reverses a closed contour of on/q items (the item before the first closes the loop)."""
    pts = []  # (point, ctrl leading into it)
    for it in c:
        pts.append((it[-1], it[1] if it[0] == "q" else None))
    n = len(pts)
    out = []
    for k in range(n - 1, -1, -1):
        # Segment from pts[k] back to pts[k-1] uses the control that led into pts[k].
        ctrl = pts[k][1]
        prev = pts[k - 1][0]
        out.append(("q", ctrl, prev) if ctrl is not None else ("on", prev))
    return out


class Contour(list):
    pass


def master(weight, hegt):
    s = STROKE[weight]
    bottom = 0 if hegt == 1 else -GROWTH
    b = Box(s, bottom)
    fb = FontBuilder(UPM, isTTF=True)
    fb.setupGlyphOrder(GLYPHS)
    fb.setupCharacterMap(CMAP)
    glyphs, metrics = {}, {}
    pen = TTGlyphPen(None)
    pen.moveTo((50, 0)); pen.lineTo((50, 700)); pen.lineTo((350, 700)); pen.lineTo((350, 0)); pen.closePath()
    pen.moveTo((100, 50)); pen.lineTo((300, 50)); pen.lineTo((300, 650)); pen.lineTo((100, 650)); pen.closePath()
    glyphs[".notdef"] = pen.glyph()
    metrics[".notdef"] = (400, 50)
    glyphs["space"] = TTGlyphPen(None).glyph()
    metrics["space"] = (ADVANCE // 2, 0)
    for name, fn in zip(GLYPHS[2:12], FIGURES):
        raw = fn(b)
        # Loops come back as [outer, inner] pairs from stroke(closed=True); open strokes as one.
        contours = mark_loops(name, raw)
        adv = round(ADVANCE * ONE_ADVANCE) if name == "one" else ADVANCE
        g = draw(orient(contours), None, adv)
        g.flags[0] |= 0x40  # OVERLAP_SIMPLE: strokes overlap at their joins
        glyphs[name] = g
        metrics[name] = adv
    raw, adv = colon(b, hegt)
    glyphs["colon"] = draw(orient([Contour(c) for c in raw]), None, adv)
    metrics["colon"] = adv
    fb.setupGlyf(glyphs)
    hmtx = {}
    for name in GLYPHS:
        g = glyphs[name]
        g.recalcBounds(fb.font["glyf"])
        adv = metrics[name] if isinstance(metrics[name], int) else metrics[name][0]
        hmtx[name] = (adv, getattr(g, "xMin", 0))
    fb.setupHorizontalMetrics(hmtx)
    fb.setupHorizontalHeader(ascent=1000, descent=-300)
    fb.setupNameTable({"familyName": "OULG Adaptive Clock", "styleName": "Regular"})
    fb.setupOS2(sTypoAscender=1000, sTypoDescender=-300, usWinAscent=1100, usWinDescent=2600,
                sxHeight=TOP, sCapHeight=TOP, achVendID="OULG")
    fb.setupPost()
    return fb.font


LOOP_COUNT = {"zero": [2], "six": [1, 2], "eight": [2, 2], "nine": [1, 2]}


def mark_loops(name, raw):
    """Re-groups the flat contour list into loop pairs per the figure's construction."""
    shape = LOOP_COUNT.get(name)
    out = [Contour(c) for c in raw]
    if not shape:
        return out
    k = 0
    for size in shape:
        if size == 2:
            a, b = out[k], out[k + 1]
            if abs(area(a)) < abs(area(b)):
                a, b = b, a
            b.counter_of = a
        k += size
    return out


def main(output):
    tmp = tempfile.mkdtemp()
    doc = DesignSpaceDocument()
    for tag, name, lo, default, hi in (("wght", "Weight", 100, DEFAULT_WEIGHT, 900), ("HEGT", "Height", 1, 1, 1000)):
        axis = AxisDescriptor()
        axis.tag, axis.name = tag, name
        axis.minimum, axis.default, axis.maximum = lo, default, hi
        doc.addAxis(axis)
    for weight in STROKE:
        for hegt in (1, 1000):
            path = os.path.join(tmp, "m%d_%d.ttf" % (weight, hegt))
            master(weight, hegt).save(path)
            src = SourceDescriptor()
            src.path = path
            src.location = {"Weight": weight, "Height": hegt}
            if weight == DEFAULT_WEIGHT and hegt == 1:
                src.copyInfo = True
            doc.addSource(src)
    font, _, _ = varLib.build(doc)
    name = font["name"]
    family = "OULG Adaptive Clock"
    for record in list(name.names):
        if record.nameID in (0, 1, 2, 3, 4, 6, 13, 14, 16, 17, 25):
            name.removeNames(nameID=record.nameID)
    name.setName("Copyright 2026 OneUILiquidGlass contributors. Original outlines.", 0, 3, 1, 0x409)
    name.setName(family, 1, 3, 1, 0x409)
    name.setName("Regular", 2, 3, 1, 0x409)
    name.setName(family + " 2.0", 3, 3, 1, 0x409)
    name.setName(family, 4, 3, 1, 0x409)
    name.setName("OULGAdaptiveClock", 6, 3, 1, 0x409)
    name.setName("Licensed under the MIT License, as the OneUILiquidGlass sources.", 13, 3, 1, 0x409)
    if "STAT" in font:
        del font["STAT"]
    font.save(output)


if __name__ == "__main__":
    main(sys.argv[1])
