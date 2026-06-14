# summary_model 使用说明（Pegasus + LoRA）

本目录用于在 CLTS+ 数据集上微调 `Randeng-Pegasus-523M-Summary-Chinese-V1`，并提供训练、评估、推理脚本。

统一默认配置文件：

- `summary_model/src/utils/config_pegasus.py`

原则：

1. 长期默认参数改 `config_pegasus.py`
2. 临时实验可用命令行参数覆盖

## 1. 配置是否覆盖训练/评估/推理脚本

可以。`config_pegasus.py` 中的参数会作为三个脚本默认值来源：

- 训练：`summary_model/src/Pegasus/train.py`
- 评估：`summary_model/src/Pegasus/evaluate.py`
- 推理：`summary_model/src/Pegasus/inference.py`

说明：

- 脚本均支持 CLI 参数覆盖默认值。
- 训练已支持断点恢复（手动指定 checkpoint 或自动恢复最新 checkpoint）。

## 2. 环境安装（Linux）

在项目根目录执行：

```bash
cd /path/to/smart_reading_system
python -m venv .venv
source .venv/bin/activate
pip install -U pip
pip install -r summary_model/requirements.txt
```

如果你有多套 CUDA，请先确认驱动与 CUDA 版本匹配，再安装。

## 3. 数据准备

默认数据目录：

- `summary_model/data/CLTS+`

需包含：

- `train.src` / `train.tgt`
- `valid.src` / `valid.tgt`
- `test.src` / `test.tgt`

## 4. 长文本离线预处理（推荐）

为避免每次训练时都重新做长文本分段，预处理代码统一放在：

```text
summary_model/src/preprocess/
```

两个阶段脚本分开存放、分开执行：

```text
summary_model/src/preprocess/build_chunk_dataset.py
summary_model/src/preprocess/build_pseudo_summary_dataset.py
```

预处理结果统一输出到：

```text
summary_model/data/
```

核心原则：

1. 原始数据 `data/CLTS+` 保持不动。
2. 第一阶段生成 `data/CLTS+_chunk_relevant`。
3. 第二阶段生成 `data/CLTS+_pseudo_reduce`。
4. 训练时把 `--dataset-dir` 指向预处理后的目录，并加 `--no-enable-source-chunking`，避免重复切分。

执行策略：

- 时间不够：只做第一阶段，训练 `chunk -> 完整摘要` 模型，已经能明显减少直接截断带来的信息损失。
- 时间够：先做第一阶段并训练出 stage1 模型，再做第二阶段，训练 `伪子摘要拼接 -> 完整摘要` 的 reduce 模型。
- 第二阶段依赖第一阶段模型；第一阶段不依赖任何已训练模型。

推荐最小闭环：

```text
build_chunk_dataset.py
-> train.py --dataset-dir data/CLTS+_chunk_relevant
-> evaluate.py
```

完整两阶段闭环：

```text
build_chunk_dataset.py
-> train.py 训练 stage1 chunk 模型
-> build_pseudo_summary_dataset.py 使用 stage1 模型生成伪子摘要数据
-> train.py 训练 stage2 reduce 模型
-> evaluate.py 分别评估/对比
```

### 4.1 第一阶段：chunk + 相关度筛选数据

脚本：

```text
summary_model/src/preprocess/build_chunk_dataset.py
```

作用：

```text
原始长文 -> 按 token/句子切 chunk -> 计算 chunk 与完整摘要相关度 -> 保留 top-k chunk
```

输出仍是 CLTS+ 格式：

```text
summary_model/data/CLTS+_chunk_relevant/
|-- train.src
|-- train.tgt
|-- valid.src
|-- valid.tgt
|-- test.src
|-- test.tgt
`-- preprocess_metadata.json
```

Windows 示例：

```powershell
cd D:\pythonprojects\smart_reading_system

& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.preprocess.build_chunk_dataset `
  --dataset-dir summary_model/data/CLTS+ `
  --output-dataset-dir summary_model/data/CLTS+_chunk_relevant `
  --max-source-length 768 `
  --chunk-overlap-tokens 64 `
  --chunk-min-sentences 2 `
  --enable-relevance-filter `
  --relevance-top-k 3 `
  --relevance-min-score 0.05
```

加速参数：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.preprocess.build_chunk_dataset `
  --dataset-dir summary_model/data/CLTS+ `
  --output-dataset-dir summary_model/data/CLTS+_chunk_relevant `
  --num-workers 4
```

说明：

- 第一阶段主要是 tokenizer、切句、相关度计算，属于 CPU 任务，GPU 基本帮不上忙。
- `--num-workers` 会启动多个 CPU worker，每个 worker 自己加载 Pegasus tokenizer，避免 tokenizer pickle 问题。
- 小样本 smoke 不建议开多进程，因为 worker 启动成本比处理本身还高。
- Windows 本地建议 `--num-workers 2~4` 试起；Linux 云端可试 `4~8`。
- 如果内存占用过高或日志太乱，改回 `--num-workers 0`。

快速试跑可以限制每个 split 的样本数：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.preprocess.build_chunk_dataset `
  --dataset-dir summary_model/data/CLTS+ `
  --output-dataset-dir summary_model/data/CLTS+_chunk_relevant_smoke `
  --max-samples-per-split 100
```

第一阶段训练时使用处理后的数据，并关闭在线 chunk：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.Pegasus.train `
  --dataset-dir summary_model/data/CLTS+_chunk_relevant `
  --output-name pegasus_clts_stage1_chunk `
  --no-enable-source-chunking `
  --no-auto-resume-from-latest
```

也可以在 `config_pegasus.py` 中改：

```python
PathConfig.dataset_dir = DATA_DIR / "CLTS+_chunk_relevant"
TrainingConfig.enable_source_chunking = False
```

说明：`train.py` 仍保留在线 chunk 能力，但推荐只在没有离线预处理数据时使用。

### 4.2 第二阶段：伪子摘要 reduce 数据

脚本：

```text
summary_model/src/preprocess/build_pseudo_summary_dataset.py
```

作用：

```text
原始长文 -> 切 chunk -> 第一阶段模型生成每个 chunk 的伪子摘要
伪子摘要拼接文本 -> 原始完整摘要
```

输出：

```text
summary_model/data/CLTS+_pseudo_reduce/
|-- train.src
|-- train.tgt
|-- valid.src
|-- valid.tgt
|-- test.src
|-- test.tgt
`-- preprocess_metadata.json
```

注意：第二阶段必须先有第一阶段训练好的 merged 模型，例如：

```text
summary_model/models/final_models/pegasus_clts_stage1_chunk_merged
```

生成第二阶段数据：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.preprocess.build_pseudo_summary_dataset `
  --dataset-dir summary_model/data/CLTS+ `
  --output-dataset-dir summary_model/data/CLTS+_pseudo_reduce `
  --model-path summary_model/models/final_models/pegasus_clts_stage1_chunk_merged `
  --max-source-length 768 `
  --child-summary-max-length 96 `
  --reduce-source-max-length 768 `
  --generation-batch-size 4 `
  --relevance-top-k 3 `
  --relevance-min-score 0.05
```

加速参数：

- 第二阶段会调用 Pegasus 模型生成伪子摘要，默认会自动使用 CUDA。
- 不要加 `--force-cpu`，除非只是调试。
- `--generation-batch-size` 可以提高 GPU 吞吐，常用 `2/4/8`。
- 如果显存不足，把 `--generation-batch-size` 降到 `1` 或 `2`。

GPU 示例：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.preprocess.build_pseudo_summary_dataset `
  --dataset-dir summary_model/data/CLTS+ `
  --output-dataset-dir summary_model/data/CLTS+_pseudo_reduce `
  --model-path summary_model/models/final_models/pegasus_clts_stage1_chunk_merged `
  --generation-batch-size 4
```

快速试跑：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.preprocess.build_pseudo_summary_dataset `
  --dataset-dir summary_model/data/CLTS+ `
  --output-dataset-dir summary_model/data/CLTS+_pseudo_reduce_smoke `
  --model-path summary_model/models/final_models/pegasus_clts_stage1_chunk_merged `
  --max-samples-per-split 20
```

第二阶段训练：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.Pegasus.train `
  --dataset-dir summary_model/data/CLTS+_pseudo_reduce `
  --output-name pegasus_clts_stage2_reduce `
  --no-enable-source-chunking `
  --no-auto-resume-from-latest
```

第二阶段模型学习的是：

```text
多个 chunk 子摘要的拼接文本 -> 完整摘要
```

它不是直接吃原始长文的模型。后续若做真正长文推理，需要先用第一阶段模型生成子摘要，再用第二阶段模型做 reduce 汇总。

### 4.3 阶段选择建议

| 时间/算力 | 建议做法 | 训练数据目录 | 输出模型建议名 |
| --- | --- | --- | --- |
| 很紧 | 只跑第一阶段 smoke | `data/CLTS+_chunk_relevant_smoke` | `pegasus_clts_stage1_smoke` |
| 中等 | 跑完整第一阶段 | `data/CLTS+_chunk_relevant` | `pegasus_clts_stage1_chunk` |
| 充足 | 第一阶段 + 第二阶段 | `data/CLTS+_pseudo_reduce` | `pegasus_clts_stage2_reduce` |

如果只做第一阶段，后续评估和推理都直接使用 stage1 merged 模型即可。如果做了第二阶段，stage2 模型主要用于“子摘要汇总”，不能单独替代 stage1 直接处理原始长文。

## 5. 远程训练推荐（可断链恢复）

### 5.1 推荐先改 config_pegasus.py

建议关注这些参数：

- `TrainingConfig.output_name`
- `TrainingConfig.num_train_epochs`
- `TrainingConfig.max_steps`
- `TrainingConfig.evaluation_strategy` / `save_strategy`
- `TrainingConfig.train_sample_ratio` / `valid_sample_ratio`
- `TrainingConfig.fp16` / `bf16`
- `TrainingConfig.save_steps` / `eval_steps` / `save_total_limit`
- `TrainingConfig.auto_resume_from_latest_checkpoint`
- `TrainingConfig.early_stopping_enabled`

默认推荐按 epoch 自动分多轮训练和评估：

```python
num_train_epochs = 5
max_steps = -1
evaluation_strategy = "epoch"
save_strategy = "epoch"
```

含义：

- 每个 epoch 训练完会自动跑一次验证集评估。
- 每个 epoch 训练完会自动保存一次 checkpoint。
- `max_steps = -1` 表示不按步数截断，完整按 `num_train_epochs` 训练。
- 如果设置 `max_steps > 0`，`max_steps` 会优先生效，可能还没跑完所有 epoch 就停止。

如果只想限时快速试跑，可以临时改回 steps 模式：

```python
max_steps = 300
evaluation_strategy = "steps"
save_strategy = "steps"
eval_steps = 300
save_steps = 300
```

这会导致最多训练 300 个优化步，并且通常只评估一次。

关于 batch 进度条：

- `per_device_train_batch_size` 是每张卡一次实际送入模型的小 batch 数。
- `gradient_accumulation_steps` 是累积多少个小 batch 后才更新一次参数。
- Trainer 进度条显示的是“优化器更新步数”，不是每一个小 batch。
- 当前默认 `per_device_train_batch_size = 1`、`gradient_accumulation_steps = 8`，所以大约每喂入 8 个样本才会让进度条前进 1 步。
- 如果想让每个小 batch 都对应一次参数更新，可把 `gradient_accumulation_steps` 改成 `1`；但显存压力和训练波动会更大。

训练脚本启动后会打印类似 `Batch schedule: ... micro_batches_per_epoch ... optimizer_steps_per_epoch ...` 的日志，用来确认实际 batch 数和进度条步数。

### 5.2 推荐启动方式：tmux（首选）

```bash
cd /path/to/smart_reading_system
source .venv/bin/activate

tmux new -s pegasus_train
python -m summary_model.src.Pegasus.train 2>&1 | tee summary_model/train.log
```

断开 SSH 后训练会继续。重连后：

```bash
tmux attach -t pegasus_train
```

### 5.3 备选：nohup

```bash
cd /path/to/smart_reading_system
source .venv/bin/activate
nohup python -m summary_model.src.Pegasus.train > summary_model/train.log 2>&1 &
```

查看日志：

```bash
tail -f summary_model/train.log
```

## 6. 断点恢复训练

训练脚本支持两种恢复方式。

### 6.1 自动恢复最新 checkpoint（推荐）

默认开启：

- `TrainingConfig.auto_resume_from_latest_checkpoint = True`

当输出目录下存在 `checkpoint-*` 时，会自动从最新步数恢复。

直接执行：

```bash
python -m summary_model.src.Pegasus.train
```

### 6.2 手动指定 checkpoint

```bash
python -m summary_model.src.Pegasus.train \
  --resume-from-checkpoint summary_model/models/lora_adapters/<output_name>_checkpoints/checkpoint-1200
```

如果你想强制从头开始：

```bash
python -m summary_model.src.Pegasus.train --no-auto-resume-from-latest
```

## 7. 常用命令

训练：

```bash
python -m summary_model.src.Pegasus.train \
  --train-dataset-dir summary_model/data/CLTS+_chunk_relevant \
  --no-enable-source-chunking
```

评估：

```bash
python -m summary_model.src.Pegasus.evaluate \
  --model-path summary_model/models/final_models/<output_name>_merged \
  --max-test-samples 500
```

推理：

```bash
python -m summary_model.src.Pegasus.inference \
  --model-dir summary_model/models/final_models/<output_name>_merged \
  --text "在这里输入待摘要文本" \
  --json-output
```

从数据集取一条样本推理：

```bash
python -m summary_model.src.Pegasus.inference \
  --model-dir summary_model/models/final_models/<output_name>_merged \
  --dataset-dir summary_model/data/CLTS+_chunk_relevant \
  --dataset-split test \
  --dataset-index 0 \
  --json-output
```

### 7.1 数据集路径参数

训练、评估、推理都有独立的数据集路径参数：

| 脚本 | 参数 | 默认配置 | 读取哪些 split |
| --- | --- | --- | --- |
| `train.py` | `--train-dataset-dir` | `TrainingConfig.dataset_dir` | 只读 `train` |
| `train.py` | `--validation-dataset-dir` | `TrainingConfig.validation_dataset_dir` | 仅 `evaluation_strategy != "no"` 时读 `valid` |
| `evaluate.py` | `--dataset-dir` | `EvaluationConfig.dataset_dir` | 只读 `test` |
| `inference.py` | `--dataset-dir` | `InferenceConfig.dataset_dir` | 配合 `--dataset-split` / `--dataset-index` 读取单条 `src` |

兼容说明：

- `train.py --dataset-dir` 仍可用，作为 `--train-dataset-dir` 的旧别名。
- 训练阶段不再加载 test split。
- 如果训练时设置 `--evaluation-strategy no`，也不会加载 valid split。
- 默认推荐训练读取离线预处理后的 `summary_model/data/CLTS+_chunk_relevant`，并保持 `--no-enable-source-chunking`。

## 8. 训练产物目录

- checkpoint：`summary_model/models/lora_adapters/<output_name>_checkpoints`
- adapter：`summary_model/models/lora_adapters/<output_name>_adapter`
- merged 模型：`summary_model/models/final_models/<output_name>_merged`
- 训练元数据：`summary_model/models/final_models/latest_train.json`
- 评估报告：`summary_model/models/eval_reports/*.json`

### 如何判断训练已经完成

训练完整结束后，至少应看到这些文件：

```text
summary_model/models/final_models/<output_name>_merged/model.safetensors
summary_model/models/final_models/<output_name>_merged/train_metadata.json
summary_model/models/final_models/latest_train.json
summary_model/models/lora_adapters/<output_name>_adapter/adapter_model.safetensors
```

例如当前训练产物：

```text
summary_model/models/final_models/pegasus_clts_lora_long_merged
summary_model/models/lora_adapters/pegasus_clts_lora_long_adapter
```

如果只看到 `checkpoint-*`，但没有 `_merged/model.safetensors`，通常表示训练中断或还没有执行到最终 merge 保存阶段。

## 9. 调用 evaluate.py 评估模型指标

评估入口：

```text
summary_model/src/Pegasus/evaluate.py
```

### 在配置文件里指定待评估模型

可以直接改：

```text
summary_model/src/utils/config_pegasus.py
```

找到 `EvaluationConfig`：

```python
class EvaluationConfig:
    model_path = "D:/pythonprojects/smart_reading_system/summary_model/models/final_models/pegasus_clts_lora_long_merged"
```

`model_path` 就是要评估的 merged 模型目录。设置后可以直接运行：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.Pegasus.evaluate
```

说明：

- `model_path` 优先级最高，推荐使用。
- `model_path = None` 时，会自动选择 `summary_model/models/final_models` 下最新的 `*_merged` 模型。
- 命令行也可以临时覆盖：`--model-path <模型目录>`。
- 旧参数 `--model-dir` 仍然可用，作为兼容别名。

### Windows 本地评估当前训练好的模型

在项目根目录执行：

```powershell
cd D:\pythonprojects\smart_reading_system

& D:\Miniconda\envs\summary_model\python.exe `
  d:/pythonprojects/smart_reading_system/summary_model/src/Pegasus/evaluate.py `
  --model-path summary_model/models/final_models/pegasus_clts_lora_long_merged `
  --max-test-samples 500 `
  --max-source-length 768 `
  --max-target-length 192 `
  --num-beams 1 `
  --report-name pegasus_clts_lora_long_eval
```

如果 BERTScore 下载或计算太慢，可以先关闭，只跑 ROUGE 和 BLEU：

```powershell
& D:\Miniconda\envs\summary_model\python.exe `
  d:/pythonprojects/smart_reading_system/summary_model/src/Pegasus/evaluate.py `
  --model-path summary_model/models/final_models/pegasus_clts_lora_long_merged `
  --max-test-samples 500 `
  --disable-bertscore `
  --report-name pegasus_clts_lora_long_eval_fast
```

也可以用模块方式运行：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.Pegasus.evaluate `
  --model-path summary_model/models/final_models/pegasus_clts_lora_long_merged `
  --max-test-samples 500 `
  --disable-bertscore `
  --report-name pegasus_clts_lora_long_eval_fast
```

### 全量测试集评估

`--max-test-samples` 小于等于 0 表示不限制样本数，即评估全量 test split：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_model.src.Pegasus.evaluate `
  --model-path summary_model/models/final_models/pegasus_clts_lora_long_merged `
  --max-test-samples -1 `
  --disable-bertscore `
  --report-name pegasus_clts_lora_long_eval_full
```

全量评估会明显更慢，建议先用 200 或 500 条确认流程正常。

### 评估报告在哪里

评估完成后会在这里生成 JSON：

```text
summary_model/models/eval_reports/<report-name>_<timestamp>.json
```

例如：

```text
summary_model/models/eval_reports/pegasus_clts_lora_long_eval_fast_20260503_140000.json
```

报告主要字段：

```json
{
  "test_samples": 500,
  "rouge": {
    "rouge1_f1": 0.23,
    "rouge2_f1": 0.15,
    "rougeL_f1": 0.22
  },
  "bleu": {
    "bleu1": 0.33,
    "bleu4": 0.17
  },
  "bertscore": {
    "precision": 0.70,
    "recall": 0.69,
    "f1": 0.70
  }
}
```

重点看：

- `rouge.rouge1_f1`：摘要与参考摘要的一元重合 F1
- `rouge.rouge2_f1`：二元短语重合 F1，更严格
- `rouge.rougeL_f1`：最长公共子序列 F1
- `bleu.bleu4`：4-gram BLEU
- `bertscore.f1`：语义相似度，开启 BERTScore 时才有

命令行也会打印 ROUGE、BLEU、BERTScore 的汇总日志。

## 10. 远程训练参数建议

### 单卡 24GB 显存（优先稳定）

- `per_device_train_batch_size = 1`
- `gradient_accumulation_steps = 8~16`
- `max_source_length = 640~768`
- `fp16 = True`
- `gradient_checkpointing = True`
- `save_steps = 200`
- `eval_steps = 200`
- `save_total_limit = 2`

### A100/H100（优先速度）

- `bf16 = True`
- `fp16 = False`
- Linux 云端可设 `dataloader_num_workers = 4~8`
- Windows 本地必须保持 `dataloader_num_workers = 0`

说明：当前 Pegasus tokenizer 来自本地 `tokenizers_pegasus.py` 动态加载。在 Windows 上，PyTorch DataLoader 多进程会尝试 pickle tokenizer，容易报：

```text
_pickle.PicklingError: Can't pickle <class 'tokenizers_pegasus_local.PegasusTokenizer'>
```

训练脚本已做保护：检测到 Windows 且 `dataloader_num_workers != 0` 时，会自动强制改成 0。云端 Linux 没有这个限制，可以手动调大 worker 数提高取数速度。

### OOM 调参顺序

1. 降 `max_source_length`
2. 保持 `per_device_train_batch_size = 1`
3. 开 `gradient_checkpointing = True`
4. 开 `auto_find_batch_size = True`
5. 再降 `max_target_length`

## 11. 配置项说明

`config_pegasus.py` 已为每个参数补齐中文注释，建议直接在文件内查看含义后再改。 

## 12. 常见提示与报错

### tokenizer deprecated

```text
FutureWarning: `tokenizer` is deprecated ... Use `processing_class` instead.
```

这是 Transformers 5.0 兼容性提示。当前 `train.py` 已自动检测 `Seq2SeqTrainer` 是否支持 `processing_class`，支持时会使用新参数。

### No label_names provided

```text
No label_names provided for model class `PeftModelForSeq2SeqLM`
```

这是 PEFT 模型包装后 Trainer 无法自动识别标签字段导致的提示。当前 `train.py` 已显式设置 `label_names=["labels"]`。

### Windows PicklingError

```text
_pickle.PicklingError: Can't pickle <class 'tokenizers_pegasus_local.PegasusTokenizer'>
```

原因是 Windows 多进程 DataLoader 需要 pickle tokenizer，而本地动态加载的 Pegasus tokenizer 不可 pickle。解决方式：

```powershell
python -m summary_model.src.Pegasus.train --dataloader-num-workers 0
```

或在 `config_pegasus.py` 中保持：

```python
dataloader_num_workers = 0
```

### gradient_checkpointing 导致 loss 无梯度

```text
UserWarning: None of the inputs have requires_grad=True. Gradients will be None
RuntimeError: element 0 of tensors does not require grad and does not have a grad_fn
```

这是 LoRA/PEFT 与 `gradient_checkpointing=True` 配合时的常见问题。训练脚本已在开启梯度检查点时调用 `enable_input_require_grads()` 修复梯度链。若本地训练仍遇到兼容问题，可先关闭梯度检查点：

```powershell
python -m summary_model.src.Pegasus.train --no-gradient-checkpointing
```

或在 `config_pegasus.py` 中设置：

```python
gradient_checkpointing = False
```
