import base64
import io
import json
import math
import os
import re
import sys

import numpy as np
from PIL import Image

LIMIT = 23.0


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
    sy = max(-1.0, min(1.0, -r[2, 0]))
    y = math.asin(sy)
    if abs(sy) < 0.999999:
        x = math.atan2(r[2, 1], r[2, 2])
        z = math.atan2(r[1, 0], r[0, 0])
    else:
        x = math.atan2(-r[1, 2], r[1, 1])
        z = 0.0
    return [math.degrees(x), math.degrees(y), math.degrees(z)]


def safe(name):
    s = re.sub(r"[^a-z0-9_]+", "_", name.lower()).strip("_")
    return s or "bone"


def num(v):
    try:
        return float(str(v).strip() or 0)
    except ValueError:
        return 0.0


def main(src, model_id, assets_dir, rig_out):
    m = json.load(open(src, encoding="utf-8"))
    res = m.get("resolution", {"width": 16, "height": 16})
    tex_refs = {}
    tex_sizes = {}
    os.makedirs(os.path.join(assets_dir, "textures/item", model_id), exist_ok=True)
    for i, t in enumerate(m.get("textures", [])):
        src_png = t.get("source", "")
        if "," not in src_png:
            continue
        name = "t%d" % i
        Image.open(io.BytesIO(base64.b64decode(src_png.split(",", 1)[1]))).convert("RGBA").save(
            os.path.join(assets_dir, "textures/item", model_id, name + ".png"))
        tex_refs[i] = "npc:item/%s/%s" % (model_id, name)
        tex_sizes[i] = (float(t.get("uv_width") or res["width"]), float(t.get("uv_height") or res["height"]))
        if t.get("uuid"):
            tex_refs[t["uuid"]] = i
    elements = {e["uuid"]: e for e in m.get("elements", [])}
    animated = set()
    for a in m.get("animations", []):
        for uid, an in a.get("animators", {}).items():
            if any(k.get("channel") in ("rotation", "position", "scale") for k in an.get("keyframes", [])):
                animated.add(uid)
    bones = []
    groups = {}
    used = set()

    def walk(node, parent):
        if isinstance(node, str):
            return
        name = safe(node.get("name", "bone"))
        base = name
        k = 2
        while name in used:
            name = "%s_%d" % (base, k)
            k += 1
        used.add(name)
        g = {"name": name, "source": node.get("name"), "uuid": node.get("uuid"), "parent": parent,
             "origin": node.get("origin", [0, 0, 0]), "rotation": node.get("rotation", [0, 0, 0]),
             "visible": node.get("visibility", True) is not False, "model": None, "scale": 1.0,
             "own": [elements[c] for c in node.get("children", []) if isinstance(c, str) and c in elements
                     and elements[c].get("type", "cube") == "cube" and elements[c].get("visibility", True) is not False]}
        groups[name] = g
        bones.append(g)
        for c in node.get("children", []):
            walk(c, name)

    for n in m.get("outliner", []):
        walk(n, None)
    roots = [b["name"] for b in bones if b["parent"] is None]

    def keep(b):
        return b["uuid"] in animated or b["parent"] is None

    collected = {b["name"]: [] for b in bones}
    for b in bones:
        if not b["visible"]:
            continue
        chain = []
        cur = b
        while not keep(cur):
            chain.append(cur)
            cur = groups[cur["parent"]]
        target = cur
        rel = np.eye(4)
        for g in reversed(chain):
            rel = rel @ affine(g["origin"], g["rotation"])
        for e in b["own"]:
            collected[target["name"]].append((e, rel))
    loose = [e for e in m.get("elements", []) if e.get("type", "cube") == "cube" and not in_tree(m, e["uuid"])]
    if loose and roots:
        for e in loose:
            collected[roots[0]].append((e, np.eye(4)))
    displays = 0
    for b in bones:
        if collected[b["name"]] and b["visible"]:
            b["model"], b["scale"] = write_bone(collected[b["name"]], b, model_id, assets_dir, tex_refs, tex_sizes)
            displays += 1
    anims = []
    for a in m.get("animations", []):
        out = {"name": a.get("name"), "length": float(a.get("length", 0) or 0), "loop": a.get("loop", "once"), "bones": {}}
        for uid, an in a.get("animators", {}).items():
            target = next((b["name"] for b in bones if b["uuid"] == uid), None)
            if target is None:
                continue
            chans = {}
            for k in an.get("keyframes", []):
                ch = k.get("channel")
                if ch not in ("rotation", "position", "scale"):
                    continue
                pts = [[num(p.get(ax, 0)) for ax in "xyz"] for p in k.get("data_points", [])]
                if pts:
                    chans.setdefault(ch, []).append({"t": float(k.get("time", 0)), "i": k.get("interpolation", "linear"), "p": pts})
            for ch in chans:
                chans[ch].sort(key=lambda k: k["t"])
            if chans:
                out["bones"][target] = chans
        anims.append(out)
    lo = [1e9] * 3
    hi = [-1e9] * 3
    for e in m.get("elements", []):
        if e.get("type", "cube") != "cube" or "from" not in e:
            continue
        for key in ("from", "to"):
            for i in range(3):
                lo[i] = min(lo[i], e[key][i])
                hi[i] = max(hi[i], e[key][i])
    if lo[0] > hi[0]:
        lo, hi = [-8, 0, -8], [8, 32, 8]
    rig_bones = [{k: b[k] for k in ("name", "source", "uuid", "parent", "origin", "rotation", "visible", "model", "scale")} for b in bones]
    rig = {"id": model_id, "bounds": lo + hi, "bones": rig_bones, "animations": anims}
    os.makedirs(rig_out, exist_ok=True)
    with open(os.path.join(rig_out, model_id + ".json"), "w", encoding="utf-8") as fh:
        json.dump(rig, fh, ensure_ascii=False, separators=(",", ":"))
    print(model_id, "bones", len(bones), "displays", displays, "animations", [a["name"] for a in anims])


def in_tree(m, uid):
    def walk(n):
        if isinstance(n, str):
            return n == uid
        return any(walk(c) for c in n.get("children", []))
    return any(walk(n) for n in m.get("outliner", []))


def write_bone(items, bone, model_id, assets_dir, tex_refs, tex_sizes):
    pivot = np.array(bone["origin"], dtype=float)
    boxes = []
    for e, rel in items:
        inf = float(e.get("inflate", 0) or 0)
        f = np.array(e["from"], dtype=float)
        t = np.array(e["to"], dtype=float)
        lo = np.minimum(f, t) - inf
        hi = np.maximum(f, t) + inf
        mm = rel @ affine(e.get("origin", [0, 0, 0]), e.get("rotation", [0, 0, 0]))
        c = (lo + hi) / 2
        c2 = (mm @ np.append(c, 1.0))[:3]
        boxes.append((lo - c, hi - c, c2, mm[:3, :3], e))
    ext = 0.0
    for lo, hi, c2, r, e in boxes:
        for dx in (lo[0], hi[0]):
            for dy in (lo[1], hi[1]):
                for dz in (lo[2], hi[2]):
                    p = c2 + r @ np.array([dx, dy, dz])
                    ext = max(ext, float(np.abs(p - pivot).max()))
    s = 1.0 if ext <= LIMIT else LIMIT / ext
    jel = []
    used_tex = set()
    for lo, hi, c2, r, e in boxes:
        jc = (c2 - pivot) * s + 8.0
        el = {"from": [round(float(v), 4) for v in jc + lo * s], "to": [round(float(v), 4) for v in jc + hi * s]}
        ang = euler_zyx(r)
        if any(abs(a) > 1e-4 for a in ang):
            el["rotation"] = {"origin": [round(float(v), 4) for v in jc], "x": round(ang[0], 4), "y": round(ang[1], 4), "z": round(ang[2], 4)}
        faces = {}
        for fname, f in e.get("faces", {}).items():
            t = f.get("texture")
            if isinstance(t, str):
                t = tex_refs.get(t)
            if t is None or t not in tex_sizes:
                continue
            uv = f.get("uv")
            if not uv:
                continue
            tw, th = tex_sizes[t]
            used_tex.add(t)
            face = {"uv": [round(uv[0] * 16 / tw, 4), round(uv[1] * 16 / th, 4), round(uv[2] * 16 / tw, 4), round(uv[3] * 16 / th, 4)], "texture": "#%d" % t}
            if f.get("rotation"):
                face["rotation"] = int(f["rotation"])
            faces[fname] = face
        if faces:
            el["faces"] = faces
            jel.append(el)
    texmap = {str(t): tex_refs[t] for t in sorted(used_tex)}
    if texmap:
        texmap["particle"] = next(iter(texmap.values()))
    path = "%s/%s" % (model_id, bone["name"])
    md = os.path.join(assets_dir, "models/item", model_id)
    os.makedirs(md, exist_ok=True)
    with open(os.path.join(md, bone["name"] + ".json"), "w") as fh:
        json.dump({"textures": texmap, "elements": jel}, fh, separators=(",", ":"))
    idir = os.path.join(assets_dir, "items", model_id)
    os.makedirs(idir, exist_ok=True)
    with open(os.path.join(idir, bone["name"] + ".json"), "w") as fh:
        json.dump({"model": {"type": "minecraft:model", "model": "npc:item/" + path}}, fh)
    return "npc:" + path, s


if __name__ == "__main__":
    main(*sys.argv[1:5])
