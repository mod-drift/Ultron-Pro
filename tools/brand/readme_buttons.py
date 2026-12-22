#!/usr/bin/env python3
# SPDX-License-Identifier: Apache-2.0
# Copyright (c) 2026 ULTRON-PRO authors
"""Generate buttons in README for each language to highlight / dark theme SVG, in docs/media/readme/:

  download.<Languages>.<light|dark>.svg    Top "Down with Andre" big button(Main button,Solid)
  star.<Languages>.<light|dark>.svg        Download button by Star button(Subbutton,♪ And the side)
  star-card.<Languages>.<light|dark>.svg   Star History Up there, "Nod." Star"The card."

light for GitHub bright theme, dark for dark theme. Colours are taken from the logo (BACKGROUND5KMARK)
Download with Andre Green, Star with gold. Use this in README:
  <picture><source media="(prefers-color-scheme: dark)" srcset="….dark.svg" /><img src="….light.svg" /></picture>
GitHub does not have a link to star, and both the Star button and the card are linked to the warehouse's front page, and the text also indicates that it goes to the top of the page.
The language sections in the file name allow ReadmeTranslationsTest to use the same button as a map for each language.
Only the following tables will be changed to add language or rewrite: python3 1KT
"""

from __future__ import annotations

import math
import unicodedata
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
OUT = ROOT / "docs" / "media" / "readme"

INK = "#131317"
CREAM = "#F6F4EF"
ANDROID_GREEN = "#3DDC84"
GOLD_TOP, GOLD_BOTTOM = "#FFD46B", "#F2A626"

FONT = ("-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Hiragino Sans GB','Microsoft YaHei',"
        "'Noto Sans CJK SC','Noto Sans',Tahoma,Helvetica,Arial,sans-serif")

RTL = {"ar", "fa", "ug"}

# Download button: Language -> (small words on top, big words); unity behind big words with a weak APK
DOWNLOAD = {
    "en": ("DOWNLOAD FOR", "Android"),
    "zh-CN": ("Free download", "Android"),
    "zh-Hant": ("Free Download", "Android Version"),
    "ja": ("It's an unsub", "Android Version"),
    "ko": ("무료 다운로드", "Android용"),
    "es": ("DESCARGAR PARA", "Android"),
    "pt": ("BAIXAR PARA", "Android"),
    "tr": ("ÜCRETSİZ İNDİR", "Android"),
    "vi": ("TẢI VỀ CHO", "Android"),
    "ru": ("СКАЧАТЬ ДЛЯ", "Android"),
    "id": ("UNDUH UNTUK", "Android"),
    "ar": ("تنزيل مجاني", "Android"),
    "fa": ("دانلود رایگان", "Android"),
    "ug": ("ھەقسىز چۈشۈرۈش", "Android"),
    "ug-Latn": ("HEQSIZ CHÜSHÜRÜSH", "Android"),
}

# Small words on the Star button; big word harmonization is Star (this is the word on the GitHub button)
STAR = {
    "en": "ENJOY IT?",
    "zh-CN": "It worked",
    "zh-Hant": "It works",
    "ja": "I'm in",
    "ko": "마음에 들면",
    "es": "¿TE GUSTA?",
    "pt": "GOSTOU?",
    "tr": "BEĞENDİN Mİ?",
    "vi": "THẤY HAY?",
    "ru": "НРАВИТСЯ?",
    "id": "SUKA?",
    "ar": "أعجبك؟",
    "fa": "خوشت آمد؟",
    "ug": "ياقتىمۇ؟",
    "ug-Latn": "YAQTIMU?",
}

# Star card: Language -> (title, description)
CARD = {
    "en": ("If ULTRON-PRO saves you time, give it a star",
           "Tap ★ Star at the top of the repo page so more people can find it"),
    "zh-CN": ("If ULTRON-PRO saves you time, order Star", "Point to the top of the warehouse. Star. Let more people find it"),
    "zh-Hant": ("If ULTRON-PRO saves you time, order a Star", "Point to store the top of the library page. Star, let more people find it"),
    "ja": ("ULTRON-PRO Battle Station, Star Campaign", "It's the top of the table"),
    "ko": ("ULTRON-PRO가 시간을 아껴 줬다면 Star를 눌러 주세요", "저장소 페이지 위쪽의 ★ Star를 누르면 더 많은 사람이 찾을 수 있어요"),
    "es": ("Si ULTRON-PRO te ahorra tiempo, dale una estrella",
           "Pulsa ★ Star arriba en la página del repositorio para que más gente lo encuentre"),
    "pt": ("Se o ULTRON-PRO economiza seu tempo, dê uma estrela",
           "Toque em ★ Star no topo da página do repositório para mais gente encontrá-lo"),
    "tr": ("ULTRON-PRO sana zaman kazandırıyorsa bir yıldız ver", "Depo sayfasının üstündeki ★ Star'a dokun, daha çok kişi bulsun"),
    "vi": ("Nếu ULTRON-PRO giúp bạn tiết kiệm thời gian, hãy cho một sao",
           "Bấm ★ Star ở đầu trang kho mã để nhiều người biết đến hơn"),
    "ru": ("Если ULTRON-PRO экономит вам время, поставьте звезду",
           "Нажмите ★ Star вверху страницы репозитория — так его найдёт больше людей"),
    "id": ("Jika ULTRON-PRO menghemat waktu Anda, beri bintang",
           "Ketuk ★ Star di bagian atas halaman repositori agar lebih banyak orang menemukannya"),
    "ar": ("إن وفّر عليك ULTRON-PRO وقتًا، فامنحه نجمة", "اضغط ★ Star أعلى صفحة المستودع ليكتشفه مزيد من الناس"),
    "fa": ("اگر ULTRON-PRO به کارتان آمد، به آن ستاره بدهید",
           "روی ★ Star بالای صفحهٔ مخزن بزنید تا افراد بیشتری پیدایش کنند"),
    "ug": ("مۇكا ۋاقتىڭىزنى تېجىگەن بولسا، بىر Star بېرىڭ",
           "ئامبار بېتىنىڭ ئۈستىدىكى ★ Star نى چېكىڭ، تېخىمۇ كۆپ كىشى ئۇنى تاپالىسۇن"),
    "ug-Latn": ("Muka waqtingizni tëjigen bolsa, bir Star bëring",
                "Ambar bëtining üstidiki ★ Star ni chëking, tëximu köp kishi uni tapalisun"),
}


def esc(text: str) -> str:
    return text.replace("&", "&amp;").replace("<", "&lt;").replace("'", "&#39;")


def text_width(text: str, size: float, bold: bool = False, spacing: float = 0) -> float:
    """A rough estimate of text width (no font size): Full agglomeration 1em, upper case 0.68em, the rest 0.55em, broader in bold."""
    em = 0.0
    for ch in text:
        if unicodedata.east_asian_width(ch) in ("W", "F"):
            em += 1.0
        elif ch == " ":
            em += 0.28
        elif ch.isupper():
            em += 0.68
        else:
            em += 0.55
    return em * size * (1.06 if bold else 1) + spacing * len(text)


def spacing_for(lang: str) -> float:
    """The word spacing of small words: Latin, Cyril's capital; China, Japan, and Korea; Arab, Persian, meeting to unlink and not pull."""
    return 0 if lang in RTL else 1 if lang in ("zh-CN", "zh-Hant", "ja", "ko") else 1.6


def bidi(lang: str) -> str:
    """Arabic, Persian, right to left row, left edge of text still on given x."""
    return ' direction="rtl" text-anchor="end"' if lang in RTL else ""


def star_path(cx: float, cy: float, outer: float, inner: float | None = None) -> str:
    inner = inner or outer * 0.48
    points = []
    for i in range(10):
        a = -math.pi / 2 + i * math.pi / 5
        r = outer if i % 2 == 0 else inner
        points.append(f"{cx + r * math.cos(a):.2f},{cy + r * math.sin(a):.2f}")
    return "M" + " L".join(points) + " Z"


def gold_star(cx: float, cy: float, outer: float, round_by: float) -> str:
    """The gold is slowly turning into a pentagon star, and the same-colored side grinds the horn round."""
    return (f'<path d="{star_path(cx, cy, outer)}" fill="url(#gold)" stroke="url(#gold)" '
            f'stroke-width="{round_by}" stroke-linejoin="round"/>')


GOLD_DEFS = (f'<linearGradient id="gold" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{GOLD_TOP}"/>'
             f'<stop offset="1" stop-color="{GOLD_BOTTOM}"/></linearGradient>')


def arrow_out(cx: float, cy: float, color: str, s: float = 5) -> str:
    """↗: Go to top of page Star."""
    return (f'<path fill="none" stroke="{color}" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round" '
            f'd="M{cx - s},{cy + s} L{cx + s},{cy - s} M{cx - s + 3},{cy - s} H{cx + s} V{cy + s - 3}"/>')


def shadow_filter(color: str, opacity: str, dy: str, blur: str) -> str:
    return (f'<filter id="shadow" x="-10%" y="-20%" width="120%" height="160%"><feDropShadow dx="0" dy="{dy}" '
            f'stdDeviation="{blur}" flood-color="{color}" flood-opacity="{opacity}"/></filter>')


# - - Download buttons - -

DOWNLOAD_THEMES = {
    "light": dict(top="#26262C", bottom="#0E0E11", edge="rgba(255,255,255,.14)", sheen=".10",
                  text=CREAM, sub_opacity=".62", chip=ANDROID_GREEN, robot="#0E0E11",
                  arrow_bg="rgba(255,255,255,.08)", arrow=CREAM, shadow=("#000", ".28", "6", "7")),
    "dark": dict(top="#FFFFFF", bottom="#E9E5DC", edge="rgba(255,255,255,.9)", sheen="0",
                 text=INK, sub_opacity=".55", chip=INK, robot=ANDROID_GREEN,
                 arrow_bg="rgba(19,19,23,.07)", arrow=INK, shadow=(ANDROID_GREEN, ".30", "0", "9")),
}


def robot(cx: float, cy: float, color: str, eye: str) -> str:
    """A simple Anjo robot head: half-round head, two antennas, two eyes."""
    r = 15
    return (f'<path fill="{color}" d="M{cx - r},{cy + 6} a{r},{r} 0 0 1 {2 * r},0 z"/>'
            f'<path stroke="{color}" stroke-width="2.4" stroke-linecap="round" '
            f'd="M{cx - 8},{cy - 10} l-4,-6 M{cx + 8},{cy - 10} l4,-6"/>'
            f'<circle cx="{cx - 6}" cy="{cy - 1}" r="2" fill="{eye}"/>'
            f'<circle cx="{cx + 6}" cy="{cy - 1}" r="2" fill="{eye}"/>')


def download_button(lang: str, theme: str) -> str:
    t = DOWNLOAD_THEMES[theme]
    small, big = DOWNLOAD[lang]
    width, height = 400, 120                 # The canvas, leave the shadow behind
    x, y, w, h = 16, 10, 368, 88             # Button Body
    cy = y + h / 2
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img">
  <title>{esc(small)} {esc(big)} APK</title>
  <defs>
    <linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{t['top']}"/><stop offset="1" stop-color="{t['bottom']}"/></linearGradient>
    <linearGradient id="sheen" x1="0" y1="0" x2="1" y2="0"><stop offset="0" stop-color="#fff" stop-opacity="0"/><stop offset=".5" stop-color="#fff" stop-opacity="{t['sheen']}"/><stop offset="1" stop-color="#fff" stop-opacity="0"/></linearGradient>
    {shadow_filter(*t['shadow'])}
  </defs>
  <rect x="{x}" y="{y}" width="{w}" height="{h}" rx="22" fill="url(#bg)" filter="url(#shadow)"/>
  <rect x="{x}" y="{y}" width="{w}" height="{h / 2}" rx="22" fill="url(#sheen)"/>
  <rect x="{x + .5}" y="{y + .5}" width="{w - 1}" height="{h - 1}" rx="21.5" fill="none" stroke="{t['edge']}"/>
  <circle cx="{x + 50}" cy="{cy}" r="28" fill="{t['chip']}"/>
  {robot(x + 50, cy + 3, t['robot'], t['chip'])}
  <text x="{x + 96}" y="{cy - 9}" font-family="{FONT}" font-size="12.5" font-weight="600" letter-spacing="{spacing_for(lang)}" fill="{t['text']}" fill-opacity="{t['sub_opacity']}">{esc(small)}</text>
  <text x="{x + 95}" y="{cy + 22}" font-family="{FONT}" font-size="{32 if big == 'Android' else 30}" font-weight="700" letter-spacing="-.4" fill="{t['text']}">{esc(big)}<tspan dx="10" font-size="15" font-weight="600" fill-opacity=".55" letter-spacing=".8">APK</tspan></text>
  <circle cx="{x + w - 44}" cy="{cy}" r="22" fill="{t['arrow_bg']}"/>
  <path fill="none" stroke="{t['arrow']}" stroke-width="2.6" stroke-linecap="round" stroke-linejoin="round" d="M{x + w - 44},{cy - 10} v17 M{x + w - 51},{cy + 1} l7,7 l7,-7 M{x + w - 53},{cy + 12} h18"/>
</svg>
"""


# - - Star button - - -

STAR_THEMES = {
    "light": dict(fill="#FFFFFF", edge="#D1D9E0", text=INK, sub_opacity=".55", chip="#FFF4D6",
                  arrow=INK, shadow=("#000", ".10", "4", "6")),
    "dark": dict(fill="#151B23", edge="#3D444D", text=CREAM, sub_opacity=".6", chip="rgba(255,212,107,.14)",
                 arrow=CREAM, shadow=("#000", "0", "0", "0")),
}


def star_button(lang: str, theme: str) -> str:
    """As high as the download button; width changes with small word length, and README is scaled by height."""
    t = STAR_THEMES[theme]
    small = STAR[lang]
    sp = spacing_for(lang)
    x, y, h = 8, 10, 88
    w = max(216, round(92 + max(text_width(small, 12.5, True, sp), text_width("Star", 32, True)) + 56))
    width, height = w + 2 * x, 120
    cy = y + h / 2
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img">
  <title>{esc(small)} Star</title>
  <defs>{GOLD_DEFS}{shadow_filter(*t['shadow'])}</defs>
  <rect x="{x + .75}" y="{y + .75}" width="{w - 1.5}" height="{h - 1.5}" rx="21.5" fill="{t['fill']}" stroke="{t['edge']}" stroke-width="1.5" filter="url(#shadow)"/>
  <circle cx="{x + 48}" cy="{cy}" r="28" fill="{t['chip']}"/>
  {gold_star(x + 48, cy + 1.5, 16, 3)}
  <text x="{x + 92}" y="{cy - 9}" font-family="{FONT}" font-size="12.5" font-weight="600" letter-spacing="{sp}" fill="{t['text']}" fill-opacity="{t['sub_opacity']}"{bidi(lang)}>{esc(small)}</text>
  <text x="{x + 91}" y="{cy + 22}" font-family="{FONT}" font-size="32" font-weight="700" letter-spacing="-.4" fill="{t['text']}">Star</text>
  {arrow_out(x + w - 30, cy - 20, t['arrow'])}
</svg>
"""


# - - Star card - -

CARD_THEMES = {
    "light": dict(top="#FFFBF0", bottom="#FBF3DF", edge="#F0E3BF", text=INK, sub="#57534A",
                  pill=INK, pill_text=CREAM, glow=".18"),
    "dark": dict(top="#1A1F27", bottom="#141920", edge="#3A3424", text=CREAM, sub="#B9B4A8",
                 pill=CREAM, pill_text=INK, glow=".22"),
}


def split_two(text: str) -> list[str]:
    """Split the description into two lines of approximately length: there are commas in the middle, and the dots are broken there, otherwise none of the spaces close to the middle are broken from the middle."""
    middle = len(text) / 2
    marks = [i + 1 for i, ch in enumerate(text) if ch in "，、," and abs(i - middle) < len(text) * .3]
    spaces = [i for i, ch in enumerate(text) if ch == " "]
    cut = min(marks or spaces or [round(middle)], key=lambda i: abs(i - middle))
    return [text[:cut].strip(), text[cut:].strip()]


def star_card(lang: str, theme: str) -> str:
    t = CARD_THEMES[theme]
    title, sub = CARD[lang]
    width, height = 760, 144
    x, y, w, h = 10, 10, 740, 124
    cy = y + h / 2
    left = x + 136
    right = x + w - 150 - 18                     # Arab, Persian right here, against the capsule
    room = (w - 136 - 150 - 18) * .9    # Text from right to left of the star to left of the capsule; the width is estimated, 10% left
    title_size = 22.0
    while text_width(title, title_size, True) > room and title_size > 17:
        title_size -= .5
    anchor = f'x="{right}" direction="rtl"' if lang in RTL else f'x="{left}"'
    lines = [sub] if text_width(sub, 14.5) <= room else split_two(sub)
    top = cy - 4 - 10 * (len(lines) - 1)
    rows = "".join(
        f'<text {anchor} y="{top + 27 + i * 20}" font-family="{FONT}" font-size="14.5" fill="{t["sub"]}">{esc(line)}</text>'
        for i, line in enumerate(lines))
    sparkles = "".join(
        f'<path d="{star_path(px, py, s, s * .4)}" fill="{GOLD_TOP}" fill-opacity="{o}"/>'
        for px, py, s, o in [(x + 104, y + 26, 5, .9), (x + 34, y + 96, 4, .6), (x + 112, y + 92, 3, .5)])
    pill_x = x + w - 150
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" viewBox="0 0 {width} {height}" role="img">
  <title>{esc(title)}</title>
  <defs>{GOLD_DEFS}
    <linearGradient id="bg" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="{t['top']}"/><stop offset="1" stop-color="{t['bottom']}"/></linearGradient>
    <radialGradient id="glow" cx=".5" cy=".5" r=".5"><stop offset="0" stop-color="{GOLD_BOTTOM}" stop-opacity="{t['glow']}"/><stop offset="1" stop-color="{GOLD_BOTTOM}" stop-opacity="0"/></radialGradient>
    <clipPath id="clip"><rect x="{x}" y="{y}" width="{w}" height="{h}" rx="24"/></clipPath>
  </defs>
  <rect x="{x}" y="{y}" width="{w}" height="{h}" rx="24" fill="url(#bg)"/>
  <g clip-path="url(#clip)"><circle cx="{x + 72}" cy="{cy}" r="90" fill="url(#glow)"/></g>
  <rect x="{x + .5}" y="{y + .5}" width="{w - 1}" height="{h - 1}" rx="23.5" fill="none" stroke="{t['edge']}"/>
  {gold_star(x + 72, cy + 3, 30, 6)}
  {sparkles}
  <text {anchor} y="{top}" font-family="{FONT}" font-size="{title_size}" font-weight="700" letter-spacing="-.2" fill="{t['text']}">{esc(title)}</text>
  {rows}
  <rect x="{pill_x}" y="{cy - 22}" width="124" height="44" rx="22" fill="{t['pill']}"/>
  <path d="{star_path(pill_x + 28, cy, 9)}" fill="url(#gold)" stroke="url(#gold)" stroke-width="2" stroke-linejoin="round"/>
  <text x="{pill_x + 44}" y="{cy + 6.5}" font-family="{FONT}" font-size="17" font-weight="700" fill="{t['pill_text']}">Star</text>
  {arrow_out(pill_x + 102, cy, t['pill_text'])}
</svg>
"""


def main() -> None:
    kinds = {"download": download_button, "star": star_button, "star-card": star_card}
    for lang in DOWNLOAD:
        for theme in ("light", "dark"):
            for kind, draw in kinds.items():
                path = OUT / f"{kind}.{lang}.{theme}.svg"
                path.write_text(draw(lang, theme), encoding="utf-8")
                print(path.relative_to(ROOT))


if __name__ == "__main__":
    main()
