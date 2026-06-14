"""Configuration for the root-level summary pipeline."""

from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Optional


PROJECT_ROOT = Path(__file__).resolve().parents[1]
SUMMARY_MODEL_ROOT = PROJECT_ROOT / "summary_model"
FINAL_MODELS_DIR = SUMMARY_MODEL_ROOT / "models" / "final_models"


@dataclass
class SummaryPipelineConfig:
    """Defaults for summary_pipeline API and pipeline."""

    model_dir: Optional[str] = str(FINAL_MODELS_DIR / "pegasus_clts_lora_merged")
    batch_size: int = 8
    force_cpu: bool = False
    num_beams: int = 4
    summary_mode: str = "quality"  # quality | fast

    chunk_summary_max_length: int = 256
