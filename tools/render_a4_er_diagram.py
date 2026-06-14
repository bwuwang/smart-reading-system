from pathlib import Path

from PIL import Image, ImageDraw, ImageFont


OUT_DIR = Path(__file__).resolve().parents[1] / "rendered_er_a4"
OUT_DIR.mkdir(exist_ok=True)

# A4 landscape at 300 DPI: 29.7cm x 21cm.
W, H = 3508, 2480
MARGIN_X = 295  # 2.5 cm at 300 DPI
BG = "#ffffff"
INK = "#1f2937"
LINE = "#334155"
ENTITY_FILL = "#eef4ff"
ENTITY_STROKE = "#345995"
REL_FILL = "#fff7e6"
REL_STROKE = "#b7791f"
ATTR_FILL = "#ffffff"
ATTR_STROKE = "#64748b"


def font(size: int, bold: bool = False):
    candidates = [
        r"C:\Windows\Fonts\msyhbd.ttc" if bold else r"C:\Windows\Fonts\msyh.ttc",
        r"C:\Windows\Fonts\simhei.ttf",
        r"C:\Windows\Fonts\simsun.ttc",
    ]
    for path in candidates:
        try:
            return ImageFont.truetype(path, size=size)
        except OSError:
            continue
    return ImageFont.load_default()


TITLE_FONT = font(58, True)
ENTITY_FONT = font(40, True)
REL_FONT = font(34, True)
ATTR_FONT = font(30)
ATTR_KEY_FONT = font(30, True)
CARD_FONT = font(30, True)
NOTE_FONT = font(24)


img = Image.new("RGB", (W, H), BG)
d = ImageDraw.Draw(img)


def text_size(text, f):
    box = d.textbbox((0, 0), text, font=f)
    return box[2] - box[0], box[3] - box[1]


def centered_text(x, y, text, f, fill=INK, underline=False):
    tw, th = text_size(text, f)
    d.text((x - tw / 2, y - th / 2 - 2), text, font=f, fill=fill)
    if underline:
        d.line((x - tw / 2, y + th / 2 + 5, x + tw / 2, y + th / 2 + 5), fill=fill, width=3)


def line(p1, p2, width=4):
    d.line((p1[0], p1[1], p2[0], p2[1]), fill=LINE, width=width)


def polyline(points, width=4):
    d.line(points, fill=LINE, width=width, joint="curve")


def card_label(x, y, text):
    tw, th = text_size(text, CARD_FONT)
    pad_x, pad_y = 10, 6
    d.rounded_rectangle(
        (x - tw / 2 - pad_x, y - th / 2 - pad_y, x + tw / 2 + pad_x, y + th / 2 + pad_y),
        radius=8,
        fill=BG,
    )
    centered_text(x, y, text, CARD_FONT, fill=INK)


def entity(cx, cy, label, w=180, h=78):
    d.rounded_rectangle(
        (cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2),
        radius=10,
        fill=ENTITY_FILL,
        outline=ENTITY_STROKE,
        width=5,
    )
    centered_text(cx, cy, label, ENTITY_FONT)
    return (cx, cy, w, h)


def relation(cx, cy, label, w=160, h=86):
    pts = [(cx, cy - h / 2), (cx + w / 2, cy), (cx, cy + h / 2), (cx - w / 2, cy)]
    d.polygon(pts, fill=REL_FILL, outline=REL_STROKE)
    d.line(pts + [pts[0]], fill=REL_STROKE, width=5)
    centered_text(cx, cy, label, REL_FONT)
    return (cx, cy, w, h)


def attr(cx, cy, label, w=150, h=58, key=False):
    d.ellipse(
        (cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2),
        fill=ATTR_FILL,
        outline=ATTR_STROKE,
        width=4,
    )
    centered_text(cx, cy, label, ATTR_KEY_FONT if key else ATTR_FONT, underline=key)
    return (cx, cy, w, h)


def connect(a, b, card=None, card_at=None):
    line(a, b)
    if card:
        card_label(card_at[0], card_at[1], card)


def connect_poly(points, cards=None):
    polyline(points)
    if cards:
        for text, pos in cards:
            card_label(pos[0], pos[1], text)


def connect_attr(entity_pos, attr_pos):
    ex, ey, _, _ = entity_pos
    ax, ay, _, _ = attr_pos
    line((ex, ey), (ax, ay), width=3)


# Title and usable-page guide.
centered_text(W / 2, 118, "智能阅读系统 E-R 图", TITLE_FONT, fill="#111827")
d.line((MARGIN_X, 190, W - MARGIN_X, 190), fill="#e5e7eb", width=3)


# Entities.
E_user = entity(520, 1220, "用户")
E_summary = entity(900, 450, "摘要记录", w=210)
E_book = entity(1040, 1220, "图书")
E_chapter = entity(1540, 760, "章节")
E_chunk = entity(2050, 760, "文本块", w=200)
E_chunk_vec = entity(2780, 480, "文本块向量", w=260)
E_ret = entity(2050, 1510, "检索子块", w=220)
E_ret_vec = entity(2780, 1900, "检索子块向量", w=300)

# Relationships.
R_owner = relation(780, 1220, "拥有")
R_contains = relation(1285, 995, "包含")
R_split = relation(1795, 760, "划分")
R_chunk_vec = relation(2435, 610, "向量化", w=175)
R_ret_split = relation(2050, 1135, "检索切分", w=210)
R_ret_vec = relation(2435, 1710, "向量化", w=175)
R_sum_user = relation(590, 780, "生成", w=150)
R_sum_book = relation(1040, 820, "关联", w=150)
R_sum_chapter = relation(1230, 585, "关联", w=150)

# Entity relationship lines with cardinality.
connect((610, 1220), (700, 1220), "1", (655, 1192))
connect((860, 1220), (950, 1220), "N", (905, 1192))

connect_poly([(1110, 1182), (1205, 1085), (1215, 1060)], [("1", (1146, 1108))])
connect_poly([(1355, 930), (1465, 812)], [("N", (1420, 870))])

connect((1630, 760), (1715, 760), "1", (1674, 732))
connect((1875, 760), (1950, 760), "N", (1914, 732))

connect_poly([(2145, 735), (2350, 635)], [("1", (2228, 682))])
connect_poly([(2520, 585), (2650, 520)], [("1", (2585, 548))])

connect((2050, 799), (2050, 1092), "1", (2016, 940))
connect((2050, 1178), (2050, 1470), "N", (2016, 1320))

connect_poly([(2160, 1538), (2350, 1665)], [("1", (2248, 1582))])
connect_poly([(2520, 1755), (2630, 1848)], [("1", (2570, 1800))])

connect_poly([(535, 1184), (560, 850), (545, 815)], [("1", (526, 1000))])
connect_poly([(650, 742), (790, 490)], [("N", (726, 596))])

connect((970, 1181), (1040, 865), "1", (986, 1005))
connect((1040, 775), (940, 490), "N", (1005, 635))

connect_poly([(1468, 732), (1310, 625)], [("0..1", (1382, 660))])
connect_poly([(1150, 565), (1005, 475)], [("N", (1080, 513))])

# Attributes: max 6 per entity; focus on keys and relationship fields.
attrs = [
    (E_user, attr(340, 1110, "用户编号", key=True),),
    (E_user, attr(355, 1265, "用户名", key=True, w=132),),
    (E_user, attr(520, 1385, "邮箱", w=110),),
    (E_user, attr(685, 1330, "密码哈希", w=150),),
    (E_book, attr(900, 1385, "图书编号", key=True),),
    (E_book, attr(1038, 1455, "用户编号"),),
    (E_book, attr(1188, 1390, "书名", w=110),),
    (E_book, attr(1202, 1288, "内容哈希", w=150),),
    (E_chapter, attr(1415, 565, "章节编号", key=True),),
    (E_chapter, attr(1550, 500, "图书编号"),),
    (E_chapter, attr(1680, 565, "章节序号"),),
    (E_chapter, attr(1460, 920, "章节标题"),),
    (E_chunk, attr(1980, 545, "文本块编号", key=True, w=170),),
    (E_chunk, attr(2145, 560, "章节编号"),),
    (E_chunk, attr(2260, 735, "文本块序号", w=170),),
    (E_chunk, attr(2205, 910, "Token数量", w=160),),
    (E_chunk_vec, attr(2675, 295, "向量编号", key=True),),
    (E_chunk_vec, attr(2860, 300, "文本块编号", w=170),),
    (E_chunk_vec, attr(3020, 435, "向量维度"),),
    (E_chunk_vec, attr(2950, 625, "向量数据"),),
    (E_ret, attr(1850, 1678, "检索子块编号", key=True, w=210),),
    (E_ret, attr(2030, 1750, "父文本块编号", w=190),),
    (E_ret, attr(2210, 1688, "子块序号"),),
    (E_ret, attr(2245, 1510, "Token数量", w=160),),
    (E_ret_vec, attr(2670, 2115, "检索向量编号", key=True, w=210),),
    (E_ret_vec, attr(2890, 2115, "检索子块编号", w=210),),
    (E_ret_vec, attr(3055, 1910, "向量数据"),),
    (E_summary, attr(755, 275, "摘要编号", key=True),),
    (E_summary, attr(930, 250, "用户编号"),),
    (E_summary, attr(1085, 325, "图书编号"),),
    (E_summary, attr(1090, 470, "章节编号"),),
    (E_summary, attr(920, 640, "摘要范围"),),
    (E_summary, attr(740, 595, "生成状态"),),
]

for ent, at in attrs:
    connect_attr(ent, at)

# Footer note inside A4 page.
note = "注：下划线属性表示主键或候选码；1/N 表示实体间联系的基数。"
tw, th = text_size(note, NOTE_FONT)
d.text((W - MARGIN_X - tw, H - 105), note, font=NOTE_FONT, fill="#475569")

# Save high-resolution PNG.
out_png = OUT_DIR / "smart_reading_er_a4_landscape.png"
img.save(out_png, dpi=(300, 300))
out_pdf = OUT_DIR / "smart_reading_er_a4_landscape.pdf"
img.save(out_pdf, "PDF", resolution=300.0)

print(out_png)
