"""JSON adapters for the summary pipeline."""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any, Dict, List, Optional

from summary_pipeline.pipeline import BookSummaryResult, ChapterInput, ChunkInput


def load_book_chunks_json(path: Path) -> tuple[Optional[int], str, List[ChapterInput]]:
    """Load chunk JSON exported from the current book pipeline.

    Supported shapes:
    1. semantic_retrieval.chunk_manager export:
       {"book_id": 1, "title": "...", "chapters": [{"chapter_idx": ..., "sections": ...}]}
    2. simple Spring-style export:
       {"bookId": 1, "title": "...", "chapters": [{"chapterNo": ..., "chunks": ...}]}
    """
    payload = json.loads(path.read_text(encoding="utf-8"))
    book_id = payload.get("book_id", payload.get("bookId"))
    title = payload.get("title", payload.get("bookTitle", ""))
    chapters: List[ChapterInput] = []
    for chapter_item in payload.get("chapters", []):
        chapter_no = _int_value(chapter_item, "chapter_no", "chapterNo", "chapter_idx", "chapterIdx", default=len(chapters) + 1)
        chapter_id = chapter_item.get("chapter_id", chapter_item.get("chapterId"))
        chapter_title = chapter_item.get("title", chapter_item.get("chapterTitle", f"Chapter {chapter_no}"))
        chunks = _read_chapter_chunks(chapter_item, chapter_no)
        chapters.append(
            ChapterInput(
                chapter_id=chapter_id,
                chapter_no=chapter_no,
                title=chapter_title,
                chunks=chunks,
            )
        )
    return book_id, title, chapters


def save_summary_result(path: Path, result: BookSummaryResult) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(result.to_dict(), ensure_ascii=False, indent=2), encoding="utf-8")


def _read_chapter_chunks(chapter_item: Dict[str, Any], chapter_no: int) -> List[ChunkInput]:
    if "chunks" in chapter_item:
        raw_chunks = chapter_item.get("chunks", [])
    else:
        raw_chunks = []
        for section in chapter_item.get("sections", []):
            raw_chunks.extend(section.get("chunks", []))

    chunks: List[ChunkInput] = []
    for index, item in enumerate(raw_chunks):
        content = item.get("content", item.get("chunk_content", item.get("chunkContent", "")))
        chunk_no = _int_value(item, "chunk_no", "chunkNo", "chunk_idx", "chunkIdx", default=index + 1)
        chunk_id = item.get("chunk_id", item.get("chunkId", item.get("id")))
        token_count = _int_value(item, "token_count", "tokenCount", default=0)
        char_start = _int_value(item, "char_start", "charStart", default=0)
        char_end = _int_value(item, "char_end", "charEnd", default=0)
        chunks.append(
            ChunkInput(
                chunk_id=chunk_id,
                chapter_no=chapter_no,
                chunk_no=chunk_no,
                content=content,
                token_count=token_count,
                char_start=char_start,
                char_end=char_end,
            )
        )
    return chunks


def _int_value(payload: Dict[str, Any], *keys: str, default: int = 0) -> int:
    for key in keys:
        value = payload.get(key)
        if value is None:
            continue
        try:
            return int(value)
        except (TypeError, ValueError):
            continue
    return default
