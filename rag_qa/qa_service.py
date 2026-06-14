import argparse
import json
import math
import os
import re
import sys
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Tuple

import torch
from transformers import AutoModelForQuestionAnswering, AutoTokenizer


DEFAULT_MODEL_ROOT = Path(__file__).resolve().parents[1] / "answer_model" / "models" / "Bert"
DEFAULT_TOKENIZER = "bert-base-chinese"
QUESTION_MARKERS = (
    "谁", "什么", "哪里", "哪儿", "何处", "为何", "为什么", "怎么", "如何", "几时", "多少", "几点"
)
RELATION_HINTS = (
    "哥哥", "弟弟", "父亲", "母亲", "妻子", "丈夫", "朋友", "喜欢", "爱人", "同学"
)
GENERIC_BAD_ANSWERS = {
    "什么地方", "什么", "哪里", "哪儿", "何处", "这个", "那个", "这里", "那里", "地方", "时候", "事情"
}

if hasattr(sys.stdin, "reconfigure"):
    sys.stdin.reconfigure(encoding="utf-8")
if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")


def load_json(path: Path) -> Dict[str, Any]:
    with path.open("r", encoding="utf-8") as f:
        return json.load(f)


def select_best_checkpoint(model_root: Path) -> Tuple[Path, Dict[str, Any]]:
    candidates: List[Tuple[float, Path, Dict[str, Any]]] = []

    for state_path in model_root.glob("checkpoint-*/trainer_state.json"):
        try:
            state = load_json(state_path)
            metric = state.get("best_metric")
            if metric is None:
                for item in state.get("log_history", []):
                    metric = max(float(metric or 0), float(item.get("eval_f1", 0)))
            if metric is not None:
                candidates.append((float(metric), state_path.parent, state))
        except Exception as exc:
            print(f"skip invalid trainer_state {state_path}: {exc}", file=sys.stderr)

    if candidates:
        candidates.sort(key=lambda item: item[0], reverse=True)
        metric, checkpoint, state = candidates[0]
        return checkpoint, {
            "checkpoint": str(checkpoint),
            "best_metric": metric,
            "best_global_step": state.get("best_global_step"),
            "metric_name": "eval_f1",
        }

    if (model_root / "model.safetensors").exists() or (model_root / "pytorch_model.bin").exists():
        return model_root, {
            "checkpoint": str(model_root),
            "best_metric": None,
            "best_global_step": None,
            "metric_name": "eval_f1",
        }

    raise FileNotFoundError(f"No BERT QA checkpoint found under {model_root}")


class BertExtractiveQa:
    def __init__(
        self,
        model_root: Path,
        tokenizer_name: str = DEFAULT_TOKENIZER,
        max_length: int = 384,
        stride: int = 128,
        n_best_size: int = 20,
        max_answer_tokens: int = 48,
    ) -> None:
        self.model_path, self.model_info = select_best_checkpoint(model_root)
        self.max_length = max_length
        self.stride = stride
        self.n_best_size = n_best_size
        self.max_answer_tokens = max_answer_tokens
        self.device = torch.device("cuda" if torch.cuda.is_available() else "cpu")

        self.tokenizer = self._load_tokenizer(tokenizer_name)
        self.model = AutoModelForQuestionAnswering.from_pretrained(str(self.model_path))
        self.model.to(self.device)
        self.model.eval()

    def _load_tokenizer(self, tokenizer_name: str):
        local_tokenizer_files = [
            self.model_path / "tokenizer_config.json",
            self.model_path / "vocab.txt",
        ]
        if any(path.exists() for path in local_tokenizer_files):
            return AutoTokenizer.from_pretrained(str(self.model_path))

        try:
            return AutoTokenizer.from_pretrained(tokenizer_name, local_files_only=True)
        except Exception:
            return AutoTokenizer.from_pretrained(tokenizer_name)

    def answer(self, question: str, contexts: Iterable[Dict[str, Any]]) -> Dict[str, Any]:
        question = (question or "").strip()
        normalized_contexts = [ctx for ctx in contexts if str(ctx.get("content", "")).strip()]
        query_terms = extract_query_terms(question)

        if not question:
            return self._empty_response("question is empty")
        if not normalized_contexts:
            return self._empty_response("no retrieval context")

        best: Optional[Dict[str, Any]] = None
        evidence: List[Dict[str, Any]] = []

        with torch.no_grad():
            for ctx in normalized_contexts:
                context_text = str(ctx.get("content", ""))
                candidate = self._answer_one_context(question, context_text, ctx)
                if candidate["answer"]:
                    context_hit = term_hit_ratio(context_text, query_terms)
                    valid_answer = is_valid_answer(candidate["answer"], question)
                    adjusted_score = float(candidate["score"]) + 1.5 * context_hit + (0.6 if valid_answer else -2.2)
                    candidate["context_hit"] = context_hit
                    candidate["answer_valid"] = valid_answer
                    candidate["adjusted_score"] = adjusted_score
                    evidence.append(candidate)
        valid_evidence = [item for item in evidence if item.get("answer_valid")]
        if valid_evidence:
            best = max(valid_evidence, key=lambda item: float(item.get("adjusted_score", 0.0)))
        elif evidence:
            best = max(evidence, key=lambda item: float(item.get("adjusted_score", item.get("score", 0.0))))
            if is_entity_like_question(question):
                return self._empty_response("model did not extract a reliable answer", evidence=evidence)

        evidence.sort(key=lambda item: float(item.get("adjusted_score", item.get("score", 0.0))), reverse=True)
        if best is None:
            return self._empty_response("model did not extract an answer", evidence=evidence)

        return {
            "success": True,
            "answer": best["answer"],
            "score": best["score"],
            "confidence": best["confidence"],
            "model_type": "bert_extractive_qa",
            "model_path": str(self.model_path),
            "model_f1": self.model_info.get("best_metric"),
            "best_global_step": self.model_info.get("best_global_step"),
            "device": str(self.device),
            "evidence": evidence,
            "error": "",
        }

    def _answer_one_context(self, question: str, context: str, ctx_meta: Dict[str, Any]) -> Dict[str, Any]:
        encoded = self.tokenizer(
            question,
            context,
            max_length=self.max_length,
            truncation="only_second",
            stride=self.stride,
            return_overflowing_tokens=True,
            return_offsets_mapping=True,
            padding="max_length",
            return_tensors="pt",
        )

        offset_mapping = encoded.pop("offset_mapping")
        encoded.pop("overflow_to_sample_mapping", None)
        encoded_on_device = {key: value.to(self.device) for key, value in encoded.items()}
        outputs = self.model(**encoded_on_device)
        start_logits = outputs.start_logits.detach().cpu()
        end_logits = outputs.end_logits.detach().cpu()

        best_score = -1e30
        best_answer = ""
        best_local_start = 0
        best_local_end = 0

        for feature_index in range(start_logits.shape[0]):
            sequence_ids = encoded.sequence_ids(feature_index)
            offsets = offset_mapping[feature_index].tolist()
            valid_context_indexes = [
                idx for idx, seq_id in enumerate(sequence_ids)
                if seq_id == 1 and offsets[idx][1] > offsets[idx][0]
            ]
            if not valid_context_indexes:
                continue

            start_indexes = torch.topk(start_logits[feature_index], k=min(self.n_best_size, start_logits.shape[1])).indices.tolist()
            end_indexes = torch.topk(end_logits[feature_index], k=min(self.n_best_size, end_logits.shape[1])).indices.tolist()
            valid_set = set(valid_context_indexes)

            for start_idx in start_indexes:
                if start_idx not in valid_set:
                    continue
                for end_idx in end_indexes:
                    if end_idx not in valid_set:
                        continue
                    if end_idx < start_idx or end_idx - start_idx + 1 > self.max_answer_tokens:
                        continue

                    local_start = int(offsets[start_idx][0])
                    local_end = int(offsets[end_idx][1])
                    answer = context[local_start:local_end].strip()
                    if not answer:
                        continue

                    score = float(start_logits[feature_index][start_idx] + end_logits[feature_index][end_idx])
                    if score > best_score:
                        best_score = score
                        best_answer = normalize_answer(answer)
                        best_local_start = local_start
                        best_local_end = local_end

        base_char_start = to_int(ctx_meta.get("char_start"), 0)
        confidence = 1.0 / (1.0 + math.exp(-max(min(best_score / 10.0, 20.0), -20.0)))
        return {
            "retrieval_chunk_id": ctx_meta.get("retrieval_chunk_id"),
            "parent_chunk_id": ctx_meta.get("parent_chunk_id"),
            "chunk_id": ctx_meta.get("chunk_id"),
            "chapter_no": ctx_meta.get("chapter_no"),
            "chunk_no": ctx_meta.get("chunk_no"),
            "subchunk_no": ctx_meta.get("subchunk_no"),
            "source_chunk_ids": ctx_meta.get("source_chunk_ids"),
            "answer": best_answer,
            "score": 0.0 if best_score == -1e30 else best_score,
            "confidence": confidence,
            "char_start": base_char_start + best_local_start,
            "char_end": base_char_start + best_local_end,
            "snippet": build_snippet(context, best_local_start, best_local_end),
        }

    def _empty_response(self, error: str, evidence: Optional[List[Dict[str, Any]]] = None) -> Dict[str, Any]:
        return {
            "success": False,
            "answer": "",
            "score": 0.0,
            "confidence": 0.0,
            "model_type": "bert_extractive_qa",
            "model_path": str(getattr(self, "model_path", "")),
            "model_f1": getattr(self, "model_info", {}).get("best_metric") if hasattr(self, "model_info") else None,
            "best_global_step": getattr(self, "model_info", {}).get("best_global_step") if hasattr(self, "model_info") else None,
            "device": str(getattr(self, "device", "")),
            "evidence": evidence or [],
            "error": error,
        }


def normalize_answer(answer: str) -> str:
    return " ".join(answer.replace("\r", " ").replace("\n", " ").split())


def extract_query_terms(question: str) -> List[str]:
    text = (question or "").strip()
    if not text:
        return []
    normalized = text
    for marker in QUESTION_MARKERS:
        normalized = normalized.replace(marker, " ")
    normalized = normalized.replace("的", " ")
    normalized = normalized.replace("是", " ")
    parts = re.split(r"[\s,，。！？；：、“”‘’（）()【】\[\]<>《》]+", normalized)
    terms: List[str] = []
    for part in parts:
        token = part.strip()
        if len(token) >= 2:
            terms.append(token)
    for rel in RELATION_HINTS:
        if rel in text and rel not in terms:
            terms.append(rel)
    return terms


def term_hit_ratio(text: str, terms: List[str]) -> float:
    if not text or not terms:
        return 0.0
    hit = 0
    for term in terms:
        if term and term in text:
            hit += 1
    return hit / max(len(terms), 1)


def is_valid_answer(answer: str, question: str) -> bool:
    ans = (answer or "").strip()
    if len(ans) <= 1 or len(ans) > 32:
        return False
    if ans in GENERIC_BAD_ANSWERS:
        return False
    if any(marker in ans for marker in QUESTION_MARKERS):
        return False
    if ans in question and any(marker in question for marker in QUESTION_MARKERS):
        return False
    qtype = detect_question_type(question)
    atype = detect_answer_type(ans)
    if not is_type_compatible(qtype, atype, ans):
        return False
    return True


def is_entity_like_question(question: str) -> bool:
    q = (question or "").strip()
    if not q:
        return False
    entity_markers = ("谁", "哪位", "叫什么", "哥哥", "弟弟", "父亲", "母亲", "妻子", "丈夫", "喜欢")
    return any(marker in q for marker in entity_markers)


def is_person_question(question: str) -> bool:
    q = (question or "").strip()
    person_markers = ("谁", "哪位", "叫什么")
    relation_markers = ("哥哥", "弟弟", "父亲", "母亲", "妻子", "丈夫", "喜欢")
    return any(m in q for m in person_markers) or any(m in q for m in relation_markers)


def detect_question_type(question: str) -> str:
    q = (question or "").strip()
    if any(m in q for m in ("谁", "哪位", "叫什么", "哥哥", "弟弟", "父亲", "母亲", "妻子", "丈夫", "喜欢")):
        return "person"
    if any(m in q for m in ("哪里", "哪儿", "何处", "在哪")):
        return "location"
    if any(m in q for m in ("什么时候", "何时", "哪一年")):
        return "time"
    if any(m in q for m in ("为什么", "为何", "原因")):
        return "reason"
    if any(m in q for m in ("多少", "几个", "几次", "多大", "多长")):
        return "number"
    return "unknown"


def detect_answer_type(answer: str) -> str:
    a = (answer or "").strip()
    if not a:
        return "empty"
    if re.search(r"[0-9年月日时分秒前后周星期]", a):
        return "time"
    if re.search(r"(因为|由于|为了|所以|因此|缘于|原因|以便|致使|导致|想|希望)", a):
        return "reason"
    if re.search(r"(在|于|到|位于|村|县|市|省|矿|厂|学校|医院|路|街|镇)", a):
        return "location"
    if re.search(r"[0-9一二三四五六七八九十百千万两几]", a):
        return "number"
    if re.fullmatch(r"[\u4e00-\u9fff·]{2,8}", a):
        return "person"
    return "unknown"


def is_type_compatible(question_type: str, answer_type: str, answer: str) -> bool:
    q = question_type or "unknown"
    a = answer_type or "unknown"
    ans = (answer or "").strip()
    if q == "unknown" or not ans:
        return True
    if q == "person":
        return a == "person"
    if q == "time":
        return a == "time"
    if q == "number":
        return a == "number" or bool(re.search(r"[0-9一二三四五六七八九十百千万两几]", ans))
    if q == "location":
        return a not in ("person", "time")
    if q == "reason":
        if a in ("person", "time", "number"):
            return False
        if re.search(r"(因为|由于|为了|所以|因此|缘于|原因|以便|致使|导致|想|希望)", ans):
            return True
        return len(ans) >= 6 and re.fullmatch(r"[\u4e00-\u9fff·]{2,8}", ans) is None
    return True


def looks_like_person_answer(answer: str) -> bool:
    a = (answer or "").strip()
    if len(a) < 2 or len(a) > 8:
        return False
    if re.search(r"[0-9年月日时分秒前后周星期]", a):
        return False
    if re.search(r"[，。！？；：,.!?;:]", a):
        return False
    return re.fullmatch(r"[\u4e00-\u9fff·]{2,8}", a) is not None


def build_snippet(context: str, start: int, end: int, radius: int = 80) -> str:
    if not context:
        return ""
    left = max(0, start - radius)
    right = min(len(context), max(end, start) + radius)
    snippet = context[left:right].replace("\r", " ").replace("\n", " ")
    return " ".join(snippet.split())


def to_int(value: Any, default: int = 0) -> int:
    try:
        return int(value)
    except Exception:
        return default


def read_stdin_json() -> Dict[str, Any]:
    raw = sys.stdin.read()
    if raw.startswith("\ufeff"):
        raw = raw.lstrip("\ufeff")
    if not raw.strip():
        return {}
    return json.loads(raw)


def main() -> int:
    parser = argparse.ArgumentParser(description="Smart Reading RAG extractive QA service")
    parser.add_argument("--model-root", default=str(DEFAULT_MODEL_ROOT))
    parser.add_argument("--tokenizer", default=DEFAULT_TOKENIZER)
    parser.add_argument("--max-length", type=int, default=384)
    parser.add_argument("--stride", type=int, default=128)
    parser.add_argument("--n-best-size", type=int, default=20)
    parser.add_argument("--max-answer-tokens", type=int, default=48)
    args = parser.parse_args()

    try:
        payload = read_stdin_json()
        service = BertExtractiveQa(
            model_root=Path(args.model_root),
            tokenizer_name=args.tokenizer,
            max_length=args.max_length,
            stride=args.stride,
            n_best_size=args.n_best_size,
            max_answer_tokens=args.max_answer_tokens,
        )
        result = service.answer(
            question=str(payload.get("question", "")),
            contexts=payload.get("contexts", []),
        )
    except Exception as exc:
        result = {
            "success": False,
            "answer": "",
            "score": 0.0,
            "confidence": 0.0,
            "model_type": "bert_extractive_qa",
            "model_path": "",
            "model_f1": None,
            "best_global_step": None,
            "device": "",
            "evidence": [],
            "error": str(exc),
        }

    sys.stdout.write(json.dumps(result, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
