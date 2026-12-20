import json
import math
import os
import sys

from PIL import Image, ImageDraw, ImageFilter

CELL = 22


class McFont:
    def __init__(self, root):
        d = json.load(open(os.path.join(root, "assets/minecraft/font/include/default.json")))
        self.glyphs = {}
        for p in d["providers"]:
            img = Image.open(os.path.join(root, "assets/minecraft/textures", p["file"].split(":")[1])).convert("RGBA")
            rows = p["chars"]
            cols = len(rows[0])
            cw = img.width // cols
            ch = img.height // len(rows)
            h = p.get("height", 8)
            asc = p.get("ascent", 7)
            for r, row in enumerate(rows):
                for c, char in enumerate(row):
                    if char in self.glyphs or char == "\x00":
                        continue
                    cell = img.crop((c * cw, r * ch, (c + 1) * cw, (r + 1) * ch))
                    last = -1
                    for x in range(cw - 1, -1, -1):
                        if any(cell.getpixel((x, y))[3] > 0 for y in range(ch)):
                            last = x
                            break
                    if last < 0:
                        continue
                    scale = h / ch
                    if scale != 1:
                        cell = cell.resize((max(1, int(cw * scale)), h), Image.NEAREST)
                    adv = int(0.5 + (last + 1) * scale) + 1
                    self.glyphs[char] = (cell, adv, 7 - asc)

    def width(self, text, scale=1, bold=False):
        w = 0
        for ch in text:
            if ch == " ":
                w += 4
            elif ch in self.glyphs:
                w += self.glyphs[ch][1] + (1 if bold else 0)
        return w * scale

    def draw(self, img, x, y, text, color, scale=1, shadow=True, bold=False):
        def put(ox, oy, col):
            cx = ox
            for ch in text:
                if ch == " ":
                    cx += 4 * scale
                    continue
                g = self.glyphs.get(ch)
                if not g:
                    continue
                cell, adv, dy = g
                mask = cell.split()[3]
                if scale != 1:
                    mask = mask.resize((cell.width * scale, cell.height * scale), Image.NEAREST)
                solid = Image.new("RGBA", mask.size, col + (255,))
                img.paste(solid, (int(cx), int(oy + dy * scale)), mask)
                if bold:
                    img.paste(solid, (int(cx + scale), int(oy + dy * scale)), mask)
                cx += (adv + (1 if bold else 0)) * scale
        if shadow:
            put(x + scale, y + scale, tuple(int(c * 0.25) for c in color))
        put(x, y, color)


def hexc(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def mix(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def rrect(img, box, radius, fill, outline=None, width=1):
    ImageDraw.Draw(img).rounded_rectangle(box, radius=radius, fill=fill, outline=outline, width=width)


def gradient_card(w, h, top, bottom, radius=7, rays=True):
    top, bottom = hexc(top), hexc(bottom)
    img = Image.new("RGBA", (w, h))
    px = img.load()
    cx, cy = w / 2, h * 0.38
    for y in range(h):
        for x in range(w):
            c = mix(top, bottom, y / max(1, h - 1))
            if rays:
                ang = math.atan2(y - cy, x - cx)
                ray = 0.5 + 0.5 * math.cos(ang * 14)
                d = math.hypot(x - cx, (y - cy) * 1.2) / (max(w, h) * 0.7)
                g = max(0.0, 1.0 - d)
                k = 0.16 * ray * g + 0.25 * g * g
                c = tuple(min(255, int(v + (255 - v) * k)) for v in c)
            px[x, y] = c + (255,)
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, w - 1, h - 1], radius=radius, fill=255)
    out = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    out.paste(img, (0, 0), mask)
    d = ImageDraw.Draw(out)
    d.rounded_rectangle([0, 0, w - 1, h - 1], radius=radius, outline=mix(bottom, (0, 0, 0), 0.4) + (255,), width=1)
    d.rounded_rectangle([1, 1, w - 2, h - 2], radius=radius - 1, outline=mix(top, (255, 255, 255), 0.5) + (150,), width=1)
    return out


def icon(vanilla, tex, size):
    return Image.open(os.path.join(vanilla, "assets/minecraft/textures", tex + ".png")).convert("RGBA").resize((size, size), Image.NEAREST)


def with_shadow(base, im, x, y):
    sh = Image.new("RGBA", (im.width + 8, im.height + 8), (0, 0, 0, 0))
    m = Image.new("RGBA", im.size, (0, 0, 0, 120))
    m.putalpha(im.split()[3].point(lambda a: int(a * 0.5)))
    sh.paste(m, (4, 6), m)
    sh = sh.filter(ImageFilter.GaussianBlur(2))
    base.alpha_composite(sh, (x - 4, y - 4))
    base.alpha_composite(im, (x, y))


def cells(c, r, w=1, h=1):
    return [c * CELL, r * CELL, (c + w) * CELL - 1, (r + h) * CELL - 1]


def build_page(spec, vanilla, font):
    cols, rows = spec["cols"], spec["rows"]
    W, H = cols * CELL, rows * CELL
    img = Image.new("RGBA", (W, H), (0, 0, 0, 255))
    bg_top, bg_bottom = hexc("#2A2E3A"), hexc("#181B23")
    px = img.load()
    for y in range(H):
        c = mix(bg_top, bg_bottom, y / (H - 1))
        for x in range(W):
            px[x, y] = c + (255,)
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, W - 1, H - 1], outline=(62, 68, 84, 255), width=2)
    d.rectangle([2, 2, W - 3, H - 3], outline=(14, 16, 22, 255), width=1)
    side = spec["sidebar"]
    sx0, sy0, sw, sh = cells(*side["cells"])[0], cells(*side["cells"])[1], side["cells"][2] * CELL, side["cells"][3] * CELL
    rrect(img, [sx0 + 3, sy0 + 2, sx0 + sw - 4, sy0 + sh - 3], 6, (20, 23, 30, 255), (52, 58, 72, 255))
    for i, item in enumerate(side["items"]):
        c, r = item["cell"]
        x0, y0 = c * CELL, r * CELL
        if item.get("selected"):
            rrect(img, [x0 + 5, y0 + 1, x0 + side["cells"][2] * CELL - 6, y0 + CELL - 2], 5, (70, 78, 98, 255), (120, 130, 155, 255))
        ic = icon(vanilla, item["icon"], 16)
        img.alpha_composite(ic, (x0 + 8, y0 + 3))
        font.draw(img, x0 + 28, y0 + 7, item["label"], hexc(item.get("color", "#FFFFFF")))
    hdr = spec["header"]
    font.draw(img, hdr["x"], hdr["y"], hdr["title"], (255, 255, 255), scale=2, bold=False)
    for btn in spec.get("icons", []):
        c, r = btn["cell"]
        x0, y0 = c * CELL, r * CELL
        rrect(img, [x0 + 1, y0 + 1, x0 + CELL - 2, y0 + CELL - 2], 5, (44, 49, 62, 255), (88, 96, 116, 255))
        font.draw(img, x0 + (CELL - font.width(btn["glyph"])) // 2 + 1, y0 + 7, btn["glyph"], hexc(btn.get("color", "#FFFFFF")))
    for p in spec.get("panels", []):
        x0, y0, x1, y1 = cells(*p["cells"])
        rrect(img, [x0 + 3, y0 + 2, x1 - 3, y1 - 2], 6, (20, 23, 30, 255), (52, 58, 72, 255))
    for card in spec.get("cards", []):
        x0, y0, x1, y1 = cells(*card["cells"])
        w, h = x1 - x0 - 5, y1 - y0 - 4
        cimg = gradient_card(w, h, card["top"], card["bottom"])
        img.alpha_composite(cimg, (x0 + 3, y0 + 2))
        ic = icon(vanilla, card["icon"], card.get("icon_size", 32))
        with_shadow(img, ic, x0 + 3 + (w - ic.width) // 2, y0 + 2 + card.get("icon_y", 10))
        if card.get("pill_line") is not None or card.get("pill_row") is not None:
            pw, ph = w - 10, 16
            px0 = x0 + 3 + 5
            py0 = card["pill_line"] * 9 - 4 if card.get("pill_line") is not None else card["pill_row"] * CELL + 3
            pill = gradient_card(pw, ph, card.get("pill_top", "#86E35F"), card.get("pill_bottom", "#2F9E2C"), radius=5, rays=False)
            img.alpha_composite(pill, (px0, py0))
    for pl in spec.get("pills", []):
        x0, y0, x1, y1 = cells(*pl["cells"])
        pw, ph = x1 - x0 - 9, 16
        pill = gradient_card(pw, ph, pl.get("top", "#86E35F"), pl.get("bottom", "#2F9E2C"), radius=5, rays=False)
        img.alpha_composite(pill, (x0 + 5, pl["line"] * 9 - 4))
    return img


TW, TH = 22, 9


def main(vanilla, pack, out_cfg):
    font = McFont(vanilla)
    spec = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "pages.json"), encoding="utf-8"))
    tex_dir = os.path.join(pack, "assets/shadersfy/textures/font/dwb")
    os.makedirs(tex_dir, exist_ok=True)
    providers = []
    code = 0xF000
    pages = {}
    for pid, page in spec["pages"].items():
        art = build_page(page, vanilla, font)
        cols = art.width // TW
        lines = (art.height + TH - 1) // TH
        img = Image.new("RGBA", (cols * TW, lines * TH), (0, 0, 0, 0))
        img.alpha_composite(art, (0, 0))
        for L in range(lines):
            for c in range(cols):
                x = c * TW + TW - 1
                col = [img.getpixel((x, L * TH + y))[3] for y in range(TH)]
                if max(col) == 0:
                    img.putpixel((x, L * TH), (0, 0, 0, 1))
        img.save(os.path.join(tex_dir, pid + ".png"))
        rows = []
        for L in range(lines):
            row = ""
            for c in range(cols):
                row += chr(code)
                code += 1
            rows.append(row)
        providers.append({"type": "bitmap", "file": "shadersfy:font/dwb/%s.png" % pid, "ascent": 7, "height": TH, "chars": rows})
        pages[pid] = {"cols": cols, "lines": lines, "first": "%04X" % ord(rows[0][0])}
    providers.append({"type": "space", "advances": {"\uf8ff": -1}})
    os.makedirs(os.path.join(pack, "assets/shadersfy/font"), exist_ok=True)
    with open(os.path.join(pack, "assets/shadersfy/font/dwb.json"), "w", encoding="utf-8") as fh:
        json.dump({"providers": providers}, fh, ensure_ascii=True)
    sprites = os.path.join(pack, "assets/minecraft/textures/gui/sprites/dialog")
    os.makedirs(sprites, exist_ok=True)
    for n in ("warning_button", "warning_button_disabled", "warning_button_highlighted"):
        Image.new("RGBA", (20, 20), (0, 0, 0, 0)).save(os.path.join(sprites, n + ".png"))
    json.dump(pages, open(out_cfg, "w"), indent=1)
    print(pages)


if __name__ == "__main__":
    main(*sys.argv[1:4])
