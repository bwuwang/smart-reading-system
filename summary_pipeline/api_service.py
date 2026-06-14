"""Stdin/stdout API adapter for Spring Boot.

The service reads one JSON request from stdin and writes a SummaryResponse-like
JSON object to stdout. It is intentionally process-based for now so Spring can
call the existing Python model environment without running a separate server.
"""

from __future__ import annotations

import argparse
from contextlib import redirect_stdout
import json
from pathlib import Path
import sys
import traceback
from typing import Any, Dict, List, Optional

PROJECT_ROOT = Path(__file__).resolve().parents[1]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from summary_pipeline.config import SummaryPipelineConfig
from summary_pipeline.pipeline import BookSummaryPipeline, ChapterInput, ChunkInput, PipelineConfig
from summary_pipeline.summarizer import PegasusSummaryGenerator


PROFILE_PRESETS: Dict[str, Dict[str, Any]] = {
    "fast": {
        "summary_mode": "fast",
        "num_beams": 1,
    },
    "balanced": {
        "summary_mode": "quality",
        "num_beams": 3,
    },
    "quality": {
        "summary_mode": "quality",
        "num_beams": 4,
    },
}


def parse_args() -> argparse.Namespace:
    defaults = SummaryPipelineConfig()
    parser = argparse.ArgumentParser(description="Summary pipeline API adapter.")
    parser.add_argument("--model-dir", default=defaults.model_dir)
    parser.add_argument("--batch-size", type=int, default=defaults.batch_size)
    parser.add_argument("--force-cpu", action=argparse.BooleanOptionalAction, default=defaults.force_cpu)
    parser.add_argument("--json-output", action=argparse.BooleanOptionalAction, default=True)
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    try:
        payload = json.loads(sys.stdin.read() or "{}")
        with redirect_stdout(sys.stderr):
            response = handle_request(payload, args)
    except Exception as exc:  # noqa: BLE001
        response = {
            "success": False,
            "error": f"{exc}\n{traceback.format_exc()}",
            "summary": "",
        }
    print(json.dumps(response, ensure_ascii=False))


def handle_request(payload: Dict[str, Any], args: argparse.Namespace) -> Dict[str, Any]:
    defaults = SummaryPipelineConfig()
    profile = str(payload.get("profile") or "balanced").lower()
    preset = PROFILE_PRESETS.get(profile, PROFILE_PRESETS["balanced"])
    summary_mode = str(payload.get("summary_mode") or payload.get("summaryMode") or preset["summary_mode"])
    num_beams = int(payload.get("num_beams") or payload.get("numBeams") or preset["num_beams"])

    config = PipelineConfig(
        summary_mode=summary_mode,
        chunk_summary_max_length=int(payload.get("chunk_summary_max_length") or defaults.chunk_summary_max_length),
    )
    batch_size = int(payload.get("batch_size") or args.batch_size or defaults.batch_size)
    generator = PegasusSummaryGenerator(
        model_dir=Path(args.model_dir) if args.model_dir else None,
        batch_size=batch_size,
        num_beams=num_beams,
        force_cpu=args.force_cpu,
    )

    mode = str(payload.get("mode") or payload.get("scope") or "book").lower()
    if mode == "text":
        text = str(payload.get("text") or payload.get("content") or "")
        max_length = _optional_int(payload.get("max_length") or payload.get("maxLength"))
        summary = generator.summarize_one(text, max_target_length=max_length or config.chunk_summary_max_length)
        return _simple_response(summary, text, title=str(payload.get("title") or ""), mode=summary_mode, profile=profile)

    if mode == "chapter":
        chapter = _chapter_from_payload(payload)
        pipeline = BookSummaryPipeline(generator=generator, config=config)
        result = pipeline.summarize_chapter(chapter)
        return {
            "success": True,
            "error": None,
            "title": result.title,
            "summary": result.summary,
            "summaryLength": len(result.summary),
            "originalLength": sum(len(item.content or "") for item in chapter.chunks),
            "compressionRatio": _ratio(result.summary, "\n".join(item.content or "" for item in chapter.chunks)),
            "keysentences": [],
            "bookSummary": None,
            "totalChapters": None,
            "chapterSummaries": [
                {
                    "chapterTitle": result.title,
                    "contentLength": result.source_tokens,
                    "keysentences": [],
                    "summary": result.summary,
                    "summaryLength": len(result.summary),
                }
            ],
            "chunks": {
                "totalChunks": len(result.chunks),
                "chunkStrategy": summary_mode,
                "chunkSummaries": [
                    {
                        "chunkId": item.chunk_id,
                        "contentLength": item.source_tokens,
                        "summary": item.summary,
                    }
                    for item in result.chunks
                ],
            },
        }

    if mode == "book":
        chapters = _chapters_from_payload(payload)
        pipeline = BookSummaryPipeline(generator=generator, config=config)
        result = pipeline.summarize_book(chapters, book_id=_optional_int(payload.get("book_id") or payload.get("bookId")), title=str(payload.get("title") or ""))
        return {
            "success": True,
            "error": None,
            "title": result.title,
            "summary": result.summary,
            "summaryLength": len(result.summary),
            "originalLength": sum(len(chunk.content or "") for chapter in chapters for chunk in chapter.chunks),
            "compressionRatio": _ratio(result.summary, "\n".join(chunk.content or "" for chapter in chapters for chunk in chapter.chunks)),
            "keysentences": [],
            "bookSummary": result.summary,
            "selectedChapterNos": result.selected_chapter_nos,
            "totalChapters": len(result.chapters),
            "chapterSummaries": [
                {
                    "chapterTitle": item.title,
                    "contentLength": item.source_tokens,
                    "keysentences": [],
                    "summary": item.summary,
                    "summaryLength": len(item.summary),
                }
                for item in result.chapters
            ],
            "chunks": {
                "totalChunks": sum(len(item.chunks) for item in result.chapters),
                "chunkStrategy": result.summary_mode,
                "chunkSummaries": [
                    {
                        "chunkId": chunk.chunk_id,
                        "contentLength": chunk.source_tokens,
                        "summary": chunk.summary,
                    }
                    for chapter in result.chapters
                    for chunk in chapter.chunks
                ],
            },
        }

    raise ValueError(f"Unsupported summary mode: {mode}")


def _chapter_from_payload(payload: Dict[str, Any]) -> ChapterInput:
    if payload.get("chunks"):
        chunks = [_chunk_from_payload(item, int(payload.get("chapter_no") or payload.get("chapterNo") or 1)) for item in payload["chunks"]]
    else:
        chunks = [
            ChunkInput(
                chunk_id=None,
                chapter_no=int(payload.get("chapter_no") or payload.get("chapterNo") or 1),
                chunk_no=1,
                content=str(payload.get("content") or ""),
                token_count=0,
            )
        ]
    return ChapterInput(
        chapter_id=_optional_int(payload.get("chapter_id") or payload.get("chapterId")),
        chapter_no=int(payload.get("chapter_no") or payload.get("chapterNo") or 1),
        title=str(payload.get("title") or payload.get("chapterTitle") or "Chapter 1"),
        chunks=chunks,
    )


def _chapters_from_payload(payload: Dict[str, Any]) -> List[ChapterInput]:
    chapters = []
    for index, item in enumerate(payload.get("chapters") or []):
        chapter_no = int(item.get("chapter_no") or item.get("chapterNo") or index + 1)
        chapters.append(
            ChapterInput(
                chapter_id=_optional_int(item.get("chapter_id") or item.get("chapterId")),
                chapter_no=chapter_no,
                title=str(item.get("title") or item.get("chapterTitle") or f"Chapter {chapter_no}"),
                chunks=[_chunk_from_payload(chunk, chapter_no) for chunk in item.get("chunks", [])],
            )
        )
    return chapters


def _chunk_from_payload(payload: Dict[str, Any], chapter_no: int) -> ChunkInput:
    return ChunkInput(
        chunk_id=_optional_int(payload.get("chunk_id") or payload.get("chunkId") or payload.get("id")),
        chapter_no=chapter_no,
        chunk_no=int(payload.get("chunk_no") or payload.get("chunkNo") or 1),
        content=str(payload.get("content") or payload.get("chunk_content") or payload.get("chunkContent") or ""),
        token_count=int(payload.get("token_count") or payload.get("tokenCount") or 0),
        char_start=int(payload.get("char_start") or payload.get("charStart") or 0),
        char_end=int(payload.get("char_end") or payload.get("charEnd") or 0),
    )


def _simple_response(summary: str, original: str, title: str, mode: str, profile: str) -> Dict[str, Any]:
    return {
        "success": True,
        "error": None,
        "title": title,
        "summary": summary,
        "summaryLength": len(summary),
        "originalLength": len(original),
        "compressionRatio": _ratio(summary, original),
        "keysentences": [],
        "chunks": {"totalChunks": 1, "chunkStrategy": f"{mode}:{profile}", "chunkSummaries": []},
        "totalChapters": None,
        "chapterSummaries": [],
        "bookSummary": None,
    }


def _ratio(summary: str, original: str) -> float:
    return len(summary or "") / max(len(original or ""), 1)


def _optional_int(value: Any) -> Optional[int]:
    if value is None:
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


if __name__ == "__main__":
    main()
