#!/usr/bin/env python3
"""PS3K: генератор скина экранных кнопок «белый неон» (тонкая белая линия, ореол #CFE0FF на прозрачном фоне).
Запуск: python3 gen_neon_skin.py <папка_скина>  — пишет ic_controller_*.png и preview.png."""
import sys, os
from PIL import Image, ImageDraw, ImageFilter, ImageFont

S = 3  # суперсэмплинг
WHITE = (255, 255, 255, 255)
HALO = (207, 224, 255)
FILL = (0, 0, 0, 120)

def font(px):
    for p in ("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
              "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf"):
        if os.path.exists(p):
            return ImageFont.truetype(p, px)
    return ImageFont.load_default()

def finish(base, w, h, lw):
    """base — слой линий (RGBA, белый) в S-кратном размере; добавляет ореол и сжимает."""
    glow = Image.new("RGBA", base.size, HALO + (0,))
    a = base.split()[3].filter(ImageFilter.GaussianBlur(lw * 1.6))
    glow.putalpha(a.point(lambda v: min(255, int(v * 1.1))))
    out = Image.alpha_composite(glow, base)
    return out.resize((w, h), Image.LANCZOS)

def canvas(w, h):
    return Image.new("RGBA", (w * S, h * S), (0, 0, 0, 0))

def pad(w, h, m=0.08):
    return int(min(w, h) * m)

def make(name, w, h, draw_fn, lw=None):
    lw = lw or max(2, round(min(w, h) * 0.028))
    im = canvas(w, h)
    d = ImageDraw.Draw(im)
    draw_fn(d, w * S, h * S, lw * S)
    return finish(im, w, h, lw * S)

def ring(d, w, h, lw, fill=True, inset=0.08):
    p = pad(w, h, inset)
    box = (p, p, w - p, h - p)
    if fill: d.ellipse(box, fill=FILL)
    d.ellipse(box, outline=WHITE, width=lw)

def face(glyph):
    def fn(d, w, h, lw):
        ring(d, w, h, lw)
        cx, cy, r = w / 2, h / 2, w * 0.2
        if glyph == "cross":
            d.line((cx - r, cy - r, cx + r, cy + r), fill=WHITE, width=lw)
            d.line((cx - r, cy + r, cx + r, cy - r), fill=WHITE, width=lw)
        elif glyph == "circle":
            d.ellipse((cx - r, cy - r, cx + r, cy + r), outline=WHITE, width=lw)
        elif glyph == "square":
            d.rectangle((cx - r, cy - r, cx + r, cy + r), outline=WHITE, width=lw)
        else:
            pts = [(cx, cy - r * 1.1), (cx + r * 1.05, cy + r * .85), (cx - r * 1.05, cy + r * .85)]
            d.line(pts + [pts[0]], fill=WHITE, width=lw, joint="curve")
    return fn

def label_shape(text, shape):
    def fn(d, w, h, lw):
        p = pad(w, h, 0.07)
        box = (p, p, w - p, h - p)
        if shape == "pill":
            r = (box[3] - box[1]) / 2
            d.rounded_rectangle(box, r, fill=FILL, outline=WHITE, width=lw)
        elif shape == "trap":
            d.rounded_rectangle(box, min(w, h) * .28, fill=FILL, outline=WHITE, width=lw)
        else:
            d.ellipse(box, fill=FILL, outline=WHITE, width=lw)
        f = font(int(h * (0.36 if shape != "pill" else 0.34)))
        d.text((w / 2, h / 2), text, font=f, fill=WHITE, anchor="mm")
    return fn

def sel_start(kind):
    def fn(d, w, h, lw):
        p = pad(w, h, 0.07)
        d.rounded_rectangle((p, p, w - p, h - p), (h - 2 * p) / 2, fill=FILL, outline=WHITE, width=lw)
        cx, cy, r = w / 2, h / 2, h * 0.2
        if kind == "start":
            d.polygon([(cx - r * .8, cy - r), (cx + r, cy), (cx - r * .8, cy + r)], outline=WHITE, width=lw)
        else:
            d.rectangle((cx - r * 1.2, cy - r * .1 - r * .7, cx + r * 1.2, cy - r * .1 + r * .0), outline=WHITE, width=lw)
            d.rectangle((cx - r * 1.2, cy + r * .35, cx + r * 1.2, cy + r * 1.05), outline=WHITE, width=lw)
    return fn

def dpad(direction):
    def fn(d, w, h, lw):
        # рисуем «вверх» и поворачиваем при необходимости — здесь вручную по осям
        p = pad(w, h, 0.07)
        if direction in ("up", "down"):
            tip, base, hw = (p, h - p, w - 2 * p)
        else:
            tip, base, hw = (p, w - p, h - 2 * p)
        rr = min(w, h) * .14
        d.rounded_rectangle((p, p, w - p, h - p), rr, fill=FILL, outline=WHITE, width=lw)
        cx, cy, r = w / 2, h / 2, min(w, h) * .17
        pts = {"up": [(cx, cy - r), (cx + r, cy + r * .7), (cx - r, cy + r * .7)],
               "down": [(cx, cy + r), (cx + r, cy - r * .7), (cx - r, cy - r * .7)],
               "left": [(cx - r, cy), (cx + r * .7, cy - r), (cx + r * .7, cy + r)],
               "right": [(cx + r, cy), (cx - r * .7, cy - r), (cx - r * .7, cy + r)]}[direction]
        d.line(pts + [pts[0]], fill=WHITE, width=lw, joint="curve")
    return fn

def analog_base(d, w, h, lw):
    ring(d, w, h, lw, inset=0.03)
    p = pad(w, h, 0.2)
    d.ellipse((p, p, w - p, h - p), outline=(255, 255, 255, 90), width=max(1, lw // 2))

def analog_stick(d, w, h, lw):
    ring(d, w, h, lw, inset=0.06)
    c, r = w / 2, w * .09
    d.ellipse((c - r, c - r, c + r, c + r), outline=WHITE, width=lw)

SPEC = {
    "cross_button": (489, 489, face("cross")), "circle_button": (489, 489, face("circle")),
    "square_button": (489, 489, face("square")), "triangle_button": (489, 489, face("triangle")),
    "l1_button": (480, 246, label_shape("L1", "pill")), "r1_button": (480, 246, label_shape("R1", "pill")),
    "l2_button": (480, 430, label_shape("L2", "trap")), "r2_button": (480, 430, label_shape("R2", "trap")),
    "l3_button": (489, 489, label_shape("L3", "circ")), "r3_button": (489, 489, label_shape("R3", "circ")),
    "select_button": (302, 181, sel_start("select")), "start_button": (341, 197, sel_start("start")),
    "up_button": (440, 504, dpad("up")), "down_button": (436, 506, dpad("down")),
    "left_button": (504, 437, dpad("left")), "right_button": (504, 441, dpad("right")),
    "analog_base": (1032, 1032, analog_base), "analog_stick": (928, 928, analog_stick),
}

def main(out):
    os.makedirs(out, exist_ok=True)
    imgs = {}
    for n, (w, h, fn) in SPEC.items():
        im = make(n, w, h, fn)
        im.save(os.path.join(out, f"ic_controller_{n}.png"), optimize=True)
        imgs[n] = im
    # превью
    order = ["l1_button", "left_button", "up_button", "cross_button", "circle_button", "square_button", "triangle_button", "start_button", "r1_button"]
    pv = Image.new("RGBA", (1048, 112), (0, 0, 0, 255))
    x = 16
    for n in order:
        t = imgs[n].copy(); t.thumbnail((96, 96))
        pv.alpha_composite(t, (x, (112 - t.height) // 2)); x += 112
    pv.convert("RGB").save(os.path.join(out, "preview.png"))

if __name__ == "__main__":
    main(sys.argv[1])
