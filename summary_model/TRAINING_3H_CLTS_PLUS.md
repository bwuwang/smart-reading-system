# CLTS+ 3% 训练与分段建议（<= 3小时）

## 1. 这次代码改动提供了什么

- 训练脚本新增随机采样参数（可直接训练 3%）：
  - `--train-sample-ratio`
  - `--valid-sample-ratio`
  - `--test-sample-ratio`
- 训练脚本新增超长文本分段参数：
  - `--enable-source-chunking`
  - `--chunk-overlap-tokens`
  - `--chunk-min-sentences`
- 分段逻辑是“按句子边界优先切分，超长句再按 token 窗口切分”，用于避免 > `max-source-length` 的文本被硬截断。

## 2. 是否建议加分段

- 建议加，尤其是你的输入经常超过 1024 tokens 时。
- 不加分段时，训练会直接截断到 `max-source-length`，后半文本信息丢失。
- 加分段后，长文本会被扩成多个训练样本，每个分段共享同一条摘要标签（弱监督方式，工程上实用）。

## 3. 分段后如何训练摘要

- 训练阶段：对超长 `text` 切分成多个 chunk，每个 chunk 对应同一 `summary`。
- 推理阶段建议：使用“分段摘要 -> 汇总再摘要（map-reduce）”流程：
  1. 先对每个 chunk 生成子摘要。
  2. 将子摘要拼接后再做一次摘要，得到最终文档摘要。

说明：这是长文摘要常用工程方案，质量通常明显好于直接截断。

## 4. 你的数据规模与 3% 采样

- 当前 CLTS+ 行数（`*.src`）：
  - `train`: 76264
  - `valid`: 10586
  - `test`: 8643
- 3% 训练集约为 `2288` 条（分段后会扩大样本数）。

## 5. 3小时内训练建议（RTX 4070）

## 方案A：稳妥不超时（推荐先跑）

```powershell
cd D:\pythonprojects\smart_reading_system

python -m summary_model.src.Pegasus.train ^
  --base-model-dir summary_model/models/base_models/Randeng-Pegasus-523M-Summary-Chinese-V1 ^
  --output-name pegasus_clts_3pct_chunk_fast ^
  --train-sample-ratio 0.03 ^
  --valid-sample-ratio 0.10 ^
  --test-sample-ratio 0.10 ^
  --enable-source-chunking ^
  --max-source-length 768 ^
  --chunk-overlap-tokens 64 ^
  --chunk-min-sentences 2 ^
  --max-target-length 192 ^
  --train-batch-size 1 ^
  --eval-batch-size 1 ^
  --grad-accum 8 ^
  --epochs 1 ^
  --max-steps 800 ^
  --learning-rate 2e-4 ^
  --logging-steps 20
```

## 方案B：质量优先但仍控时

```powershell
cd D:\pythonprojects\smart_reading_system

python -m summary_model.src.Pegasus.train ^
  --base-model-dir summary_model/models/base_models/Randeng-Pegasus-523M-Summary-Chinese-V1 ^
  --output-name pegasus_clts_3pct_chunk_balanced ^
  --train-sample-ratio 0.03 ^
  --valid-sample-ratio 0.10 ^
  --test-sample-ratio 0.10 ^
  --enable-source-chunking ^
  --max-source-length 896 ^
  --chunk-overlap-tokens 96 ^
  --chunk-min-sentences 2 ^
  --max-target-length 256 ^
  --train-batch-size 1 ^
  --eval-batch-size 1 ^
  --grad-accum 8 ^
  --epochs 1 ^
  --max-steps 900 ^
  --learning-rate 1.8e-4 ^
  --logging-steps 20
```

## 6. 如何继续调“数据权重”

- 你可以先通过采样比例调“数据量权重”：
  - 5%：`--train-sample-ratio 0.05`
  - 10%：`--train-sample-ratio 0.10`
- 也可以固定训练时长，优先用 `--max-steps` 控制上限，再调采样比例。

## 7. 常见风险与处理

- 显存不足：优先降低 `--max-source-length`（如 896 -> 768 -> 640）。
- 速度过慢：先减小 `--max-steps`，再减小 `--max-target-length`。
- 分段后噪声变大：降低 `--chunk-overlap-tokens`，并保持 `--chunk-min-sentences 2` 或 `3`。
