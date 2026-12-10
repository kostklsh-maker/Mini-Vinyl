# FM-1 case lid: KOST logo

Scripts that put the red KOST graffiti logo on the top lid of the M-VAVE FM-1 case
project and write a Bambu Studio 3MF with the logo as a separate red part.

The case meshes come from a third-party MakerWorld project under a personal-use licence,
so they are not stored here. Run the tools on your own copy of that 3MF.

    python3 tools/make_lid.py cap_print.stl logo.jpg lid_body.stl lid_logo.stl
    python3 tools/make_3mf.py case.3mf lid_body.stl lid_logo.stl KOST_FM1_case_A1.3mf
    python3 tools/render_lid.py lid_body.stl lid_logo.stl preview.png

- `cap_print.stl`: the lid (`object_1.model`) in its print pose, built from the
  project's build transform (`load3mf.py`).
- `make_lid.py` fills the 0.2 mm text and slash engravings on the outer face, centres the
  logo (72 mm tall, mirrored so it reads from outside) and cuts it 0.64 mm (4 layers at
  0.16 mm) into the face. `lid_logo.stl` is the matching inlay.
- `make_3mf.py` maps both meshes back to the lid's object frame, adds the logo as part
  "KOST logo" on filament 3, sets filament 3 to red (#D6002F), moves the lid 25 mm forward
  and puts the plate-1 prime tower behind it. Everything else in the project is unchanged.
- `logo_vec.py` traces the red pixels of the logo image into polygons.

## Single colour, Bambu Lab A1

    python3 tools/make_case_a1.py case.3mf lid_body.stl <BambuStudio>/resources/profiles/BBL KOST_FM1_case_A1.3mf

- The lid keeps the logo as a 0.64 mm engraving (`lid_body.stl`); there is no separate logo part.
- `a1_settings.py` rebuilds `project_settings.config` from Bambu Studio's stock profiles
  (inheritance and `include` templates resolved): printer "Bambu Lab A1 0.4 nozzle",
  process "0.20mm Standard @BBL A1" plus the designer's own process changes
  (`different_settings_to_system`), one filament "Generic PETG @BBL A1".
  Run against the A1 mini profiles it reproduces the original project's settings,
  start G-code included.
- Both parts are moved to the centre of the 256 mm plates (plate 1 lid, plate 2 bottom).
- `view.py` renders a mesh from any direction for a quick visual check.

## Sci-fi hull surface

    python3 tools/make_lid_scifi.py lid_body.stl lid_body.stl.pkl lid_scifi.stl
    python3 tools/make_case_a1.py case.3mf lid_scifi.stl <BambuStudio>/resources/profiles/BBL KOST_FM1_case_A1_scifi.3mf
    python3 tools/scifi_2d.py lid_body.stl.pkl layout.png      # flat layout preview

`scifi.py` lays out spacecraft-style detailing around the logo, mirrored left/right:
a medallion ring with dial ticks, panel lines with 45-degree kinks, a border panel line
with rivets, a vent grille pod, a turbine port with radial fins, a conduit, and a hatch
with warning stripes and an access port. The lid prints face down, so every feature
is a recess (0.32 / 0.48 / 0.64 mm = 2 / 3 / 4 layers) and narrow (0.7-1.2 mm, the
hub 4.8 mm), so the recess floors bridge cleanly.

## Faceted variant (current)

    python3 tools/make_lid_scifi.py lid_body.stl lid_body.stl.pkl lid_facets.stl facets 11
    python3 tools/design_2d.py lid_body.stl.pkl layout.png facets 11   # flat preview of a seed

`facets.py` is generative: orbit rings with broken arcs and "satellites" around the logo,
and on each wing a jittered triangulation merged into irregular crystal plates (left wing
mirrored). Each plate is left plain or gets heat-sink fins along its longest edge, an inset
frame, or a node. Change the seed for another composition. Depths are cut as nested
prisms so recesses of different depths never touch side by side.
