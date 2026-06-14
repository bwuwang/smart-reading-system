"""Book/chapter summary pipeline built on top of the Pegasus model."""

from summary_pipeline.config import SummaryPipelineConfig
from summary_pipeline.pipeline import (
    BookSummaryPipeline,
    BookSummaryResult,
    ChapterInput,
    ChunkInput,
)

__all__ = [
    "BookSummaryPipeline",
    "BookSummaryResult",
    "ChapterInput",
    "ChunkInput",
    "SummaryPipelineConfig",
]
