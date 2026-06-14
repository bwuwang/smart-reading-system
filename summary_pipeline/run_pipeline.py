"""Run the hierarchical book summary pipeline from a chunk JSON file."""

from __future__ import annotations

import argparse
import logging
from pathlib import Path
import sys

# Support direct execution:
# python summary_pipeline/run_pipeline.py --input ...
PROJECT_ROOT = Path(__file__).resolve().parents[1]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from summary_pipeline.config import SummaryPipelineConfig
from summary_pipeline.io import load_book_chunks_json, save_summary_result
from summary_pipeline.pipeline import BookSummaryPipeline, PipelineConfig
from summary_pipeline.summarizer import ExtractiveFallbackGenerator, PegasusSummaryGenerator


def parse_args() -> argparse.Namespace:
    defaults = SummaryPipelineConfig()
    parser = argparse.ArgumentParser(description="Generate chunk/chapter/book summaries from imported book chunks.")
    parser.add_argument("--input", required=True, help="Book chunk JSON path.")
    parser.add_argument("--output", required=True, help="Output summary JSON path.")
    parser.add_argument("--model-dir", default=defaults.model_dir, help="Merged Pegasus model directory.")
    parser.add_argument("--force-cpu", action=argparse.BooleanOptionalAction, default=defaults.force_cpu)
    parser.add_argument("--dry-run", action=argparse.BooleanOptionalAction, default=False, help="Use extractive fallback without loading Pegasus.")
    parser.add_argument("--batch-size", type=int, default=defaults.batch_size)
    parser.add_argument(
        "--summary-mode",
        choices=("quality", "fast"),
        default=defaults.summary_mode,
        help="quality/fast are currently aligned to direct chunk-summary concatenation.",
    )
    parser.add_argument("--chunk-summary-max-length", type=int, default=defaults.chunk_summary_max_length)
    parser.add_argument("--num-beams", type=int, default=defaults.num_beams)
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(name)s - %(message)s")

    book_id, title, chapters = load_book_chunks_json(Path(args.input))
    LOGGER = logging.getLogger("summary_pipeline.run")
    LOGGER.info("Loaded book chunks: book_id=%s title=%s chapters=%s", book_id, title, len(chapters))

    config = PipelineConfig(
        summary_mode=args.summary_mode,
        chunk_summary_max_length=args.chunk_summary_max_length,
    )
    if args.dry_run:
        generator = ExtractiveFallbackGenerator()
    else:
        generator = PegasusSummaryGenerator(
            model_dir=Path(args.model_dir) if args.model_dir else None,
            batch_size=args.batch_size,
            num_beams=args.num_beams,
            force_cpu=args.force_cpu,
        )

    pipeline = BookSummaryPipeline(generator=generator, config=config)
    result = pipeline.summarize_book(chapters, book_id=book_id, title=title)
    save_summary_result(Path(args.output), result)
    LOGGER.info("Saved summary result to: %s", args.output)


if __name__ == "__main__":
    main()
