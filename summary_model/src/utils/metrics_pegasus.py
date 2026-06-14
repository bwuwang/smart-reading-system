"""Metrics helpers for summary evaluation."""

from collections import Counter
import math
from typing import Any, Dict, List, Optional, Sequence, cast

from rouge_score import rouge_scorer


def compute_rouge(references: List[str], predictions: List[str]) -> Dict[str, float]:
    """Compute average ROUGE-1/2/L precision/recall/F1 scores."""
    if len(references) != len(predictions):
        raise ValueError("references and predictions must have same length")
    if not references:
        return {
            "rouge1_precision": 0.0,
            "rouge1_recall": 0.0,
            "rouge1_f1": 0.0,
            "rouge2_precision": 0.0,
            "rouge2_recall": 0.0,
            "rouge2_f1": 0.0,
            "rougeL_precision": 0.0,
            "rougeL_recall": 0.0,
            "rougeL_f1": 0.0,
        }

    scorer = rouge_scorer.RougeScorer(["rouge1", "rouge2", "rougeL"], use_stemmer=False)

    rouge1_p = 0.0
    rouge1_r = 0.0
    rouge1 = 0.0
    rouge2_p = 0.0
    rouge2_r = 0.0
    rouge2 = 0.0
    rougeL_p = 0.0
    rougeL_r = 0.0
    rougeL = 0.0
    for ref, pred in zip(references, predictions):
        score = scorer.score(ref, pred)
        rouge1_p += score["rouge1"].precision
        rouge1_r += score["rouge1"].recall
        rouge1 += score["rouge1"].fmeasure
        rouge2_p += score["rouge2"].precision
        rouge2_r += score["rouge2"].recall
        rouge2 += score["rouge2"].fmeasure
        rougeL_p += score["rougeL"].precision
        rougeL_r += score["rougeL"].recall
        rougeL += score["rougeL"].fmeasure

    size = float(len(references))
    return {
        "rouge1_precision": rouge1_p / size,
        "rouge1_recall": rouge1_r / size,
        "rouge1_f1": rouge1 / size,
        "rouge2_precision": rouge2_p / size,
        "rouge2_recall": rouge2_r / size,
        "rouge2_f1": rouge2 / size,
        "rougeL_precision": rougeL_p / size,
        "rougeL_recall": rougeL_r / size,
        "rougeL_f1": rougeL / size,
    }


def _tokenize_for_bleu(text: str) -> List[str]:
    stripped = text.strip()
    if not stripped:
        return []
    if any(ch.isspace() for ch in stripped):
        return [token for token in stripped.split() if token]
    # Chinese summaries usually do not contain whitespace; use character-level BLEU.
    return [ch for ch in stripped if not ch.isspace()]


def _extract_ngrams(tokens: Sequence[str], n: int) -> Counter:
    if len(tokens) < n:
        return Counter()
    return Counter(tuple(tokens[idx : idx + n]) for idx in range(len(tokens) - n + 1))


def _brevity_penalty(pred_len: int, ref_len: int) -> float:
    if pred_len <= 0:
        return 0.0
    if pred_len > ref_len:
        return 1.0
    return math.exp(1.0 - (float(ref_len) / float(pred_len)))


def _cumulative_bleu(bp: float, precisions: Sequence[float], order: int) -> float:
    if order <= 0:
        return 0.0
    eps = 1e-12
    selected = [max(value, eps) for value in precisions[:order]]
    log_mean = sum(math.log(value) for value in selected) / float(order)
    return bp * math.exp(log_mean)


def compute_bleu(references: List[str], predictions: List[str]) -> Dict[str, float]:
    """Compute corpus BLEU-1/2/3/4 for summarization outputs."""
    if len(references) != len(predictions):
        raise ValueError("references and predictions must have same length")
    if not references:
        return {
            "bleu1": 0.0,
            "bleu2": 0.0,
            "bleu3": 0.0,
            "bleu4": 0.0,
            "corpus_bleu": 0.0,
        }

    clipped_totals = [0, 0, 0, 0]
    pred_totals = [0, 0, 0, 0]
    total_ref_len = 0
    total_pred_len = 0

    for ref_text, pred_text in zip(references, predictions):
        ref_tokens = _tokenize_for_bleu(ref_text)
        pred_tokens = _tokenize_for_bleu(pred_text)
        total_ref_len += len(ref_tokens)
        total_pred_len += len(pred_tokens)

        for n in range(1, 5):
            pred_ngrams = _extract_ngrams(pred_tokens, n)
            ref_ngrams = _extract_ngrams(ref_tokens, n)
            pred_totals[n - 1] += sum(pred_ngrams.values())
            if not pred_ngrams:
                continue
            clipped = 0
            for ngram, pred_count in pred_ngrams.items():
                clipped += min(pred_count, ref_ngrams.get(ngram, 0))
            clipped_totals[n - 1] += clipped

    precisions = []
    for clipped, total in zip(clipped_totals, pred_totals):
        if total <= 0:
            precisions.append(0.0)
        else:
            precisions.append(float(clipped) / float(total))

    bp = _brevity_penalty(total_pred_len, total_ref_len)
    bleu1 = _cumulative_bleu(bp, precisions, 1)
    bleu2 = _cumulative_bleu(bp, precisions, 2)
    bleu3 = _cumulative_bleu(bp, precisions, 3)
    bleu4 = _cumulative_bleu(bp, precisions, 4)

    return {
        "bleu1": bleu1,
        "bleu2": bleu2,
        "bleu3": bleu3,
        "bleu4": bleu4,
        "corpus_bleu": bleu4,
    }


def compute_bertscore(
    references: List[str],
    predictions: List[str],
    model_type: str = "bert-base-chinese",
    lang: str = "zh",
    batch_size: int = 16,
    use_idf: bool = False,
    device: Optional[str] = None,
) -> Dict[str, Any]:
    """Compute BERTScore precision/recall/F1 for semantic similarity."""
    if len(references) != len(predictions):
        raise ValueError("references and predictions must have same length")
    if not references:
        return {
            "precision": 0.0,
            "recall": 0.0,
            "f1": 0.0,
            "model_type": model_type,
            "lang": lang,
            "idf": use_idf,
            "hash_code": "",
        }

    from bert_score import score as bertscore_score

    result = bertscore_score(
        cands=predictions,
        refs=references,
        model_type=model_type,
        lang=lang,
        batch_size=batch_size,
        verbose=False,
        idf=use_idf,
        device=device,
        return_hash=True,
    )

    hash_code = ""
    if len(result) == 4:
        precision, recall, f1, hash_code = result
    elif len(result) == 3:
        precision, recall, f1 = result
    elif len(result) == 2:
        metrics, hash_code = result
        metrics_tuple = cast(Any, metrics)
        if isinstance(metrics_tuple, (tuple, list)) and len(metrics_tuple) == 3:
            precision, recall, f1 = metrics_tuple
        else:
            raise ValueError("Unexpected BERTScore return structure for metrics tuple")
    else:
        raise ValueError(f"Unexpected BERTScore return structure with length={len(result)}")

    precision_tensor = cast(Any, precision)
    recall_tensor = cast(Any, recall)
    f1_tensor = cast(Any, f1)

    return {
        "precision": float(precision_tensor.mean().item()),
        "recall": float(recall_tensor.mean().item()),
        "f1": float(f1_tensor.mean().item()),
        "model_type": model_type,
        "lang": lang,
        "idf": use_idf,
        "hash_code": hash_code,
    }

