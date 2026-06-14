"""Hierarchical summarization pipeline (direct-concat version).

Current strategy:
1) Generate each chunk summary with Pegasus (batched).
2) Replace pronouns in each chunk summary with source-related entities.
3) Chapter summary = ordered concatenation of chunk summaries.
4) Book summary = ordered concatenation of all chapter summaries.
"""

from __future__ import annotations

from dataclasses import asdict, dataclass, field
import re
from typing import Any, Dict, List, Optional, Protocol, Sequence

from summary_pipeline.text_utils import count_tokens, normalize_text
from summary_pipeline.summarizer import PegasusSummaryGenerator


CHUNK_LABEL_RE = re.compile(r"(?i)\bchunk\s*\d+\b")


class SummaryGenerator(Protocol):
    def summarize_one(
        self,
        text: str,
        max_target_length: Optional[int] = None,
        generation_kwargs: Optional[Dict[str, Any]] = None,
    ) -> str:
        ...

    def summarize_many(
        self,
        texts: Sequence[str],
        max_target_length: Optional[int] = None,
        generation_kwargs: Optional[Dict[str, Any]] = None,
    ) -> List[str]:
        ...


@dataclass
class ChunkInput:
    chunk_id: Optional[int]
    chapter_no: int
    chunk_no: int
    content: str
    token_count: int = 0
    char_start: int = 0
    char_end: int = 0


@dataclass
class ChapterInput:
    chapter_id: Optional[int]
    chapter_no: int
    title: str
    chunks: List[ChunkInput] = field(default_factory=list)


@dataclass
class ChunkSummary:
    chunk_id: Optional[int]
    chapter_no: int
    chunk_no: int
    source_tokens: int
    optimized_tokens: int
    summary: str


@dataclass
class ChapterSummary:
    chapter_id: Optional[int]
    chapter_no: int
    title: str
    selected_chunk_nos: List[int]
    source_tokens: int
    optimized_tokens: int
    summary: str
    chunks: List[ChunkSummary]


@dataclass
class BookSummaryResult:
    book_id: Optional[int]
    title: str
    summary_mode: str
    selected_chapter_nos: List[int]
    summary: str
    chapters: List[ChapterSummary]

    def to_dict(self) -> Dict[str, Any]:
        return asdict(self)


@dataclass
class PipelineConfig:
    summary_mode: str = "quality"
    chunk_summary_max_length: int = 256


class BookSummaryPipeline:
    """Generate chunk/chapter/book summaries by direct concatenation."""

    def __init__(
        self,
        generator: Optional[SummaryGenerator] = None,
        config: Optional[PipelineConfig] = None,
    ) -> None:
        self.config = config or PipelineConfig()
        if self.config.summary_mode not in {"quality", "fast"}:
            raise ValueError("summary_mode must be 'quality' or 'fast'.")
        self.generator = generator or PegasusSummaryGenerator()

    def summarize_book(
        self,
        chapters: Sequence[ChapterInput],
        book_id: Optional[int] = None,
        title: str = "",
    ) -> BookSummaryResult:
        chapter_summaries = [self.summarize_chapter(chapter) for chapter in chapters if chapter.chunks]
        selected_chapter_nos = [item.chapter_no for item in chapter_summaries]
        book_source = "\n\n".join(item.summary for item in chapter_summaries if item.summary)
        book_summary = self._clean_generated_summary(book_source)
        return BookSummaryResult(
            book_id=book_id,
            title=title,
            summary_mode=self.config.summary_mode,
            selected_chapter_nos=selected_chapter_nos,
            summary=book_summary,
            chapters=chapter_summaries,
        )

    def summarize_chapter(self, chapter: ChapterInput) -> ChapterSummary:
        # fast/quality are intentionally aligned now: both direct chunk-summary concat.
        chunk_summaries = self._summarize_chunks_batch(chapter.chunks)
        chunk_summaries = sorted(chunk_summaries, key=lambda item: item.chunk_no)
        selected_chunk_nos = [item.chunk_no for item in chunk_summaries]
        chapter_source = "\n\n".join(item.summary for item in chunk_summaries if item.summary)
        chapter_summary = self._clean_generated_summary(chapter_source)
        return ChapterSummary(
            chapter_id=chapter.chapter_id,
            chapter_no=chapter.chapter_no,
            title=chapter.title,
            selected_chunk_nos=selected_chunk_nos,
            source_tokens=sum(item.source_tokens for item in chunk_summaries),
            optimized_tokens=count_tokens(chapter_source),
            summary=chapter_summary,
            chunks=chunk_summaries,
        )

    def _summarize_chunks_batch(self, chunks: Sequence[ChunkInput]) -> List[ChunkSummary]:
        if not chunks:
            return []
        ordered = sorted(chunks, key=lambda item: item.chunk_no)
        normalized_inputs = [normalize_text(chunk.content or "") for chunk in ordered]
        generated = self.generator.summarize_many(
            normalized_inputs,
            max_target_length=self.config.chunk_summary_max_length,
        )
        results: List[ChunkSummary] = []
        for chunk, input_text, summary in zip(ordered, normalized_inputs, generated):
            cleaned = self._clean_generated_summary(summary)
            cleaned = self._replace_pronouns_with_entities(cleaned, input_text)
            source_tokens = chunk.token_count or count_tokens(chunk.content)
            results.append(
                ChunkSummary(
                    chunk_id=chunk.chunk_id,
                    chapter_no=chunk.chapter_no,
                    chunk_no=chunk.chunk_no,
                    source_tokens=source_tokens,
                    optimized_tokens=source_tokens,
                    summary=cleaned,
                )
            )
        return results

    def _clean_generated_summary(self, text: str) -> str:
        cleaned = normalize_text(text or "")
        if not cleaned:
            return cleaned
        cleaned = CHUNK_LABEL_RE.sub("", cleaned)
        cleaned = re.sub(r"\s{2,}", " ", cleaned)
        return cleaned.strip()

    def _replace_pronouns_with_entities(self, summary: str, source: str) -> str:
        text = normalize_text(summary)
        if not text:
            return text
        names = self._extract_character_names(source)
        if not names:
            return text

        lead = names[0]
        pair = f"{names[0]}和{names[1]}" if len(names) > 1 else lead

        # Plural pronouns.
        text = re.sub(r"(他们|她们|它们|两人|二人|夫妻)", pair, text)
        # Possessive pronouns.
        text = re.sub(r"(他|她|它)的", f"{lead}的", text)
        # Clause-initial single pronouns.
        text = re.sub(
            r"(^|[。！？；，、\s\"“”‘’（）\(\):：])(他|她|它)(?=[\u4e00-\u9fff])",
            rf"\1{lead}",
            text,
        )
        return text

    @staticmethod
    def _extract_character_names(text: str) -> List[str]:
        normalized = normalize_text(text)
        if not normalized:
            return []
        candidates = re.findall(r"[\u4e00-\u9fff]{2,3}", normalized)
        stop_words = {
            "这个", "那个", "没有", "因为", "我们", "你们", "他们", "她们", "它们",
            "自己", "什么", "时候", "这里", "那里", "现在", "今天", "已经", "不是",
            "如果", "后来", "学校", "城市", "县城", "章节", "摘要", "事情",
        }
        freq: Dict[str, int] = {}
        for item in candidates:
            if item in stop_words:
                continue
            if re.search(r"\d", item):
                continue
            if any(ch in item for ch in ("第", "章", "年", "月", "日")):
                continue
            freq[item] = freq.get(item, 0) + 1
        ranked = sorted(freq.items(), key=lambda kv: kv[1], reverse=True)
        return [item for item, _ in ranked[:8]]
