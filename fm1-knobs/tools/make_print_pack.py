"""Pack everything needed for printing (run generate.py first).

Usage: python3 tools/make_print_pack.py DEST_DIR
Writes two zips, each with README_print.txt (Russian, UTF-8 with BOM for Windows Notepad) and overview.png:
  KOST_FM1_print_Bambu.zip - the 3MF plates for Bambu Studio / Orca (enough to print everything);
  KOST_FM1_print_STL.zip   - every cap as a numbered STL, plus the fit rings (any slicer).
Together they are ~160 MB, so they are kept apart.
"""
import sys
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(HERE))
from generate import BARREL, NAMES, SIZES  # noqa: E402
from kost_caps.params import CapParams  # noqa: E402

OUT = HERE / "out"


def entries():
    """(number, key, tag, size label, Russian name) for every cap, in the generator's order."""
    rows = []
    for n, key in enumerate(NAMES, start=1):
        for tag, (label, _) in SIZES.get(key, BARREL).items():
            rows.append((n, key, tag, label, NAMES[key][0]))
    return rows


def stl_name(n, key, label):
    mm = label.replace(" мм", "mm").replace(",", ".")
    return f"{n:02d}_{key}_{mm}.stl"


README = """KOST — колпачки на ручки M-Vave FM-1. Набор на печать
=====================================================

Что внутри
----------
Архив KOST_FM1_print_Bambu.zip (этого достаточно для Bambu Studio / Orca):
1_Bambu_3MF/KOST_FM1_all_caps.3mf  — все {count} колпачков на одном столе, подписаны по-русски
                                     («Волны 9,5 мм», «Шишка 20,5 мм»…). Открыть в Bambu Studio / Orca.
1_Bambu_3MF/fit_rings.3mf          — 6 тестовых гильз для подбора посадки.
Архив KOST_FM1_print_STL.zip (для любого другого слайсера):
2_STL/                             — те же колпачки по одному файлу, плюс 00_fit_rings.stl.
overview.png                       — как выглядит каждый вид.

Колпачки
--------
{table}

Порядок печати
--------------
1. Колпачки уже подогнаны под твой A1: отверстие Ø{bore} (тестовое кольцо 6,25 мм село плотно,
   без люфта; колпачок длиннее кольца, поэтому +0,05 мм). Печатай с теми же настройками и тем же
   пластиком, что и тестовые кольца, — тогда посадка будет такой же.
   Если хочешь перестраховаться — сначала один колпачок или гильзу с 2 насечками
   (fit_rings.3mf: Ø 6,20 / 6,30 / 6,40 / 6,50 / 6,60 / 6,70 мм = 1–6 насечек, на всю глубину 8 мм).
2. Потом колпачки. Можно все сразу (стол ~80 × 40 мм) или удалить лишнее со стола.

Настройки (одним цветом, как решили)
-----------------------------------
- Положение: отверстием вниз, как в файлах. Поддержки не нужны.
- Слой 0,08 мм, 2 стенки, заполнение 100 %. Пластик — PLA или PETG, всего ~{grams} г.
- Шов: «Сзади» (Back). Логотип KOST стоит по бокам (вдоль оси X), сзади между двумя надписями свободный
  участок — шов уйдёт туда и не испортит буквы.
- «Шишка»: чтобы она была «в инее», как на фото, включи Fuzzy Skin только на шишке —
  правый клик по объекту → Добавить модификатор → Диапазон высот от 4,5 мм до верха → Fuzzy Skin
  (толщина ~0,2, шаг ~0,3). Поясок с логотипом останется гладким.
- Высокие «Шишки» (20,5 мм) тонкие сверху: если верхушка «плывёт», включи замедление для мелких слоёв
  (Min layer time ~8 с) или напечатай их отдельно.

Размеры
-------
Наружный Ø до 10,44 мм, отверстие Ø{bore} × 8,0 мм, поясок Ø9,6 мм, логотип 3 мм, выпуклый на 0,4 мм.
Высота: обычные колпачки 9,5 и 9,1 мм, «Шишка» 20,5 и 16 мм.
"""


def main(dest_dir):
    dest_dir = Path(dest_dir)
    rows = entries()
    missing = [stl_name(n, k, lab) for n, k, t, lab, _ in rows if not (OUT / f"{k}_{t}.stl").exists()]
    assert not missing, f"run generate.py first: {missing}"
    table = "\n".join(f"{n:2d}. {ru:<10s} {lab:>8s}   2_STL/{stl_name(n, k, lab)}"
                      for n, k, t, lab, ru in rows)
    import trimesh
    grams = sum(trimesh.load(OUT / f"{k}_{t}.stl").volume for _, k, t, _, _ in rows) / 1000 * 1.24
    text = README.format(count=len(rows), table=table, grams=round(grams),
                         bore=f"{CapParams().bore_d:.2f}".replace(".", ",") + " мм")
    root = "KOST_FM1_print"

    def common(z):
        z.writestr(f"{root}/README_print.txt", "\ufeff" + text.replace("\n", "\r\n"))
        z.write(OUT / "renders" / "contact_sheet.png", f"{root}/overview.png", zipfile.ZIP_STORED)

    with zipfile.ZipFile(dest_dir / "KOST_FM1_print_Bambu.zip", "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        common(z)
        # 3MF files are zips already: store them as they are
        z.write(OUT / "plate_caps.3mf", f"{root}/1_Bambu_3MF/KOST_FM1_all_caps.3mf", zipfile.ZIP_STORED)
        z.write(OUT / "fit_rings.3mf", f"{root}/1_Bambu_3MF/fit_rings.3mf", zipfile.ZIP_STORED)
    with zipfile.ZipFile(dest_dir / "KOST_FM1_print_STL.zip", "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
        common(z)
        z.write(OUT / "fit_rings.stl", f"{root}/2_STL/00_fit_rings.stl")
        for n, k, t, lab, _ in rows:
            z.write(OUT / f"{k}_{t}.stl", f"{root}/2_STL/{stl_name(n, k, lab)}")
    print(text)


if __name__ == "__main__":
    main(sys.argv[1])
