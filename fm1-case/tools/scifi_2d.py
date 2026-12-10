import pickle, sys
sys.path.insert(0, __import__('os').path.dirname(__file__))
from PIL import Image, ImageDraw
import scifi
logo, face = pickle.load(open(sys.argv[1], 'rb'))
minx, miny, maxx, maxy = face.bounds
cx, cy = (minx + maxx) / 2, (miny + maxy) / 2
res = scifi.design(face, logo, cx, cy)
s = 8; X1, Y1 = 175, 136
def P(x, y): return ((X1 - x) * s, (Y1 - y) * s)
im = Image.new('RGB', (int(172 * s), int(100 * s)), (235, 235, 235)); d = ImageDraw.Draw(im)
def fill(g, col, hole):
    for p in (g.geoms if hasattr(g, 'geoms') else [g]):
        if p.is_empty: continue
        d.polygon([P(*c) for c in p.exterior.coords], fill=col)
        for h in p.interiors: d.polygon([P(*c) for c in h.coords], fill=hole)
fill(face, (70, 72, 78), (70, 72, 78))
cols = {scifi.D1: (120, 124, 132), scifi.D2: (160, 165, 175), scifi.D3: (205, 210, 220)}
def layer(g, col):
    global d
    from PIL import ImageChops
    m = Image.new('L', im.size, 0)
    for p in (g.geoms if hasattr(g, 'geoms') else [g]):
        if p.is_empty: continue
        one = Image.new('L', im.size, 0); dm = ImageDraw.Draw(one)
        dm.polygon([P(*c) for c in p.exterior.coords], fill=255)
        for h in p.interiors: dm.polygon([P(*c) for c in h.coords], fill=0)
        m = ImageChops.lighter(m, one)
    im.paste(Image.new('RGB', im.size, col), (0, 0), m)
for k in (scifi.D1, scifi.D2, scifi.D3): layer(res[k], cols[k])
layer(logo, (205, 210, 220))
im.save(sys.argv[2])
for k, g in res.items(): print(k, round(g.area, 1))
