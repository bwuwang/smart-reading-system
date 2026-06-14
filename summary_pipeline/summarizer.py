"""Pegasus summary generator wrapper."""

from __future__ import annotations

import logging
from pathlib import Path
from typing import Any, Dict, List, Optional, Sequence

import torch
from transformers import AutoModelForSeq2SeqLM

from summary_model.src.utils.config_pegasus import ModelConfig, PathConfig
from summary_model.src.utils.model_utils import choose_device, load_seq2seq_tokenizer, resolve_max_source_length


LOGGER = logging.getLogger(__name__)


class PegasusSummaryGenerator:
    """Load the merged Pegasus model once and generate summaries in batches."""

    def __init__(
        self,
        model_dir: Optional[Path] = None,
        max_source_length: Optional[int] = None,
        max_target_length: Optional[int] = None,
        num_beams: Optional[int] = None,
        no_repeat_ngram_size: Optional[int] = None,
        batch_size: int = 1,
        force_cpu: bool = False,
    ) -> None:
        model_defaults = ModelConfig()
        path_defaults = PathConfig()
        self.model_dir = Path(model_dir) if model_dir else self._find_latest_merged_model(path_defaults.final_models_dir)
        self.max_source_length = max_source_length or model_defaults.max_source_length
        self.max_target_length = max_target_length or model_defaults.max_target_length
        self.num_beams = num_beams or model_defaults.num_beams
        self.no_repeat_ngram_size = no_repeat_ngram_size or model_defaults.no_repeat_ngram_size
        self.batch_size = max(batch_size, 1)
        self.force_cpu = force_cpu

        LOGGER.info("Loading Pegasus summary model from: %s", self.model_dir)
        self.tokenizer = load_seq2seq_tokenizer(self.model_dir)
        load_kwargs = {
            "trust_remote_code": True,
        }
        # Reduce peak host-memory usage during model loading.
        # Requires accelerate in the runtime env.
        load_kwargs["low_cpu_mem_usage"] = True
        if torch.cuda.is_available() and not force_cpu:
            # Keep weights lighter on GPU path.
            load_kwargs["torch_dtype"] = torch.float16
        try:
            self.model = AutoModelForSeq2SeqLM.from_pretrained(str(self.model_dir), **load_kwargs)
        except OSError as exc:
            msg = str(exc)
            if "os error 1455" in msg.lower() or "页面文件太小" in msg:
                raise RuntimeError(
                    "Model load failed due to insufficient Windows virtual memory (page file). "
                    "Increase page file size and retry."
                ) from exc
            raise
        self.effective_source_length = resolve_max_source_length(self.max_source_length, self.model)
        self.device = choose_device(force_cpu=force_cpu)
        self.model.to(self.device)
        self.model.eval()

    @staticmethod
    def _find_latest_merged_model(final_models_dir: Path) -> Path:
        candidates = [item for item in final_models_dir.glob("*_merged") if item.is_dir()]
        if not candidates:
            raise FileNotFoundError(f"No merged model found under: {final_models_dir}")
        candidates.sort(key=lambda item: item.stat().st_mtime, reverse=True)
        return candidates[0]

    def summarize_one(
        self,
        text: str,
        max_target_length: Optional[int] = None,
        generation_kwargs: Optional[Dict[str, Any]] = None,
    ) -> str:
        return self.summarize_many(
            [text],
            max_target_length=max_target_length,
            generation_kwargs=generation_kwargs,
        )[0]

    def summarize_many(
        self,
        texts: Sequence[str],
        max_target_length: Optional[int] = None,
        generation_kwargs: Optional[Dict[str, Any]] = None,
    ) -> List[str]:
        if not texts:
            return []
        result: List[str] = []
        target_length = max_target_length or self.max_target_length
        kwargs = dict(generation_kwargs or {})
        kwargs.setdefault("num_beams", self.num_beams)
        kwargs.setdefault("no_repeat_ngram_size", self.no_repeat_ngram_size)
        kwargs.setdefault("max_length", target_length)
        for start in range(0, len(texts), self.batch_size):
            batch = [text or "" for text in texts[start : start + self.batch_size]]
            encoded = self.tokenizer(
                batch,
                max_length=self.effective_source_length,
                truncation=True,
                padding=True,
                return_tensors="pt",
            )
            encoded_inputs = {key: value.to(self.device) for key, value in encoded.items()}
            with torch.no_grad():
                generated = self.model.generate(**encoded_inputs, **kwargs)
            decoded = self.tokenizer.batch_decode(generated, skip_special_tokens=True)
            result.extend(item.strip() for item in decoded)
        return result


class ExtractiveFallbackGenerator:
    """Cheap generator used for dry runs and tests without loading Pegasus."""

    def __init__(self, max_chars: int = 220) -> None:
        self.max_chars = max_chars

    def summarize_one(self, text: str, max_target_length: Optional[int] = None) -> str:
        return (text or "").strip()[: self.max_chars]

    def summarize_many(self, texts: Sequence[str], max_target_length: Optional[int] = None) -> List[str]:
        return [self.summarize_one(text, max_target_length=max_target_length) for text in texts]
