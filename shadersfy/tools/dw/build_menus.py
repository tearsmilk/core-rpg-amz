import json
import os
import re
import sys

import yaml
from PIL import Image

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import canvas

CELL = 22
TW, TH = 22, 9
COLS, ROWS = 18, 9
MX, MY = 10, 4
LINES = (ROWS * CELL + TH - 1) // TH

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../.."))
PRISON = os.path.join(ROOT, "prisonyfy/src/main/resources")

SIDEBAR = [
    ("menu", "item/compass_00", "Главная"),
    ("mines", "item/diamond_pickaxe", "Шахты"),
    ("donate", "item/nether_star", "Донат"),
    ("services", "item/ender_eye", "Сервисы"),
    ("progress", "item/experience_bottle", "Прогресс"),
    ("factions", "item/iron_sword", "Фракции"),
]

FACTION_ICONS = {"bandits": "item/iron_sword", "mercenaries": "item/crossbow_standby", "traders": "item/gold_ingot",
                 "engineers": "item/redstone", "stalkers": "item/spyglass", "cultists": "item/echo_shard"}


def q(s):
    return '"' + str(s).replace("\\", "\\\\").replace('"', '\\"') + '"'


def grad(name, fallback=("#8FB8DE", "#4E6A85")):
    m = re.search(r"<gradient:(#[0-9A-Fa-f]{6}):(#[0-9A-Fa-f]{6})>", name or "")
    return (m.group(1), m.group(2)) if m else fallback


def lighten(h, t):
    c = canvas.hexc(h)
    return "#%02X%02X%02X" % canvas.mix(c, (255, 255, 255), t)


def darken(h, t):
    c = canvas.hexc(h)
    return "#%02X%02X%02X" % canvas.mix(c, (0, 0, 0), t)


def tip(it):
    out = [l for l in it.get("lore", []) if "Нажми" not in l]
    while out and not out[-1].strip():
        out.pop()
    return out


class Page:
    def __init__(self, pid, title, selected):
        self.pid = pid
        self.spec = {"cols": COLS, "rows": ROWS, "header": {"title": title, "x": 30, "y": 4},
                     "icons": [{"cell": [0, 0], "glyph": "<", "color": "#C9D1E0"}, {"cell": [17, 0], "glyph": "x", "color": "#FF8A8A"}],
                     "sidebar": {"cells": [0, 1, 4, 8], "items": []}, "panels": [], "cards": [], "pills": []}
        self.regions = []
        self.texts = []
        back = "[dialog] menu" if pid != "menu" else "[close]"
        self.regions.append({"cells": [0, 0, 1, 1], "tooltip": ["<gray>Назад</gray>"], "actions": [back]})
        self.regions.append({"cells": [17, 0, 1, 1], "tooltip": ["<gray>Закрыть</gray>"], "actions": ["[close]"]})
        for i, (target, ic, label) in enumerate(SIDEBAR):
            sel = target == selected
            self.spec["sidebar"]["items"].append({"cell": [0, 2 + i], "icon": ic, "label": label, "selected": sel,
                                                  "color": "#FFD66B" if sel else "#FFFFFF"})
            if not sel:
                self.regions.append({"cells": [0, 2 + i, 4, 1], "actions": ["[dialog] " + target]})

    def header_text(self, text):
        self.texts.append({"line": 1, "x": 17 * CELL - 4, "align": "right", "text": text})

    def card(self, c, r, w, h, top, bottom, icon, name=None, name_line=None, sub=None, sub_line=None,
             tooltip=None, actions=None, icon_size=32, icon_y=6, pill_line=None, pill_text=None):
        card = {"cells": [c, r, w, h], "top": top, "bottom": bottom, "icon": icon, "icon_size": icon_size, "icon_y": icon_y}
        if pill_line is not None:
            card["pill_line"] = pill_line
        self.spec["cards"].append(card)
        cx = c * CELL + w * 11
        if name:
            self.texts.append({"line": name_line, "x": cx, "align": "center", "text": name})
        if sub:
            self.texts.append({"line": sub_line, "x": cx, "align": "center", "text": sub})
        if pill_text:
            self.texts.append({"line": pill_line, "x": cx, "align": "center", "text": pill_text})
        if actions:
            self.regions.append({"cells": [c, r, w, h], "tooltip": tooltip or [], "actions": actions})

    def pill(self, c, r, w, line, text, top, bottom, tooltip, actions):
        self.spec["pills"].append({"cells": [c, r, w, 1], "line": line, "top": top, "bottom": bottom})
        self.texts.append({"line": line, "x": c * CELL + w * 11, "align": "center", "text": text})
        self.regions.append({"cells": [c, r, w, 1], "tooltip": tooltip, "actions": actions})

    def panel(self, c, r, w, h):
        self.spec["panels"].append({"cells": [c, r, w, h]})

    def text(self, line, x, text, align=None):
        t = {"line": line, "x": x, "text": text}
        if align:
            t["align"] = align
        self.texts.append(t)


def plain(s):
    return re.sub(r"<[^>]+>", "", s)


def wrap(font, text, width):
    out, cur = [], ""
    for w in plain(text).split():
        t = (cur + " " + w).strip()
        if cur and font.width(t) > width:
            out.append(cur)
            cur = w
        else:
            cur = t
    if cur:
        out.append(cur)
    return out


def build(font):
    menu = yaml.safe_load(open(os.path.join(PRISON, "menus/menu.yml")))["items"]
    don = yaml.safe_load(open(os.path.join(PRISON, "menus/donate.yml")))["items"]
    fac = yaml.safe_load(open(os.path.join(PRISON, "factions.yml")))
    colors = {"bandits": "#E5484D", "mercenaries": "#9AA3AF", "traders": "#FFD447", "engineers": "#7CE84A", "stalkers": "#3FE0D0", "cultists": "#D2A6FF"}
    pages = []

    p = Page("menu", "Меню", "menu")
    p.header_text("<gray>Онлайн:</gray> <white>%online%</white>")
    p.panel(4, 1, 14, 2)
    p.text(3, 100, "<white>%player%</white> <dark_gray>|</dark_gray> %group_display% <dark_gray>|</dark_gray> <gray>осталось <white>%group_expire%</white></gray>")
    p.text(5, 100, "<gray>Деньги:</gray> %money% <dark_gray>|</dark_gray> <gray>Уровень:</gray> <#FFD36E>%level%</#FFD36E> <dark_gray>|</dark_gray> <gray>Вскопано:</gray> <#FFD36E>%blocks%</#FFD36E>")
    big = [("Шахты", "#5FB4FF", "#2A57D0", "item/diamond_pickaxe", "mines", "7 локаций и спавн"),
           ("Донат", "#FFC15E", "#F06A00", "item/nether_star", "donate", "Привилегии сервера"),
           ("Сервисы", "#D07CFF", "#6A27E0", "item/ender_eye", "services", "Сундук, киты, чарка, аукцион"),
           ("Прогресс", "#6FF0B0", "#13905E", "item/experience_bottle", "progress", "Уровни, пропуск, квесты")]
    for i, (n, t, b, ic, target, desc) in enumerate(big):
        p.card(5 + i * 3, 3, 3, 4, t, b, ic, "<white><bold>%s</bold></white>" % n, 15, None, None, ["<gray>%s</gray>" % desc], ["[dialog] " + target], icon_size=32, icon_y=10)
    quick = [("Спавн", menu["spawn"]), ("Арена", menu["arena"]), ("Аукцион", menu["auction"]), ("Фракции", None)]
    for i, (n, it) in enumerate(quick):
        if it is None:
            p.pill(5 + i * 3, 8, 3, 20, "<white>%s</white>" % n, "#9BA6BA", "#4A5468", ["<gray>Фракции сервера</gray>"], ["[dialog] factions"])
        else:
            p.pill(5 + i * 3, 8, 3, 20, "<white>%s</white>" % n, "#9BA6BA", "#4A5468", [it["name"]] + tip(it), it["actions"])
    pages.append(p)

    p = Page("mines", "Шахты", "mines")
    p.header_text("<gray>Уровень:</gray> <#FFD36E>%level%</#FFD36E>")
    mines = [("dirt", "block/dirt", "Земля", "сразу"), ("sand", "block/sand", "Песок", "4 ур."), ("stone", "block/stone", "Камень", "7 ур."),
             ("sulfur", "block/sulfur", "Сера", "10 ур."), ("copper", "block/copper_block", "Медь", "13 ур."), ("ore", "block/diamond_ore", "Руды", "16 ур."),
             ("hard", "block/crying_obsidian", "Прочные", "19 ур."), ("spawn", "item/ender_pearl", "Спавн", "")]
    for i, (k, ic, n, lvl) in enumerate(mines):
        it = menu[k]
        acc = [l for l in it.get("lore", []) if "Доступ" in l]
        if acc:
            m = re.search(r"(\d+)\s*уровня", acc[0])
            lvl = ("с " + m.group(1) + " ур.") if m else ("сразу" if "сразу" in acc[0] else lvl)
        t, b = grad(it["name"])
        r = 1 if i < 4 else 5
        c = 5 + (i % 4) * 3
        line = (r * CELL + 62) // 9
        p.card(c, r, 3, 4, lighten(t, 0.15), darken(b, 0.1), ic, "<white><bold>%s</bold></white>" % n, line,
               "<white>%s</white>" % (lvl or "вход"), line + 1,
               [it["name"]] + tip(it), it["actions"], icon_size=32, icon_y=8)
    pages.append(p)

    p = Page("donate", "Донат", "donate")
    p.header_text("<gray>Группа:</gray> %group_display%")
    tiers = [("buka", "#B9C3FF", "#5B5FE8", "item/lapis_lazuli"), ("vip", "#9CF0B6", "#20984F", "item/emerald"),
             ("horu", "#8FF0FF", "#1688C4", "item/diamond"), ("block", "#FFE17A", "#DB7E00", "item/totem_of_undying")]
    for i, (k, t, b, ic) in enumerate(tiers):
        it = don[k]
        price = [l for l in it.get("lore", []) if "Цена" in l]
        m = re.search(r"(\d+\s*₽)", price[0]) if price else None
        p.card(5 + i * 3, 1, 3, 5, t, b, ic, it["name"], 11, None, None, tip(it), it["actions"], icon_size=40, icon_y=6, pill_line=13,
               pill_text="<white><bold>%s</bold></white>" % (m.group(1) if m else "Купить"))
    p.panel(4, 6, 14, 3)
    p.text(16, 100, "<gray>Привилегии выдаёт администратор после оплаты.</gray>")
    p.text(17, 100, "<gray>Срок: <white>30 дней</white> или <white>навсегда</white>.</gray>")
    p.text(18, 100, "<gray>Твоя группа: %group_display% <dark_gray>|</dark_gray> осталось <white>%group_expire%</white></gray>")
    p.text(19, 100, "<dark_gray>Наведи на карточку: бонусы. Нажми: купить.</dark_gray>")
    pages.append(p)

    for pid, title, items in [("services", "Сервисы", [("enderchest", "item/ender_eye", "Сундук"), ("kits", "item/bundle", "Киты"),
                                                     ("charka", "block/enchanting_table_top", "Чарка"), ("auction", "item/amethyst_shard", "Аукцион")]),
                              ("progress", "Прогресс", [("levels", "item/experience_bottle", "Уровни"), ("battlepass", "item/nether_star", "Пропуск"),
                                                       ("quests", "item/writable_book", "Квесты")])]:
        p = Page(pid, title, pid)
        p.header_text("<gray>Уровень:</gray> <#FFD36E>%level%</#FFD36E>" if pid == "progress" else "<gray>Деньги:</gray> %money%")
        start = 5 if len(items) == 4 else 6
        for i, (k, ic, n) in enumerate(items):
            it = menu[k]
            t, b = grad(it["name"])
            p.card(start + i * 3 + (i if len(items) == 3 else 0), 2, 3, 5, lighten(t, 0.15), darken(b, 0.1), ic, "<white><bold>%s</bold></white>" % n, 13,
                   None, None, [it["name"]] + tip(it), it["actions"], icon_size=40, icon_y=6, pill_line=15, pill_text="<white><bold>Открыть</bold></white>")
        pages.append(p)

    p = Page("factions", "Фракции", "factions")
    p.header_text("<gray>Твоя:</gray> %faction_name%")
    order = sorted(fac["factions"].items(), key=lambda kv: kv[1].get("order", 9))
    for i, (fid, f) in enumerate(order):
        col = colors.get(fid, "#9AA3AF")
        r = 1 if i < 3 else 5
        c = 5 + (i % 3) * 4
        line = (r * CELL + 62) // 9
        p.card(c, r, 4, 4, lighten(col, 0.35), darken(col, 0.35), FACTION_ICONS.get(fid, "item/iron_sword"), "<white><bold>%s</bold></white>" % plain(f["display"]), line,
               "<white>участников: %%faction_count_%s%%</white>" % fid, line + 1,
               [f["display"]] + f.get("description", []) + ["", "<#8FB8DE>Нажми, чтобы посмотреть</#8FB8DE>"], ["[dialog] faction_" + fid], icon_size=32, icon_y=8)
    pages.append(p)

    for fid, f in order:
        col = colors.get(fid, "#9AA3AF")
        p = Page("faction_" + fid, "Фракция", "factions")
        p.regions[0]["actions"] = ["[dialog] factions"]
        p.card(5, 1, 4, 8, lighten(col, 0.35), darken(col, 0.35), FACTION_ICONS.get(fid, "item/iron_sword"), "<white><bold>%s</bold></white>" % plain(f["display"]), 15,
               "<white>участников: %%faction_count_%s%%</white>" % fid, 16, None, None, icon_size=48, icon_y=18)
        p.panel(9, 1, 9, 6)
        p.text(4, 9 * CELL + 10, "<bold>%s</bold>" % f["display"])
        line = 6
        for d in wrap(font, " ".join(f.get("description", [])), 9 * CELL - 22):
            p.text(line, 9 * CELL + 10, "<gray>%s</gray>" % d)
            line += 1
        p.text(line + 1, 9 * CELL + 10, "<gray>Онлайн:</gray> <white>%%faction_online_%s%%</white>" % fid)
        p.text(line + 3, 9 * CELL + 10, "<red>Сменить потом нельзя!</red>")
        p.pill(9, 8, 9, 20, "<white><bold>Вступить</bold></white>", "#86E35F", "#2F9E2C",
               ["<gray>Вступить во фракцию</gray> " + f["display"]], ["[close]", "[player] faction join " + fid])
        pages.append(p)
    return pages


def frame(art):
    W, H = art.width, art.height
    full = Image.new("RGBA", (W + 2 * MX, H + 2 * MY), (20, 23, 30, 255))
    d = canvas.ImageDraw.Draw(full)
    d.rectangle([0, 0, full.width - 1, full.height - 1], outline=(62, 68, 84, 255))
    full.alpha_composite(art, (MX, MY))
    return full


def keep_width(img, w, h):
    for gy in range(img.height // h):
        for gx in range(img.width // w):
            x = gx * w + w - 1
            if max(img.getpixel((x, gy * h + y))[3] for y in range(h)) == 0:
                img.putpixel((x, gy * h), (0, 0, 0, 1))


def sheet(full, boxes, w, h):
    img = Image.new("RGBA", (w * len(boxes[0]), h * len(boxes)), (0, 0, 0, 0))
    for r, row in enumerate(boxes):
        for c, (x, y) in enumerate(row):
            img.alpha_composite(full.crop((x, y, x + w, y + h)), (c * w, r * h))
    keep_width(img, w, h)
    return img


def main(vanilla, pack):
    font = canvas.McFont(vanilla)
    pages = build(font)
    tex_dir = os.path.join(pack, "assets/shadersfy/textures/font/dwb")
    os.makedirs(tex_dir, exist_ok=True)
    for f in os.listdir(tex_dir):
        os.remove(os.path.join(tex_dir, f))
    providers = []
    code = 0xF0000
    yml = ""
    for page in pages:
        art = canvas.build_page(page.spec, vanilla, font)
        cols = art.width // TW
        lines = (art.height + TH - 1) // TH
        body = Image.new("RGBA", (cols * TW, lines * TH), (0, 0, 0, 0))
        body.alpha_composite(art, (0, 0))
        full = frame(body)
        first = code
        side = first + lines * cols
        code = side + 2 * lines
        groups = [(0, 1, TH + MY, 0), (1, lines - 1, TH, MY + TH), (lines - 1, lines, TH + MY, MY + (lines - 1) * TH)]
        for name, (a, b, h, y0) in zip(("top", "mid", "bot"), groups):
            tb = [[(MX + c * TW, y0 + (L - a) * TH) for c in range(cols)] for L in range(a, b)]
            sheet(full, tb, TW, h).save(os.path.join(tex_dir, "%s_%s.png" % (page.pid, name)))
            providers.append({"type": "bitmap", "file": "shadersfy:font/dwb/%s_%s.png" % (page.pid, name), "ascent": 7 + MY if name == "top" else 7, "height": h,
                              "chars": ["".join(chr(first + L * cols + c) for c in range(cols)) for L in range(a, b)]})
            sb = [[(0, y0 + (L - a) * TH), (MX + cols * TW, y0 + (L - a) * TH)] for L in range(a, b)]
            sheet(full, sb, MX, h).save(os.path.join(tex_dir, "%s_side_%s.png" % (page.pid, name)))
            providers.append({"type": "bitmap", "file": "shadersfy:font/dwb/%s_side_%s.png" % (page.pid, name), "ascent": 7 + MY if name == "top" else 7, "height": h,
                              "chars": ["".join(chr(side + 2 * L + k) for k in range(2)) for L in range(a, b)]})
        if os.environ.get("DW_PREVIEW"):
            full.save(os.path.join(os.environ["DW_PREVIEW"], "dwb_%s.png" % page.pid))
        yml += "  %s:\n    title: \" \"\n    canvas:\n      font: \"shadersfy:dwb\"\n      first: \"%X\"\n      side: \"%X\"\n      margin: %d\n      cols: %d\n      lines: %d\n" % (page.pid, first, side, MX, cols, lines)
        yml += "      regions:\n"
        for r in page.regions:
            yml += "        - cells: [%s]\n" % ", ".join(str(v) for v in r["cells"])
            if r.get("tooltip"):
                yml += "          tooltip:\n" + "".join("            - %s\n" % q(t) for t in r["tooltip"])
            yml += "          actions:\n" + "".join("            - %s\n" % q(a) for a in r["actions"])
        yml += "      texts:\n"
        for t in page.texts:
            yml += "        - line: %d\n          x: %d\n" % (t["line"], t["x"])
            if t.get("align"):
                yml += "          align: %s\n" % t["align"]
            yml += "          text: %s\n" % q(t["text"])
        yml += "\n"
    providers.append({"type": "space", "advances": {"\uf8ff": -1, "\uf8fe": -MX}})
    with open(os.path.join(pack, "assets/shadersfy/font/dwb.json"), "w", encoding="utf-8") as fh:
        json.dump({"providers": providers}, fh, ensure_ascii=True)
    path = os.path.join(PRISON, "dialogs.yml")
    s = open(path, encoding="utf-8").read()
    head = s[:s.index("\ndialogs:\n") + len("\ndialogs:\n")]
    head = re.sub(r"  public: \[.*\]", "  public: [%s]" % ", ".join(p.pid for p in pages), head)
    open(path, "w", encoding="utf-8").write(head + yml)
    print("pages", len(pages), "codes", hex(code))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
