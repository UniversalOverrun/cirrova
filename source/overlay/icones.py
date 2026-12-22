import sys, math
from PIL import Image, ImageDraw
out = sys.argv[1]
def badge(kind, S):
    W = S*4
    im = Image.new("RGBA", (W, W), (0,0,0,0))
    d = ImageDraw.Draw(im)
    r = int(W*0.5)  # badge occupe la moitié basse-gauche
    x0, y0 = 0, W - r
    col = {"synchro": (16,150,72), "envoi": (0,110,220), "verrou": (220,110,0)}[kind]
    d.ellipse([x0+W*0.01, y0+W*0.01, x0+r-W*0.01, y0+r-W*0.01], fill=(255,255,255,255))
    m = W*0.045
    d.ellipse([x0+m, y0+m, x0+r-m, y0+r-m], fill=col+(255,))
    cx, cy = x0 + r/2, y0 + r/2
    lw = max(2, int(W*0.055))
    wht = (255,255,255,255)
    if kind == "synchro":
        pts = [(cx - r*0.22, cy + r*0.0), (cx - r*0.05, cy + r*0.17), (cx + r*0.24, cy - r*0.16)]
        d.line(pts, fill=wht, width=lw, joint="curve")
    elif kind == "envoi":
        # deux flèches : haut (envoi) et bas
        a = r*0.2
        d.line([(cx - r*0.12, cy + r*0.24), (cx - r*0.12, cy - r*0.2)], fill=wht, width=lw)
        d.polygon([(cx - r*0.12 - a*0.8, cy - r*0.08), (cx - r*0.12 + a*0.8, cy - r*0.08), (cx - r*0.12, cy - r*0.28)], fill=wht)
        d.line([(cx + r*0.12, cy - r*0.24), (cx + r*0.12, cy + r*0.2)], fill=wht, width=lw)
        d.polygon([(cx + r*0.12 - a*0.8, cy + r*0.08), (cx + r*0.12 + a*0.8, cy + r*0.08), (cx + r*0.12, cy + r*0.28)], fill=wht)
    else:
        bw, bh = r*0.42, r*0.3
        d.rounded_rectangle([cx-bw/2, cy-r*0.02, cx+bw/2, cy-r*0.02+bh], radius=r*0.04, fill=wht)
        aw = r*0.28
        d.arc([cx-aw/2, cy-r*0.3, cx+aw/2, cy-r*0.02], 180, 360, fill=wht, width=lw)
        d.line([(cx-aw/2+lw/2-1, cy-r*0.16), (cx-aw/2+lw/2-1, cy)], fill=wht, width=lw)
        d.line([(cx+aw/2-lw/2, cy-r*0.16), (cx+aw/2-lw/2, cy)], fill=wht, width=lw)
    return im.resize((S,S), Image.LANCZOS)
for k in ["synchro", "envoi", "verrou"]:
    sizes = [16, 24, 32, 48, 64, 256]
    imgs = [badge(k, s) for s in sizes]
    imgs[-1].save(f"{out}/{k}.ico", sizes=[(s,s) for s in sizes], append_images=imgs[:-1])
    badge(k, 256).save(f"/tmp/apercu-{k}.png")
