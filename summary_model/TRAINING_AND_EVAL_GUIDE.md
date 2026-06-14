# Pegasus 摘要模型训练与评估指南

本文档基于当前工程代码编写，适用于 summary_model 模块。

适用前提：基础模型已下载到 `models/base_models`，例如 `Randeng-Pegasus-523M-Summary-Chinese-V1`。

---

## 1. 模块目标与方案

- 任务：中文长文本摘要（CLTS+）
- 模型：`Randeng-Pegasus-523M-Summary-Chinese-V1`
- 微调方式：LoRA
- 评估指标：ROUGE-1 / ROUGE-2 / ROUGE-L（F1）

核心入口：
- 训练：`summary_model/src/Pegasus/train.py`
- 评估：`summary_model/src/Pegasus/evaluate.py`
- 推理：`summary_model/src/Pegasus/inference.py`

---

## 2. 工程结构（summary_model）

```text
summary_model/
├─ requirements.txt
├─ data/
│  └─ CLTS+/
│     ├─ train.src
│     ├─ train.tgt
│     ├─ valid.src
│     ├─ valid.tgt
│     ├─ test.src
│     └─ test.tgt
├─ models/
│  ├─ base_models/        # 已下载基础模型
│  ├─ lora_adapters/      # 训练产生的 LoRA adapter / checkpoints
│  ├─ final_models/       # merge 后的最终模型
│  └─ eval_reports/       # 评估报告 JSON
└─ src/
   ├─ Pegasus/
   │  ├─ train.py
   │  ├─ evaluate.py
   │  ├─ inference.py
   │  └─ download_model.py
   └─ utils/
      ├─ config_pegasus.py
      ├─ dataset_pegasus.py
      ├─ model_utils.py
      ├─ metrics_pegasus.py
      └─ io_utils.py
```

---

## 3. 运行环境与安装

建议在项目根目录执行命令（而不是进入 `summary_model/src` 后直接跑脚本），使用模块方式运行，避免导入路径问题。

```powershell
cd D:\pythonprojects\smart_reading_system

# 建议先激活你的 conda 环境
conda activate reading_system

# 安装依赖
pip install -r summary_model\requirements.txt
```

如果你已经有 `.conda` 本地环境，也可使用绝对解释器：

```powershell
D:/pythonprojects/smart_reading_system/.conda/python.exe -m summary_model.src.Pegasus.train --help
```

---

## 4. 数据准备规范

`CLTS+` 数据目录默认：`summary_model/data/CLTS+`

必须包含以下平行语料文件：
- `train.src`：训练输入文本
- `train.tgt`：训练摘要
- `valid.src`：验证输入文本
- `valid.tgt`：验证摘要
- `test.src`：测试输入文本
- `test.tgt`：测试摘要

要求：
- `.src` 与 `.tgt` 按行一一对应
- 空行会被跳过
- 如果文件为空或对齐后无有效样本，会抛出异常

---

## 5. 训练流程

### 5.1 快速试跑（建议先验证流程）

```powershell
cd D:\pythonprojects\smart_reading_system

python -m summary_model.src.Pegasus.train ^
  --base-model-dir summary_model/models/base_models/Randeng-Pegasus-523M-Summary-Chinese-V1 ^
  --output-name pegasus_clts_smoke ^
  --epochs 1 ^
  --max-train-samples 200 ^
  --max-valid-samples 50 ^
  --max-test-samples 50 ^
  --train-batch-size 1 ^
  --eval-batch-size 1 ^
  --grad-accum 8
```

### 5.2 正式训练示例

```powershell
cd D:\pythonprojects\smart_reading_system

python -m summary_model.src.Pegasus.train ^
  --base-model-dir summary_model/models/base_models/Randeng-Pegasus-523M-Summary-Chinese-V1 ^
  --output-name pegasus_clts_lora_v1 ^
  --epochs 3 ^
  --learning-rate 2e-4 ^
  --train-batch-size 1 ^
  --eval-batch-size 1 ^
  --grad-accum 8 ^
  --max-source-length 2048 ^
  --max-target-length 512 ^
  --num-beams 4
```

### 5.3 训练产物说明

训练成功后，默认会生成：

- `summary_model/models/lora_adapters/<output-name>_checkpoints/`
- `summary_model/models/lora_adapters/<output-name>_adapter/`
- `summary_model/models/final_models/<output-name>_merged/`
- `summary_model/models/final_models/latest_train.json`
- `summary_model/models/final_models/<output-name>_merged/train_metadata.json`

其中：
- `_adapter` 是 LoRA 权重（便于继续训练或独立加载）
- `_merged` 是合并后的可直接推理模型

---

## 6. 训练参数说明（train.py）

### 6.1 数据与路径参数

- `--dataset-dir`：数据目录，默认 `summary_model/data/CLTS+`
- `--model-id`：ModelScope 模型 ID（默认 `Fengshenbang/Randeng-Pegasus-523M-Summary-Chinese-V1`）
- `--base-model-dir`：本地基础模型目录（已下载时推荐显式指定）
- `--force-download`：强制重新下载基础模型
- `--output-name`：本次训练任务名（影响输出目录名）

### 6.2 训练超参数

- `--epochs`：训练轮数，默认 1
- `--train-batch-size`：训练 batch size，默认 1
- `--eval-batch-size`：验证 batch size，默认 1
- `--grad-accum`：梯度累积步数，默认 8
- `--learning-rate`：学习率，默认 `2e-4`
- `--weight-decay`：权重衰减，默认 `0.01`
- `--warmup-ratio`：warmup 比例，默认 `0.03`
- `--max-steps`：最大训练步数（>0 时生效）
- `--seed`：随机种子，默认 42

### 6.3 文本长度与解码参数

- `--max-source-length`：输入最大长度，默认 2048
- `--max-target-length`：目标摘要最大长度，默认 512
- `--num-beams`：生成 beam size，默认 4

### 6.4 LoRA 参数

- `--lora-r`：LoRA rank，默认 8
- `--lora-alpha`：LoRA alpha，默认 16
- `--lora-dropout`：LoRA dropout，默认 0.1
- `--target-modules`：LoRA 注入模块名（逗号分隔）
  - 默认：`q_proj,k_proj,v_proj,out_proj,fc1,fc2`
  - 程序会自动按模型实际结构筛选可用模块

### 6.5 数据采样与日志保存

- `--max-train-samples`：限制训练集样本数（<=0 表示不限）
- `--max-valid-samples`：限制验证集样本数
- `--max-test-samples`：限制测试集样本数
- `--logging-steps`：日志打印间隔，默认 20
- `--save-total-limit`：最多保留 checkpoint 数，默认 2

### 6.6 设备参数

- `--force-cpu`：强制 CPU（未显卡或调试时使用）

默认情况下：
- 若检测到 CUDA，可使用 `fp16=True`
- 否则自动回落 CPU

---

## 7. 评估流程（evaluate.py）

### 7.1 评估命令示例

```powershell
cd D:\pythonprojects\smart_reading_system

python -m summary_model.src.Pegasus.evaluate ^
  --dataset-dir summary_model/data/CLTS+ ^
  --model-dir summary_model/models/final_models/pegasus_clts_lora_v1_merged ^
  --max-test-samples 500 ^
  --max-source-length 2048 ^
  --max-target-length 512 ^
  --num-beams 4 ^
  --report-name pegasus_clts_eval_v1
```

如果不传 `--model-dir`，会自动使用 `final_models` 下最近修改的 `_merged` 模型目录。

### 7.2 评估参数说明

- `--dataset-dir`：测试数据目录
- `--model-dir`：待评估 merged 模型路径
- `--max-test-samples`：测试样本上限（默认 500）
- `--max-source-length`：输入最大长度
- `--max-target-length`：生成最大长度
- `--num-beams`：beam size
- `--force-cpu`：强制 CPU
- `--report-name`：评估报告名前缀

### 7.3 评估输出

报告保存在：
- `summary_model/models/eval_reports/<report-name>_<timestamp>.json`

报告字段示例：

```json
{
  "report_time": "20260420_130000",
  "model_dir": ".../final_models/pegasus_clts_lora_v1_merged",
  "dataset_dir": ".../data/CLTS+",
  "test_samples": 500,
  "rouge": {
    "rouge1_f1": 0.42,
    "rouge2_f1": 0.21,
    "rougeL_f1": 0.38
  }
}
```

---

## 8. 推理流程（inference.py）

### 8.1 使用 merged 模型推理

```powershell
cd D:\pythonprojects\smart_reading_system

python -m summary_model.src.Pegasus.inference ^
  --model-dir summary_model/models/final_models/pegasus_clts_lora_v1_merged ^
  --text "在这里放需要摘要的长文本" ^
  --max-source-length 2048 ^
  --max-target-length 512 ^
  --num-beams 4
```

### 8.2 使用 base + adapter 推理

```powershell
python -m summary_model.src.Pegasus.inference ^
  --base-model-dir summary_model/models/base_models/Randeng-Pegasus-523M-Summary-Chinese-V1 ^
  --adapter-dir summary_model/models/lora_adapters/pegasus_clts_lora_v1_adapter ^
  --input-file D:\data\sample.txt ^
  --json-output
```

### 8.3 推理参数补充

- `--text` 与 `--input-file` 二选一
- `--temperature`、`--top-p`：采样参数
  - 当 `temperature != 1.0` 或 `top-p < 1.0` 时启用采样
- `--json-output`：以 JSON 形式输出摘要

---

## 9. 推荐执行顺序

1. 准备并检查 CLTS+ 数据文件完整性
2. 先做一次小样本 smoke 训练
3. 再做正式训练（完整数据 + 合理轮数）
4. 对 `_merged` 模型跑评估并保存报告
5. 用 `inference.py` 做人工抽样验证
6. 固化最佳模型目录与评估报告

---

## 10. 常见问题

### Q1：基础模型已经在 base_models，还会下载吗？
不会。默认会优先复用 `--base-model-dir` 下已存在的 `config.json` 模型目录。只有设置 `--force-download` 才会强制下载。

### Q2：为什么建议用 `python -m summary_model.src.Pegasus.xxx`？
当前代码采用包导入（`from summary_model.src...`），模块运行方式最稳，能避免路径导入错误。

### Q3：显存不够怎么办？
- 降低 `--max-source-length`
- 降低 `--num-beams`
- 保持较小 batch，并通过 `--grad-accum` 提升等效 batch
- 必要时使用 `--force-cpu` 先验证流程

### Q4：如何快速定位本次训练配置？
查看：
- `summary_model/models/final_models/latest_train.json`
- `summary_model/models/final_models/<output-name>_merged/train_metadata.json`

---

## 11. 与开发文档对齐说明

与项目开发文档保持一致：摘要主线为 `Pegasus-523M + LoRA + CLTS+`，并通过后端 API 对外提供摘要能力，不建议前端直接调用训练/推理脚本。
