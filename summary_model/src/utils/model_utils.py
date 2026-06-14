"""Model download/loading helpers."""

import importlib.util
import json
import logging
from pathlib import Path
import shutil
import sys
from typing import TYPE_CHECKING, Any, Iterable, List, Optional

if TYPE_CHECKING:
    import torch


LOGGER = logging.getLogger(__name__)
TOKENIZER_SUPPORT_FILES = (
    "vocab.txt",
    "special_tokens_map.json",
    "tokenizers_pegasus.py",
    "data_utils.py",
)


def _normalize_local_pegasus_special_tokens(tokenizer):
    """Fix special-token IDs when legacy tokenizer scripts add them out of vocab."""
    vocab = getattr(tokenizer, "vocab", None)
    if not isinstance(vocab, dict) or not vocab:
        return tokenizer

    special_tokens = set(getattr(tokenizer, "all_special_tokens", []) or [])
    for token_attr in ("pad_token", "eos_token", "unk_token", "mask_token", "bos_token", "sep_token", "cls_token"):
        token = getattr(tokenizer, token_attr, None)
        if token:
            special_tokens.add(token)

    for token in sorted(special_tokens):
        if token is None:
            continue
        target_id = vocab.get(token)
        if target_id is None:
            continue

        current_id = tokenizer.convert_tokens_to_ids(token)
        if current_id is None or current_id == target_id:
            continue

        # Remove wrongly-added special-token entries so ID lookup falls back to vocab IDs.
        for enc_attr in ("_added_tokens_encoder", "added_tokens_encoder"):
            enc = getattr(tokenizer, enc_attr, None)
            if isinstance(enc, dict):
                enc.pop(token, None)

        for dec_attr in ("_added_tokens_decoder", "added_tokens_decoder"):
            dec = getattr(tokenizer, dec_attr, None)
            if isinstance(dec, dict):
                dec.pop(current_id, None)

        LOGGER.warning(
            "Adjusted token %s ID from %s to vocab ID %s for local Pegasus tokenizer.",
            token,
            current_id,
            target_id,
        )

    return tokenizer


def _read_tokenizer_class(model_dir: Path) -> Optional[str]:
    config_path = model_dir / "tokenizer_config.json"
    if not config_path.exists():
        return None
    try:
        payload = json.loads(config_path.read_text(encoding="utf-8"))
    except Exception:  # noqa: BLE001
        return None
    tokenizer_class = payload.get("tokenizer_class")
    return tokenizer_class if isinstance(tokenizer_class, str) else None


def get_effective_tokenizer_vocab_size(tokenizer: Any) -> int:
    """
    Compute a safe tokenizer size bound for embedding checks.

    For some custom tokenizers, len(tokenizer) can be smaller than max token id + 1.
    """
    size = int(len(tokenizer))
    try:
        vocab = tokenizer.get_vocab()
        if isinstance(vocab, dict) and vocab:
            size = max(size, max(int(idx) for idx in vocab.values()) + 1)
    except Exception:  # noqa: BLE001
        pass

    for attr in ("added_tokens_encoder", "_added_tokens_encoder"):
        added = getattr(tokenizer, attr, None)
        if isinstance(added, dict) and added:
            size = max(size, max(int(idx) for idx in added.values()) + 1)
    return size


def resolve_max_source_length(requested: int, model: Any) -> int:
    """Clamp max source length to model position capacity when available."""
    max_positions = getattr(getattr(model, "config", None), "max_position_embeddings", None)
    if isinstance(max_positions, int) and max_positions > 0 and requested > max_positions:
        LOGGER.warning(
            "max_source_length=%s exceeds model max_position_embeddings=%s; clamped to %s.",
            requested,
            max_positions,
            max_positions,
        )
        return max_positions
    return requested


def copy_tokenizer_support_files(source_model_dir: Path, target_model_dir: Path) -> List[str]:
    """Copy local tokenizer python files into exported model directory."""
    source_model_dir = source_model_dir.resolve()
    target_model_dir = target_model_dir.resolve()
    target_model_dir.mkdir(parents=True, exist_ok=True)

    copied: List[str] = []
    for filename in TOKENIZER_SUPPORT_FILES:
        src = source_model_dir / filename
        if not src.exists():
            continue
        shutil.copy2(src, target_model_dir / filename)
        copied.append(filename)
    return copied


def ensure_base_model(
    model_id: str,
    preferred_dir: Path,
    base_models_root: Path,
    force_download: bool = False,
) -> Path:
    """
    Ensure base Pegasus model exists under models/base_models.

    Returns the local model path.
    """
    preferred_dir = preferred_dir.resolve()
    if not force_download and (preferred_dir / "config.json").exists():
        LOGGER.info("Using existing base model: %s", preferred_dir)
        return preferred_dir

    try:
        from modelscope import snapshot_download
    except ImportError as exc:
        raise RuntimeError("modelscope is required. Please install it in requirements.txt.") from exc

    base_models_root.mkdir(parents=True, exist_ok=True)
    LOGGER.info("Downloading base model from ModelScope: %s", model_id)
    download_path = Path(
        snapshot_download(
            model_id,
            cache_dir=str(base_models_root),
            local_files_only=False,
        )
    ).resolve()
    LOGGER.info("Base model local path: %s", download_path)
    return download_path


def _try_load_local_pegasus_tokenizer(model_dir: Path):
    """Try loading a custom PegasusTokenizer from local tokenizers_pegasus.py."""
    tokenizer_file = model_dir / "tokenizers_pegasus.py"
    if not tokenizer_file.exists():
        return None

    spec = importlib.util.spec_from_file_location("tokenizers_pegasus_local", tokenizer_file)
    if spec is None or spec.loader is None:
        return None

    module = importlib.util.module_from_spec(spec)
    model_dir_str = str(model_dir)
    added_to_path = False
    try:
        # Some upstream tokenizer scripts import sibling modules like data_utils.py.
        if model_dir_str not in sys.path:
            sys.path.insert(0, model_dir_str)
            added_to_path = True
        spec.loader.exec_module(module)
        tokenizer_cls = getattr(module, "PegasusTokenizer", None)
        if tokenizer_cls is None:
            return None
        tokenizer = tokenizer_cls.from_pretrained(str(model_dir))
        return _normalize_local_pegasus_special_tokens(tokenizer)
    except Exception as exc:  # noqa: BLE001
        LOGGER.warning("Local tokenizers_pegasus.py load failed for %s: %s", model_dir, exc)
        return None
    finally:
        if added_to_path:
            try:
                sys.path.remove(model_dir_str)
            except ValueError:
                pass


def load_seq2seq_tokenizer(model_dir: Path):
    """Load tokenizer with robust fallback for Pegasus variants."""
    from transformers import AutoTokenizer, BertTokenizer, PegasusTokenizer

    model_dir = model_dir.resolve()
    tokenizer_class = _read_tokenizer_class(model_dir)

    try:
        tokenizer = AutoTokenizer.from_pretrained(str(model_dir), trust_remote_code=True, use_fast=False)
        return _normalize_local_pegasus_special_tokens(tokenizer)
    except Exception as auto_error:  # noqa: BLE001
        LOGGER.warning("AutoTokenizer failed for %s: %s", model_dir, auto_error)

    local_tokenizer = _try_load_local_pegasus_tokenizer(model_dir)
    if local_tokenizer is not None:
        LOGGER.info("Loaded tokenizer from local tokenizers_pegasus.py: %s", model_dir)
        return local_tokenizer

    pegasus_error = None
    try:
        tokenizer = PegasusTokenizer.from_pretrained(str(model_dir), use_fast=False)
        return _normalize_local_pegasus_special_tokens(tokenizer)
    except Exception as exc:  # noqa: BLE001
        pegasus_error = exc
        LOGGER.warning("PegasusTokenizer fallback failed for %s: %s", model_dir, exc)

    if tokenizer_class == "PegasusTokenizer" and not (model_dir / "tokenizers_pegasus.py").exists():
        raise OSError(
            "Tokenizer loading failed because tokenizer_config.json expects PegasusTokenizer "
            "but tokenizers_pegasus.py is missing in model directory: "
            f"{model_dir}. Please copy tokenizers_pegasus.py and data_utils.py into this directory."
        )

    try:
        tokenizer = BertTokenizer.from_pretrained(str(model_dir), use_fast=False)
        return _normalize_local_pegasus_special_tokens(tokenizer)
    except Exception as bert_error:  # noqa: BLE001
        raise OSError(
            "Tokenizer loading failed for model directory: "
            f"{model_dir}. Please ensure at least one of these is available: "
            "(1) tokenizer_config.json/special_tokens_map.json for AutoTokenizer, "
            "(2) tokenizers_pegasus.py with PegasusTokenizer class, or "
            "(3) a valid vocab.txt compatible with BertTokenizer. "
            f"PegasusTokenizer error: {pegasus_error}. BertTokenizer error: {bert_error}."
        ) from bert_error


def choose_device(force_cpu: bool = False):
    """Select runtime device."""
    try:
        import torch
    except ImportError as exc:
        raise RuntimeError("torch is required for training/inference. Please install requirements.txt.") from exc

    if force_cpu or not torch.cuda.is_available():
        return torch.device("cpu")
    return torch.device("cuda")


def resolve_lora_target_modules(model: "torch.nn.Module", candidates: Iterable[str]) -> List[str]:
    """
    Resolve LoRA target module names that actually exist in current model.

    This avoids runtime mismatch errors across different Pegasus variants.
    """
    module_names = list(dict(model.named_modules()).keys())
    matched: List[str] = []
    for candidate in candidates:
        if any(name.endswith(candidate) for name in module_names):
            matched.append(candidate)

    if matched:
        return sorted(set(matched))

    # Fallback by suffix discovery when defaults do not match.
    suffixes = {name.split(".")[-1] for name in module_names if name}
    fallback = []
    for key in ("q_proj", "k_proj", "v_proj", "out_proj", "o_proj", "fc1", "fc2"):
        if key in suffixes:
            fallback.append(key)
    if fallback:
        return sorted(set(fallback))

    raise RuntimeError(
        "No LoRA target modules resolved. Please inspect model.named_modules() and set --target-modules."
    )
