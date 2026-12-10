"""Decode Bambu/Prusa triangle paint strings (TriangleSelector serialization) into the set of leaf states."""
def leaf_states(s):
    nib = [int(c, 16) for c in reversed(s)]
    out = set()
    pos = [0]

    def rd():
        v = nib[pos[0]]; pos[0] += 1; return v

    def node():
        code = rd()
        split = code & 0b11
        if split == 0:
            st = code >> 2
            if st == 3:
                st = rd() + 3
            out.add(st)
        else:
            for _ in range(split + 1):
                node()
    node()
    return out
