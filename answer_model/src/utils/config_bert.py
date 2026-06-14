# ===============================
# CMRC 训练配置
# ===============================

import os

BASE_DIR = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

MODEL_NAME = "bert-base-chinese"

TRAIN_PATH = os.path.join(BASE_DIR, "data", "cmrc", "train_clean.json")
DEV_PATH = os.path.join(BASE_DIR, "data", "cmrc", "dev.json")

OUTPUT_DIR = os.path.join(BASE_DIR, "models", "cmrc_model")
LOG_DIR = os.path.join(BASE_DIR, "logs")

MAX_LENGTH = 384
stride = 128
BATCH_SIZE = 16
LEARNING_RATE = 3e-5
EPOCHS = 3
WEIGHT_DECAY = 0.01
