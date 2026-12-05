# KOST FM-1 Knob Caps Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Python generator that outputs 8 own-pattern knob caps × 2 heights for the M-Vave FM-1, each with a smooth band carrying an engraved KOST logo, plus fit-test rings, STL/3MF files and a rotatable 3D preview page.

**Architecture:** The outer cap is a closed surface of revolution sampled on a (θ, u) grid, where u is arc length along the meridian (opening edge → top pole); a pattern function displaces it along the profile normal outside the band. The bore and the wrapped logo prisms are subtracted with manifold3d. Exports and previews read the finished meshes.

**Tech Stack:** Python 3.13, numpy, shapely, trimesh, manifold3d, fast_simplification, Pillow, pytest; three.js (preview page).

**Spec:** `docs/superpowers/specs/2026-12-05-fm1-knob-caps-design.md`

## Global Constraints

- Bore Ø6.10 mm (r 3.05), depth 8.0 mm; 45° cone to r 2.65 at the ceiling (z 7.6 → 8.0); entry chamfer 0.5 × 45°.
- Heights H = 9.5 and 9.1 mm. Max outer Ø ≤ 10.5 mm. Min wall ≥ 1.0 mm (the H9.1 roof is 1.1 mm, as in the original).
- Pattern base radius 4.35 mm, amplitude 0.87 mm (peaks r 5.22).
- Smooth band: z 0 … 4.2 mm, r 4.95 mm; bottom edge chamfer 0.3 mm (r 4.65 at z 0); band → texture blend 0.3 mm.
- Logo KOST: letter height 3.0 mm, z 0.9 … 3.9, engraved 0.4 mm, 2 repeats evenly spaced, upright with the opening down.
- Single colour, no inlay parts. 16 caps = 8 patterns × {H95, H91}; fit rings with bores 5.95 / 6.05 / 6.15 / 6.25.
- Never use chilln.'s meshes as geometry; their dimensions only.
- Code in `fm1-knobs/`; outputs in `fm1-knobs/out/` (git-ignored except PNG renders).

## Review Focus

- Pattern seam at θ = 0/2π: every pattern must be periodic, or a visible step appears → test `test_pattern_periodic`.
- Pole of the dome: the displacement must fade to 0 for r < 1.5 mm, or spikes or self-intersection appear → test `test_pole_is_smooth`.
- Logo strokes merging: the minimum stroke width on the cylinder must be ≥ 0.6 mm → test `test_logo_min_stroke`.
- Logo bleeding into the texture or the rim: the engraving's z-extent must stay inside 0.6 … 4.2 → test `test_logo_inside_band`.
- Non-manifold output that the slicer repairs badly → `test_cap_watertight` on every variant.

---

### Task 1: Logo polygons from the PDF

**Files:**
- Create: `fm1-knobs/assets/kost_logo.pdf` (copy of the upload), `fm1-knobs/kost_caps/__init__.py`, `fm1-knobs/kost_caps/logo.py`, `fm1-knobs/tools/extract_logo.py`, `fm1-knobs/assets/kost_logo.json`
- Test: `fm1-knobs/tests/test_logo.py`

**Interfaces:**
- Produces: `load_logo(height: float = 3.0) -> shapely.MultiPolygon` — y up, baseline at y = 0, height scaled to `height`, x from 0. `extract_logo.py` (one-off; needs `pdftocairo`) parses glyph `M/L/Z` paths plus `<use x y>` placements from the SVG into `kost_logo.json` (`{"polygons": [[ [x,y], ... ] ...], "holes": ...}` in PDF units).

- [ ] Step 1: Tests: `load_logo(3.0).bounds` height == 3.0 ± 0.01; width/height between 3.5 and 3.9; `is_valid`; the O and the S glyphs keep their counters (total interior count ≥ 1); `test_logo_min_stroke`: `poly.buffer(-0.3)` (half of 0.6 mm) keeps ≥ 90 % of the area of the 4 glyphs' skeletons, i.e. no glyph vanishes: `len(load_logo(3).buffer(-0.29).geoms) >= 4`.
- [ ] Step 2: Run `pytest fm1-knobs/tests/test_logo.py` → FAIL (module missing).
- [ ] Step 3: Write the extractor, run it once, commit the JSON; implement `load_logo` (union of the glyphs, scaled).
- [ ] Step 4: Tests PASS.
- [ ] Step 5: Commit.

### Task 2: Profile, patterns, outer surface

**Files:**
- Create: `fm1-knobs/kost_caps/params.py`, `fm1-knobs/kost_caps/profile.py`, `fm1-knobs/kost_caps/patterns.py`
- Test: `fm1-knobs/tests/test_profile.py`, `fm1-knobs/tests/test_patterns.py`

**Interfaces:**
- Produces: `CapParams` dataclass (all Global Constraint numbers; `height` field). `meridian(p: CapParams, n: int) -> (r, z, nr, nz, u, tex_mask)` arrays along the profile: chamfer → band (r 4.95 to z 4.2) → blend 0.3 → straight r 4.35 → dome `r = 4.35·(1-t³)^(1/3)` from z_s = H − h_dome to H (h_dome = 3.25 for H9.5 and 2.85 for H9.1), stopping at r 0.25. `tex_mask` is 0 on the band and rim, smoothstep 0→1 across the 0.3 blend, and fades to 0 for r < 1.5. `PATTERNS: dict[str, Callable[[θ ndarray, s ndarray], ndarray in [0,1]]]` with keys `waves, knurl, labyrinth, wood, herringbone, honeycomb, flutes, dots`; s = arc length above the band in mm; integer repeat counts around θ.

- [ ] Step 1: Tests: `test_pattern_periodic` (each pattern: |p(0,s) − p(2π,s)| < 1e-6 over s ∈ [0, 8]); the range lies within [0, 1] and spans ≥ 0.8; `test_pole_is_smooth` (tex_mask = 0 where r < 1.5); the meridian starts at z 0, ends at z ≈ H, r ≤ 4.95 everywhere and r + 0.87·mask ≤ 5.25.
- [ ] Step 2: Tests FAIL.
- [ ] Step 3: Implement. Labyrinth: a perfect maze from a seeded DFS on a 24 × k cell grid wrapping in θ, walls as a smooth ridge on distance-to-wall (width 0.45 mm). Wood: periodic value noise (seeded) warping s-rings. Others are closed-form trig/lattice functions.
- [ ] Step 4: Tests PASS.
- [ ] Step 5: Commit.

### Task 3: Solid cap build (outer + bore + logo)

**Files:**
- Create: `fm1-knobs/kost_caps/build.py`
- Test: `fm1-knobs/tests/test_build.py`

**Interfaces:**
- Consumes: Task 1 `load_logo`, Task 2 `meridian`, `PATTERNS`, `CapParams`.
- Produces: `build_cap(pattern: str, p: CapParams, n_theta: int = 720, n_u: int = 260) -> trimesh.Trimesh` (watertight, opening at z = 0); `build_fit_ring(bore_d: float) -> trimesh.Trimesh` (band-only ring, 4.2 mm tall, with the same chamfer).
- Outer surface: grid displaced along the meridian normal by `0.87·mask·pattern`, top fan to the pole vertex, bottom disc fan → `manifold3d.Manifold`. Subtract the bore (revolved profile). Logo: for k in 0..1, extrude the polygon (x = arc on r 4.95, y = z) radially from r 4.55 to r 5.6 after `subdivide_to_size(0.15)`, wrap with θ = x / 4.95 + k·π − centre offset, then subtract.

- [ ] Step 1: Tests (use n_theta = 360 for speed): `test_cap_watertight` for every pattern × height; bounds: z 0…H ± 0.02, max radius ≤ 5.25; `test_logo_inside_band`: the faces whose radius lies in [4.5, 4.6] (engraving floor) have z within [0.85, 3.95]; the volume of the logo-engraved cap is smaller than without the logo by 2 × 0.4 × logo_area ± 15 %; a ray from the axis at z 2.4 through a logo stroke hits at r ≈ 4.55; bore: a point at r 3.0, z 4 is outside the solid; a point at r 3.2, z 4 is inside.
- [ ] Step 2: FAIL.
- [ ] Step 3: Implement.
- [ ] Step 4: PASS.
- [ ] Step 5: Commit.

### Task 4: Export, renders, 3D preview page

**Files:**
- Create: `fm1-knobs/generate.py`, `fm1-knobs/kost_caps/render.py`, `fm1-knobs/preview/index.html`, `fm1-knobs/README.md`, `fm1-knobs/.gitignore`
- Test: `fm1-knobs/tests/test_generate.py`

**Interfaces:**
- Consumes: `build_cap`, `build_fit_ring`.
- Produces: `python fm1-knobs/generate.py [--fast]` → `out/<pattern>_H95.stl`, `out/<pattern>_H91.stl`, `out/fit_rings.stl`, `out/plate_caps.3mf` (16 objects on a 4 × 4 grid at 14 mm pitch, opening down), `out/renders/<pattern>.png` (H95 and H91 side by side), `out/renders/contact_sheet.png`, `preview/models/<pattern>_H95.bin` (decimated to ≤ 40 k faces; format: uint32 nV, uint32 nF, float32 V[nV·3], uint32 F[nF·3]).
- `preview/index.html`: one card per pattern (the name in Russian and English) with a three.js canvas (orbit drag, auto-rotate, the cap shown opening down), H95/H91 toggle loading the matching `.bin`; neutral grey PLA-like material.

- [ ] Step 1: Test `test_generate_fast`: `--fast` on 2 patterns into a tmp dir creates the STL, the 3MF (zip containing `3D/3dmodel.model` with 4 objects) and the .bin, and the .bin header matches its size.
- [ ] Step 2: FAIL.
- [ ] Step 3: Implement; then run the full generation.
- [ ] Step 4: PASS; open the contact sheet and check every pattern visually (seams, pole, logo legible).
- [ ] Step 5: Publish the preview page as a private artifact; commit the code, the renders and the preview models.
