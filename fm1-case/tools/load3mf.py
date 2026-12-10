"""Load a mesh object from a 3MF component model file (vertices/triangles) into numpy."""
import re, zipfile
import numpy as np

def load_object(path3mf, member):
    s = zipfile.ZipFile(path3mf).read(member).decode()
    v = np.array(re.findall(r'<vertex x="([^"]+)" y="([^"]+)" z="([^"]+)"', s), dtype=float)
    f = np.array(re.findall(r'<triangle v1="(\d+)" v2="(\d+)" v3="(\d+)"', s), dtype=np.int64)
    return v, f

def build_matrix(t):
    a = [float(x) for x in t.split()]
    M = np.eye(4)
    M[:3, :3] = np.array(a[:9]).reshape(3, 3).T   # 3MF: row-vector convention, m00 m01 m02 m10 ...
    M[:3, 3] = a[9:12]
    return M
