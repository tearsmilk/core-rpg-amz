import json
import math
import os
import sys

from PIL import Image, ImageDraw, ImageFilter

ICONS = {
    "pickaxe": "item/diamond_pickaxe", "star": "item/nether_star", "eye": "item/ender_eye", "xp": "item/experience_bottle",
    "tag": "item/name_tag", "dirt": "block/dirt", "sand": "block/sand", "stone": "block/stone", "sulfur": "block/sulfur",
    "copper": "block/copper_block", "ore": "block/diamond_ore", "hard": "block/crying_obsidian", "pearl": "item/ender_pearl",
    "sword": "item/netherite_sword", "bundle": "item/bundle", "charka": "block/enchanting_table_top", "shard": "item/amethyst_shard",
    "book": "item/writable_book", "lapis": "item/lapis_lazuli", "emerald": "item/emerald", "diamond": "item/diamond",
    "totem": "item/totem_of_undying", "compass": "item/compass_00", "gold": "item/gold_ingot", "paper": "item/paper",
    "barrier": "item/barrier", "arrow": "item/arrow", "clock": "item/clock_00", "chest": "item/chest_minecart", "tome": "item/book",
}

TILES = {
    "mines": ("item/diamond_pickaxe", "#5FB4FF", "#2A57D0"),
    "donate": ("item/nether_star", "#FFC15E", "#F06A00"),
    "services": ("item/ender_eye", "#D07CFF", "#6A27E0"),
    "progress": ("item/experience_bottle", "#6FF0B0", "#13905E"),
    "buka": ("item/lapis_lazuli", "#B9C3FF", "#5B5FE8"),
    "vip": ("item/emerald", "#9CF0B6", "#20984F"),
    "horu": ("item/diamond", "#8FF0FF", "#1688C4"),
    "block": ("item/totem_of_undying", "#FFE17A", "#DB7E00"),
}

W, H = 90, 56

SKINS = {
    "green": ("#7BE35A", "#2E9E2A"),
    "blue": ("#6FB8FF", "#2D62D6"),
    "orange": ("#FFC15E", "#E86A00"),
    "purple": ("#C98BFF", "#6A2FD8"),
    "gold": ("#FFE27A", "#D98A00"),
    "red": ("#FF7A7A", "#C8262E"),
    "cyan": ("#8FF0FF", "#1A8FC4"),
    "gray": ("#9AA3AF", "#4B5563"),
    "dark": ("#3A3F4B", "#1E2128"),
}
SKIN_WIDTHS = [60, 90, 120, 184, 278]


def hexc(h):
    h = h.lstrip("#")
    return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))


def mix(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def tile(tex, top, bottom, out):
    top, bottom = hexc(top), hexc(bottom)
    img = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = img.load()
    cx, cy = W / 2, H * 0.45
    for y in range(H):
        for x in range(W):
            t = y / (H - 1)
            c = mix(top, bottom, t)
            ang = math.atan2(y - cy, x - cx)
            ray = 0.5 + 0.5 * math.cos(ang * 12)
            d = math.hypot(x - cx, (y - cy) * 1.4) / (W * 0.6)
            glow = max(0.0, 1.0 - d)
            k = 0.10 * ray * glow + 0.22 * glow * glow
            c = tuple(min(255, int(v + (255 - v) * k)) for v in c)
            px[x, y] = c + (255,)
    mask = Image.new("L", (W, H), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, W - 1, H - 1], radius=7, fill=255)
    img.putalpha(mask)
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, W - 1, H - 1], radius=7, outline=mix(bottom, (0, 0, 0), 0.35) + (255,), width=1)
    d.rounded_rectangle([1, 1, W - 2, H - 2], radius=6, outline=mix(top, (255, 255, 255), 0.45) + (170,), width=1)
    icon = Image.open(tex).convert("RGBA").resize((32, 32), Image.NEAREST)
    shadow = Image.new("RGBA", (40, 40), (0, 0, 0, 0))
    sm = Image.new("RGBA", (32, 32), (0, 0, 0, 110))
    sm.putalpha(icon.split()[3].point(lambda a: int(a * 0.45)))
    shadow.paste(sm, (4, 6), sm)
    shadow = shadow.filter(ImageFilter.GaussianBlur(2))
    ox, oy = (W - 32) // 2, 8
    img.alpha_composite(shadow, (ox - 4, oy - 2))
    img.alpha_composite(icon, (ox, oy))
    gloss = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(gloss).rounded_rectangle([3, 2, W - 4, H // 3], radius=5, fill=(255, 255, 255, 26))
    gloss.putalpha(Image.composite(gloss.split()[3], Image.new("L", (W, H), 0), mask))
    img.alpha_composite(gloss)
    img.save(out)


def skin(top, bottom, width, out):
    top, bottom = hexc(top), hexc(bottom)
    w, h = width - 2, 20
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    for y in range(h):
        t = y / (h - 1)
        c = mix(top, bottom, t)
        for x in range(w):
            px[x, y] = c + (255,)
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, w - 1, h - 1], radius=4, fill=255)
    img.putalpha(mask)
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([0, 0, w - 1, h - 1], radius=4, outline=mix(bottom, (0, 0, 0), 0.45) + (255,), width=1)
    d.line([3, 1, w - 4, 1], fill=mix(top, (255, 255, 255), 0.55) + (200,))
    d.line([3, h - 3, w - 4, h - 3], fill=mix(bottom, (0, 0, 0), 0.25) + (200,))
    gloss = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(gloss).rounded_rectangle([2, 2, w - 3, h // 2 - 1], radius=3, fill=(255, 255, 255, 34))
    img.alpha_composite(gloss)
    img.save(out)


def main(vanilla, pack):
    font_dir = os.path.join(pack, "assets/shadersfy/textures/font/dw")
    os.makedirs(font_dir, exist_ok=True)
    providers = []
    glyphs = {}
    code = 0xE800
    for name, tex in ICONS.items():
        ch = chr(code)
        code += 1
        providers.append({"type": "bitmap", "file": "minecraft:%s.png" % tex, "ascent": 8, "height": 9, "chars": [ch]})
        glyphs["icon_" + name] = ch
    code = 0xE880
    for name, (tex, top, bottom) in TILES.items():
        ch = chr(code)
        code += 1
        tile(os.path.join(vanilla, "assets/minecraft/textures", tex + ".png"), top, bottom, os.path.join(font_dir, "tile_%s.png" % name))
        providers.append({"type": "bitmap", "file": "shadersfy:font/dw/tile_%s.png" % name, "ascent": 7, "height": H, "chars": [ch]})
        glyphs["tile_" + name] = ch
    code = 0xE900
    for name, (top, bottom) in SKINS.items():
        for width in SKIN_WIDTHS:
            ch = chr(code)
            code += 1
            skin(top, bottom, width, os.path.join(font_dir, "skin_%s_%d.png" % (name, width)))
            providers.append({"type": "bitmap", "file": "shadersfy:font/dw/skin_%s_%d.png" % (name, width), "ascent": 13, "height": 20, "chars": [ch]})
            glyphs["skin_%s_%d" % (name, width)] = ch
    adv = {"\ue8f1": 1}
    code = 0xE8A0
    for k in range(10):
        v = 1 << k
        adv[chr(code)] = v
        glyphs["sp+%d" % v] = chr(code)
        code += 1
        adv[chr(code)] = -v
        glyphs["sp-%d" % v] = chr(code)
        code += 1
    providers.append({"type": "space", "advances": adv})
    glyphs["gap"] = "\ue8f1"
    os.makedirs(os.path.join(pack, "assets/shadersfy/font"), exist_ok=True)
    with open(os.path.join(pack, "assets/shadersfy/font/dw.json"), "w", encoding="utf-8") as fh:
        json.dump({"providers": providers}, fh, ensure_ascii=True, indent=1)
    for k, v in glyphs.items():
        print('  %s: "\\u%04X"' % (k, ord(v)))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
