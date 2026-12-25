"""Собирает готовый стиль для каждой темы: style.src.json + tokens.json -> dist/<тема>/.
В style.src.json цвет записан как "$forest". Новая тема = новый набор цветов в tokens.json."""
import json, os, random, re
from PIL import Image, ImageDraw
D = os.path.dirname(os.path.abspath(__file__)); p = lambda *a: os.path.join(D, *a)
tokens = json.load(open(p("tokens.json"), encoding="utf-8")); src = open(p("style.src.json"), encoding="utf-8").read()
names = set(re.findall(r'"\$([a-z]+)"', src)) | {"tree"}
SIZE = 512
def dots(seed=7):                            # крапинки леса, без швов на краях
    R = random.Random(seed); out = []
    while len(out) < 480:
        x, y, r = R.uniform(0, SIZE), R.uniform(0, SIZE), R.choice([1.5, 1.5, 2, 2, 2.5, 3, 3.6])
        if all(min(abs(x-a), SIZE-abs(x-a))**2 + min(abs(y-b), SIZE-abs(y-b))**2 > (r+q+3)**2 for a, b, q in out): out.append((x, y, r))
    return out
DOTS = dots()
def trees(color, k):
    s = 4; im = Image.new("RGBA", (SIZE*k*s,)*2, tuple(int(color[i:i+2], 16) for i in (1, 3, 5)) + (0,)); d = ImageDraw.Draw(im)
    for x, y, r in DOTS:
        for ox in (-SIZE, 0, SIZE):
            for oy in (-SIZE, 0, SIZE):
                d.ellipse([(x+ox-r)*k*s, (y+oy-r)*k*s, (x+ox+r)*k*s, (y+oy+r)*k*s], fill=color)
    return im.resize((SIZE*k,)*2, Image.LANCZOS)
for theme, t in tokens.items():
    # Своё имя у каждой темы: слой и картинку с прежним именем MapLibre при смене стиля не перерисовывает.
    t["trees"] = f"trees-{theme}"
    missing = names - set(t); assert not missing, f"{theme}: нет цветов {sorted(missing)}"
    out = p("dist", theme); os.makedirs(out, exist_ok=True)
    style = json.loads(re.sub(r'"\$([a-z]+)"', lambda m: json.dumps(t[m[1]]), src)); style["name"] = "meshmap " + theme
    json.dump(style, open(os.path.join(out, "style.json"), "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    for k, sfx in ((1, ""), (2, "@2x")):
        trees(t["tree"], k).save(os.path.join(out, f"sprite{sfx}.png"), optimize=True)
        json.dump({t["trees"]: {"x": 0, "y": 0, "width": SIZE*k, "height": SIZE*k, "pixelRatio": k}}, open(os.path.join(out, f"sprite{sfx}.json"), "w"))
    print(theme, len(style["layers"]), "слоёв")
json.dump(DOTS, open(p("dist", "trees.json"), "w"))
