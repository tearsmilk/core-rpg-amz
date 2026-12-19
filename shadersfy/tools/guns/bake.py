import hashlib
import json
import math
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import bb2java as base

HAND_GROUPS = {"righthand_pos", "lefthand_pos"}
DROP = {"positioning", "view", "camera", "constraint", "positioning2", "gun_pos", "muzzle_pos", "muzzle_flash", "shell", "scope_pos"}


def num(v):
    try:
        return float(str(v).strip() or 0)
    except ValueError:
        return 0.0


class Channel:
    def __init__(self, keyframes):
        self.k = sorted(keyframes, key=lambda k: k["time"])

    def pre(self, k):
        p = k["data_points"][0]
        return np.array([num(p.get(a, 0)) for a in "xyz"])

    def post(self, k):
        p = k["data_points"][-1]
        return np.array([num(p.get(a, 0)) for a in "xyz"])

    def at(self, t):
        k = self.k
        if t <= k[0]["time"]:
            return self.pre(k[0]) if t < k[0]["time"] else self.post(k[0])
        if t >= k[-1]["time"]:
            return self.post(k[-1])
        i = 0
        while k[i + 1]["time"] <= t:
            i += 1
        a, b = k[i], k[i + 1]
        span = b["time"] - a["time"]
        alpha = 0.0 if span <= 0 else (t - a["time"]) / span
        p1 = self.post(a)
        p2 = self.pre(b)
        if a["interpolation"] == "step":
            return p1
        if a["interpolation"] == "catmullrom" or b["interpolation"] == "catmullrom":
            p0 = self.post(k[i - 1]) if i > 0 else p1
            p3 = self.pre(k[i + 2]) if i + 2 < len(k) else p2
            t1 = alpha
            t2 = t1 * t1
            t3 = t2 * t1
            v0 = (p2 - p0) * 0.5
            v1 = (p3 - p1) * 0.5
            return (2 * p1 - 2 * p2 + v0 + v1) * t3 + (-3 * p1 + 3 * p2 - 2 * v0 - v1) * t2 + v0 * t1 + p1
        return p1 + (p2 - p1) * alpha


def load_anims(model):
    out = {}
    for a in model.get("animations", []):
        bones = {}
        for uid, an in a.get("animators", {}).items():
            chans = {}
            for ch in ("rotation", "position", "scale"):
                ks = [k for k in an.get("keyframes", []) if k["channel"] == ch]
                if ks:
                    chans[ch] = Channel(ks)
            if chans:
                bones[uid] = chans
        out[a["name"]] = (float(a.get("length", 0) or 0), a.get("loop", "once"), bones)
    return out


def local(node, chans, t):
    o = np.array(node.get("origin", [0, 0, 0]), dtype=float)
    r = np.array(node.get("rotation", [0, 0, 0]), dtype=float)
    off = np.zeros(3)
    sc = np.ones(3)
    if chans:
        if "rotation" in chans:
            v = chans["rotation"].at(t)
            r = r + np.array([-v[0], -v[1], v[2]])
        if "position" in chans:
            v = chans["position"].at(t)
            off = np.array([-v[0], v[1], v[2]])
        if "scale" in chans:
            sc = chans["scale"].at(t)
    m = np.eye(4)
    m[:3, :3] = base.rot(r) @ np.diag(sc)
    m[:3, 3] = o + off - m[:3, :3] @ o
    return m


def pose(model, bones, t, with_hands, extra=None):
    elements = {e["uuid"]: e for e in model["elements"]}
    placed = []
    points = {}

    def walk(node, parent_m, skip, hand):
        if isinstance(node, str):
            if not skip and node in elements:
                placed.append((elements[node], parent_m, hand))
            return
        name = node["name"]
        m = parent_m @ local(node, bones.get(node.get("uuid")), t)
        points[name] = (parent_m @ local(node, bones.get(node.get("uuid")), t) @ np.append(np.array(node.get("origin", [0, 0, 0]), dtype=float), 1.0))[:3]
        s = skip or name in DROP or node.get("visibility") is False
        h = hand or name in HAND_GROUPS
        if h and not with_hands:
            s = True
        for child in node.get("children", []):
            walk(child, m, s, h)

    for node in model["outliner"]:
        walk(node, np.eye(4), False, False)
    boxes = []
    for e, gm, hand in placed:
        if e.get("type", "cube") != "cube" or e.get("visibility") is False:
            continue
        inf = float(e.get("inflate", 0) or 0)
        f = np.array(e["from"], dtype=float) - inf
        tt = np.array(e["to"], dtype=float) + inf
        lo = np.minimum(f, tt)
        hi = np.maximum(f, tt)
        m = gm @ base.affine(e.get("origin", [0, 0, 0]), e.get("rotation", [0, 0, 0]))
        lin = m[:3, :3]
        norms = np.linalg.norm(lin, axis=0)
        if norms.min() < 1e-4:
            continue
        r = lin / norms
        c = (lo + hi) / 2
        c2 = (m @ np.append(c, 1.0))[:3]
        if extra is not None:
            c2 = extra[:3, :3] @ c2 + extra[:3, 3]
            r = extra[:3, :3] @ r
        boxes.append(((lo - c) * norms, (hi - c) * norms, c2, r, e["faces"], hand))
    return boxes, points


ARM_FACES = {
    "north": [0, 0, 4, 12], "south": [0, 0, 4, 12],
    "east": [4, 0, 8, 12], "west": [4, 0, 8, 12],
    "up": [8, 0, 12, 4], "down": [12, 0, 16, 4],
}


def to_elements(boxes, center, scale, res_w, res_h):
    out = []
    for lo, hi, c2, r, faces, hand in boxes:
        jc = (c2 - center) * scale + 8.0
        fr = jc + lo * scale
        to = jc + hi * scale
        el = {"from": [round(float(v), 3) for v in fr], "to": [round(float(v), 3) for v in to]}
        ang = base.euler_zyx(r)
        if any(abs(a) > 1e-3 for a in ang):
            el["rotation"] = {"origin": [round(float(v), 3) for v in jc], "x": round(ang[0], 3), "y": round(ang[1], 3), "z": round(ang[2], 3)}
        jf = {}
        if hand:
            for name, uv in ARM_FACES.items():
                jf[name] = {"uv": uv, "texture": "#1"}
        else:
            for name, face in faces.items():
                uv = face.get("uv")
                if uv is None or face.get("texture") is None:
                    continue
                u1, v1, u2, v2 = uv
                if abs(u2 - u1) < 1e-6 and abs(v2 - v1) < 1e-6:
                    continue
                o = {"uv": [round(u1 * 16 / res_w, 4), round(v1 * 16 / res_h, 4), round(u2 * 16 / res_w, 4), round(v2 * 16 / res_h, 4)], "texture": "#0"}
                if face.get("rotation"):
                    o["rotation"] = int(face["rotation"])
                jf[name] = o
        if not jf:
            continue
        el["faces"] = jf
        out.append(el)
    return out


def corners(boxes):
    pts = []
    for lo, hi, c2, r, _, _ in boxes:
        for dx in (lo[0], hi[0]):
            for dy in (lo[1], hi[1]):
                for dz in (lo[2], hi[2]):
                    pts.append(c2 + r @ np.array([dx, dy, dz]))
    return np.array(pts)


def raise_matrix(pivot, f):
    m = np.eye(4)
    r = base.rot([48.0 * f, 14.0 * f, -14.0 * f])
    m[:3, :3] = r
    m[:3, 3] = pivot - r @ pivot + np.array([-2.5 * f, 0.5 * f, 6.0 * f])
    return m


def aim_point(model, rest_boxes, points):
    idle = points.get("idle_view")
    iron = points.get("iron_view")
    if iron is not None and idle is not None and np.linalg.norm(iron - idle) > 1.0:
        return iron - np.array([0.0, 0.0, 3.0])
    muzzle = points.get("muzzle_pos")
    if muzzle is None or idle is None:
        return idle
    pts = corners([b for b in rest_boxes if not b[5]])
    sel = pts[np.abs(pts[:, 0] - muzzle[0]) < 1.2]
    top = sel[:, 1].max() if len(sel) else muzzle[1] + 2.0
    return np.array([muzzle[0], top + 0.6, idle[2] - 7.0])


def main(src, gun, out_dir, plan):
    model = json.load(open(src, encoding="utf-8"))
    res_w = float(model["resolution"]["width"])
    res_h = float(model["resolution"]["height"])
    anims = load_anims(model)
    still = anims.get("static_idle", (0, "loop", {}))[2]
    rest_boxes, rest_points = pose(model, still, 0.0, True)
    pivot = rest_points.get("thirdperson_hand", rest_points.get("idle_view"))
    jobs = []
    for name, fps in plan:
        if name not in anims:
            continue
        length, loop, bones = anims[name]
        n = max(1, int(math.ceil(length * fps - 1e-6)) + (0 if loop == "loop" and length > 0 else 1))
        for i in range(n):
            t = min(length, i / fps)
            extra = raise_matrix(pivot, 1.0) if name == "run" else None
            jobs.append((name, i, bones, t, extra, "hip", fps, length, loop))
            if name in ("static_idle", "static_bolt_caught", "shoot"):
                jobs.append(("aim:" + name, i, bones, t, "nohands", "aim", fps, length, "once" if name == "shoot" else "loop"))
    steps = 5
    for k in range(steps):
        jobs.append(("run_in", k, still, 0.0, raise_matrix(pivot, (k + 1) / steps), "hip", 20, steps / 20, "once"))
    for k in range(4):
        jobs.append(("aim_in", k, still, 0.0, "nohands" if k >= 2 else None, ("lerp", (k + 1) / 4), 20, 4 / 20, "once"))
    frames = []
    for name, i, bones, t, extra, disp, fps, length, loop in jobs:
        hands = not (isinstance(extra, str) and extra == "nohands")
        boxes, _ = pose(model, bones, t, hands, None if isinstance(extra, str) else extra)
        frames.append((name, i, boxes, disp, fps, length, loop))
    allc = np.vstack([corners(b) for _, _, b, *_ in frames] + [corners(rest_boxes)])
    lo = allc.min(axis=0)
    hi = allc.max(axis=0)
    center = (lo + hi) / 2
    extent = (hi - lo).max()
    scale = min(1.0, 46.0 / extent)
    if 1.0 / scale > 4.0:
        scale = 0.25
    sd = float(round(1.0 / scale, 5))
    eye = rest_points.get("idle_view")
    if eye is None:
        eye = rest_points.get("camera")
    tr_hip = np.array(base.place((eye - center) * scale + 8.0, sd, [-0.56, 0.52, 0.72]))
    aim = aim_point(model, rest_boxes, rest_points)
    tr_aim = np.array(base.place((aim - center) * scale + 8.0, sd, [-0.56, 0.52, 0.72]))

    def display(tr):
        t = [round(float(v), 3) for v in tr]
        return {
            "firstperson_righthand": {"rotation": [0, 0, 0], "translation": t, "scale": [sd, sd, sd]},
            "firstperson_lefthand": {"rotation": [0, 0, 0], "translation": [-t[0], t[1], t[2]], "scale": [sd, sd, sd]},
        }

    tex = "csplus:item/gun/" + gun
    arm = "csplus:item/gun/arm"
    fdir = os.path.join(out_dir, "models/item/gun", gun + "_fp")
    os.makedirs(fdir, exist_ok=True)
    for f in os.listdir(fdir):
        os.remove(os.path.join(fdir, f))
    seen = {}
    cases = []
    meta = {}
    total = 0
    for name, i, boxes, disp, fps, length, loop in frames:
        if disp == "hip":
            dd = display(tr_hip)
        elif disp == "aim":
            dd = display(tr_aim)
        else:
            dd = display(tr_hip + (tr_aim - tr_hip) * disp[1])
        els = to_elements(boxes, center, scale, res_w, res_h)
        body = json.dumps({"e": els, "d": dd}, separators=(",", ":"))
        h = hashlib.sha1(body.encode()).hexdigest()
        if h not in seen:
            fname = "f%d" % len(seen)
            data = {"textures": {"0": tex, "1": arm, "particle": tex}, "texture_size": [res_w, res_h], "elements": els, "display": dd}
            txt = json.dumps(data, separators=(",", ":"))
            total += len(txt)
            with open(os.path.join(fdir, fname + ".json"), "w") as fh:
                fh.write(txt)
            seen[h] = "csplus:item/gun/" + gun + "_fp/" + fname
        cases.append({"when": "%s:%d" % (name, i), "model": {"type": "minecraft:model", "model": seen[h]}})
        m = meta.setdefault(name, {"frames": 0, "fps": fps, "length": length, "loop": loop})
        m["frames"] = max(m["frames"], i + 1)
    client_anims = ("draw", "draw_empty", "reload_tactical", "reload_empty")
    for name in client_anims:
        frames_of = [c for c in cases if c["when"].startswith(name + ":") and c["when"][len(name) + 1:].isdigit()]
        if not frames_of:
            continue
        frames_of.sort(key=lambda c: int(c["when"].split(":")[-1]))
        n = len(frames_of)
        entries = [{"threshold": round(1.0 - (i + 0.5) / n, 6), "model": frames_of[i]["model"]} for i in range(n)]
        cases.append({"when": name, "model": {"type": "minecraft:range_dispatch", "property": "minecraft:cooldown", "entries": entries, "fallback": frames_of[-1]["model"]}})
        meta[name]["client"] = True
    idle = next((c["model"] for c in cases if c["when"] == "static_idle:0"), cases[0]["model"])
    item = {
        "model": {
            "type": "minecraft:select",
            "property": "minecraft:display_context",
            "cases": [{"when": ["firstperson_righthand", "firstperson_lefthand"], "model": {
                "type": "minecraft:select", "property": "minecraft:custom_model_data", "index": 0,
                "cases": cases, "fallback": idle}}],
            "fallback": {"type": "minecraft:model", "model": "csplus:item/gun/" + gun},
        },
        "hand_animation_on_swap": False,
        "oversized_in_gui": True,
    }
    with open(os.path.join(out_dir, "items", gun + ".json"), "w") as fh:
        json.dump(item, fh, separators=(",", ":"))
    print(gun, "frames", len(frames), "unique", len(seen), "size MB", round(total / 1e6, 1), "scale", round(scale, 3), "hip", tr_hip, "aim", tr_aim)
    return meta


if __name__ == "__main__":
    src, gun, out_dir, meta_path = sys.argv[1:5]
    plan = [("static_idle", 20), ("static_bolt_caught", 20), ("draw", 20), ("draw_empty", 20), ("shoot", 20),
            ("reload_tactical", 20), ("reload_empty", 20), ("inspect", 15), ("run", 20)]
    meta = main(src, gun, out_dir, plan)
    allm = json.load(open(meta_path)) if os.path.exists(meta_path) else {}
    allm["csplus:" + gun] = meta
    json.dump(allm, open(meta_path, "w"), indent=1)
