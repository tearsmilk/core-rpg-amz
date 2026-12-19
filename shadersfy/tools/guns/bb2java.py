import base64
import io
import json
import math
import sys

import numpy as np
from PIL import Image

SKIP = {"righthand_pos", "lefthand_pos", "righthand", "lefthand"}
LIMIT_LO, LIMIT_HI = -16.0, 32.0


def rot(deg):
    x, y, z = [math.radians(v) for v in deg]
    rx = np.array([[1, 0, 0], [0, math.cos(x), -math.sin(x)], [0, math.sin(x), math.cos(x)]])
    ry = np.array([[math.cos(y), 0, math.sin(y)], [0, 1, 0], [-math.sin(y), 0, math.cos(y)]])
    rz = np.array([[math.cos(z), -math.sin(z), 0], [math.sin(z), math.cos(z), 0], [0, 0, 1]])
    return rz @ ry @ rx


def affine(origin, deg):
    m = np.eye(4)
    r = rot(deg)
    o = np.array(origin, dtype=float)
    m[:3, :3] = r
    m[:3, 3] = o - r @ o
    return m


def euler_zyx(r):
    sy = -r[2, 0]
    sy = max(-1.0, min(1.0, sy))
    y = math.asin(sy)
    if abs(sy) < 0.999999:
        x = math.atan2(r[2, 1], r[2, 2])
        z = math.atan2(r[1, 0], r[0, 0])
    else:
        x = math.atan2(-r[1, 2], r[1, 1])
        z = 0.0
    return [math.degrees(x), math.degrees(y), math.degrees(z)]


def collect(model):
    groups = {}
    elements = {e["uuid"]: e for e in model["elements"]}
    placed = []

    def walk(node, parent_m, skip):
        if isinstance(node, str):
            if not skip and node in elements:
                placed.append((elements[node], parent_m))
            return
        m = parent_m @ affine(node.get("origin", [0, 0, 0]), node.get("rotation", [0, 0, 0]))
        groups[node["name"]] = (np.array(node.get("origin", [0, 0, 0]), dtype=float), parent_m)
        s = skip or node["name"] in SKIP or node.get("visibility") is False
        for child in node.get("children", []):
            walk(child, m, s)

    for node in model["outliner"]:
        walk(node, np.eye(4), False)
    return placed, groups


def group_point(groups, name):
    if name not in groups:
        return None
    origin, parent_m = groups[name]
    return (parent_m @ np.append(origin, 1.0))[:3]


def convert(path, tex_ref):
    model = json.load(open(path, encoding="utf-8"))
    res_w = float(model["resolution"]["width"])
    res_h = float(model["resolution"]["height"])
    placed, groups = collect(model)
    raw = []
    for e, gm in placed:
        if e.get("type", "cube") != "cube" or e.get("visibility") is False:
            continue
        inf = float(e.get("inflate", 0) or 0)
        f = np.array(e["from"], dtype=float) - inf
        t = np.array(e["to"], dtype=float) + inf
        lo = np.minimum(f, t)
        hi = np.maximum(f, t)
        m = gm @ affine(e.get("origin", [0, 0, 0]), e.get("rotation", [0, 0, 0]))
        c = (lo + hi) / 2
        c2 = (m @ np.append(c, 1.0))[:3]
        r = m[:3, :3]
        raw.append((lo - c, hi - c, c2, r, e["faces"]))
    corners = []
    for lo, hi, c2, r, _ in raw:
        for dx in (lo[0], hi[0]):
            for dy in (lo[1], hi[1]):
                for dz in (lo[2], hi[2]):
                    corners.append(c2 + r @ np.array([dx, dy, dz]))
    corners = np.array(corners)
    bmin = corners.min(axis=0)
    bmax = corners.max(axis=0)
    extent = (bmax - bmin).max()
    scale = min(1.0, (LIMIT_HI - LIMIT_LO - 2.0) / extent)
    center = (bmin + bmax) / 2

    def to_java(p):
        return (np.asarray(p) - center) * scale + 8.0

    elements = []
    for lo, hi, c2, r, faces in raw:
        jc = to_java(c2)
        fr = jc + lo * scale
        to = jc + hi * scale
        el = {"from": [round(float(v), 4) for v in fr], "to": [round(float(v), 4) for v in to]}
        ang = euler_zyx(r)
        if any(abs(a) > 1e-4 for a in ang):
            el["rotation"] = {"origin": [round(float(v), 4) for v in jc], "x": round(ang[0], 4), "y": round(ang[1], 4), "z": round(ang[2], 4)}
        jf = {}
        for name, face in faces.items():
            uv = face.get("uv")
            if uv is None or face.get("texture") is None:
                continue
            u1, v1, u2, v2 = uv
            if abs(u2 - u1) < 1e-6 and abs(v2 - v1) < 1e-6:
                continue
            out = {"uv": [round(u1 * 16 / res_w, 5), round(v1 * 16 / res_h, 5), round(u2 * 16 / res_w, 5), round(v2 * 16 / res_h, 5)], "texture": "#0"}
            if face.get("rotation"):
                out["rotation"] = int(face["rotation"])
            jf[name] = out
        if not jf:
            continue
        el["faces"] = jf
        elements.append(el)
    for el in elements:
        for k in ("from", "to"):
            for v in el[k]:
                if v < LIMIT_LO - 1e-3 or v > LIMIT_HI + 1e-3:
                    raise SystemExit("out of range " + str(el[k]))
    anchors = {}
    for name in ("idle_view", "thirdperson_hand", "ground", "fixed"):
        p = group_point(groups, name)
        if p is not None:
            anchors[name] = to_java(p)
    jmin = to_java(bmin)
    jmax = to_java(bmax)
    out = {
        "credit": "CS+ by lolokeia, CC BY-NC 4.0, converted for TaCZyfy",
        "texture_size": [res_w, res_h],
        "textures": {"0": tex_ref, "particle": tex_ref},
        "elements": elements,
        "display": display(scale, anchors, jmin, jmax),
    }
    tex = model["textures"][0]["source"]
    png = base64.b64decode(tex.split(",", 1)[1])
    return out, png, scale, anchors, (jmin, jmax)


def clamp_t(v):
    return [round(max(-80.0, min(80.0, float(x))), 3) for x in v]


def place(anchor, scale_d, target_blocks, rot_deg=(0, 0, 0)):
    r = rot(rot_deg)
    p = (np.asarray(anchor) / 16.0 - 0.5) * scale_d
    t = np.asarray(target_blocks) - r @ p
    return clamp_t(t * 16.0)


def display(scale, anchors, jmin, jmax):
    s = 1.0 / scale
    d = {}
    grip = anchors.get("thirdperson_hand", (jmin + jmax) / 2)
    eye = anchors.get("idle_view")
    if eye is not None:
        sd = min(4.0, s)
        tr = place(eye, sd, [-0.56, 0.52, 0.72])
        d["firstperson_righthand"] = {"rotation": [0, 0, 0], "translation": tr, "scale": [sd, sd, sd]}
        tl = [-tr[0], tr[1], tr[2]]
        d["firstperson_lefthand"] = {"rotation": [0, 0, 0], "translation": tl, "scale": [sd, sd, sd]}
    tps = min(4.0, s * 0.59)
    d["thirdperson_righthand"] = {"rotation": [90, 0, 0], "translation": place(grip, tps, [0, 0.0, 0], (90, 0, 0)), "scale": [tps, tps, tps]}
    d["thirdperson_lefthand"] = {"rotation": [90, 0, 0], "translation": place(grip, tps, [0, 0.0, 0], (90, 0, 0)), "scale": [tps, tps, tps]}
    size = jmax - jmin
    span = max(size[2], size[1])
    gs = min(4.0, 0.9 * 16.0 / span)
    centre = (jmin + jmax) / 2
    d["gui"] = {"rotation": [0, -90, 0], "translation": place(centre, gs, [0, 0, 0], (0, -90, 0)), "scale": [gs, gs, gs]}
    gr = min(4.0, s * 0.59 * 0.6)
    d["ground"] = {"rotation": [0, 0, 0], "translation": place(anchors.get("ground", centre), gr, [0, 0.1, 0]), "scale": [gr, gr, gr]}
    fs = min(4.0, 0.9 * 16.0 / span)
    d["fixed"] = {"rotation": [0, -90, 0], "translation": place(centre, fs, [0, 0, 0], (0, -90, 0)), "scale": [fs, fs, fs]}
    return d


if __name__ == "__main__":
    src, gun_id, out_dir = sys.argv[1], sys.argv[2], sys.argv[3]
    import os
    tex_ref = "csplus:item/gun/" + gun_id
    data, png, scale, anchors, box = convert(src, tex_ref)
    os.makedirs(os.path.join(out_dir, "models/item/gun"), exist_ok=True)
    os.makedirs(os.path.join(out_dir, "textures/item/gun"), exist_ok=True)
    os.makedirs(os.path.join(out_dir, "items"), exist_ok=True)
    with open(os.path.join(out_dir, "models/item/gun", gun_id + ".json"), "w", encoding="utf-8") as fh:
        json.dump(data, fh, separators=(",", ":"))
    Image.open(io.BytesIO(png)).convert("RGBA").save(os.path.join(out_dir, "textures/item/gun", gun_id + ".png"))
    with open(os.path.join(out_dir, "items", gun_id + ".json"), "w", encoding="utf-8") as fh:
        json.dump({"model": {"type": "minecraft:model", "model": "csplus:item/gun/" + gun_id}, "oversized_in_gui": True}, fh, indent=2)
    print(gun_id, "elements", len(data["elements"]), "scale", round(scale, 3), "anchors", {k: [round(float(x), 2) for x in v] for k, v in anchors.items()}, "box", [round(float(x), 1) for x in box[0]], [round(float(x), 1) for x in box[1]])
    print(" display", json.dumps(data["display"]))
