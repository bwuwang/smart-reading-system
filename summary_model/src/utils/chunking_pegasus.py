"""Chunking helpers for long source texts in Pegasus training."""

from dataclasses import dataclass
import re
from typing import Any, Dict, List, Sequence


# Sentence boundary includes Chinese/English punctuation + newline.
SENTENCE_SPLIT_PATTERN = re.compile(r"(?<=[\u3002\uff01\uff1f!?;\uff1b\u2026])|\n+")


@dataclass
class SourceChunkConfig:
    """Controls source-text chunking for long inputs."""

    enabled: bool = False
    overlap_tokens: int = 64
    min_sentences_per_chunk: int = 2
    relevance_filter_enabled: bool = True
    relevance_top_k: int = 3
    relevance_min_score: float = 0.05


def _to_token_ids(encoded: Dict[str, Any]) -> List[int]:
    token_ids = encoded.get("input_ids", [])
    if token_ids and isinstance(token_ids[0], list):
        return list(token_ids[0])
    return list(token_ids)


def _encode_ids(tokenizer: Any, text: str) -> List[int]:
    encoded = tokenizer(text, add_special_tokens=False, truncation=False)
    return _to_token_ids(encoded)


def _decode_ids(tokenizer: Any, token_ids: Sequence[int]) -> str:
    return tokenizer.decode(
        list(token_ids),
        skip_special_tokens=True,
        clean_up_tokenization_spaces=False,
    ).strip()


def split_text_to_sentences(text: str) -> List[str]:
    normalized = text.strip()
    if not normalized:
        return []
    sentences = [item.strip() for item in SENTENCE_SPLIT_PATTERN.split(normalized) if item and item.strip()]
    if sentences:
        return sentences
    return [normalized]


def _char_ngrams(text: str, n: int) -> set[str]:
    chars = [char for char in text.strip() if not char.isspace()]
    if not chars:
        return set()
    if len(chars) < n:
        return {"".join(chars)}
    return {"".join(chars[idx : idx + n]) for idx in range(len(chars) - n + 1)}


def _f1_overlap(source_items: set[str], target_items: set[str]) -> float:
    if not source_items or not target_items:
        return 0.0
    overlap = len(source_items & target_items)
    if overlap <= 0:
        return 0.0
    precision = overlap / float(len(source_items))
    recall = overlap / float(len(target_items))
    return (2.0 * precision * recall) / (precision + recall)


def compute_chunk_summary_relevance(chunk_text: str, summary_text: str) -> float:
    """Lightweight Chinese-friendly relevance score between a chunk and summary."""
    unigram_f1 = _f1_overlap(_char_ngrams(chunk_text, 1), _char_ngrams(summary_text, 1))
    bigram_f1 = _f1_overlap(_char_ngrams(chunk_text, 2), _char_ngrams(summary_text, 2))
    return (0.4 * unigram_f1) + (0.6 * bigram_f1)


def filter_relevant_chunks(
    chunks: Sequence[str],
    summary_text: str,
    top_k: int,
    min_score: float,
) -> List[str]:
    """
    Keep chunks most related to the full summary.

    This reduces weak-supervision noise from assigning the full summary to every
    chunk. At least one best chunk is kept so no training sample disappears.
    """
    if not chunks:
        return []
    safe_top_k = max(1, top_k)
    scored = [
        (compute_chunk_summary_relevance(chunk, summary_text), index, chunk)
        for index, chunk in enumerate(chunks)
    ]
    scored.sort(key=lambda item: item[0], reverse=True)
    selected = [item for item in scored[:safe_top_k] if item[0] >= min_score]
    if not selected:
        selected = scored[:1]
    selected.sort(key=lambda item: item[1])
    return [item[2] for item in selected]


def _split_by_token_windows(
    tokenizer: Any,
    text: str,
    max_tokens: int,
    overlap_tokens: int,
) -> List[str]:
    token_ids = _encode_ids(tokenizer, text)
    if not token_ids:
        return []
    if len(token_ids) <= max_tokens:
        return [text.strip()]

    safe_overlap = max(0, min(overlap_tokens, max_tokens - 1))
    step = max_tokens - safe_overlap
    chunks: List[str] = []
    start = 0
    while start < len(token_ids):
        end = min(start + max_tokens, len(token_ids))
        chunk_text = _decode_ids(tokenizer, token_ids[start:end])
        if chunk_text:
            chunks.append(chunk_text)
        if end >= len(token_ids):
            break
        start += step
    return chunks


def chunk_source_text(
    text: str,
    tokenizer: Any,
    max_tokens: int,
    config: SourceChunkConfig,
) -> List[str]:
    """
    Split long source text into chunk list.

    Strategy:
    1) Sentence-aware packing for natural boundaries.
    2) Any overlong sentence falls back to token-window splitting.
    """
    normalized = text.strip()
    if not normalized:
        return []
    if not config.enabled:
        return [normalized]

    full_ids = _encode_ids(tokenizer, normalized)
    if len(full_ids) <= max_tokens:
        return [normalized]

    sentences = split_text_to_sentences(normalized)
    chunks: List[str] = []
    current_sentences: List[str] = []
    current_token_len = 0

    for sentence in sentences:
        sentence_ids = _encode_ids(tokenizer, sentence)
        sentence_token_len = len(sentence_ids)
        if sentence_token_len == 0:
            continue

        # Sentence itself is too long: split directly by token windows.
        if sentence_token_len > max_tokens:
            if current_sentences:
                current_chunk = "".join(current_sentences).strip()
                if current_chunk:
                    chunks.append(current_chunk)
                current_sentences = []
                current_token_len = 0
            chunks.extend(
                _split_by_token_windows(
                    tokenizer=tokenizer,
                    text=sentence,
                    max_tokens=max_tokens,
                    overlap_tokens=config.overlap_tokens,
                )
            )
            continue

        if current_sentences and current_token_len + sentence_token_len > max_tokens:
            current_chunk = "".join(current_sentences).strip()
            if current_chunk:
                chunks.append(current_chunk)
            if len(current_sentences) >= config.min_sentences_per_chunk and config.overlap_tokens > 0:
                overlap_ids = _encode_ids(tokenizer, current_chunk)[-config.overlap_tokens :]
                overlap_text = _decode_ids(tokenizer, overlap_ids)
                if overlap_text:
                    current_sentences = [overlap_text]
                    current_token_len = len(overlap_ids)
                else:
                    current_sentences = []
                    current_token_len = 0
            else:
                current_sentences = []
                current_token_len = 0

        current_sentences.append(sentence)
        current_token_len += sentence_token_len

    if current_sentences:
        final_chunk = "".join(current_sentences).strip()
        if final_chunk:
            chunks.append(final_chunk)

    if chunks:
        return chunks
    return _split_by_token_windows(
        tokenizer=tokenizer,
        text=normalized,
        max_tokens=max_tokens,
        overlap_tokens=config.overlap_tokens,
    )
