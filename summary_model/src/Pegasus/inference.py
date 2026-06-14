"""Inference entrypoint for Pegasus summary generation."""

import argparse
import json
import logging
from pathlib import Path
import sys
from typing import Any, Dict, Tuple

import torch
from peft.peft_model import PeftModel
from transformers import AutoModelForSeq2SeqLM

# Support running this file directly (python summary_model/src/Pegasus/inference.py).
PROJECT_ROOT = Path(__file__).resolve().parents[3]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from summary_model.src.utils.config_pegasus import InferenceConfig, ModelConfig, PathConfig
from summary_model.src.utils.io_utils import read_text_file
from summary_model.src.utils.model_utils import choose_device, load_seq2seq_tokenizer, resolve_max_source_length


LOGGER = logging.getLogger("pegasus.inference")


def _build_paths(args: argparse.Namespace) -> PathConfig:
    models_dir = Path(args.models_dir)
    return PathConfig(
        dataset_dir=Path(args.dataset_dir),
        models_dir=models_dir,
        base_models_dir=Path(args.base_models_dir) if args.base_models_dir else models_dir / "base_models",
        lora_adapters_dir=models_dir / "lora_adapters",
        final_models_dir=Path(args.final_models_dir) if args.final_models_dir else models_dir / "final_models",
        eval_reports_dir=models_dir / "eval_reports",
    )


def _resolve_model_dir(args: argparse.Namespace, paths: PathConfig) -> Path:
    if args.model_dir:
        return Path(args.model_dir)
    return _find_latest_merged_model(paths.final_models_dir)


def log_startup_config(args: argparse.Namespace, paths: PathConfig, model_dir: Path, input_source: str) -> None:
    """Log key inference configuration before loading model/input."""
    LOGGER.info("========== Pegasus inference configuration ==========")
    LOGGER.info("input_source=%s", input_source)
    LOGGER.info("dataset_dir=%s", args.dataset_dir)
    LOGGER.info("dataset_split=%s dataset_index=%s", args.dataset_split, args.dataset_index)
    LOGGER.info("input_file=%s text_provided=%s", args.input_file, bool(args.text))
    LOGGER.info("model_dir=%s", model_dir)
    LOGGER.info("adapter_dir=%s base_model_dir=%s", args.adapter_dir, args.base_model_dir)
    LOGGER.info("models_dir=%s final_models_dir=%s", paths.models_dir, paths.final_models_dir)
    LOGGER.info(
        "generation: max_source=%s max_target=%s num_beams=%s no_repeat_ngram=%s temperature=%s top_p=%s",
        args.max_source_length,
        args.max_target_length,
        args.num_beams,
        args.no_repeat_ngram_size,
        args.temperature,
        args.top_p,
    )
    LOGGER.info("force_cpu=%s json_output=%s", args.force_cpu, args.json_output)
    LOGGER.info("=====================================================")


def parse_args() -> argparse.Namespace:
    path_defaults = PathConfig()
    model_defaults = ModelConfig()
    inference_defaults = InferenceConfig()
    parser = argparse.ArgumentParser(description="Run Pegasus summary inference")
    parser.add_argument("--text", type=str, default=None, help="Input text.")
    parser.add_argument("--input-file", type=str, default=None, help="Input file path.")
    parser.add_argument("--dataset-dir", type=str, default=str(inference_defaults.dataset_dir))
    parser.add_argument("--dataset-split", type=str, default=inference_defaults.dataset_split)
    parser.add_argument("--dataset-index", type=int, default=inference_defaults.dataset_index)
    parser.add_argument("--models-dir", type=str, default=str(path_defaults.models_dir))
    parser.add_argument("--base-models-dir", type=str, default=None)
    parser.add_argument("--final-models-dir", type=str, default=None)
    parser.add_argument("--model-dir", type=str, default=inference_defaults.model_dir, help="Merged model directory.")
    parser.add_argument(
        "--base-model-dir",
        type=str,
        default=inference_defaults.base_model_dir,
        help="Base model directory when using adapter.",
    )
    parser.add_argument(
        "--adapter-dir",
        type=str,
        default=inference_defaults.adapter_dir,
        help="Optional LoRA adapter directory.",
    )
    parser.add_argument("--max-source-length", type=int, default=model_defaults.max_source_length)
    parser.add_argument("--max-target-length", type=int, default=model_defaults.max_target_length)
    parser.add_argument("--num-beams", type=int, default=model_defaults.num_beams)
    parser.add_argument("--no-repeat-ngram-size", type=int, default=model_defaults.no_repeat_ngram_size)
    parser.add_argument("--temperature", type=float, default=inference_defaults.temperature)
    parser.add_argument("--top-p", type=float, default=inference_defaults.top_p)
    parser.add_argument("--force-cpu", action=argparse.BooleanOptionalAction, default=inference_defaults.force_cpu)
    parser.add_argument(
        "--json-output",
        action=argparse.BooleanOptionalAction,
        default=inference_defaults.json_output,
    )
    return parser.parse_args()


def _find_latest_merged_model(final_models_dir: Path) -> Path:
    candidates = [item for item in final_models_dir.glob("*_merged") if item.is_dir()]
    if not candidates:
        raise FileNotFoundError(f"No merged model found under: {final_models_dir}")
    candidates.sort(key=lambda p: p.stat().st_mtime, reverse=True)
    return candidates[0]


def _load_text(args: argparse.Namespace) -> str:
    if args.text:
        return args.text.strip()
    if args.input_file:
        return read_text_file(Path(args.input_file)).strip()
    if args.dataset_index is not None and args.dataset_index >= 0:
        src_path = Path(args.dataset_dir) / f"{args.dataset_split}.src"
        if args.dataset_split == "validation":
            src_path = Path(args.dataset_dir) / "valid.src"
        if not src_path.exists():
            raise FileNotFoundError(f"Dataset source file not found: {src_path}")
        with src_path.open("r", encoding="utf-8", errors="ignore") as src_file:
            for index, line in enumerate(src_file):
                if index == args.dataset_index:
                    text = line.strip()
                    if not text:
                        raise ValueError(f"Dataset sample is empty: split={args.dataset_split}, index={args.dataset_index}")
                    LOGGER.info(
                        "Loaded inference text from dataset: dir=%s, split=%s, index=%s",
                        args.dataset_dir,
                        args.dataset_split,
                        args.dataset_index,
                    )
                    return text
        raise IndexError(f"dataset_index out of range: {args.dataset_index} for {src_path}")
    raise ValueError("Please provide --text, --input-file, or --dataset-index >= 0.")


def _describe_input_source(args: argparse.Namespace) -> str:
    if args.text:
        return "text"
    if args.input_file:
        return f"input_file:{args.input_file}"
    if args.dataset_index is not None and args.dataset_index >= 0:
        return f"dataset:{args.dataset_dir}:{args.dataset_split}[{args.dataset_index}]"
    return "missing"


def _load_model_and_tokenizer(args: argparse.Namespace) -> Tuple[Any, Any]:
    paths = _build_paths(args)
    model_dir = _resolve_model_dir(args, paths)

    if args.adapter_dir:
        if not args.base_model_dir:
            fallback = paths.base_models_dir / "Randeng-Pegasus-523M-Summary-Chinese-V1"
            if not fallback.exists():
                raise FileNotFoundError("Using --adapter-dir requires --base-model-dir or existing default base model.")
            base_model_dir = fallback
        else:
            base_model_dir = Path(args.base_model_dir)

        tokenizer = load_seq2seq_tokenizer(base_model_dir)
        base_model = AutoModelForSeq2SeqLM.from_pretrained(str(base_model_dir), trust_remote_code=True)
        model = PeftModel.from_pretrained(base_model, args.adapter_dir)
        LOGGER.info("Loaded base model + adapter from %s + %s", base_model_dir, args.adapter_dir)
        return model, tokenizer

    tokenizer = load_seq2seq_tokenizer(model_dir)
    model = AutoModelForSeq2SeqLM.from_pretrained(str(model_dir), trust_remote_code=True)
    LOGGER.info("Loaded merged model from: %s", model_dir)
    return model, tokenizer


def main() -> None:
    args = parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(name)s - %(message)s")

    paths = _build_paths(args)
    model_dir = _resolve_model_dir(args, paths)
    log_startup_config(
        args=args,
        paths=paths,
        model_dir=model_dir,
        input_source=_describe_input_source(args),
    )
    text = _load_text(args)
    model, tokenizer = _load_model_and_tokenizer(args)
    effective_source_length = resolve_max_source_length(args.max_source_length, model)

    device = choose_device(force_cpu=args.force_cpu)
    model.to(device)
    model.eval()

    encoded = tokenizer(
        text,
        max_length=effective_source_length,
        truncation=True,
        return_tensors="pt",
    )
    encoded_inputs: Dict[str, torch.Tensor] = {key: value.to(device) for key, value in encoded.items()}

    with torch.no_grad():
        generated = model.generate(
            **encoded_inputs,
            max_length=args.max_target_length,
            num_beams=args.num_beams,
            do_sample=args.temperature != 1.0 or args.top_p < 1.0,
            temperature=args.temperature,
            top_p=args.top_p,
            no_repeat_ngram_size=args.no_repeat_ngram_size,
        )
    summary = tokenizer.decode(generated[0], skip_special_tokens=True)

    if args.json_output:
        print(json.dumps({"summary": summary}, ensure_ascii=False, indent=2))
        return
    print(summary)


if __name__ == "__main__":
    main()
