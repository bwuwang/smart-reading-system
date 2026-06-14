import torch
from datasets import load_dataset
import numpy as np
from transformers import (
    AutoTokenizer,
    AutoModelForQuestionAnswering,
    Trainer,
    TrainingArguments
)

from cmrc.metrics import calc_f1_score, calc_em_score
from dataset import CMRCSlidingDataset
from src.utils.config_cmrc2018 import *
from src.utils.logger import setup_logger


# =========================
# Device
# =========================
def get_device():
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    return device


# =========================
# Post-processing
# =========================
def postprocess_qa_predictions(features, raw_predictions, n_best_size=20):

    start_logits, end_logits = raw_predictions

    example_to_features = {}

    # 1️.先按 example_id 分组
    for i, feature in enumerate(features):
        example_id = feature["example_id"]
        if example_id not in example_to_features:
            example_to_features[example_id] = []
        example_to_features[example_id].append(i)

    predictions = {}

    # 2️.每个 example 选最佳 feature
    for example_id, feature_indices in example_to_features.items():

        max_score = -1e9
        best_answer = ""

        for i in feature_indices:

            feature = features[i]
            offsets = feature["offset_mapping"]
            context = feature["context"]

            start_logit = start_logits[i]
            end_logit = end_logits[i]

            start_indexes = np.argsort(start_logit)[-n_best_size:]
            end_indexes = np.argsort(end_logit)[-n_best_size:]

            for start_index in start_indexes:
                for end_index in end_indexes:

                    if start_index >= len(offsets) or end_index >= len(offsets):
                        continue
                    if offsets[start_index] is None:
                        continue
                    if offsets[end_index] is None:
                        continue
                    if end_index < start_index:
                        continue

                    score = start_logit[start_index] + end_logit[end_index]

                    start_char = offsets[start_index][0]
                    end_char = offsets[end_index][1]
                    answer = context[start_char:end_char]

                    if score > max_score:
                        max_score = score
                        best_answer = answer

        predictions[example_id] = best_answer

    return predictions


# =========================
# Evaluation
# =========================
def evaluate_cmrc(features, raw_predictions, logger=None):

    predictions = postprocess_qa_predictions(features, raw_predictions)

    total_f1 = 0
    total_em = 0
    count = 0

    for example_id, pred in predictions.items():

        # 找到原始 gold
        for feature in features:
            if feature["example_id"] == example_id:
                gold = feature["answer_text"]
                break

        total_f1 += calc_f1_score([gold], pred)
        total_em += calc_em_score([gold], pred)
        count += 1

    f1 = 100 * total_f1 / count
    em = 100 * total_em / count

    if logger:
        logger.info(f"Evaluation Results -> F1: {f1:.4f}, EM: {em:.4f}")

    return {"f1": f1, "em": em}


# =========================
# Main
# =========================
def main():

    logger = setup_logger(LOG_DIR)
    logger.info("======== Smart Reading CMRC Training ========")

    # ---------- Device ----------
    device = get_device()
    logger.info(f"Using device: {device}")

    # ---------- Load Tokenizer ----------
    logger.info(f"Loading tokenizer: {MODEL_NAME}")
    tokenizer = AutoTokenizer.from_pretrained(MODEL_NAME)

    # ---------- Load Model ----------
    logger.info("Loading model...")
    model = AutoModelForQuestionAnswering.from_pretrained(MODEL_NAME)
    model.to(device)

    # ---------- Load Dataset ----------
    logger.info("Loading datasets...")

    dataset = load_dataset("cmrc2018")

    train_dataset = CMRCSlidingDataset(
        dataset["train"],
        tokenizer,
        MAX_LENGTH,
        stride
    )

    dev_dataset = CMRCSlidingDataset(
        dataset["validation"],
        tokenizer,
        MAX_LENGTH,
        stride
    )

    def compute_metrics(eval_preds):
        raw_predictions = eval_preds.predictions
        return evaluate_cmrc(dev_dataset.features, raw_predictions)

    logger.info(f"Train feature count: {len(train_dataset)}")
    logger.info(f"Dev feature count: {len(dev_dataset)}")

    # ---------- Training Arguments ----------
    logger.info("Setting training arguments...")

    training_args = TrainingArguments(
        output_dir=OUTPUT_DIR,
        eval_strategy="epoch",
        save_strategy="epoch",
        learning_rate=LEARNING_RATE,
        per_device_train_batch_size=BATCH_SIZE,
        per_device_eval_batch_size=BATCH_SIZE,
        num_train_epochs=EPOCHS,
        weight_decay=WEIGHT_DECAY,
        logging_dir=LOG_DIR,
        logging_steps=100,
        load_best_model_at_end=True,
        metric_for_best_model="f1",
        greater_is_better=True,
        save_total_limit=3,
        report_to="none"
    )

    # ---------- Trainer ----------
    trainer = Trainer(
        model=model,
        args=training_args,
        train_dataset=train_dataset,
        eval_dataset=dev_dataset,
        compute_metrics=compute_metrics,
    )

    # ---------- Training ----------
    logger.info("Start training...")
    trainer.train()

    # ---------- Save ----------
    logger.info("Saving model...")
    trainer.save_model(OUTPUT_DIR)

    logger.info("Training completed successfully!")

    # ---------- Prediction ----------
    logger.info("Running evaluation on dev set...")
    raw_predictions = trainer.predict(dev_dataset)

    metrics = evaluate_cmrc(
        dev_dataset.features,
        raw_predictions.predictions,
        logger
    )

    logger.info(f"Final Dev Metrics: {metrics}")


if __name__ == "__main__":
    main()