from pathlib import Path
import re

from docx import Document
from docx.enum.text import WD_ALIGN_PARAGRAPH
from docx.oxml import OxmlElement
from docx.oxml.ns import qn
from docx.shared import Pt
from docx.text.paragraph import Paragraph


SRC = Path("thesis_final_work.docx")
OUT_DOCX = Path.home() / "Desktop" / "毕设终稿_参考文献调整版.docx"
OUT_TXT = Path.home() / "Desktop" / "参考文献_GBT7714_25条_按正文顺序.txt"


PREV_TO_ORIG = {
    1: 18,
    2: 19,
    3: 20,
    4: 5,
    5: 16,
    6: 10,
    7: 21,
    8: 22,
    9: 2,
    10: 17,
    11: 1,
    12: 3,
    13: 4,
    14: 23,
    15: 24,
    16: 25,
    17: 6,
    18: 26,
    19: 8,
    20: 9,
    21: 7,
    22: 11,
    23: 15,
    24: 12,
    25: 14,
    26: 36,
    27: 13,
    28: 30,
    29: 31,
    30: 32,
    31: 37,
    32: 38,
    33: 27,
    34: 28,
    35: 29,
    36: 33,
    37: 34,
    38: 35,
}

# The user-retained file currently has 29 items. These 25 keep the strongest
# match to the implemented system and maintain more than five English sources.
RETAINED_PREV = [
    1,
    2,
    4,
    5,
    6,
    7,
    9,
    10,
    11,
    12,
    13,
    14,
    15,
    16,
    17,
    18,
    19,
    20,
    21,
    26,
    27,
    30,
    31,
    32,
    33,
]

REFS_BY_ORIG = {
    18: "方卿, 王欣月, 王嘉昀. 智能阅读: 新时代阅读的新趋势[J]. 科技与出版, 2021(5): 12-18.",
    19: "梁建春. 人工智能助力阅读体验: 沉浸式智慧阅读服务模式创新[J]. 新世纪图书馆, 2023(12): 48-55.",
    5: "LEWIS M, LIU Y, GOYAL N, et al. BART: Denoising Sequence-to-Sequence Pre-training for Natural Language Generation, Translation, and Comprehension[C]//Proceedings of ACL 2020. Online: ACL, 2020: 7871-7880.",
    16: "REIMERS N, GUREVYCH I. Sentence-BERT: Sentence Embeddings using Siamese BERT-Networks[C]//Proceedings of EMNLP-IJCNLP 2019. Hong Kong: ACL, 2019: 3982-3992.",
    10: "KARPUKHIN V, OGUZ B, MIN S, et al. Dense Passage Retrieval for Open-Domain Question Answering[C]//Proceedings of EMNLP 2020. Online: ACL, 2020: 6769-6781.",
    21: "张春英, 兰思武, 李春虎. 基于LCS+LSTM的智能阅读交互系统设计与实现[J]. 华北理工大学学报(自然科学版), 2019, 41(4): 95-102.",
    2: "VASWANI A, SHAZEER N, PARMAR N, et al. Attention Is All You Need[C]//Advances in Neural Information Processing Systems. Long Beach: NeurIPS, 2017: 5998-6008.",
    17: "ZHANG J, ZHAO Y, SALEH M, et al. PEGASUS: Pre-training with Extracted Gap-sentences for Abstractive Summarization[C]//Proceedings of the 37th International Conference on Machine Learning. PMLR, 2020: 11328-11339.",
    1: "DEVLIN J, CHANG M W, LEE K, et al. BERT: Pre-training of Deep Bidirectional Transformers for Language Understanding[C]//Proceedings of NAACL-HLT 2019. Minneapolis: ACL, 2019: 4171-4186.",
    3: "CUI Y, CHE W, LIU T, et al. Revisiting Pre-Trained Models for Chinese Natural Language Processing[C]//Findings of EMNLP 2020. Online: ACL, 2020: 657-668.",
    4: "CUI Y, LIU T, CHE W, et al. A Span-Extraction Dataset for Chinese Machine Reading Comprehension[C]//Proceedings of EMNLP-IJCNLP 2019. Hong Kong: ACL, 2019: 5886-5891.",
    23: "杜永萍, 赵以梁, 阎婧雅, 等. 基于深度学习的机器阅读理解研究综述[J]. 智能系统学报, 2022, 17(6): 1074-1083.",
    24: "李舟军, 王昌宝. 基于深度学习的机器阅读理解综述[J]. 计算机科学, 2019, 46(7): 7-12.",
    25: "王瑾. 基于深度学习的多段落阅读理解系统的设计与实现[D]. 北京: 北京邮电大学, 2020.",
    6: "ROBERTSON S, ZARAGOZA H. The Probabilistic Relevance Framework: BM25 and Beyond[J]. Foundations and Trends in Information Retrieval, 2009, 3(4): 333-389.",
    26: "王奕昕. 基于智能推荐的检索式问答系统的设计与实现[D]. 北京: 北京邮电大学, 2021.",
    8: "尤雨溪. Vue.js设计与实现[M]. 北京: 人民邮电出版社, 2022.",
    9: "WALLS C. Spring in Action[M]. 6th ed. Shelter Island: Manning Publications, 2022.",
    7: "JOHNSON J, DOUZE M, JEGOU H. Billion-Scale Similarity Search with GPUs[J]. IEEE Transactions on Big Data, 2021, 7(3): 535-547.",
    36: "CHEN J, XIAO S, ZHANG P, et al. BGE M3-Embedding: Multi-Lingual, Multi-Functionality, Multi-Granularity Text Embeddings Through Self-Knowledge Distillation[EB/OL]. (2024-02-05)[2026-05-10]. https://arxiv.org/abs/2402.03216.",
    13: "MANNING C D, RAGHAVAN P, SCHUTZE H. Introduction to Information Retrieval[M]. Cambridge: Cambridge University Press, 2008.",
    32: "龙川, 张芹, 谢亮生, 等. 长文本摘要生成: 基于Pegasus模型的STM32论文摘要生成分割策略研究[J]. 电脑与信息技术, 2024, 32(4): 64-66, 90.",
    37: "HU E J, SHEN Y, WALLIS P, et al. LoRA: Low-Rank Adaptation of Large Language Models[C]//International Conference on Learning Representations. 2022.",
    38: "CORMACK G V, CLARKE C L A, BUTTCHER S. Reciprocal Rank Fusion Outperforms Condorcet and Individual Rank Learning Methods[C]//Proceedings of SIGIR 2009. New York: ACM, 2009: 758-759.",
    27: "庞士杰. 基于预训练模型的中文文本自动摘要技术研究[D]. 桂林: 桂林电子科技大学, 2024.",
}

FALLBACKS = {
    (20,): [18],
    (12, 14): [2, 1],
    (33, 34, 35): [27, 32],
}

CITE_PAT = re.compile(
    r"[\[\uff3b]([0-9\uff10-\uff19][0-9\uff10-\uff19\s,\uff0c\u3001;\uff1b\-\uff0d\u2013\u2014~\uff5e]*?)[\]\uff3d]"
)
TRANS = str.maketrans("０１２３４５６７８９，；－～", "0123456789,;-~")


def expand_citation(value: str) -> list[int]:
    value = value.translate(TRANS)
    nums: list[int] = []
    for part in re.split(r"[,\u3001;\s]+", value):
        if not part:
            continue
        match = re.fullmatch(r"(\d+)\s*[-\u2013\u2014~]\s*(\d+)", part)
        if match:
            start, end = map(int, match.groups())
            step = 1 if end >= start else -1
            nums.extend(range(start, end + step, step))
        elif part.isdigit():
            nums.append(int(part))
    return nums


def compress_nums(nums: list[int]) -> str:
    nums = sorted(dict.fromkeys(nums))
    chunks: list[str] = []
    i = 0
    while i < len(nums):
        start = end = nums[i]
        while i + 1 < len(nums) and nums[i + 1] == end + 1:
            i += 1
            end = nums[i]
        chunks.append(str(start) if start == end else f"{start}-{end}")
        i += 1
    return "[" + ", ".join(chunks) + "]"


def set_run_font(
    run,
    east_asia: str = "宋体",
    ascii_font: str = "Times New Roman",
    size: float = 10.5,
    superscript: bool = False,
    bold: bool | None = None,
) -> None:
    run.font.name = ascii_font
    run.font.size = Pt(size)
    run.font.superscript = superscript
    if bold is not None:
        run.bold = bold
    rpr = run._element.get_or_add_rPr()
    rfonts = rpr.rFonts
    if rfonts is None:
        rfonts = OxmlElement("w:rFonts")
        rpr.append(rfonts)
    rfonts.set(qn("w:eastAsia"), east_asia)
    rfonts.set(qn("w:ascii"), ascii_font)
    rfonts.set(qn("w:hAnsi"), ascii_font)


def insert_paragraph_after(paragraph: Paragraph) -> Paragraph:
    new_p = OxmlElement("w:p")
    paragraph._p.addnext(new_p)
    return Paragraph(new_p, paragraph._parent)


def reference_replacement(nums: list[int], orig_to_final: dict[int, int]) -> str:
    kept = [n for n in nums if n in orig_to_final]
    if not kept:
        kept = FALLBACKS.get(tuple(nums), [])
    if not kept:
        kept = [18]
    return compress_nums([orig_to_final[n] for n in kept if n in orig_to_final])


def rebuild_paragraph_with_citations(paragraph: Paragraph, orig_to_final: dict[int, int]) -> None:
    text = paragraph.text
    parts: list[tuple[str, str]] = []
    pos = 0
    for match in CITE_PAT.finditer(text):
        if match.start() > pos:
            parts.append(("text", text[pos : match.start()]))
        parts.append(("cite", reference_replacement(expand_citation(match.group(1)), orig_to_final)))
        pos = match.end()
    if pos < len(text):
        parts.append(("text", text[pos:]))

    for child in list(paragraph._p):
        if child.tag != qn("w:pPr"):
            paragraph._p.remove(child)
    for kind, value in parts:
        run = paragraph.add_run(value)
        set_run_font(run, superscript=kind == "cite")


def main() -> None:
    retained_orig = [PREV_TO_ORIG[n] for n in RETAINED_PREV]
    orig_to_final = {orig: i for i, orig in enumerate(retained_orig, 1)}

    doc = Document(SRC)
    paragraphs = list(doc.paragraphs)
    ref_heading_idx = next(
        i for i, p in enumerate(paragraphs) if p.text.strip() == "参考文献"
    )
    appendix_idx = next(
        (
            i
            for i in range(ref_heading_idx + 1, len(paragraphs))
            if paragraphs[i].text.strip().startswith("附录A")
        ),
        len(paragraphs),
    )

    for paragraph in paragraphs[:ref_heading_idx]:
        if CITE_PAT.search(paragraph.text):
            rebuild_paragraph_with_citations(paragraph, orig_to_final)

    for paragraph in list(paragraphs[ref_heading_idx + 1 : appendix_idx]):
        paragraph._element.getparent().remove(paragraph._element)

    heading = doc.paragraphs[ref_heading_idx]
    for child in list(heading._p):
        if child.tag != qn("w:pPr"):
            heading._p.remove(child)
    heading.alignment = WD_ALIGN_PARAGRAPH.CENTER
    heading.paragraph_format.page_break_before = True
    heading.paragraph_format.space_before = Pt(0)
    heading.paragraph_format.space_after = Pt(0)
    heading.paragraph_format.line_spacing = Pt(20)
    heading_run = heading.add_run("参考文献")
    set_run_font(
        heading_run,
        east_asia="黑体",
        ascii_font="Times New Roman",
        size=16,
        bold=True,
    )

    anchor = heading
    for final_num, orig_num in enumerate(retained_orig, 1):
        paragraph = insert_paragraph_after(anchor)
        paragraph.style = doc.styles["Normal"]
        paragraph.alignment = WD_ALIGN_PARAGRAPH.JUSTIFY
        paragraph.paragraph_format.left_indent = Pt(21)
        paragraph.paragraph_format.first_line_indent = Pt(-21)
        paragraph.paragraph_format.space_before = Pt(0)
        paragraph.paragraph_format.space_after = Pt(0)
        paragraph.paragraph_format.line_spacing = Pt(20)
        run = paragraph.add_run(f"[{final_num}] {REFS_BY_ORIG[orig_num]}")
        set_run_font(run)
        anchor = paragraph

    removed_lines = [
        "本次在你已删减的基础上，为满足 25 条要求，继续删除以下 4 条：",
        "[3] 王翔. 人工智能视域下移动阅读类App研究[D]. 合肥: 安徽大学, 2019.",
        "[8] 陈致鹏. 面向小学生阅读理解题型的智能解题系统研究与实现[D]. 哈尔滨: 哈尔滨工业大学, 2016.",
        "[22] LIU Y, OTT M, GOYAL N, et al. RoBERTa: A Robustly Optimized BERT Pretraining Approach[EB/OL]. (2019-07-26)[2026-05-10]. https://arxiv.org/abs/1907.11692.",
        "[23] BROWN T B, MANN B, RYDER N, et al. Language Models are Few-Shot Learners[C]//Advances in Neural Information Processing Systems. Online: NeurIPS, 2020: 1877-1901.",
        "",
        "GB/T 7714-2015 参考文献（25条，按正文首次引用顺序）：",
    ]
    for final_num, orig_num in enumerate(retained_orig, 1):
        removed_lines.append(f"[{final_num}] {REFS_BY_ORIG[orig_num]}")
    OUT_TXT.write_text("\n".join(removed_lines) + "\n", encoding="utf-8-sig")

    doc.save(OUT_DOCX)
    english_count = sum(1 for n in retained_orig if REFS_BY_ORIG[n][0].isascii())
    print(f"DOCX={OUT_DOCX}")
    print(f"TXT={OUT_TXT}")
    print(f"COUNT={len(retained_orig)}")
    print(f"ENGLISH_COUNT={english_count}")


if __name__ == "__main__":
    main()
