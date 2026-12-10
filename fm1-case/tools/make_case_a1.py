"""Single-colour case project for a Bambu Lab A1: lid with the KOST logo engraved, bottom unchanged.

usage: make_case_a1.py orig.3mf lid_body.stl profiles/BBL out.3mf
"""
import io, json, os, re, sys, zipfile
import numpy as np
import trimesh
sys.path.insert(0, os.path.dirname(__file__))
from load3mf import load_object, build_matrix
from a1_settings import convert

SRC, BODY, PROFILES, OUT = sys.argv[1:5]
PRINTER = "Bambu Lab A1 0.4 nozzle"
PROCESS_BASE = "0.20mm Standard @BBL A1"     # the designer's copy was based on 0.20mm Standard @BBL A1M
PROCESS_NAME = "0.16mm Standard @BBL A1 - KOST case"
FILAMENT = "Generic PETG @BBL A1"
KEEP_FIL = 1                                  # the designer's filament 2 (black), used by both parts
OLD_BED, NEW_BED = 180.0, 256.0
STRIDE_OLD, STRIDE_NEW = OLD_BED * 1.2, NEW_BED * 1.2   # Bambu plate pitch on the build area
D = (NEW_BED - OLD_BED) / 2

z = zipfile.ZipFile(SRC)
root = z.read("3D/3dmodel.model").decode()

# ---- lid mesh back to the lid object's frame
item_cap = re.search(r'<item objectid="2"[^>]*transform="([^"]+)"', root).group(1)
M = build_matrix(item_cap)
v0, _ = load_object(SRC, "3D/Objects/object_1.model")
assert abs((v0 @ M[:3, :3].T + M[:3, 3])[:, 2].min()) < 1e-3
m = trimesh.load(BODY, process=True)
assert m.is_watertight and m.is_winding_consistent
Minv = np.linalg.inv(M)
bv = m.vertices @ Minv[:3, :3].T + Minv[:3, 3]
bf = np.asarray(m.faces)
obj = z.read("3D/Objects/object_1.model").decode()
out = io.StringIO()
out.write(obj[:obj.index("<resources>") + len("<resources>")] + "\n")
out.write('  <object id="1" p:UUID="00010000-81cb-4c03-9d28-80fed5dfa1dc" type="model">\n   <mesh>\n    <vertices>\n')
out.writelines(f'     <vertex x="{a:.6f}" y="{b:.6f}" z="{c:.6f}"/>\n' for a, b, c in bv)
out.write('    </vertices>\n    <triangles>\n')
out.writelines(f'     <triangle v1="{a}" v2="{b}" v3="{c}"/>\n' for a, b, c in bf)
out.write('    </triangles>\n   </mesh>\n  </object>\n </resources>\n <build/>\n</model>\n')
obj_new = out.getvalue()

# ---- place both items in the middle of the A1 plates (plate 1 and plate 2)
def moved(t, dx, dy):
    a = t.split()
    a[9], a[10] = repr(float(a[9]) + dx), repr(float(a[10]) + dy)
    return " ".join(a)

item_bot = re.search(r'<item objectid="4"[^>]*transform="([^"]+)"', root).group(1)
root_new = root.replace(item_cap, moved(item_cap, D, D), 1)
root_new = root_new.replace(item_bot, moved(item_bot, D + (STRIDE_NEW - STRIDE_OLD), D), 1)

# ---- object / plate settings: one filament
cfg = z.read("Metadata/model_settings.config").decode()
cfg = cfg.replace('<metadata key="extruder" value="2"/>', '<metadata key="extruder" value="1"/>')
cfg = cfg.replace('value="M-VAVE_FM1-CASE-7D-Cap.stl"/>\n    <metadata key="extruder" value="1"/>\n    <metadata face_count="167226"/>',
                  f'value="FM1 Cap KOST"/>\n    <metadata key="extruder" value="1"/>\n    <metadata face_count="{len(bf)}"/>', 1)
cfg = re.sub(r'(<part id="1"[^>]*>\s*<metadata key="name" value=")[^"]*(")', r'\1FM1 Cap KOST\2', cfg, count=1)
cfg = re.sub(r'(<part id="1".*?<mesh_stat face_count=")\d+', rf'\g<1>{len(bf)}', cfg, count=1, flags=re.S)
cfg = cfg.replace('key="filament_maps" value="1 1 1 1 1"', 'key="filament_maps" value="1"')
cfg = cfg.replace('key="filament_volume_maps" value="0 0 0 0 0"', 'key="filament_volume_maps" value="0"')
assert 'key="extruder" value="2"' not in cfg
assert "FM1 Cap KOST" in cfg and cfg.count("<part ") == 2

# ---- project settings from the stock A1 profiles
proj = json.loads(z.read("Metadata/project_settings.config"))
n_old = len(proj["filament_settings_id"])
ps, src, designer, (mach, proc, fil) = convert(proj, PROFILES, PRINTER, PROCESS_BASE, FILAMENT, KEEP_FIL, n_old)
ps["flush_volumes_matrix"] = ["0"]
ps["flush_volumes_vector"] = proj["flush_volumes_vector"][2 * KEEP_FIL:2 * KEEP_FIL + 2]
ps["filament_map"] = ["1"]
ps["filament_self_index"] = ["1"]
ps["best_object_pos"] = str(ps["best_object_pos"]).replace("x", ",")
ps["printer_settings_id"] = PRINTER
ps["print_settings_id"] = PROCESS_NAME
ps["filament_settings_id"] = [FILAMENT]
ps["print_compatible_printers"] = proc.get("compatible_printers", [PRINTER])
ps["inherits_group"] = [PROCESS_BASE, "", ""]
ps["different_settings_to_system"] = [";".join(designer), "", ""]
ps["wipe_tower_x"] = [str(float(x) + D) for x in proj["wipe_tower_x"]]
ps["wipe_tower_y"] = [str(float(y) + D) for y in proj["wipe_tower_y"]]
left = {k: len(v) for k, v in ps.items() if isinstance(v, list) and len(v) in (n_old, 2 * n_old, n_old * n_old) and len(v) > 2}
print("lists still sized for", n_old, "filaments:", left)
ps_new = json.dumps(ps, indent=4, ensure_ascii=False)

repl = {"3D/Objects/object_1.model": obj_new, "3D/3dmodel.model": root_new,
        "Metadata/model_settings.config": cfg, "Metadata/project_settings.config": ps_new}
with zipfile.ZipFile(OUT, "w", zipfile.ZIP_DEFLATED) as w:
    for info in z.infolist():
        w.writestr(info.filename, repl[info.filename].encode() if info.filename in repl else z.read(info))
print("lid faces", len(bf), "designer process keys", designer)
print({k: ps[k] for k in ("printer_model", "printable_area", "printable_height", "layer_height",
                          "initial_layer_print_height", "wall_loops", "sparse_infill_density",
                          "curr_bed_type", "nozzle_temperature", "textured_plate_temp", "filament_colour")})
