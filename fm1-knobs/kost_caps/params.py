"""All dimensions in mm. Fit values were measured from the original FM-1 caps (see the spec)."""
from dataclasses import dataclass


@dataclass(frozen=True)
class CapParams:
    height: float = 9.5            # barrel: 9.5 or 9.1; bud: 15 or 12
    shape: str = "barrel"          # "barrel" (rounded top) or "bud" (tiered cone with a rounded top)
    # bore (fits over the stock FM-1 knob)
    bore_d: float = 6.10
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

    # bud shape (cannabis bud: tiered cone, rounded top)
    bud_r_max: float = 4.75       # widest tier hem (envelope) right above the band
    bud_r_top: float = 3.0        # envelope at the start of the rounded top
    bud_tier: float = 2.4         # tier height
    bud_hem: float = 0.55         # rise of a tier hem; widening <= 45 deg needs hem >= its radial step
    bud_tip: float = 2.4          # height of the rounded top (a blunt dome, not a point)

    @property
    def dome_h(self) -> float:
        return 3.25 if self.height >= 9.3 else 2.85


def bud_params(height: float, **kw) -> CapParams:
    """The bud cap: tiered cone, finer and shallower relief, smooth spot only at the very tip."""
    return CapParams(height=height, shape="bud", amplitude=0.5, mask_r0=0.8, mask_r1=1.4,
                     crown_nr0=0.05, crown_nr1=0.35, **kw)
