"""Rebuild the case project's settings for another Bambu printer from the stock profiles.

resolve(kind, name): a system preset with its `inherits` chain merged.
convert(project, profiles, printer, process, filament, keep_filament):
  machine keys  <- printer preset
  filament keys <- filament preset (one filament)
  process keys  <- process preset, then the designer's own changes
                   (different_settings_to_system[0]) copied over
  other per-filament project keys keep the value of filament `keep_filament`.
"""
import json, os

META = {"name", "inherits", "from", "setting_id", "instantiation", "type", "filament_id",
        "description", "renamed_from", "is_custom_defined"}


def resolve(root, kind, name):
    out = {}
    chain = []
    while name:
        j = json.load(open(os.path.join(root, kind, name + ".json")))
        chain.append(j)
        name = j.get("inherits")
    for j in reversed(chain):
        for inc in j.get("include", []):           # gcode templates etc.
            t = json.load(open(os.path.join(root, kind, inc + ".json")))
            out.update({k: v for k, v in t.items() if k not in META})
        out.update({k: v for k, v in j.items() if k not in META and k != "include"})
    return out


def as_list(v):
    return v if isinstance(v, list) else [v]


def convert(proj, root, printer, process, filament, keep_filament, n_fil_old):
    mach = resolve(root, "machine", printer)
    proc = resolve(root, "process", process)
    fil = resolve(root, "filament", filament)
    designer = [k for k in proj["different_settings_to_system"][0].split(";") if k]
    new = {}
    src = {}
    for k, v in proj.items():
        if k in mach:
            new[k], src[k] = mach[k], "machine"
        elif k in fil:
            new[k], src[k] = as_list(fil[k]), "filament"
        elif k in proc and k not in designer:
            new[k], src[k] = proc[k], "process"
        elif isinstance(v, list) and len(v) == n_fil_old:
            new[k], src[k] = [v[keep_filament]], "project/filament"
        else:
            new[k], src[k] = v, "project"
    return new, src, designer, (mach, proc, fil)
