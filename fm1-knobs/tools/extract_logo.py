"""One-off: convert assets/kost_logo.pdf into assets/kost_logo.json (glyph outlines, y up).

Needs poppler's pdftocairo. Glyph paths in the Canva export use only M/L/Z commands.
"""
import json, re, subprocess, sys, tempfile, pathlib

HERE = pathlib.Path(__file__).resolve().parents[1]


def main(pdf=HERE / "assets/kost_logo.pdf", out=HERE / "assets/kost_logo.json"):
    with tempfile.TemporaryDirectory() as td:
        svg_path = pathlib.Path(td) / "logo.svg"
        subprocess.run(["pdftocairo", "-svg", str(pdf), str(svg_path)], check=True)
        svg = svg_path.read_text()
    glyphs = dict(re.findall(r'<g id="(glyph-[\d-]+)">\s*<path d="([^"]+)"', svg))
    uses = re.findall(r'<use xlink:href="#(glyph-[\d-]+)" x="([-\d.]+)" y="([-\d.]+)"', svg)
    rings = []
    for gid, ux, uy in uses:
        d = glyphs[gid]
        if re.search(r"[CcQqSsTtAaHhVv]", d):
            sys.exit(f"{gid}: curves are not supported")
        for sub in re.split(r"Z", d):
            pts = [(float(a), float(b)) for a, b in re.findall(r"([-\d.]+) ([-\d.]+)", sub)]
            if len(pts) >= 3:
                # page coords: y grows downward; flip so the logo is y-up
                rings.append([[float(ux) + x, -(float(uy) + y)] for x, y in pts])
    out.write_text(json.dumps({"source": "kost_logo.pdf", "rings": rings}, indent=1))
    print(f"wrote {len(rings)} rings from {len(uses)} glyphs to {out}")


if __name__ == "__main__":
    main()
