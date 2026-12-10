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
