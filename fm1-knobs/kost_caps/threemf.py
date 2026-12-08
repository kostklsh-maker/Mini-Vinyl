"""Compact 3MF writer: named objects (shown as such in Bambu Studio / PrusaSlicer / Orca),
coordinates to 10 nm (two vertices of the logo seam lie 16 microns apart), streamed into the zip
so a set of large meshes never sits in memory as text."""
import zipfile
from pathlib import Path
from xml.sax.saxutils import quoteattr

import numpy as np
import trimesh

_CT = """<?xml version="1.0" encoding="UTF-8"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
 <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
 <Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/>
</Types>"""
_RELS = """<?xml version="1.0" encoding="UTF-8"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
 <Relationship Target="/3D/3dmodel.model" Id="rel0"
  Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/>
</Relationships>"""


def _rows(fmt: str, a: np.ndarray, chunk: int = 200_000):
    for i in range(0, len(a), chunk):
        yield "".join(fmt % tuple(r) for r in a[i:i + chunk].tolist())


def write_3mf(path, objects, plate_center=(128.0, 128.0)):
    """objects: [(name, mesh, (x, y))]; the layout is shifted so its footprint is centred on
    plate_center (the middle of a 256 mm Bambu plate; still inside a 180 mm A1 mini plate)."""
    boxes = np.array([[m.bounds[0][:2] + xy, m.bounds[1][:2] + xy] for _, m, xy in objects
                      for xy in [np.asarray(xy, float)]])
    shift = np.asarray(plate_center) - (boxes[:, 0].min(0) + boxes[:, 1].max(0)) / 2
    with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        z.writestr("[Content_Types].xml", _CT)
        z.writestr("_rels/.rels", _RELS)
        with z.open("3D/3dmodel.model", "w", force_zip64=True) as f:
            w = lambda s: f.write(s.encode("utf-8"))
            w('<?xml version="1.0" encoding="UTF-8"?>\n<model unit="millimeter" xml:lang="ru-RU" '
              'xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">\n <resources>\n')
            for k, (name, m, _) in enumerate(objects, start=1):
                w(f'  <object id="{k}" name={quoteattr(name)} type="model"><mesh><vertices>\n')
                for s in _rows('<vertex x="%.5f" y="%.5f" z="%.5f"/>\n', np.asarray(m.vertices)):
                    w(s)
                w("</vertices><triangles>\n")
                for s in _rows('<triangle v1="%d" v2="%d" v3="%d"/>\n', np.asarray(m.faces)):
                    w(s)
                w("</triangles></mesh></object>\n")
            w(" </resources>\n <build>\n")
            for k, (_, _, xy) in enumerate(objects, start=1):
                x, y = np.asarray(xy, float) + shift
                w(f'  <item objectid="{k}" transform="1 0 0 0 1 0 0 0 1 {x:.4f} {y:.4f} 0"/>\n')
            w(" </build>\n</model>\n")


def read_names(path) -> list:
    """Object names in a 3MF written by write_3mf (for tests)."""
    import re
    with zipfile.ZipFile(path) as z:
        head = z.read("3D/3dmodel.model").decode("utf-8")
    return re.findall(r'<object id="\d+" name="([^"]*)"', head)
