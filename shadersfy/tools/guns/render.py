import json
import math
import sys

import numpy as np
from PIL import Image

FACES = {
    "north": lambda f, t: [(t[0], t[1], f[2]), (t[0], f[1], f[2]), (f[0], f[1], f[2]), (f[0], t[1], f[2])],
    "south": lambda f, t: [(f[0], t[1], t[2]), (f[0], f[1], t[2]), (t[0], f[1], t[2]), (t[0], t[1], t[2])],
    "east": lambda f, t: [(t[0], t[1], t[2]), (t[0], f[1], t[2]), (t[0], f[1], f[2]), (t[0], t[1], f[2])],
    "west": lambda f, t: [(f[0], t[1], f[2]), (f[0], f[1], f[2]), (f[0], f[1], t[2]), (f[0], t[1], t[2])],
    "up": lambda f, t: [(f[0], t[1], f[2]), (f[0], t[1], t[2]), (t[0], t[1], t[2]), (t[0], t[1], f[2])],
    "down": lambda f, t: [(f[0], f[1], t[2]), (f[0], f[1], f[2]), (t[0], f[1], f[2]), (t[0], f[1], t[2])],
}


def rot(x, y, z):
    x, y, z = map(math.radians, (x, y, z))
    rx = np.array([[1, 0, 0], [0, math.cos(x), -math.sin(x)], [0, math.sin(x), math.cos(x)]])
    ry = np.array([[math.cos(y), 0, math.sin(y)], [0, 1, 0], [-math.sin(y), 0, math.cos(y)]])
    rz = np.array([[math.cos(z), -math.sin(z), 0], [math.sin(z), math.cos(z), 0], [0, 0, 1]])
    return rz @ ry @ rx


def render(model_path, tex_path, out_path, view_rot, size=900, arm_path=None):
    m = json.load(open(model_path))
    texs = {"#0": np.array(Image.open(tex_path).convert("RGBA")).astype(np.float32)}
    if arm_path:
        texs["#1"] = np.array(Image.open(arm_path).convert("RGBA")).astype(np.float32)
    view = rot(*view_rot)
    tris = []
    for el in m["elements"]:
        f, t = el["from"], el["to"]
        r = np.eye(3)
        o = np.zeros(3)
        if "rotation" in el:
            ro = el["rotation"]
            r = rot(ro.get("x", 0), ro.get("y", 0), ro.get("z", 0))
            o = np.array(ro["origin"])
        for name, face in el["faces"].items():
            pts = [r @ (np.array(p) - o) + o for p in FACES[name](f, t)]
            u1, v1, u2, v2 = face["uv"]
            base = [(u1, v1), (u1, v2), (u2, v2), (u2, v1)]
            k = face.get("rotation", 0) // 90
            uvs = [base[(i + k) % 4] for i in range(4)]
            pts = [view @ (p - 8) for p in pts]
            n = np.cross(pts[1] - pts[0], pts[2] - pts[0])
            if n[2] <= 0:
                continue
            tk = face.get("texture", "#0")
            tris.append((pts[0], pts[1], pts[2], uvs[0], uvs[1], uvs[2], tk))
            tris.append((pts[0], pts[2], pts[3], uvs[0], uvs[2], uvs[3], tk))
    allp = np.array([p for tr in tris for p in tr[:3]])
    lo = allp[:, :2].min(axis=0)
    hi = allp[:, :2].max(axis=0)
    sc = (size - 40) / max(hi - lo)
    img = np.zeros((size, size, 4), np.float32)
    zb = np.full((size, size), -1e9)
    for a, b, c, ua, ub, uc, tk in tris:
        tex = texs.get(tk, texs['#0'])
        th, tw = tex.shape[:2]
        P = [((p[0] - lo[0]) * sc + 20, (hi[1] - p[1]) * sc + 20, p[2]) for p in (a, b, c)]
        xs = [p[0] for p in P]
        ys = [p[1] for p in P]
        x0, x1 = int(max(0, math.floor(min(xs)))), int(min(size - 1, math.ceil(max(xs))))
        y0, y1 = int(max(0, math.floor(min(ys)))), int(min(size - 1, math.ceil(max(ys))))
        if x1 < x0 or y1 < y0:
            continue
        gx, gy = np.meshgrid(np.arange(x0, x1 + 1) + 0.5, np.arange(y0, y1 + 1) + 0.5)
        (ax, ay, az), (bx, by, bz), (cx, cy, cz) = P
        den = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy)
        if abs(den) < 1e-9:
            continue
        w0 = ((by - cy) * (gx - cx) + (cx - bx) * (gy - cy)) / den
        w1 = ((cy - ay) * (gx - cx) + (ax - cx) * (gy - cy)) / den
        w2 = 1 - w0 - w1
        inside = (w0 >= -1e-6) & (w1 >= -1e-6) & (w2 >= -1e-6)
        if not inside.any():
            continue
        z = w0 * az + w1 * bz + w2 * cz
        u = (w0 * ua[0] + w1 * ub[0] + w2 * uc[0]) / 16 * tw
        v = (w0 * ua[1] + w1 * ub[1] + w2 * uc[1]) / 16 * th
        ui = np.clip(u.astype(int), 0, tw - 1)
        vi = np.clip(v.astype(int), 0, th - 1)
        col = tex[vi, ui]
        sub = zb[y0:y1 + 1, x0:x1 + 1]
        ok = inside & (z > sub) & (col[..., 3] > 10)
        sub[ok] = z[ok]
        tgt = img[y0:y1 + 1, x0:x1 + 1]
        tgt[ok] = col[ok]
    Image.fromarray(img.clip(0, 255).astype(np.uint8)).save(out_path)


if __name__ == "__main__":
    render(sys.argv[1], sys.argv[2], sys.argv[3], tuple(float(v) for v in sys.argv[4].split(",")), 600, sys.argv[5] if len(sys.argv) > 5 else None)
