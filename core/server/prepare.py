"""Собирает для страницы то, что уже есть в проекте: значки, шрифт, стиль карты и MapLibre.

Запуск: python prepare.py <папка package из maplibre-gl-*.tgz>
Нужен только после изменений в app/design, map/dist или новой версии MapLibre. Результат лежит в web/ и попадает
в программу при сборке.
"""
import json
import re
import shutil
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = Path(__file__).parent
ROOT = HERE.parent.parent
WEB = HERE / "web"
RESOURCES = ROOT / "app/design/src/commonMain/composeResources"
GLYPHS = ROOT / "app/map/src/androidMain/assets/map/glyphs/fira_sans_condensed_regular"
ANDROID = "{http://schemas.android.com/apk/res/android}"

# Значки одного цвета: цвет им даёт текст рядом.
GLYPH_NAMES = """back captain close code done download eye eye_off forward history layers link locate map minus move pause people
play plus refresh rotate search server share status trail trash undo""".split()
# Знаки, у которых цвет несёт смысл.
SIGN_NAMES = """unit_ally unit_ally_old unit_wounded unit_dead marker_infantry marker_vehicle marker_mortar marker_sniper
marker_danger marker_rally marker_medic marker_ammo""".split()


def color(value):
    """#FFRRGGBB из Android в #RRGGBB."""
    return "#" + value.lstrip("#")[-6:]


def shapes(name, own_color):
    root = ET.parse(RESOURCES / f"drawable/ic_{name}.xml").getroot()
    out = []
    for path in root.iter("path"):
        get = lambda key: path.get(ANDROID + key)
        paint = lambda key: (color(get(key)) if own_color else "currentColor") if get(key) else "none"
        line = f'<path d="{get("pathData")}" fill="{paint("fillColor")}" stroke="{paint("strokeColor")}"'
        if get("strokeWidth"):
            line += f' stroke-width="{get("strokeWidth")}"'
        if get("strokeLineCap"):
            line += f' stroke-linecap="{get("strokeLineCap")}" stroke-linejoin="{get("strokeLineJoin") or "miter"}"'
        if get("fillType"):
            line += ' fill-rule="evenodd"'
        out.append(line + "/>")
    return root.get(ANDROID + "viewportWidth"), "".join(out)


def make_icons():
    symbols = []
    for name in GLYPH_NAMES:
        side, body = shapes(name, own_color=False)
        symbols.append(f'<symbol id="{name.replace("_", "-")}" viewBox="0 0 {side} {side}">{body}</symbol>')
    (WEB / "icons.svg").write_text('<svg xmlns="http://www.w3.org/2000/svg">\n' + "\n".join(symbols) + "\n</svg>\n", "utf-8")

    signs = fresh("signs")
    svg = '<svg xmlns="http://www.w3.org/2000/svg" width="{0}" height="{0}" viewBox="0 0 {0} {0}">{1}</svg>\n'
    for name in SIGN_NAMES:
        (signs / f"{name}.svg").write_text(svg.format(*shapes(name, own_color=True)), "utf-8")
    # Боец, про которого неизвестно, куда он идёт: тот же цвет, но без носика.
    still = '<circle cx="16" cy="16" r="8" fill="{0}" stroke="#0B0D0D" stroke-width="6"/><circle cx="16" cy="16" r="8" fill="{0}" stroke="#5BB8F5" stroke-width="2"/>'
    for name, fill in {"unit_ally_still": "#5BB8F5", "unit_ally_old_still": "#0B0D0D"}.items():
        (signs / f"{name}.svg").write_text(svg.format(32, still.format(fill)), "utf-8")


def make_map():
    target = fresh("map")
    for file in (ROOT / "map/dist/night").iterdir():
        if file.name != "style.json":
            shutil.copy(file, target / file.name)
    shutil.copytree(GLYPHS, target / "glyphs/fira_sans_condensed_regular")
    style = json.loads((ROOT / "map/dist/night/style.json").read_text("utf-8"))
    # Всё берём у своей программы: она знает, что сохранено, и работает без интернета.
    style["sprite"] = "/map/sprite"
    style["glyphs"] = "/map/glyphs/{fontstack}/{range}.pbf"
    style["sources"]["osm"]["tiles"] = ["/tiles/osm/{z}/{x}/{y}"]
    style["sources"]["contours"].update(tiles=["/tiles/contours/{z}/{x}/{y}"], minzoom=4, maxzoom=13)
    for layer in style["layers"]:
        if "text-font" in layer.get("layout", {}):
            layer["layout"]["text-font"] = ["fira_sans_condensed_regular"]
    (target / "style.json").write_text(json.dumps(style, ensure_ascii=False, separators=(",", ":")), "utf-8")


def copy_rest(maplibre):
    fonts = fresh("fonts")
    for weight in ("regular", "medium", "semibold"):
        shutil.copy(RESOURCES / f"font/fira_sans_condensed_{weight}.ttf", fonts / f"{weight}.ttf")
    shutil.copy(ROOT / "licenses/FiraSans-OFL.txt", fonts / "LICENSE.txt")

    backgrounds = fresh("backgrounds")
    for name in ("map", "satellite"):
        shutil.copy(ROOT / f"app/map/src/commonMain/composeResources/drawable/background_{name}.webp", backgrounds / f"{name}.webp")

    logo = fresh("logo")
    shutil.copy(ROOT / "design/logo/lockup.svg", logo)
    # Поля вокруг знака нужны телефону, а здесь он стоит в ряду с кнопками.
    mark = (ROOT / "design/logo/mark.svg").read_text("utf-8")
    (logo / "mark.svg").write_text(mark.replace("0 0 108 108", "27.6 29.4 51 51"), "utf-8")
    shutil.copy(HERE / "meshmap.ico", logo / "meshmap.ico")

    vendor = fresh("vendor")
    for name in ("maplibre-gl.mjs", "maplibre-gl-worker.mjs"):
        text = (maplibre / "dist" / name).read_text("utf-8")
        (vendor / name).write_text(re.sub(r"//# sourceMappingURL=.*\s*$", "", text), "utf-8")
    shutil.copy(maplibre / "dist/maplibre-gl.css", vendor)
    for target in (vendor / "LICENSE.txt", ROOT / "licenses/MapLibre-GL-JS.txt"):
        shutil.copy(maplibre / "LICENSE.txt", target)


def fresh(name):
    folder = WEB / name
    shutil.rmtree(folder, ignore_errors=True)
    folder.mkdir(parents=True)
    return folder


make_icons()
make_map()
copy_rest(Path(sys.argv[1]))
