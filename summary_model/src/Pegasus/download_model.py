"""Download Pegasus base model from ModelScope into models/base_models."""

import argparse
import logging
from pathlib import Path
import sys

# Ensure project root is importable when this file is run directly.
PROJECT_ROOT = Path(__file__).resolve().parents[3]
if str(PROJECT_ROOT) not in sys.path:
    sys.path.insert(0, str(PROJECT_ROOT))

from summary_model.src.utils.config_pegasus import BASE_MODELS_DIR, ModelConfig
from summary_model.src.utils.model_utils import ensure_base_model


def parse_args() -> argparse.Namespace:
    defaults = ModelConfig()
    parser = argparse.ArgumentParser(description="Download Pegasus base model to local models directory")
    parser.add_argument("--model-id", type=str, default=defaults.modelscope_model_id)
    parser.add_argument(
        "--base-model-dir",
        type=str,
        default=str(BASE_MODELS_DIR / defaults.preferred_model_dirname),
    )
    parser.add_argument("--force-download", action="store_true")
    return parser.parse_args()


def main() -> None:
    args = parse_args()
    logging.basicConfig(level=logging.INFO, format="%(asctime)s [%(levelname)s] %(name)s - %(message)s")
    local_dir = ensure_base_model(
        model_id=args.model_id,
        preferred_dir=Path(args.base_model_dir),
        base_models_root=BASE_MODELS_DIR,
        force_download=args.force_download,
    )
    print(local_dir)


if __name__ == "__main__":
    main()

