"""Build a pseudo-summary reduce dataset for hierarchical summarization.

Stage 2 data:
    original long source -> chunks -> stage-1 model child summaries
    concatenated child summaries -> original full summary

The output is also CLTS+ formatted and can be used by train.py with --dataset-dir.
"""

import argparse
import logging
from pathlib import Path
import sys
from typing import Iterable, Optional

import torch
from tqdm import tqdm
from transformers import AutoModelForSeq2SeqLM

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
    DEFAULT_DATASET_DIR,
    ModelConfig,
    PseudoSummaryConfig,
)
from summary_model.src.utils.io_utils import save_json, timestamp  # noqa: E402
from summary_model.src.utils.model_utils import choose_device, load_seq2seq_tokenizer, resolve_max_source_length  # noqa: E402


LOGGER = logging.getLogger("pegasus.preprocess.pseudo")


def parse_args() -> argparse.Namespace:
    model_defaults = ModelConfig()
    pseudo_defaults = PseudoSummaryConfig()
    parser = argparse.ArgumentParser(description="Build pseudo-summary reduce CLTS+ dataset.")
    parser.add_argument("--dataset-dir", type=str, default=str(DEFAULT_DATASET_DIR))
    parser.add_argument("--output-dataset-dir", type=str, default=str(pseudo_defaults.output_dataset_dir))
    parser.add_argument("--model-path", type=str, default=pseudo_defaults.model_path)
    parser.add_argument("--splits", type=str, default=pseudo_defaults.splits)
    parser.add_argument("--max-samples-per-split", type=int, default=pseudo_defaults.max_samples_per_split)
    parser.add_argument("--max-source-length", type=int, default=model_defaults.max_source_length)
    parser.add_argument("--max-target-length", type=int, default=model_defaults.max_target_length)
    parser.add_argument("--child-summary-max-length", type=int, default=pseudo_defaults.child_summary_max_length)
    parser.add_argument("--reduce-source-max-length", type=int, default=pseudo_defaults.reduce_source_max_length)
    parser.add_argument("--generation-batch-size", type=int, default=pseudo_defaults.generation_batch_size)
    parser.add_argument("--num-beams", type=int, default=model_defaults.num_beams)
    parser.add_argument("--no-repeat-ngram-size", type=int, default=model_defaults.no_repeat_ngram_size)
    parser.add_argument("--chunk-overlap-tokens", type=int, default=64)
    parser.add_argument("--chunk-min-sentences", type=int, default=2)
    parser.add_argument("--relevance-top-k", type=int, default=3)
    parser.add_argument("--relevance-min-score", type=float, default=0.05)
    parser.add_argument("--force-cpu", action=argparse.BooleanOptionalAction, default=pseudo_defaults.force_cpu)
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


def _truncate_text_by_tokens(tokenizer, text: str, max_tokens: int) -> str:
    encoded = tokenizer(text, add_special_tokens=False, truncation=True, max_length=max_tokens)
    token_ids = encoded.get("input_ids", [])
    if token_ids and isinstance(token_ids[0], list):
        token_ids = token_ids[0]
    return tokenizer.decode(token_ids, skip_special_tokens=True, clean_up_tokenization_spaces=False).strip()


def _generate_summaries(
    model,
    tokenizer,
    texts: list[str],
    device,
    max_source_length: int,
    max_target_length: int,
    num_beams: int,
    no_repeat_ngram_size: int,
) -> list[str]:
    if not texts:
        return []
    encoded = tokenizer(
        texts,
        max_length=max_source_length,
        truncation=True,
        padding=True,
        return_tensors="pt",
    )
    encoded = {key: value.to(device) for key, value in encoded.items()}
    with torch.no_grad():
        generated = model.generate(
            **encoded,
            max_length=max_target_length,
            num_beams=num_beams,
            no_repeat_ngram_size=no_repeat_ngram_size,
        )
    return [
        item.strip()
        for item in tokenizer.batch_decode(generated, skip_special_tokens=True)
    ]


def _process_split(
    split: str,
    dataset_dir: Path,
    output_dir: Path,
    model,
    tokenizer,
    device,
    chunk_config: SourceChunkConfig,
    max_source_length: int,
    child_summary_max_length: int,
    reduce_source_max_length: int,
    generation_batch_size: int,
    num_beams: int,
    no_repeat_ngram_size: int,
    max_samples: Optional[int],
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

    output_rows = 0
    total_child_summaries = 0
    with out_src_path.open("w", encoding="utf-8", newline="\n") as out_src:
        with out_tgt_path.open("w", encoding="utf-8", newline="\n") as out_tgt:
            iterator = _iter_parallel_lines(src_path, tgt_path, max_samples)
            for source, summary in tqdm(iterator, total=raw_rows, desc=f"Pseudo {split}"):
                chunks = chunk_source_text(
                    text=source,
                    tokenizer=tokenizer,
                    max_tokens=max_source_length,
                    config=chunk_config,
                )
                if len(chunks) > 1:
                    chunks = filter_relevant_chunks(
                        chunks=chunks,
                        summary_text=summary,
                        top_k=chunk_config.relevance_top_k,
                        min_score=chunk_config.relevance_min_score,
                    )

                child_summaries = []
                safe_batch_size = max(1, generation_batch_size)
                for start in range(0, len(chunks), safe_batch_size):
                    batch_chunks = chunks[start : start + safe_batch_size]
                    batch_summaries = _generate_summaries(
                        model=model,
                        tokenizer=tokenizer,
                        texts=batch_chunks,
                        device=device,
                        max_source_length=max_source_length,
                        max_target_length=child_summary_max_length,
                        num_beams=num_beams,
                        no_repeat_ngram_size=no_repeat_ngram_size,
                    )
                    child_summaries.extend([item for item in batch_summaries if item])

                reduce_source = " ".join(child_summaries).strip()
                reduce_source = _truncate_text_by_tokens(tokenizer, reduce_source, reduce_source_max_length)
                clean_summary = " ".join(summary.split())
                if reduce_source and clean_summary:
                    out_src.write(reduce_source + "\n")
                    out_tgt.write(clean_summary + "\n")
                    output_rows += 1
                    total_child_summaries += len(child_summaries)

    return {
        "input_rows": raw_rows,
        "output_rows": output_rows,
        "total_child_summaries": total_child_summaries,
    }


def main() -> None:
    args = parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(name)s - %(message)s")
    if not args.model_path:
        raise ValueError("--model-path is required for pseudo-summary generation.")

    dataset_dir = Path(args.dataset_dir)
    output_dir = Path(args.output_dataset_dir)
    model_dir = Path(args.model_path)
    tokenizer = load_seq2seq_tokenizer(model_dir)
    model = AutoModelForSeq2SeqLM.from_pretrained(str(model_dir), trust_remote_code=True)
    effective_source_length = resolve_max_source_length(args.max_source_length, model)
    device = choose_device(force_cpu=args.force_cpu)
    model.to(device)
    model.eval()

    chunk_config = SourceChunkConfig(
        enabled=True,
        overlap_tokens=max(0, args.chunk_overlap_tokens),
        min_sentences_per_chunk=max(1, args.chunk_min_sentences),
        relevance_filter_enabled=True,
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
            model=model,
            tokenizer=tokenizer,
            device=device,
            chunk_config=chunk_config,
            max_source_length=effective_source_length,
            child_summary_max_length=args.child_summary_max_length,
            reduce_source_max_length=args.reduce_source_max_length,
            generation_batch_size=args.generation_batch_size,
            num_beams=args.num_beams,
            no_repeat_ngram_size=args.no_repeat_ngram_size,
            max_samples=_normalize_limit(args.max_samples_per_split),
        )
        LOGGER.info("Processed split=%s: %s", split, stats[split])

    meta = {
        "timestamp": timestamp(),
        "stage": "pseudo_summary_reduce",
        "dataset_dir": str(dataset_dir),
        "output_dataset_dir": str(output_dir),
        "model_path": str(model_dir),
        "splits": split_names,
        "max_source_length": effective_source_length,
        "child_summary_max_length": args.child_summary_max_length,
        "reduce_source_max_length": args.reduce_source_max_length,
        "generation_batch_size": args.generation_batch_size,
        "num_beams": args.num_beams,
        "no_repeat_ngram_size": args.no_repeat_ngram_size,
        "chunk_overlap_tokens": chunk_config.overlap_tokens,
        "chunk_min_sentences": chunk_config.min_sentences_per_chunk,
        "relevance_top_k": chunk_config.relevance_top_k,
        "relevance_min_score": chunk_config.relevance_min_score,
        "stats": stats,
    }
    save_json(output_dir / "preprocess_metadata.json", meta)
    LOGGER.info("Saved pseudo-summary dataset to: %s", output_dir)


if __name__ == "__main__":
    main()
