"""Text utilities shared by the summary pipeline."""

from __future__ import annotations

import math
import re
from collections import Counter
from typing import Iterable, List, Sequence

try:
    import jieba

    JIEBA_AVAILABLE = True
except ImportError:
    jieba = None
    JIEBA_AVAILABLE = False


SENTENCE_SPLIT_RE = re.compile(r"[^。！？!?；;\n]+[。！？!?；;]?", re.MULTILINE)
TOKEN_RE = re.compile(r"[\u4e00-\u9fff]|[A-Za-z0-9]+")
STOPWORDS = {
    "的",
    "了",
    "和",
    "与",
    "及",
    "是",
    "在",
    "对",
    "中",
    "为",
    "以",
    "等",
    "并",
    "也",
    "或",
    "而",
    "将",
    "其",
    "该",
    "这",
    "一个",
    "一种",
}


def normalize_text(text: str) -> str:
    text = text or ""
    text = re.sub(r"[ \t\r\f\v]+", " ", text)
    text = re.sub(r"\n{3,}", "\n\n", text)
    return text.strip()


def split_sentences(text: str) -> List[str]:
    text = normalize_text(text)
    if not text:
        return []
    sentences = [item.group(0).strip() for item in SENTENCE_SPLIT_RE.finditer(text)]
    sentences = [item for item in sentences if item]
    return sentences or [text]


def tokenize(text: str) -> List[str]:
    text = normalize_text(text)
    if not text:
        return []
    if JIEBA_AVAILABLE:
        tokens = [item.strip() for item in jieba.cut(text) if item.strip()]
    else:
        tokens = TOKEN_RE.findall(text)
    return [item.lower() for item in tokens if item and item not in STOPWORDS]


def count_tokens(text: str) -> int:
    return len(tokenize(text))


def truncate_by_tokens(text: str, max_tokens: int) -> str:
    if max_tokens <= 0:
        return ""
    sentences = split_sentences(text)
    selected: List[str] = []
    total = 0
    for sentence in sentences:
        sentence_tokens = max(count_tokens(sentence), 1)
        if selected and total + sentence_tokens > max_tokens:
            break
        selected.append(sentence)
        total += sentence_tokens
    if selected:
        return normalize_text("".join(selected))

    tokens = TOKEN_RE.findall(text)
    return "".join(tokens[:max_tokens])


def term_counter(text: str) -> Counter[str]:
    return Counter(tokenize(text))


def cosine_counter(left: Counter[str], right: Counter[str]) -> float:
    if not left or not right:
        return 0.0
    common = set(left) & set(right)
    numerator = sum(left[token] * right[token] for token in common)
    left_norm = math.sqrt(sum(value * value for value in left.values()))
    right_norm = math.sqrt(sum(value * value for value in right.values()))
    if left_norm == 0 or right_norm == 0:
        return 0.0
    return numerator / (left_norm * right_norm)


def top_terms(texts: Sequence[str], top_k: int = 32) -> set[str]:
    counter: Counter[str] = Counter()
    for text in texts:
        counter.update(term_counter(text))
    return {token for token, _ in counter.most_common(max(top_k, 0))}


def join_with_headers(items: Iterable[tuple[str, str]]) -> str:
    parts = []
    for title, content in items:
        content = normalize_text(content)
        if not content:
            continue
        title = normalize_text(title)
        parts.append(f"{title}\n{content}" if title else content)
    return "\n\n".join(parts)
