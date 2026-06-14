"""Evaluation entrypoint for Pegasus summary model."""

import argparse
import logging
from pathlib import Path
import sys
from typing import Any, Dict, List

import torch
from tqdm import tqdm
from transformers import AutoModelForSeq2SeqLM

# Support running this file directly (python summary_model/src/Pegasus/evaluate.py).
PROJECT_ROOT = Path(__file__).resolve().parents[3]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from summary_model.src.utils.config_pegasus import (
    EvaluationConfig,
    ModelConfig,
    PathConfig,
)
from summary_model.src.utils.dataset_pegasus import DatasetSampleLimit, load_clts_plus_splits
from summary_model.src.utils.io_utils import save_json, timestamp
from summary_model.src.utils.metrics_pegasus import compute_bertscore, compute_bleu, compute_rouge
from summary_model.src.utils.model_utils import choose_device, load_seq2seq_tokenizer, resolve_max_source_length


LOGGER = logging.getLogger("pegasus.evaluate")


def log_startup_config(args: argparse.Namespace, paths: PathConfig, model_dir: Path) -> None:
    """Log key evaluation configuration before loading data/model."""
    LOGGER.info("========== Pegasus evaluation configuration ==========")
    LOGGER.info("dataset_dir=%s", paths.dataset_dir)
    LOGGER.info("loaded_split=test")
    LOGGER.info("model_path=%s", model_dir)
    LOGGER.info("eval_reports_dir=%s", paths.eval_reports_dir)
    LOGGER.info("max_test_samples=%s", args.max_test_samples)
    LOGGER.info(
        "generation: max_source=%s max_target=%s num_beams=%s no_repeat_ngram=%s",
        args.max_source_length,
        args.max_target_length,
        args.num_beams,
        args.no_repeat_ngram_size,
    )
    LOGGER.info(
        "metrics: compute_bertscore=%s bertscore_model=%s bertscore_batch=%s idf=%s",
        args.compute_bertscore,
        args.bertscore_model_type,
        args.bertscore_batch_size,
        args.bertscore_idf,
    )
    LOGGER.info("force_cpu=%s report_name=%s", args.force_cpu, args.report_name)
    LOGGER.info("======================================================")


def parse_args() -> argparse.Namespace:
    path_defaults = PathConfig()
    model_defaults = ModelConfig()
    eval_defaults = EvaluationConfig()
    parser = argparse.ArgumentParser(description="Evaluate Pegasus model on CLTS+ test set")
    parser.add_argument("--dataset-dir", type=str, default=str(eval_defaults.dataset_dir))
    parser.add_argument("--models-dir", type=str, default=str(path_defaults.models_dir))
    parser.add_argument("--final-models-dir", type=str, default=None)
    parser.add_argument("--eval-reports-dir", type=str, default=None)
    parser.add_argument("--model-path", type=str, default=None, help="Merged model directory to evaluate.")
    parser.add_argument(
        "--model-dir",
        type=str,
        default=None,
        help="Backward-compatible alias for --model-path.",
    )
    parser.add_argument("--max-test-samples", type=int, default=eval_defaults.max_test_samples)
    parser.add_argument("--max-source-length", type=int, default=model_defaults.max_source_length)
    parser.add_argument("--max-target-length", type=int, default=model_defaults.max_target_length)
    parser.add_argument("--num-beams", type=int, default=model_defaults.num_beams)
    parser.add_argument("--no-repeat-ngram-size", type=int, default=model_defaults.no_repeat_ngram_size)
    parser.add_argument(
        "--compute-bertscore",
        action=argparse.BooleanOptionalAction,
        default=eval_defaults.compute_bertscore,
        help="Compute BERTScore in addition to ROUGE/BLEU.",
    )
    parser.add_argument(
        "--disable-bertscore",
        action="store_false",
        dest="compute_bertscore",
        default=argparse.SUPPRESS,
        help="Backward-compatible alias for --no-compute-bertscore.",
    )
    parser.add_argument("--bertscore-model-type", type=str, default=eval_defaults.bertscore_model_type)
    parser.add_argument("--bertscore-lang", type=str, default=eval_defaults.bertscore_lang)
    parser.add_argument("--bertscore-batch-size", type=int, default=eval_defaults.bertscore_batch_size)
    parser.add_argument("--bertscore-idf", action=argparse.BooleanOptionalAction, default=eval_defaults.bertscore_idf)
    parser.add_argument("--force-cpu", action=argparse.BooleanOptionalAction, default=eval_defaults.force_cpu)
    parser.add_argument("--report-name", type=str, default=eval_defaults.report_name)
    return parser.parse_args()


def _find_latest_merged_model(final_models_dir: Path) -> Path:
    candidates = [item for item in final_models_dir.glob("*_merged") if item.is_dir()]
    if not candidates:
        raise FileNotFoundError(f"No merged model found under: {final_models_dir}")
    candidates.sort(key=lambda p: p.stat().st_mtime, reverse=True)
    return candidates[0]


def _normalize_limit(value: int):
    return None if value is None or value <= 0 else value


def main() -> None:
    args = parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(name)s - %(message)s")

    paths = PathConfig(
        dataset_dir=Path(args.dataset_dir),
        models_dir=Path(args.models_dir),
        base_models_dir=Path(args.models_dir) / "base_models",
        lora_adapters_dir=Path(args.models_dir) / "lora_adapters",
        final_models_dir=Path(args.final_models_dir) if args.final_models_dir else Path(args.models_dir) / "final_models",
        eval_reports_dir=Path(args.eval_reports_dir) if args.eval_reports_dir else Path(args.models_dir) / "eval_reports",
    )
    paths.ensure_dirs()

    eval_defaults = EvaluationConfig()
    model_path = args.model_path or args.model_dir or eval_defaults.model_path or eval_defaults.model_dir
    model_dir = Path(model_path) if model_path else _find_latest_merged_model(paths.final_models_dir)
    log_startup_config(args=args, paths=paths, model_dir=model_dir)
    dataset = load_clts_plus_splits(
        dataset_dir=paths.dataset_dir,
        splits=["test"],
        limits=DatasetSampleLimit(train=1, valid=1, test=_normalize_limit(args.max_test_samples)),
    )
    test_set = dataset["test"]
    LOGGER.info("Loaded test set size: %s", len(test_set))

    tokenizer = load_seq2seq_tokenizer(model_dir)
    model = AutoModelForSeq2SeqLM.from_pretrained(str(model_dir), trust_remote_code=True)
    effective_source_length = resolve_max_source_length(args.max_source_length, model)
    device = choose_device(force_cpu=args.force_cpu)
    model.to(device)
    model.eval()

    references: List[str] = []
    predictions: List[str] = []

    for item in tqdm(test_set, desc="Evaluating"):
        item_dict: Dict[str, Any] = dict(item)
        encoded = tokenizer(
            item_dict["text"],
            max_length=effective_source_length,
            truncation=True,
            return_tensors="pt",
        )
        encoded = {key: value.to(device) for key, value in encoded.items()}
        with torch.no_grad():
            generated = model.generate(
                **encoded,
                max_length=args.max_target_length,
                num_beams=args.num_beams,
                no_repeat_ngram_size=args.no_repeat_ngram_size,
            )
        pred = tokenizer.decode(generated[0], skip_special_tokens=True)
        references.append(item_dict["summary"])
        predictions.append(pred)

    rouge = compute_rouge(references=references, predictions=predictions)
    bleu = compute_bleu(references=references, predictions=predictions)
    bertscore = None
    if args.compute_bertscore:
        try:
            bertscore = compute_bertscore(
                references=references,
                predictions=predictions,
                model_type=args.bertscore_model_type,
                lang=args.bertscore_lang,
                batch_size=args.bertscore_batch_size,
                use_idf=args.bertscore_idf,
                device=str(device),
            )
        except Exception as exc:  # noqa: BLE001
            bertscore = {
                "error": str(exc),
                "model_type": args.bertscore_model_type,
                "lang": args.bertscore_lang,
                "idf": args.bertscore_idf,
            }
            LOGGER.warning("BERTScore failed and was skipped in report: %s", exc)

    report = {
        "report_time": timestamp(),
        "model_dir": str(model_dir),
        "dataset_dir": str(paths.dataset_dir),
        "test_samples": len(test_set),
        "max_source_length": effective_source_length,
        "max_target_length": args.max_target_length,
        "num_beams": args.num_beams,
        "no_repeat_ngram_size": args.no_repeat_ngram_size,
        "rouge": rouge,
        "bleu": bleu,
        "bertscore": bertscore,
    }
    paths.eval_reports_dir.mkdir(parents=True, exist_ok=True)
    report_path = paths.eval_reports_dir / f"{args.report_name}_{timestamp()}.json"
    save_json(report_path, report)

    LOGGER.info(
        "ROUGE-1 P/R/F1: %.6f / %.6f / %.6f",
        rouge["rouge1_precision"],
        rouge["rouge1_recall"],
        rouge["rouge1_f1"],
    )
    LOGGER.info(
        "ROUGE-2 P/R/F1: %.6f / %.6f / %.6f",
        rouge["rouge2_precision"],
        rouge["rouge2_recall"],
        rouge["rouge2_f1"],
    )
    LOGGER.info(
        "ROUGE-L P/R/F1: %.6f / %.6f / %.6f",
        rouge["rougeL_precision"],
        rouge["rougeL_recall"],
        rouge["rougeL_f1"],
    )
    LOGGER.info(
        "BLEU-1/2/3/4: %.6f / %.6f / %.6f / %.6f",
        bleu["bleu1"],
        bleu["bleu2"],
        bleu["bleu3"],
        bleu["bleu4"],
    )
    if bertscore and "f1" in bertscore:
        LOGGER.info(
            "BERTScore P/R/F1: %.6f / %.6f / %.6f (model=%s)",
            bertscore["precision"],
            bertscore["recall"],
            bertscore["f1"],
            bertscore["model_type"],
        )
    LOGGER.info("Saved report: %s", report_path)


if __name__ == "__main__":
    main()
