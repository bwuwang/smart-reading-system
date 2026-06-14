"""Dataset loading utilities for CLTS+ formatted files."""

from dataclasses import dataclass
import logging
from pathlib import Path
import random
from typing import Iterable, Optional

from datasets import Dataset, DatasetDict


@dataclass
class DatasetSampleLimit:
    """Optional sample limits for each split."""

    train: Optional[int] = None
    valid: Optional[int] = None
    test: Optional[int] = None


@dataclass
class DatasetSampleRatio:
    """Random sampling ratios for each split, in range (0, 1]."""

    train: float = 1.0
    valid: float = 1.0
    test: float = 1.0


LOGGER = logging.getLogger(__name__)


def _normalize_ratio(value: float, split_name: str) -> float:
    if value <= 0.0 or value > 1.0:
        raise ValueError(f"{split_name} sample ratio must be in (0, 1], got: {value}")
    return value


def _read_parallel_lines(
    src_path: Path,
    tgt_path: Path,
    max_samples: Optional[int],
    sample_ratio: float,
    seed: int,
    split_name: str,
) -> Dataset:
    rng = random.Random(seed)
    texts = []
    summaries = []
    seen_pairs = 0
    reached_max_samples = False

    with src_path.open("r", encoding="utf-8", errors="ignore") as src_file:
        with tgt_path.open("r", encoding="utf-8", errors="ignore") as tgt_file:
            for src_line, tgt_line in zip(src_file, tgt_file):
                seen_pairs += 1
                src = src_line.strip()
                tgt = tgt_line.strip()
                if not src or not tgt:
                    continue
                if sample_ratio < 1.0 and rng.random() > sample_ratio:
                    continue
                texts.append(src)
                summaries.append(tgt)
                if max_samples is not None and max_samples > 0 and len(texts) >= max_samples:
                    reached_max_samples = True
                    break

            if (not reached_max_samples) and (src_file.readline() or tgt_file.readline()):
                LOGGER.warning(
                    "%s split files are not perfectly aligned in line count: %s / %s",
                    split_name,
                    src_path,
                    tgt_path,
                )

    if not texts:
        raise ValueError(
            f"No valid rows for split={split_name} after sampling. "
            f"Check ratio/max_samples. Files: {src_path} / {tgt_path}"
        )

    LOGGER.info(
        "Loaded split=%s with %s rows (raw pairs scanned=%s, sample_ratio=%.4f, max_samples=%s).",
        split_name,
        len(texts),
        seen_pairs,
        sample_ratio,
        max_samples,
    )
    return Dataset.from_dict({"text": texts, "summary": summaries})


def load_clts_plus_dataset(
    dataset_dir: Path,
    limits: DatasetSampleLimit,
    sample_ratios: Optional[DatasetSampleRatio] = None,
    seed: int = 42,
) -> DatasetDict:
    """Load CLTS+ train/valid/test from parallel src/tgt files."""
    ratios = sample_ratios or DatasetSampleRatio()
    train_ratio = _normalize_ratio(ratios.train, "train")
    valid_ratio = _normalize_ratio(ratios.valid, "valid")
    test_ratio = _normalize_ratio(ratios.test, "test")

    train_set = _read_parallel_lines(
        dataset_dir / "train.src",
        dataset_dir / "train.tgt",
        limits.train,
        train_ratio,
        seed + 11,
        "train",
    )
    valid_set = _read_parallel_lines(
        dataset_dir / "valid.src",
        dataset_dir / "valid.tgt",
        limits.valid,
        valid_ratio,
        seed + 17,
        "validation",
    )
    test_set = _read_parallel_lines(
        dataset_dir / "test.src",
        dataset_dir / "test.tgt",
        limits.test,
        test_ratio,
        seed + 23,
        "test",
    )

    return DatasetDict(
        {
            "train": train_set,
            "validation": valid_set,
            "test": test_set,
        }
    )


def _split_to_files(split_name: str) -> tuple[str, str, str]:
    normalized = split_name.strip().lower()
    if normalized == "validation":
        normalized = "valid"
    if normalized not in {"train", "valid", "test"}:
        raise ValueError(f"Unsupported CLTS+ split: {split_name}")
    dataset_key = "validation" if normalized == "valid" else normalized
    return f"{normalized}.src", f"{normalized}.tgt", dataset_key


def _limit_for_split(limits: DatasetSampleLimit, dataset_key: str) -> Optional[int]:
    if dataset_key == "train":
        return limits.train
    if dataset_key == "validation":
        return limits.valid
    if dataset_key == "test":
        return limits.test
    return None


def _ratio_for_split(ratios: DatasetSampleRatio, dataset_key: str) -> float:
    if dataset_key == "train":
        return _normalize_ratio(ratios.train, "train")
    if dataset_key == "validation":
        return _normalize_ratio(ratios.valid, "validation")
    if dataset_key == "test":
        return _normalize_ratio(ratios.test, "test")
    return 1.0


def _seed_for_split(seed: int, dataset_key: str) -> int:
    if dataset_key == "train":
        return seed + 11
    if dataset_key == "validation":
        return seed + 17
    if dataset_key == "test":
        return seed + 23
    return seed


def load_clts_plus_splits(
    dataset_dir: Path,
    splits: Iterable[str],
    limits: DatasetSampleLimit,
    sample_ratios: Optional[DatasetSampleRatio] = None,
    seed: int = 42,
) -> DatasetDict:
    """Load only selected CLTS+ splits from parallel src/tgt files."""
    ratios = sample_ratios or DatasetSampleRatio()
    loaded = {}
    for split in splits:
        src_name, tgt_name, dataset_key = _split_to_files(split)
        if dataset_key in loaded:
            continue
        loaded[dataset_key] = _read_parallel_lines(
            dataset_dir / src_name,
            dataset_dir / tgt_name,
            _limit_for_split(limits, dataset_key),
            _ratio_for_split(ratios, dataset_key),
            _seed_for_split(seed, dataset_key),
            dataset_key,
        )

    if not loaded:
        raise ValueError("No CLTS+ splits requested.")
    return DatasetDict(loaded)
