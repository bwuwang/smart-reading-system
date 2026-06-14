"""LoRA fine-tuning entrypoint for Pegasus on CLTS+ dataset."""

import argparse
import inspect
import logging
import math
import os
from pathlib import Path
import re
import sys
from typing import Any, Dict, Optional, cast

import torch
from datasets import Dataset, DatasetDict
from peft import LoraConfig, TaskType, get_peft_model
from transformers import (
    AutoModelForSeq2SeqLM,
    EarlyStoppingCallback,
    PreTrainedTokenizerBase,
    Seq2SeqTrainer,
    Seq2SeqTrainingArguments,
)

# Support running this file directly (python summary_model/src/Pegasus/train.py).
PROJECT_ROOT = Path(__file__).resolve().parents[3]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from summary_model.src.utils.config_pegasus import (
    ModelConfig,
    PathConfig,
    TrainingConfig,
)
from summary_model.src.utils.chunking_pegasus import SourceChunkConfig, chunk_source_text, filter_relevant_chunks
from summary_model.src.utils.dataset_pegasus import DatasetSampleLimit, DatasetSampleRatio, load_clts_plus_splits
from summary_model.src.utils.io_utils import save_json, set_seed, timestamp
from summary_model.src.utils.model_utils import (
    copy_tokenizer_support_files,
    ensure_base_model,
    get_effective_tokenizer_vocab_size,
    load_seq2seq_tokenizer,
    resolve_max_source_length,
    resolve_lora_target_modules,
)


LOGGER = logging.getLogger("pegasus.train")


def log_startup_config(
    args: argparse.Namespace,
    train_dataset_dir: Path,
    validation_dataset_dir: Path,
    paths: PathConfig,
    base_model_dir: Path,
    needs_validation: bool,
) -> None:
    """Log key train configuration before loading data/model."""
    LOGGER.info("========== Pegasus LoRA training configuration ==========")
    LOGGER.info("train_dataset_dir=%s", train_dataset_dir)
    LOGGER.info("validation_dataset_dir=%s", validation_dataset_dir if needs_validation else "not_loaded")
    LOGGER.info("test_dataset_dir=not_loaded")
    LOGGER.info("models_dir=%s", paths.models_dir)
    LOGGER.info("base_model_dir=%s", base_model_dir)
    LOGGER.info("lora_adapters_dir=%s", paths.lora_adapters_dir)
    LOGGER.info("final_models_dir=%s", paths.final_models_dir)
    LOGGER.info("output_name=%s", args.output_name)
    LOGGER.info("auto_resume_from_latest=%s resume_from_checkpoint=%s", args.auto_resume_from_latest, args.resume_from_checkpoint)
    LOGGER.info(
        "sampling: train_ratio=%.4f valid_ratio=%.4f max_train=%s max_valid=%s",
        args.train_sample_ratio,
        args.valid_sample_ratio,
        args.max_train_samples,
        args.max_valid_samples,
    )
    LOGGER.info(
        "length/generation: max_source=%s max_target=%s num_beams=%s no_repeat_ngram=%s",
        args.max_source_length,
        args.max_target_length,
        args.num_beams,
        args.no_repeat_ngram_size,
    )
    LOGGER.info(
        "training: epochs=%s max_steps=%s batch=%s eval_batch=%s grad_accum=%s lr=%s",
        args.epochs,
        args.max_steps,
        args.train_batch_size,
        args.eval_batch_size,
        args.grad_accum,
        args.learning_rate,
    )
    if args.max_steps and args.max_steps > 0:
        LOGGER.warning(
            "max_steps=%s is enabled and will stop training by optimizer steps before all epochs finish.",
            args.max_steps,
        )
    if args.evaluation_strategy == "epoch":
        LOGGER.info("Evaluation will run once at the end of every epoch.")
    elif args.evaluation_strategy == "steps":
        LOGGER.info("Evaluation will run every %s optimizer steps.", args.eval_steps)
    else:
        LOGGER.info("Evaluation is disabled; validation split will not be loaded.")
    LOGGER.info(
        "eval/save: evaluation_strategy=%s save_strategy=%s eval_steps=%s save_steps=%s early_stopping=%s",
        args.evaluation_strategy,
        args.save_strategy,
        args.eval_steps,
        args.save_steps,
        args.early_stopping_enabled,
    )
    LOGGER.info(
        "runtime: fp16=%s bf16=%s gradient_checkpointing=%s dataloader_workers=%s force_cpu=%s",
        args.fp16,
        args.bf16,
        args.gradient_checkpointing,
        args.dataloader_num_workers,
        args.force_cpu,
    )
    LOGGER.info(
        "online_chunking=%s overlap=%s min_sentences=%s relevance_filter=%s top_k=%s min_score=%s",
        args.enable_source_chunking,
        args.chunk_overlap_tokens,
        args.chunk_min_sentences,
        args.chunk_relevance_filter_enabled,
        args.chunk_relevance_top_k,
        args.chunk_relevance_min_score,
    )
    LOGGER.info("=========================================================")


def parse_args() -> argparse.Namespace:
    path_defaults = PathConfig()
    model_defaults = ModelConfig()
    train_defaults = TrainingConfig()

    parser = argparse.ArgumentParser(description="Fine-tune Pegasus with LoRA on CLTS+")
    default_train_dataset_dir = getattr(train_defaults, "dataset_dir", path_defaults.dataset_dir)
    parser.add_argument("--dataset-dir", type=str, default=None, help="Backward-compatible alias for --train-dataset-dir.")
    parser.add_argument("--train-dataset-dir", type=str, default=str(default_train_dataset_dir))
    parser.add_argument(
        "--validation-dataset-dir",
        type=str,
        default=str(train_defaults.validation_dataset_dir) if getattr(train_defaults, "validation_dataset_dir", None) else None,
    )
    parser.add_argument("--models-dir", type=str, default=str(path_defaults.models_dir))
    parser.add_argument("--base-models-dir", type=str, default=None)
    parser.add_argument("--lora-adapters-dir", type=str, default=None)
    parser.add_argument("--final-models-dir", type=str, default=None)
    parser.add_argument("--model-id", type=str, default=model_defaults.modelscope_model_id)
    parser.add_argument("--base-model-dir", type=str, default=None)
    parser.add_argument("--force-download", action=argparse.BooleanOptionalAction, default=train_defaults.force_download)
    parser.add_argument(
        "--resume-from-checkpoint",
        type=str,
        default=train_defaults.resume_from_checkpoint,
        help="Resume from a specific checkpoint directory (e.g. .../checkpoint-1200).",
    )
    parser.add_argument(
        "--auto-resume-from-latest",
        action=argparse.BooleanOptionalAction,
        default=train_defaults.auto_resume_from_latest_checkpoint,
        help="Automatically resume from the latest checkpoint under output checkpoint directory.",
    )
    parser.add_argument("--output-name", type=str, default=train_defaults.output_name)
    parser.add_argument("--epochs", type=int, default=train_defaults.num_train_epochs)
    parser.add_argument("--max-steps", type=int, default=train_defaults.max_steps)
    parser.add_argument("--train-batch-size", type=int, default=train_defaults.per_device_train_batch_size)
    parser.add_argument("--eval-batch-size", type=int, default=train_defaults.per_device_eval_batch_size)
    parser.add_argument("--grad-accum", type=int, default=train_defaults.gradient_accumulation_steps)
    parser.add_argument("--learning-rate", type=float, default=train_defaults.learning_rate)
    parser.add_argument("--weight-decay", type=float, default=train_defaults.weight_decay)
    parser.add_argument("--warmup-ratio", type=float, default=train_defaults.warmup_ratio)
    parser.add_argument("--lr-scheduler-type", type=str, default=train_defaults.lr_scheduler_type)
    parser.add_argument("--optim", type=str, default=train_defaults.optim)
    parser.add_argument("--max-source-length", type=int, default=model_defaults.max_source_length)
    parser.add_argument("--max-target-length", type=int, default=model_defaults.max_target_length)
    parser.add_argument("--num-beams", type=int, default=model_defaults.num_beams)
    parser.add_argument("--no-repeat-ngram-size", type=int, default=model_defaults.no_repeat_ngram_size)
    parser.add_argument("--lora-r", type=int, default=model_defaults.lora_r)
    parser.add_argument("--lora-alpha", type=int, default=model_defaults.lora_alpha)
    parser.add_argument("--lora-dropout", type=float, default=model_defaults.lora_dropout)
    parser.add_argument(
        "--target-modules",
        type=str,
        default=",".join(model_defaults.target_modules),
        help="Comma-separated module names for LoRA.",
    )
    parser.add_argument("--max-train-samples", type=int, default=train_defaults.max_train_samples)
    parser.add_argument("--max-valid-samples", type=int, default=train_defaults.max_valid_samples)
    parser.add_argument("--max-test-samples", type=int, default=train_defaults.max_test_samples)
    parser.add_argument("--train-sample-ratio", type=float, default=train_defaults.train_sample_ratio)
    parser.add_argument("--valid-sample-ratio", type=float, default=train_defaults.valid_sample_ratio)
    parser.add_argument("--test-sample-ratio", type=float, default=train_defaults.test_sample_ratio)
    parser.add_argument(
        "--enable-source-chunking",
        action=argparse.BooleanOptionalAction,
        default=train_defaults.enable_source_chunking,
        help="Split overlong training samples into source chunks before tokenization.",
    )
    parser.add_argument(
        "--chunk-overlap-tokens",
        type=int,
        default=train_defaults.chunk_overlap_tokens,
        help="Token overlap between adjacent chunks when source chunking is enabled.",
    )
    parser.add_argument(
        "--chunk-min-sentences",
        type=int,
        default=train_defaults.chunk_min_sentences,
        help="Minimum sentence count before overlap carryover is applied in chunking.",
    )
    parser.add_argument(
        "--chunk-relevance-filter-enabled",
        action=argparse.BooleanOptionalAction,
        default=train_defaults.chunk_relevance_filter_enabled,
        help="Keep only chunks most related to the full summary.",
    )
    parser.add_argument("--chunk-relevance-top-k", type=int, default=train_defaults.chunk_relevance_top_k)
    parser.add_argument("--chunk-relevance-min-score", type=float, default=train_defaults.chunk_relevance_min_score)
    parser.add_argument("--logging-steps", type=int, default=train_defaults.logging_steps)
    parser.add_argument("--evaluation-strategy", type=str, default=train_defaults.evaluation_strategy)
    parser.add_argument("--save-strategy", type=str, default=train_defaults.save_strategy)
    parser.add_argument("--eval-steps", type=int, default=train_defaults.eval_steps)
    parser.add_argument("--save-steps", type=int, default=train_defaults.save_steps)
    parser.add_argument("--save-total-limit", type=int, default=train_defaults.save_total_limit)
    parser.add_argument(
        "--predict-with-generate",
        action=argparse.BooleanOptionalAction,
        default=train_defaults.predict_with_generate,
    )
    parser.add_argument("--dataloader-num-workers", type=int, default=train_defaults.dataloader_num_workers)
    parser.add_argument(
        "--auto-find-batch-size",
        action=argparse.BooleanOptionalAction,
        default=train_defaults.auto_find_batch_size,
    )
    parser.add_argument(
        "--gradient-checkpointing",
        action=argparse.BooleanOptionalAction,
        default=train_defaults.gradient_checkpointing,
    )
    parser.add_argument("--fp16", action=argparse.BooleanOptionalAction, default=train_defaults.fp16)
    parser.add_argument("--bf16", action=argparse.BooleanOptionalAction, default=train_defaults.bf16)
    parser.add_argument("--report-to", type=str, default=",".join(train_defaults.report_to))
    parser.add_argument(
        "--early-stopping-enabled",
        action=argparse.BooleanOptionalAction,
        default=train_defaults.early_stopping_enabled,
    )
    parser.add_argument("--early-stopping-patience", type=int, default=train_defaults.early_stopping_patience)
    parser.add_argument("--early-stopping-threshold", type=float, default=train_defaults.early_stopping_threshold)
    parser.add_argument(
        "--load-best-model-at-end",
        action=argparse.BooleanOptionalAction,
        default=train_defaults.load_best_model_at_end,
    )
    parser.add_argument("--metric-for-best-model", type=str, default=train_defaults.metric_for_best_model)
    parser.add_argument(
        "--greater-is-better",
        action=argparse.BooleanOptionalAction,
        default=train_defaults.greater_is_better,
    )
    parser.add_argument("--seed", type=int, default=train_defaults.seed)
    parser.add_argument("--force-cpu", action=argparse.BooleanOptionalAction, default=train_defaults.force_cpu)
    return parser.parse_args()


def _normalize_limit(value: int) -> Optional[int]:
    return None if value is None or value <= 0 else value


def _find_latest_checkpoint(checkpoint_root: Path) -> Optional[Path]:
    """Find latest HF Trainer checkpoint-* directory by global step."""
    if not checkpoint_root.exists():
        return None

    candidates = []
    for path in checkpoint_root.glob("checkpoint-*"):
        if not path.is_dir():
            continue
        match = re.match(r"^checkpoint-(\d+)$", path.name)
        if not match:
            continue
        trainer_state = path / "trainer_state.json"
        if not trainer_state.exists():
            continue
        candidates.append((int(match.group(1)), path))

    if not candidates:
        return None
    candidates.sort(key=lambda item: item[0], reverse=True)
    return candidates[0][1]


def maybe_chunk_train_split(
    dataset: DatasetDict,
    tokenizer: PreTrainedTokenizerBase,
    max_source_length: int,
    chunk_config: SourceChunkConfig,
) -> DatasetDict:
    """Optionally expand overlong train samples into multiple chunks."""
    if not chunk_config.enabled:
        return dataset

    train_set = dataset["train"]
    train_texts: list[str] = []
    train_summaries: list[str] = []
    chunked_samples = 0
    expanded_rows = 0
    filtered_chunks = 0

    source_texts = cast(list[str], train_set["text"])
    target_summaries = cast(list[str], train_set["summary"])

    for source_text, target_summary in zip(source_texts, target_summaries):
        chunks = chunk_source_text(
            text=source_text,
            tokenizer=tokenizer,
            max_tokens=max_source_length,
            config=chunk_config,
        )
        if len(chunks) > 1:
            chunked_samples += 1
            original_chunk_count = len(chunks)
            if chunk_config.relevance_filter_enabled:
                chunks = filter_relevant_chunks(
                    chunks=chunks,
                    summary_text=target_summary,
                    top_k=chunk_config.relevance_top_k,
                    min_score=chunk_config.relevance_min_score,
                )
                filtered_chunks += max(0, original_chunk_count - len(chunks))
            expanded_rows += len(chunks) - 1
        for chunk_text in chunks:
            train_texts.append(chunk_text)
            train_summaries.append(target_summary)

    chunked_train_set = Dataset.from_dict({"text": train_texts, "summary": train_summaries})
    LOGGER.info(
        "Applied source chunking on train split: original=%s, chunked=%s, "
        "samples_chunked=%s, expanded_rows=%s, filtered_chunks=%s, "
        "overlap_tokens=%s, min_sentences=%s, relevance_filter=%s, top_k=%s, min_score=%.4f",
        len(train_set),
        len(chunked_train_set),
        chunked_samples,
        expanded_rows,
        filtered_chunks,
        chunk_config.overlap_tokens,
        chunk_config.min_sentences_per_chunk,
        chunk_config.relevance_filter_enabled,
        chunk_config.relevance_top_k,
        chunk_config.relevance_min_score,
    )

    result = {"train": chunked_train_set}
    if "validation" in dataset:
        result["validation"] = dataset["validation"]
    return DatasetDict(result)


def build_tokenized_dataset(
    dataset: DatasetDict,
    tokenizer: PreTrainedTokenizerBase,
    max_source_length: int,
    max_target_length: int,
) -> DatasetDict:
    """Tokenize train/validation/test dataset splits."""
    pad_token_id = tokenizer.pad_token_id

    def preprocess(batch: Dict[str, list]) -> Dict[str, Any]:
        model_inputs = cast(
            Dict[str, Any],
            tokenizer(
            batch["text"],
            max_length=max_source_length,
            truncation=True,
            padding="max_length",
            ),
        )
        labels = cast(
            Dict[str, Any],
            tokenizer(
            text_target=batch["summary"],
            max_length=max_target_length,
            truncation=True,
            padding="max_length",
            ),
        )
        label_ids = cast(list[list[int]], labels["input_ids"])
        model_inputs["labels"] = [
            [token if token != pad_token_id else -100 for token in row]
            for row in label_ids
        ]
        return model_inputs

    return dataset.map(
        preprocess,
        batched=True,
        remove_columns=dataset["train"].column_names,
        desc="Tokenizing CLTS+",
    )


def main() -> None:
    args = parse_args()
    model_defaults = ModelConfig()

    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s [%(levelname)s] %(name)s - %(message)s",
    )
    set_seed(args.seed)

    models_dir = Path(args.models_dir)
    base_models_dir = Path(args.base_models_dir) if args.base_models_dir else models_dir / "base_models"
    lora_adapters_dir = Path(args.lora_adapters_dir) if args.lora_adapters_dir else models_dir / "lora_adapters"
    final_models_dir = Path(args.final_models_dir) if args.final_models_dir else models_dir / "final_models"
    base_model_dir_arg = (
        Path(args.base_model_dir)
        if args.base_model_dir
        else base_models_dir / model_defaults.preferred_model_dirname
    )
    train_dataset_dir = Path(args.dataset_dir or args.train_dataset_dir)
    validation_dataset_dir = Path(args.validation_dataset_dir) if args.validation_dataset_dir else train_dataset_dir
    paths = PathConfig(
        dataset_dir=train_dataset_dir,
        models_dir=models_dir,
        base_models_dir=base_models_dir,
        lora_adapters_dir=lora_adapters_dir,
        final_models_dir=final_models_dir,
        eval_reports_dir=models_dir / "eval_reports",
    )
    paths.ensure_dirs()
    needs_validation = args.evaluation_strategy != "no"
    log_startup_config(
        args=args,
        train_dataset_dir=train_dataset_dir,
        validation_dataset_dir=validation_dataset_dir,
        paths=paths,
        base_model_dir=base_model_dir_arg,
        needs_validation=needs_validation,
    )

    sample_limits = DatasetSampleLimit(
        train=_normalize_limit(args.max_train_samples),
        valid=_normalize_limit(args.max_valid_samples),
        test=None,
    )
    sample_ratios = DatasetSampleRatio(
        train=args.train_sample_ratio,
        valid=args.valid_sample_ratio,
        test=args.test_sample_ratio,
    )
    base_model_dir = ensure_base_model(
        model_id=args.model_id,
        preferred_dir=base_model_dir_arg,
        base_models_root=paths.base_models_dir,
        force_download=args.force_download,
    )
    train_dataset_dict = load_clts_plus_splits(
        train_dataset_dir,
        splits=["train"],
        limits=sample_limits,
        sample_ratios=sample_ratios,
        seed=args.seed,
    )
    dataset_dict = DatasetDict({"train": train_dataset_dict["train"]})
    if needs_validation:
        validation_dataset_dict = load_clts_plus_splits(
            validation_dataset_dir,
            splits=["valid"],
            limits=sample_limits,
            sample_ratios=sample_ratios,
            seed=args.seed,
        )
        dataset_dict["validation"] = validation_dataset_dict["validation"]
    LOGGER.info(
        "Dataset sampling ratios: train=%.4f, validation=%.4f, test=not_loaded",
        sample_ratios.train,
        sample_ratios.valid,
    )
    LOGGER.info(
        "Dataset loaded: train=%s, validation=%s, test=not_loaded",
        len(dataset_dict["train"]),
        len(dataset_dict["validation"]) if "validation" in dataset_dict else 0,
    )

    tokenizer = load_seq2seq_tokenizer(base_model_dir)
    model = AutoModelForSeq2SeqLM.from_pretrained(
        str(base_model_dir),
        trust_remote_code=True,
    )
    tokenizer_vocab_size = get_effective_tokenizer_vocab_size(tokenizer)
    model_vocab_size = model.get_input_embeddings().num_embeddings
    if tokenizer_vocab_size > model_vocab_size:
        LOGGER.warning(
            "Tokenizer vocab size %s exceeds model embedding size %s; resizing embeddings to %s.",
            tokenizer_vocab_size,
            model_vocab_size,
            tokenizer_vocab_size,
        )
        model.resize_token_embeddings(tokenizer_vocab_size)
    elif tokenizer_vocab_size < model_vocab_size:
        LOGGER.info(
            "Tokenizer vocab size %s is smaller than model embedding size %s; keep model embeddings unchanged.",
            tokenizer_vocab_size,
            model_vocab_size,
        )

    effective_source_length = resolve_max_source_length(args.max_source_length, model)
    chunk_config = SourceChunkConfig(
        enabled=args.enable_source_chunking,
        overlap_tokens=max(0, args.chunk_overlap_tokens),
        min_sentences_per_chunk=max(1, args.chunk_min_sentences),
        relevance_filter_enabled=args.chunk_relevance_filter_enabled,
        relevance_top_k=max(1, args.chunk_relevance_top_k),
        relevance_min_score=max(0.0, args.chunk_relevance_min_score),
    )
    dataset_dict = maybe_chunk_train_split(
        dataset=dataset_dict,
        tokenizer=tokenizer,
        max_source_length=effective_source_length,
        chunk_config=chunk_config,
    )
    LOGGER.info(
        "Dataset for training: train=%s, validation=%s, test=not_loaded",
        len(dataset_dict["train"]),
        len(dataset_dict["validation"]) if "validation" in dataset_dict else 0,
    )

    target_modules = resolve_lora_target_modules(
        model=model,
        candidates=[item.strip() for item in args.target_modules.split(",") if item.strip()],
    )
    LOGGER.info("Using LoRA target modules: %s", target_modules)

    lora_config = LoraConfig(
        r=args.lora_r,
        lora_alpha=args.lora_alpha,
        target_modules=target_modules,
        lora_dropout=args.lora_dropout,
        bias="none",
        task_type=TaskType.SEQ_2_SEQ_LM,
    )
    peft_model = cast(Any, get_peft_model(model, lora_config))
    if args.gradient_checkpointing:
        if hasattr(peft_model, "enable_input_require_grads"):
            peft_model.enable_input_require_grads()
        else:
            def _make_inputs_require_grad(_module: Any, _input: Any, output: Any) -> None:
                output.requires_grad_(True)

            peft_model.get_input_embeddings().register_forward_hook(_make_inputs_require_grad)
        peft_model.config.use_cache = False
    if getattr(peft_model, "generation_config", None) is not None:
        peft_model.generation_config.no_repeat_ngram_size = args.no_repeat_ngram_size
    peft_model.config.no_repeat_ngram_size = args.no_repeat_ngram_size
    peft_model.print_trainable_parameters()

    tokenized = build_tokenized_dataset(
        dataset=dataset_dict,
        tokenizer=tokenizer,
        max_source_length=effective_source_length,
        max_target_length=args.max_target_length,
    )
    train_dataset = cast(Any, tokenized["train"])
    eval_dataset = cast(Any, tokenized["validation"]) if "validation" in tokenized else None

    checkpoint_dir = paths.lora_adapters_dir / f"{args.output_name}_checkpoints"
    use_cuda = torch.cuda.is_available() and not args.force_cpu
    report_to = [item.strip() for item in args.report_to.split(",") if item.strip()]
    fp16_enabled = use_cuda and args.fp16 and not args.bf16
    bf16_enabled = use_cuda and args.bf16
    dataloader_num_workers = args.dataloader_num_workers
    if os.name == "nt" and dataloader_num_workers != 0:
        LOGGER.warning(
            "Windows multiprocessing cannot pickle the local Pegasus tokenizer; "
            "forcing dataloader_num_workers from %s to 0.",
            dataloader_num_workers,
        )
        dataloader_num_workers = 0
    has_validation = eval_dataset is not None
    num_devices = torch.cuda.device_count() if use_cuda else 1
    global_micro_batch_size = max(1, args.train_batch_size) * max(1, num_devices)
    effective_batch_size = global_micro_batch_size * max(1, args.grad_accum)
    micro_batches_per_epoch = math.ceil(len(train_dataset) / global_micro_batch_size)
    optimizer_steps_per_epoch = math.ceil(micro_batches_per_epoch / max(1, args.grad_accum))
    planned_optimizer_steps = args.max_steps if args.max_steps > 0 else optimizer_steps_per_epoch * args.epochs
    LOGGER.info(
        "Batch schedule: train_examples=%s, devices=%s, per_device_batch=%s, grad_accum=%s, "
        "effective_batch=%s, micro_batches_per_epoch~%s, optimizer_steps_per_epoch~%s, planned_optimizer_steps~%s",
        len(train_dataset),
        num_devices,
        args.train_batch_size,
        args.grad_accum,
        effective_batch_size,
        micro_batches_per_epoch,
        optimizer_steps_per_epoch,
        planned_optimizer_steps,
    )
    load_best_model_at_end = args.load_best_model_at_end and args.evaluation_strategy != "no" and has_validation
    if args.load_best_model_at_end and not load_best_model_at_end:
        LOGGER.warning("Disabled load_best_model_at_end because validation is not available or evaluation_strategy is 'no'.")
    training_args = Seq2SeqTrainingArguments(
        output_dir=str(checkpoint_dir),
        num_train_epochs=args.epochs,
        per_device_train_batch_size=args.train_batch_size,
        per_device_eval_batch_size=args.eval_batch_size,
        gradient_accumulation_steps=args.grad_accum,
        learning_rate=args.learning_rate,
        weight_decay=args.weight_decay,
        warmup_ratio=args.warmup_ratio,
        lr_scheduler_type=args.lr_scheduler_type,
        optim=args.optim,
        logging_steps=args.logging_steps,
        eval_strategy=args.evaluation_strategy,
        save_strategy=args.save_strategy,
        eval_steps=args.eval_steps,
        save_steps=args.save_steps,
        save_total_limit=args.save_total_limit,
        predict_with_generate=args.predict_with_generate,
        generation_num_beams=args.num_beams,
        generation_max_length=args.max_target_length,
        remove_unused_columns=False,
        fp16=fp16_enabled,
        bf16=bf16_enabled,
        report_to=report_to,
        dataloader_num_workers=dataloader_num_workers,
        auto_find_batch_size=args.auto_find_batch_size,
        gradient_checkpointing=args.gradient_checkpointing,
        load_best_model_at_end=load_best_model_at_end,
        metric_for_best_model=args.metric_for_best_model,
        greater_is_better=args.greater_is_better,
        label_names=["labels"],
        seed=args.seed,
        max_steps=args.max_steps if args.max_steps > 0 else -1,
    )

    callbacks = []
    if args.early_stopping_enabled and load_best_model_at_end:
        callbacks.append(
            EarlyStoppingCallback(
                early_stopping_patience=args.early_stopping_patience,
                early_stopping_threshold=args.early_stopping_threshold,
            )
        )
        LOGGER.info(
            "Early stopping enabled: patience=%s, threshold=%s, metric=%s, greater_is_better=%s",
            args.early_stopping_patience,
            args.early_stopping_threshold,
            args.metric_for_best_model,
            args.greater_is_better,
        )

    trainer_init_params = inspect.signature(Seq2SeqTrainer.__init__).parameters
    tokenizer_kwarg_name = "processing_class" if "processing_class" in trainer_init_params else "tokenizer"
    trainer = Seq2SeqTrainer(
        model=peft_model,
        args=training_args,
        train_dataset=train_dataset,
        eval_dataset=eval_dataset,
        callbacks=callbacks,
        **{tokenizer_kwarg_name: tokenizer},
    )

    resume_checkpoint: Optional[Path] = None
    if args.resume_from_checkpoint:
        resume_checkpoint = Path(args.resume_from_checkpoint)
        if not resume_checkpoint.exists():
            raise FileNotFoundError(f"resume checkpoint does not exist: {resume_checkpoint}")
    elif args.auto_resume_from_latest:
        resume_checkpoint = _find_latest_checkpoint(checkpoint_dir)

    if resume_checkpoint:
        LOGGER.info("Resuming training from checkpoint: %s", resume_checkpoint)
    else:
        LOGGER.info("No resume checkpoint found. Starting a fresh training run.")

    LOGGER.info("Starting LoRA fine-tuning...")
    train_result = trainer.train(resume_from_checkpoint=str(resume_checkpoint) if resume_checkpoint else None)
    LOGGER.info("Training completed. Final training loss: %.6f", train_result.training_loss)

    adapter_dir = paths.lora_adapters_dir / f"{args.output_name}_adapter"
    adapter_dir.mkdir(parents=True, exist_ok=True)
    peft_model.save_pretrained(str(adapter_dir))
    tokenizer.save_pretrained(str(adapter_dir))
    copied_adapter_files = copy_tokenizer_support_files(base_model_dir, adapter_dir)
    if copied_adapter_files:
        LOGGER.info("Copied tokenizer support files to adapter dir: %s", copied_adapter_files)
    LOGGER.info("Saved LoRA adapter to: %s", adapter_dir)

    final_dir = paths.final_models_dir / f"{args.output_name}_merged"
    final_dir.mkdir(parents=True, exist_ok=True)
    merged_model = cast(Any, peft_model.merge_and_unload())
    merged_model.save_pretrained(str(final_dir))
    tokenizer.save_pretrained(str(final_dir))
    copied_final_files = copy_tokenizer_support_files(base_model_dir, final_dir)
    if copied_final_files:
        LOGGER.info("Copied tokenizer support files to final model dir: %s", copied_final_files)
    LOGGER.info("Saved merged final model to: %s", final_dir)

    meta = {
        "timestamp": timestamp(),
        "dataset_dir": str(train_dataset_dir),
        "train_dataset_dir": str(train_dataset_dir),
        "validation_dataset_dir": str(validation_dataset_dir) if has_validation else None,
        "base_model_dir": str(base_model_dir),
        "adapter_dir": str(adapter_dir),
        "final_model_dir": str(final_dir),
        "model_id": args.model_id,
        "force_download": args.force_download,
        "resume_from_checkpoint": str(resume_checkpoint) if resume_checkpoint else None,
        "auto_resume_from_latest": args.auto_resume_from_latest,
        "train_samples": len(dataset_dict["train"]),
        "valid_samples": len(dataset_dict["validation"]) if "validation" in dataset_dict else 0,
        "test_samples": 0,
        "train_sample_ratio": args.train_sample_ratio,
        "valid_sample_ratio": args.valid_sample_ratio,
        "test_sample_ratio": args.test_sample_ratio,
        "enable_source_chunking": chunk_config.enabled,
        "chunk_overlap_tokens": chunk_config.overlap_tokens,
        "chunk_min_sentences": chunk_config.min_sentences_per_chunk,
        "chunk_relevance_filter_enabled": chunk_config.relevance_filter_enabled,
        "chunk_relevance_top_k": chunk_config.relevance_top_k,
        "chunk_relevance_min_score": chunk_config.relevance_min_score,
        "max_source_length": effective_source_length,
        "max_target_length": args.max_target_length,
        "num_beams": args.num_beams,
        "no_repeat_ngram_size": args.no_repeat_ngram_size,
        "epochs": args.epochs,
        "max_steps": args.max_steps,
        "train_batch_size": args.train_batch_size,
        "eval_batch_size": args.eval_batch_size,
        "grad_accum": args.grad_accum,
        "learning_rate": args.learning_rate,
        "weight_decay": args.weight_decay,
        "warmup_ratio": args.warmup_ratio,
        "lr_scheduler_type": args.lr_scheduler_type,
        "optim": args.optim,
        "evaluation_strategy": args.evaluation_strategy,
        "save_strategy": args.save_strategy,
        "eval_steps": args.eval_steps,
        "save_steps": args.save_steps,
        "save_total_limit": args.save_total_limit,
        "predict_with_generate": args.predict_with_generate,
        "dataloader_num_workers": dataloader_num_workers,
        "auto_find_batch_size": args.auto_find_batch_size,
        "gradient_checkpointing": args.gradient_checkpointing,
        "fp16": fp16_enabled,
        "bf16": bf16_enabled,
        "early_stopping_enabled": args.early_stopping_enabled,
        "early_stopping_patience": args.early_stopping_patience,
        "early_stopping_threshold": args.early_stopping_threshold,
        "load_best_model_at_end": load_best_model_at_end,
        "metric_for_best_model": args.metric_for_best_model,
        "greater_is_better": args.greater_is_better,
        "target_modules": target_modules,
    }
    save_json(final_dir / "train_metadata.json", meta)
    save_json(paths.final_models_dir / "latest_train.json", meta)


if __name__ == "__main__":
    main()
