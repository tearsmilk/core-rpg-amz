import base64
import io
import json
import math
import os
import re
import sys

from PIL import Image

LIMIT = 23.0


def rot(deg):
    x, y, z = [math.radians(v) for v in deg]
    cx, sx, cy, sy, cz, sz = math.cos(x), math.sin(x), math.cos(y), math.sin(y), math.cos(z), math.sin(z)
    rx = [[1, 0, 0], [0, cx, -sx], [0, sx, cx]]
    ry = [[cy, 0, sy], [0, 1, 0], [-sy, 0, cy]]
    rz = [[cz, -sz, 0], [sz, cz, 0], [0, 0, 1]]
    return mul(rz, mul(ry, rx))


def mul(a, b):
    return [[sum(a[i][k] * b[k][j] for k in range(3)) for j in range(3)] for i in range(3)]


def safe(name):
    s = re.sub(r"[^a-z0-9_]+", "_", name.lower()).strip("_")
    return s or "bone"


def main(src, model_id, assets_dir, rig_out):
    m = json.load(open(src, encoding="utf-8"))
    res = m.get("resolution", {"width": 16, "height": 16})
    textures = m.get("textures", [])
    tex_refs = {}
    tex_sizes = {}
    os.makedirs(os.path.join(assets_dir, "textures/item", model_id), exist_ok=True)
    for i, t in enumerate(textures):
        src_png = t.get("source", "")
        if "," not in src_png:
            continue
        name = "t%d" % i
        img = Image.open(io.BytesIO(base64.b64decode(src_png.split(",", 1)[1]))).convert("RGBA")
        img.save(os.path.join(assets_dir, "textures/item", model_id, name + ".png"))
        tex_refs[i] = "npc:item/%s/%s" % (model_id, name)
        tex_sizes[i] = (float(t.get("uv_width") or res["width"]), float(t.get("uv_height") or res["height"]))
        if t.get("uuid"):
            tex_refs[t["uuid"]] = tex_refs[i]
            tex_sizes[t["uuid"]] = tex_sizes[i]
    elements = {e["uuid"]: e for e in m.get("elements", [])}
    bones = []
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
        own = [elements[c] for c in node.get("children", []) if isinstance(c, str) and c in elements
               and elements[c].get("type", "cube") == "cube" and elements[c].get("visibility", True) is not False]
        bone = {"name": name, "source": node.get("name"), "uuid": node.get("uuid"), "parent": parent,
                "origin": node.get("origin", [0, 0, 0]), "rotation": node.get("rotation", [0, 0, 0]),
                "visible": node.get("visibility", True) is not False, "model": None, "scale": 1.0}
        if own and bone["visible"]:
            bone["model"], bone["scale"] = write_bone(own, bone, model_id, assets_dir, tex_refs, tex_sizes)
        bones.append(bone)
        for c in node.get("children", []):
            walk(c, name)

    for n in m.get("outliner", []):
        walk(n, None)
    loose = [e for e in m.get("elements", []) if e["uuid"] in set(u for u in elements) and not in_tree(m, e["uuid"])]
    if loose:
        bone = {"name": "root_loose", "source": "root", "uuid": None, "parent": None, "origin": [0, 0, 0], "rotation": [0, 0, 0],
                "visible": True, "model": None, "scale": 1.0}
        bone["model"], bone["scale"] = write_bone(loose, bone, model_id, assets_dir, tex_refs, tex_sizes)
        bones.append(bone)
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
                pts = []
                for p in k.get("data_points", []):
                    pts.append([num(p.get(ax, 0)) for ax in "xyz"])
                if not pts:
                    continue
                chans.setdefault(ch, []).append({"t": float(k.get("time", 0)), "i": k.get("interpolation", "linear"), "p": pts})
            for ch in chans:
                chans[ch].sort(key=lambda k: k["t"])
            if chans:
                out["bones"][target] = chans
        anims.append(out)
    lo = [1e9, 1e9, 1e9]
    hi = [-1e9, -1e9, -1e9]
    for e in m.get("elements", []):
        if e.get("type", "cube") != "cube" or "from" not in e:
            continue
        for key in ("from", "to"):
            for i in range(3):
                lo[i] = min(lo[i], e[key][i])
                hi[i] = max(hi[i], e[key][i])
    if lo[0] > hi[0]:
        lo, hi = [-8, 0, -8], [8, 32, 8]
    rig = {"id": model_id, "bounds": lo + hi, "bones": bones, "animations": anims}
    os.makedirs(rig_out, exist_ok=True)
    with open(os.path.join(rig_out, model_id + ".json"), "w", encoding="utf-8") as fh:
        json.dump(rig, fh, ensure_ascii=False, separators=(",", ":"))
    print(model_id, "bones", len(bones), "with models", sum(1 for b in bones if b["model"]), "animations", [a["name"] for a in anims])


def in_tree(m, uid):
    def walk(n):
        if isinstance(n, str):
            return n == uid
        return any(walk(c) for c in n.get("children", []))
    return any(walk(n) for n in m.get("outliner", []))


def num(v):
    try:
        return float(str(v).strip() or 0)
    except ValueError:
        return 0.0


def write_bone(els, bone, model_id, assets_dir, tex_refs, tex_sizes):
    pivot = bone["origin"]
    ext = 0.0
    for e in els:
        inf = float(e.get("inflate", 0) or 0)
        for key in ("from", "to"):
            for i in range(3):
                ext = max(ext, abs(e[key][i] - pivot[i]) + abs(inf))
        o = e.get("origin", pivot)
        for i in range(3):
            ext = max(ext, abs(o[i] - pivot[i]))
    s = 1.0 if ext <= LIMIT else LIMIT / ext
    jel = []
    used_tex = set()
    for e in els:
        inf = float(e.get("inflate", 0) or 0)
        fr = [min(e["from"][i], e["to"][i]) - inf for i in range(3)]
        to = [max(e["from"][i], e["to"][i]) + inf for i in range(3)]
        el = {"from": [round((fr[i] - pivot[i]) * s + 8, 4) for i in range(3)], "to": [round((to[i] - pivot[i]) * s + 8, 4) for i in range(3)]}
        r = e.get("rotation", [0, 0, 0])
        if any(abs(v) > 1e-6 for v in r):
            o = e.get("origin", pivot)
            el["rotation"] = {"origin": [round((o[i] - pivot[i]) * s + 8, 4) for i in range(3)], "x": r[0], "y": r[1], "z": r[2]}
        faces = {}
        for fname, f in e.get("faces", {}).items():
            t = f.get("texture")
            if t is None or t not in tex_refs:
                continue
            uv = f.get("uv")
            if not uv:
                continue
            tw, th = tex_sizes[t]
            idx = list(tex_refs.keys()).index(t) if not isinstance(t, int) else t
            key = str(t if isinstance(t, int) else idx)
            used_tex.add(key)
            face = {"uv": [round(uv[0] * 16 / tw, 4), round(uv[1] * 16 / th, 4), round(uv[2] * 16 / tw, 4), round(uv[3] * 16 / th, 4)], "texture": "#" + key}
            if f.get("rotation"):
                face["rotation"] = int(f["rotation"])
            faces[fname] = face
        if faces:
            el["faces"] = faces
            jel.append(el)
    texmap = {}
    for k in used_tex:
        ref = tex_refs[int(k)] if int(k) in tex_refs else None
        if ref:
            texmap[k] = ref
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
