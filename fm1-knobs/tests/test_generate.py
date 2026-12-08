import base64, json, struct, subprocess, sys, zipfile, pathlib
import numpy as np
from kost_caps.threemf import read_names

ROOT = pathlib.Path(__file__).resolve().parents[1]


def test_generate_fast(tmp_path):
    out, prev = tmp_path / "out", tmp_path / "preview"
    subprocess.run([sys.executable, str(ROOT / "generate.py"), "--fast", "--patterns", "flutes,bud",
                    "--out", str(out), "--preview", str(prev)], check=True)
    manifest = json.loads((prev / "models" / "index.json").read_text())
    assert [m["key"] for m in manifest] == ["flutes", "bud"]
    tags = {m["key"]: [x["tag"] for x in m["sizes"]] for m in manifest}
    assert tags == {"flutes": ["H95", "H91"], "bud": ["H205", "H160"]}
    for pat in ("flutes", "bud"):
        for h in tags[pat]:
            assert (out / f"{pat}_{h}.stl").stat().st_size > 10_000
            b = base64.b64decode(json.loads((prev / "models" / f"{pat}_{h}.json").read_text())["b64"])
            nv, nf = struct.unpack("<II", b[:8])
            limit = 160_000 if pat == "bud" else 60_000              # the bud keeps finer relief
            assert len(b) == 8 + nv * 24 + nf * 12 and nf <= limit  # V, N (float32), F (uint32)
            n = np.frombuffer(b, np.float32, nv * 3, 8 + nv * 12).reshape(-1, 3)
            assert np.allclose(np.linalg.norm(n, axis=1), 1, atol=1e-3)
        assert (out / "renders" / f"{pat}.png").exists()
    assert (out / "fit_rings.stl").exists()
    assert read_names(out / "plate_caps.3mf") == ["Каннелюры 9,5 мм", "Каннелюры 9,1 мм",
                                                  "Шишка 20,5 мм", "Шишка 16 мм"]
    assert len(read_names(out / "fit_rings.3mf")) == 4
    # the 3MF holds the same watertight meshes as the STLs
    import trimesh
    scene = trimesh.load(out / "plate_caps.3mf")
    meshes = list(scene.geometry.values())
    assert len(meshes) == 4 and all(m.is_watertight for m in meshes)
    stl = trimesh.load(out / "bud_H160.stl")
    assert any(abs(m.volume - stl.volume) < 0.01 for m in meshes)
