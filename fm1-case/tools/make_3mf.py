"""Write the KOST lid into a copy of the case project.

usage: make_3mf.py orig.3mf lid_body.stl lid_logo.stl out.3mf
The two STLs are in the lid's print pose; they are mapped back to the lid
object's local frame with the inverse of its build transform.
"""
import io, json, re, sys, zipfile
import numpy as np
import trimesh
sys.path.insert(0, __import__("os").path.dirname(__file__))
from load3mf import load_object, build_matrix

SRC, BODY, LOGO, OUT = sys.argv[1:5]
RED = "#D6002F"
LID_SHIFT_Y = -25.0            # make room for the prime tower behind the lid
TOWER = ("72", "125")          # plate-1 prime tower corner, free on A1 mini and A1

z = zipfile.ZipFile(SRC)
root = z.read("3D/3dmodel.model").decode()
item = re.search(r'<item objectid="2"[^>]*transform="([^"]+)"', root).group(1)
M = build_matrix(item)

# sanity: original object mapped by M must sit on the plate (z min 0)
v0, _ = load_object(SRC, "3D/Objects/object_1.model")
p0 = v0 @ M[:3, :3].T + M[:3, 3]
assert abs(p0[:, 2].min()) < 1e-3, p0[:, 2].min()
Minv = np.linalg.inv(M)


def local(path):
    m = trimesh.load(path, process=True)
    assert m.is_watertight and m.is_winding_consistent, path
    v = m.vertices @ Minv[:3, :3].T + Minv[:3, 3]
    return v, np.asarray(m.faces)


def mesh_xml(oid, uuid, v, f):
    out = io.StringIO()
    out.write(f'  <object id="{oid}" p:UUID="{uuid}" type="model">\n   <mesh>\n    <vertices>\n')
    out.writelines(f'     <vertex x="{a:.6f}" y="{b:.6f}" z="{c:.6f}"/>\n' for a, b, c in v)
    out.write('    </vertices>\n    <triangles>\n')
    out.writelines(f'     <triangle v1="{a}" v2="{b}" v3="{c}"/>\n' for a, b, c in f)
    out.write('    </triangles>\n   </mesh>\n  </object>\n')
    return out.getvalue()


bv, bf = local(BODY)
lv, lf = local(LOGO)
obj = z.read("3D/Objects/object_1.model").decode()
head = obj[:obj.index("<resources>") + len("<resources>")] + "\n"
obj_new = (head
           + mesh_xml(1, "00010000-81cb-4c03-9d28-80fed5dfa1dc", bv, bf)
           + mesh_xml(5, "00050000-81cb-4c03-9d28-80fed5dfa1dc", lv, lf)
           + " </resources>\n <build/>\n</model>\n")

# root model: second component for the logo, lid moved toward the front
comp1 = re.search(r'<component p:path="/3D/Objects/object_1.model" objectid="1"[^>]*/>', root).group(0)
comp5 = ('<component p:path="/3D/Objects/object_1.model" objectid="5" '
         'p:UUID="00010001-b206-40ff-9872-83e8017abed1" transform="1 0 0 0 1 0 0 0 1 0 0 0" />')
root_new = root.replace(comp1, comp1 + "\n    " + comp5, 1)
t = item.split()
t[10] = repr(float(t[10]) + LID_SHIFT_Y)
root_new = root_new.replace(item, " ".join(t), 1)

cfg = z.read("Metadata/model_settings.config").decode()
part1_end = cfg.index("</part>", cfg.index('<part id="1"')) + len("</part>")
part5 = f'''
    <part id="5" subtype="normal_part" uuid="5e0c7a1d-2b3f-4c6e-9a51-0f4b7d3c9e15">
      <metadata key="name" value="KOST logo"/>
      <metadata key="matrix" value="1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1"/>
      <metadata key="extruder" value="3"/>
      <mesh_stat face_count="{len(lf)}" edges_fixed="0" degenerate_facets="0" facets_removed="0" facets_reversed="0" backwards_edges="0"/>
    </part>'''
cfg_new = cfg[:part1_end] + part5 + cfg[part1_end:]
cfg_new = cfg_new.replace('value="M-VAVE_FM1-CASE-7D-Cap.stl"/>\n    <metadata key="extruder" value="2"/>\n    <metadata face_count="167226"/>',
                          f'value="FM1 Cap KOST"/>\n    <metadata key="extruder" value="2"/>\n    <metadata face_count="{len(bf) + len(lf)}"/>', 1)
cfg_new = re.sub(r'(<part id="1"[^>]*>\s*<metadata key="name" value=")[^"]*(")', r'\1FM1 Cap body\2', cfg_new, count=1)
cfg_new = re.sub(r'(<part id="1".*?<mesh_stat face_count=")\d+', rf'\g<1>{len(bf)}', cfg_new, count=1, flags=re.S)
a0 = '<assemble_item object_id="2" volume_id="0" transform="1 0 0 0 1 0 0 0 1 0 0 0" />'
assert cfg_new.count(a0) == 1
cfg_new = cfg_new.replace(a0, a0 + '\n   <assemble_item object_id="2" volume_id="1" transform="1 0 0 0 1 0 0 0 1 0 0 0" />')
assert cfg_new.count("<part ") == 3 and "FM1 Cap KOST" in cfg_new

ps = json.loads(z.read("Metadata/project_settings.config"))
for k in ("filament_colour", "filament_multi_colour"):
    ps[k][2] = RED
ps["wipe_tower_x"][0], ps["wipe_tower_y"][0] = TOWER
ps_new = json.dumps(ps, indent=4, ensure_ascii=False)

repl = {"3D/Objects/object_1.model": obj_new, "3D/3dmodel.model": root_new,
        "Metadata/model_settings.config": cfg_new, "Metadata/project_settings.config": ps_new}
with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as w:
    for info in z.infolist():
        data = repl[info.filename].encode() if info.filename in repl else z.read(info)
        w.writestr(info.filename, data)
print("body", bv.shape, bf.shape, "logo", lv.shape, lf.shape)
