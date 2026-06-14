from transformers import AutoTokenizer, AutoModelForQuestionAnswering, Trainer
from dataset import CMRCSlidingDataset
from train import evaluate_cmrc
from src.utils.config_cmrc2018 import *


def evaluate_checkpoint(checkpoint_path):
    """
    加载指定 checkpoint 并进行评估
    """

    print(f"\n========== Evaluating: {checkpoint_path} ==========")

    # 加载 tokenizer & model
    tokenizer = AutoTokenizer.from_pretrained(MODEL_NAME)
    model = AutoModelForQuestionAnswering.from_pretrained(checkpoint_path)

    # 构建 dev dataset
    dev_dataset = CMRCSlidingDataset(
        DEV_PATH,
        tokenizer,
        MAX_LENGTH,
        stride
    )

    trainer = Trainer(model=model)

    print("Running prediction...")
    raw_predictions = trainer.predict(dev_dataset)

    metrics = evaluate_cmrc(
        dev_dataset.features,
        raw_predictions.predictions
    )

    print("Result:")
    print(metrics)

    return metrics


def main():

    # 你的两个 checkpoint
    checkpoint_1 = os.path.join(OUTPUT_DIR, "checkpoint-1580")
    checkpoint_2 = os.path.join(OUTPUT_DIR, "checkpoint-3160")
    checkpoint_3 = os.path.join(OUTPUT_DIR, "checkpoint-4740")

    results = {}

    if os.path.exists(checkpoint_1):
        results["1580"] = evaluate_checkpoint(checkpoint_1)
    else:
        print("checkpoint-1580 not found.")

    if os.path.exists(checkpoint_2):
        results["3160"] = evaluate_checkpoint(checkpoint_2)
    else:
        print("checkpoint-3160 not found.")

    if os.path.exists(checkpoint_3):
        results["4740"] = evaluate_checkpoint(checkpoint_3)
    else:
        print("checkpoint-4740 not found.")

    print("\n========== Final Comparison ==========")
    for step, metric in results.items():
        print(f"Checkpoint {step} -> F1: {metric['f1']:.4f}, EM: {metric['em']:.4f}")


if __name__ == "__main__":
    main()