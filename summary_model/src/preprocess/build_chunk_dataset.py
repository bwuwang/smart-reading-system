"""Build a preprocessed CLTS+ dataset with relevant source chunks.

Stage 1 data:
    long source -> relevant chunks
    each kept chunk -> original full summary

The output keeps CLTS+ file names, so train.py can consume it directly via
--dataset-dir without doing chunk preprocessing on every training run.
"""

import argparse
import logging
import multiprocessing as mp
from pathlib import Path
import sys
from typing import Any, Iterable, Optional

from tqdm import tqdm

# Support running this file directly.
PROJECT_ROOT = Path(__file__).resolve().parents[3]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from summary_model.src.utils.chunking_pegasus import (  # noqa: E402
    SourceChunkConfig,
    chunk_source_text,
    filter_relevant_chunks,
)
from summary_model.src.utils.config_pegasus import (  # noqa: E402
    BASE_MODELS_DIR,
    ChunkPreprocessConfig,
    DEFAULT_DATASET_DIR,
    ModelConfig,
)
from summary_model.src.utils.io_utils import save_json, timestamp  # noqa: E402
from summary_model.src.utils.model_utils import load_seq2seq_tokenizer  # noqa: E402


LOGGER = logging.getLogger("pegasus.preprocess.chunk")
_WORKER_TOKENIZER: Any = None
_WORKER_CHUNK_CONFIG: Optional[SourceChunkConfig] = None
_WORKER_MAX_SOURCE_LENGTH = 0


def parse_args() -> argparse.Namespace:
    model_defaults = ModelConfig()
    preprocess_defaults = ChunkPreprocessConfig()
    parser = argparse.ArgumentParser(description="Build relevant-chunk CLTS+ dataset.")
    parser.add_argument("--dataset-dir", type=str, default=str(DEFAULT_DATASET_DIR))
    parser.add_argument("--output-dataset-dir", type=str, default=str(preprocess_defaults.output_dataset_dir))
    parser.add_argument(
        "--base-model-dir",
        type=str,
        default=str(BASE_MODELS_DIR / model_defaults.preferred_model_dirname),
    )
    parser.add_argument("--splits", type=str, default=preprocess_defaults.splits)
    parser.add_argument("--max-samples-per-split", type=int, default=preprocess_defaults.max_samples_per_split)
    parser.add_argument("--num-workers", type=int, default=preprocess_defaults.num_workers)
    parser.add_argument("--max-source-length", type=int, default=model_defaults.max_source_length)
    parser.add_argument("--chunk-overlap-tokens", type=int, default=64)
    parser.add_argument("--chunk-min-sentences", type=int, default=2)
    parser.add_argument(
        "--enable-relevance-filter",
        action=argparse.BooleanOptionalAction,
        default=preprocess_defaults.enable_relevance_filter,
    )
    parser.add_argument("--relevance-top-k", type=int, default=preprocess_defaults.relevance_top_k)
    parser.add_argument("--relevance-min-score", type=float, default=preprocess_defaults.relevance_min_score)
    return parser.parse_args()


def _iter_parallel_lines(src_path: Path, tgt_path: Path, max_samples: Optional[int]) -> Iterable[tuple[str, str]]:
    emitted = 0
    with src_path.open("r", encoding="utf-8", errors="ignore") as src_file:
        with tgt_path.open("r", encoding="utf-8", errors="ignore") as tgt_file:
            for src_line, tgt_line in zip(src_file, tgt_file):
                source = src_line.strip()
                summary = tgt_line.strip()
                if not source or not summary:
                    continue
                yield source, summary
                emitted += 1
                if max_samples is not None and emitted >= max_samples:
                    break


def _count_lines(path: Path) -> int:
    with path.open("r", encoding="utf-8", errors="ignore") as fp:
        return sum(1 for _ in fp)


def _normalize_limit(value: int) -> Optional[int]:
    return None if value is None or value <= 0 else value


def _process_pair(source: str, summary: str, tokenizer: Any, chunk_config: SourceChunkConfig, max_source_length: int):
    chunks = chunk_source_text(
        text=source,
        tokenizer=tokenizer,
        max_tokens=max_source_length,
        config=chunk_config,
    )
    chunked = int(len(chunks) > 1)
    filtered = 0
    if len(chunks) > 1:
        before = len(chunks)
        if chunk_config.relevance_filter_enabled:
            chunks = filter_relevant_chunks(
                chunks=chunks,
                summary_text=summary,
                top_k=chunk_config.relevance_top_k,
                min_score=chunk_config.relevance_min_score,
            )
            filtered = max(0, before - len(chunks))

    rows = []
    clean_summary = " ".join(summary.split())
    for chunk in chunks:
        clean_chunk = " ".join(chunk.split())
        if clean_chunk and clean_summary:
            rows.append((clean_chunk, clean_summary))
    return rows, chunked, filtered


def _init_worker(base_model_dir: str, chunk_config: SourceChunkConfig, max_source_length: int) -> None:
    global _WORKER_TOKENIZER, _WORKER_CHUNK_CONFIG, _WORKER_MAX_SOURCE_LENGTH
    _WORKER_TOKENIZER = load_seq2seq_tokenizer(Path(base_model_dir))
    _WORKER_CHUNK_CONFIG = chunk_config
    _WORKER_MAX_SOURCE_LENGTH = max_source_length


def _process_pair_worker(pair: tuple[str, str]):
    if _WORKER_TOKENIZER is None or _WORKER_CHUNK_CONFIG is None:
        raise RuntimeError("Preprocess worker is not initialized.")
    source, summary = pair
    return _process_pair(
        source=source,
        summary=summary,
        tokenizer=_WORKER_TOKENIZER,
        chunk_config=_WORKER_CHUNK_CONFIG,
        max_source_length=_WORKER_MAX_SOURCE_LENGTH,
    )


def _process_split(
    split: str,
    dataset_dir: Path,
    output_dir: Path,
    tokenizer: Any,
    chunk_config: SourceChunkConfig,
    max_source_length: int,
    max_samples: Optional[int],
    num_workers: int,
    base_model_dir: Path,
) -> dict[str, int]:
    src_path = dataset_dir / f"{split}.src"
    tgt_path = dataset_dir / f"{split}.tgt"
    if not src_path.exists() or not tgt_path.exists():
        raise FileNotFoundError(f"Missing split files: {src_path} / {tgt_path}")

    output_dir.mkdir(parents=True, exist_ok=True)
    out_src_path = output_dir / f"{split}.src"
    out_tgt_path = output_dir / f"{split}.tgt"

    raw_rows = min(_count_lines(src_path), _count_lines(tgt_path))
    if max_samples is not None:
        raw_rows = min(raw_rows, max_samples)

    kept_rows = 0
    chunked_samples = 0
    filtered_chunks = 0
    with out_src_path.open("w", encoding="utf-8", newline="\n") as out_src:
        with out_tgt_path.open("w", encoding="utf-8", newline="\n") as out_tgt:
            iterator = _iter_parallel_lines(src_path, tgt_path, max_samples)
            if num_workers > 0:
                LOGGER.info("Using %s CPU preprocess workers for split=%s.", num_workers, split)
                context = mp.get_context("spawn")
                with context.Pool(
                    processes=num_workers,
                    initializer=_init_worker,
                    initargs=(str(base_model_dir), chunk_config, max_source_length),
                ) as pool:
                    results = pool.imap(_process_pair_worker, iterator, chunksize=16)
                    for rows, chunked, filtered in tqdm(results, total=raw_rows, desc=f"Preprocess {split}"):
                        chunked_samples += chunked
                        filtered_chunks += filtered
                        for clean_chunk, clean_summary in rows:
                            out_src.write(clean_chunk + "\n")
                            out_tgt.write(clean_summary + "\n")
                            kept_rows += 1
            else:
                for source, summary in tqdm(iterator, total=raw_rows, desc=f"Preprocess {split}"):
                    rows, chunked, filtered = _process_pair(
                        source=source,
                        summary=summary,
                        tokenizer=tokenizer,
                        chunk_config=chunk_config,
                        max_source_length=max_source_length,
                    )
                    chunked_samples += chunked
                    filtered_chunks += filtered
                    for clean_chunk, clean_summary in rows:
                        out_src.write(clean_chunk + "\n")
                        out_tgt.write(clean_summary + "\n")
                        kept_rows += 1

    return {
        "input_rows": raw_rows,
        "output_rows": kept_rows,
        "chunked_samples": chunked_samples,
        "filtered_chunks": filtered_chunks,
    }


def main() -> None:
    args = parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(name)s - %(message)s")

    dataset_dir = Path(args.dataset_dir)
    output_dir = Path(args.output_dataset_dir)
    base_model_dir = Path(args.base_model_dir)
    tokenizer = None if args.num_workers > 0 else load_seq2seq_tokenizer(base_model_dir)
    chunk_config = SourceChunkConfig(
        enabled=True,
        overlap_tokens=max(0, args.chunk_overlap_tokens),
        min_sentences_per_chunk=max(1, args.chunk_min_sentences),
        relevance_filter_enabled=args.enable_relevance_filter,
        relevance_top_k=max(1, args.relevance_top_k),
        relevance_min_score=max(0.0, args.relevance_min_score),
    )

    split_names = [item.strip() for item in args.splits.split(",") if item.strip()]
    if not split_names:
        raise ValueError("No splits selected.")

    stats = {}
    for split in split_names:
        stats[split] = _process_split(
            split=split,
            dataset_dir=dataset_dir,
            output_dir=output_dir,
            tokenizer=tokenizer,
            chunk_config=chunk_config,
            max_source_length=args.max_source_length,
            max_samples=_normalize_limit(args.max_samples_per_split),
            num_workers=max(0, args.num_workers),
            base_model_dir=base_model_dir,
        )
        LOGGER.info("Processed split=%s: %s", split, stats[split])

    meta = {
        "timestamp": timestamp(),
        "stage": "chunk_relevant",
        "dataset_dir": str(dataset_dir),
        "output_dataset_dir": str(output_dir),
        "splits": split_names,
        "max_source_length": args.max_source_length,
        "num_workers": max(0, args.num_workers),
        "chunk_overlap_tokens": chunk_config.overlap_tokens,
        "chunk_min_sentences": chunk_config.min_sentences_per_chunk,
        "relevance_filter_enabled": chunk_config.relevance_filter_enabled,
        "relevance_top_k": chunk_config.relevance_top_k,
        "relevance_min_score": chunk_config.relevance_min_score,
        "stats": stats,
    }
    save_json(output_dir / "preprocess_metadata.json", meta)
    LOGGER.info("Saved preprocessed dataset to: %s", output_dir)


if __name__ == "__main__":
    main()
