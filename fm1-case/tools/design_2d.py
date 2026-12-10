"""design_2d.py pkl out.png module seed"""
import importlib, os, pickle, sys
sys.path.insert(0, os.path.dirname(__file__))
from PIL import Image, ImageDraw, ImageChops
logo, face = pickle.load(open(sys.argv[1], 'rb'))
mod = importlib.import_module(sys.argv[3]); seed = int(sys.argv[4])
minx, miny, maxx, maxy = face.bounds
cx, cy = (minx + maxx) / 2, (miny + maxy) / 2
res = mod.design(face, logo, cx, cy, seed)
s = 6; X1, Y1 = 175, 136
def P(x, y): return ((X1 - x) * s, (Y1 - y) * s)
im = Image.new('RGB', (int(172 * s), int(100 * s)), (235, 235, 235))
def layer(g, col):
    m = Image.new('L', im.size, 0)
    for p in (g.geoms if hasattr(g, 'geoms') else [g]):
        if p.is_empty or p.geom_type != 'Polygon': continue
        one = Image.new('L', im.size, 0); dm = ImageDraw.Draw(one)
        dm.polygon([P(*c) for c in p.exterior.coords], fill=255)
        for h in p.interiors: dm.polygon([P(*c) for c in h.coords], fill=0)
        m = ImageChops.lighter(m, one)
    im.paste(Image.new('RGB', im.size, col), (0, 0), m)
from shapely.geometry import Polygon as _P
layer(_P(face.exterior), (70, 72, 78))
for k, col in zip(sorted(res), [(120, 124, 132), (160, 165, 175), (205, 210, 220)]): layer(res[k], col)
layer(logo, (205, 210, 220))
im.save(sys.argv[2])
print(seed, {k: round(g.area, 1) for k, g in res.items()})
