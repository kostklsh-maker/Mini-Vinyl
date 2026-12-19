"""All dimensions in mm. Fit values were measured from the original FM-1 caps (see the spec)."""
from dataclasses import dataclass


@dataclass(frozen=True)
class CapParams:
    height: float = 9.5            # barrel: 9.5 or 9.1; bud: 20.5 or 16
    shape: str = "barrel"          # "barrel" (rounded top) or "bud" (cannabis bud from the reference photo)
    # bore (fits over the stock FM-1 knob)
    bore_d: float = 6.30          # tested on the owner's A1: a 6.25 ring sits snug over 4.2 mm; full 8 mm depth needs +0.05
    bore_depth: float = 8.0        # opening -> flat ceiling
    bore_tip: float = 0.4          # 45 deg cone at the ceiling: r shrinks by this much
    bore_chamfer: float = 0.5      # entry chamfer, 45 deg
    # outer body
    edge_chamfer: float = 0.3      # bottom outer edge
    band_r: float = 4.8
    band_top: float = 4.2
    blend: float = 0.3             # band -> texture transition height
    base_r: float = 4.35           # texture valleys
    amplitude: float = 0.87        # texture peaks at base_r + amplitude
    pole_r: float = 0.25           # last ring before the top pole vertex
    mask_r0: float = 1.5           # texture fades to 0 at this radius on the dome ...
    mask_r1: float = 2.3           # ... and is full above this radius
    crown_nr0: float = 0.15        # relief is 0 where the profile normal's radial part < this ...
    crown_nr1: float = 0.85        # ... and full above this
    # logo
    logo_height: float = 3.0
    logo_z0: float = 0.9
    logo_relief: float = 0.4      # raised letters: top at band_r + relief (= 5.2, level with pattern peaks)
    logo_repeats: int = 2

    # bud shape: outline of the owner's reference photo (assets/bud_silhouette.json), 3D relief
    bud_outer: float = 5.22       # widest point of the outline, relief included (= pattern peaks)
    bud_relief: float = 0.85      # height of the bud clusters at full scale
    bud_gap: float = 1.25         # core sits this many 'reliefs' inside the photo outline (clusters,
                                  # pods, leaves and pistils together reach the outline)
    bud_top: float = 0.0          # z where the core ends at the tip; 0 -> auto (build fits the height)
    bud_seed: int = 7

    @property
    def dome_h(self) -> float:
        return 3.25 if self.height >= 9.3 else 2.85


def bud_params(height: float, **kw) -> CapParams:
    """The bud cap: relief comes from kost_caps.bud, mask only keeps it off the band."""
    return CapParams(height=height, shape="bud", amplitude=1.2, blend=0.9, mask_r0=0.0, mask_r1=0.3,
                     crown_nr0=-3.0, crown_nr1=-2.0, **kw)
