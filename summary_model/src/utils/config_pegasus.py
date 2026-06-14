"""Pegasus 项目统一配置（训练/评估/推理）。

使用方式：
1) 这里定义“长期默认值”；
2) 命令行参数可临时覆盖这些默认值；
3) 远程训练建议优先改这里，保持实验可复现。
"""

from dataclasses import dataclass, field
from pathlib import Path
from typing import List, Optional


def get_summary_root() -> Path:
    """返回 summary_model 根目录。"""
    return Path(__file__).resolve().parents[2]


SUMMARY_ROOT = get_summary_root()
DATA_DIR = SUMMARY_ROOT / "data"
DEFAULT_DATASET_DIR = DATA_DIR / "CLTS+_chunk_relevant"
MODELS_DIR = SUMMARY_ROOT / "models"
BASE_MODELS_DIR = MODELS_DIR / "base_models"
LORA_ADAPTERS_DIR = MODELS_DIR / "lora_adapters"
FINAL_MODELS_DIR = MODELS_DIR / "final_models"
EVAL_REPORTS_DIR = MODELS_DIR / "eval_reports"


@dataclass
class PathConfig:
    """训练、评估、推理的路径配置。"""

    dataset_dir: Path = DEFAULT_DATASET_DIR  # 数据目录（需包含 train/valid/test 的 .src/.tgt）
    models_dir: Path = MODELS_DIR  # 模型总目录
    base_models_dir: Path = BASE_MODELS_DIR  # 基座模型目录
    lora_adapters_dir: Path = LORA_ADAPTERS_DIR  # LoRA adapter 与 checkpoints 目录
    final_models_dir: Path = FINAL_MODELS_DIR  # merge 后可直接推理模型目录
    eval_reports_dir: Path = EVAL_REPORTS_DIR  # 评估报告 JSON 输出目录

    def ensure_dirs(self) -> None:
        """创建训练与评估所需目录。"""
        self.base_models_dir.mkdir(parents=True, exist_ok=True)
        self.lora_adapters_dir.mkdir(parents=True, exist_ok=True)
        self.final_models_dir.mkdir(parents=True, exist_ok=True)
        self.eval_reports_dir.mkdir(parents=True, exist_ok=True)


@dataclass
class ModelConfig:
    """基础模型、序列长度、解码与 LoRA 结构配置。"""

    modelscope_model_id: str = "Fengshenbang/Randeng-Pegasus-523M-Summary-Chinese-V1"  # ModelScope 模型 ID
    preferred_model_dirname: str = "Randeng-Pegasus-523M-Summary-Chinese-V1"  # 本地基座目录名

    max_source_length: int = 768  # 输入最大 token 长度（超长会截断或先分段）
    max_target_length: int = 192  # 摘要最大 token 长度（训练标签与生成上限）

    num_beams: int = 1  # Beam Search 宽度；1 最快，3/4 质量可能更高
    no_repeat_ngram_size: int = 3  # 生成时避免重复 n-gram

    lora_r: int = 4  # LoRA rank（越大可训练参数越多）
    lora_alpha: int = 8  # LoRA 缩放系数
    lora_dropout: float = 0.1  # LoRA dropout（抑制过拟合）

    target_modules: List[str] = field(
        default_factory=lambda: ["q_proj", "k_proj", "v_proj", "out_proj", "fc1", "fc2"]
    )  # LoRA 注入层候选名（代码会自动过滤为模型真实存在层）


@dataclass
class TrainingConfig:
    """训练参数（面向本地与远程 GPU）。"""

    dataset_dir: Path = DEFAULT_DATASET_DIR  # 训练数据目录；推荐指向离线预处理后的数据
    validation_dataset_dir: Optional[Path] = None  # 验证数据目录；None 表示与训练数据目录相同

    force_download: bool = False  # 是否强制重新下载基座模型
    resume_from_checkpoint: Optional[str] = None  # 手动指定断点目录（checkpoint-xxxx）
    auto_resume_from_latest_checkpoint: bool = True  # 未手动指定时，是否自动续训最近 checkpoint

    output_name: str = "pegasus_clts_lora"  # 实验名前缀（决定输出目录名）

    per_device_train_batch_size: int = 2  # 单卡训练 batch size
    per_device_eval_batch_size: int = 2  # 单卡验证 batch size
    gradient_accumulation_steps: int = 8  # 梯度累计步数（等效 batch 放大）

    learning_rate: float = 2e-4  # 学习率
    num_train_epochs: int = 3  # 最大 epoch（配合早停可提前结束）
    max_steps: int = -1  # 最大优化步数；-1 表示按 epoch 训练；>0 会覆盖 epoch 总步数

    weight_decay: float = 0.01  # 权重衰减
    warmup_ratio: float = 0.03  # 学习率预热比例
    lr_scheduler_type: str = "linear"  # 学习率调度器
    optim: str = "adamw_torch"  # 优化器

    evaluation_strategy: str = "epoch"  # 验证频率策略："steps" 或 "epoch" 或 "no"
    save_strategy: str = "epoch"  # 保存策略："steps" 或 "epoch"
    save_steps: int = 300  # steps 保存间隔（save_strategy=steps 时生效）
    eval_steps: int = 300  # steps 验证间隔（evaluation_strategy=steps 时生效）
    save_total_limit: int = 2  # 最多保留 checkpoint 数（防止磁盘爆满）
    logging_steps: int = 10  # 日志打印间隔

    predict_with_generate: bool = False  # 验证时是否执行生成

    dataloader_num_workers: int = 0  # DataLoader 进程数；Windows 本地必须为 0，云端 Linux 可设 4/8
    auto_find_batch_size: bool = False    # OOM 时是否自动降低 batch
    gradient_checkpointing: bool = False  # 省显存开关（会降低训练速度）
    fp16: bool = True  # 半精度 FP16（CUDA 常用）
    bf16: bool = False  # 半精度 BF16（A100/H100 等推荐）
    report_to: List[str] = field(default_factory=lambda: ["tensorboard"])  # 日志上报后端

    early_stopping_enabled: bool = True  # 启用早停
    early_stopping_patience: int = 5  # 连续多少次验证无提升后停止
    early_stopping_threshold: float = 0.1  # 判定“提升”的最小阈值
    load_best_model_at_end: bool = True  # 训练结束自动加载最佳 checkpoint
    metric_for_best_model: str = "eval_loss"  # 最佳模型判定指标
    greater_is_better: bool = False  # 指标是否越大越好（eval_loss 应为 False）

    seed: int = 42  # 随机种子
    force_cpu: bool = False  # 是否强制 CPU（调试使用）

    train_sample_ratio: float = 0.1  # 训练集采样比例
    valid_sample_ratio: float = 0.05  # 验证集采样比例
    test_sample_ratio: float = 0.1  # 测试集采样比例（训练流程中仅用于加载）
    max_train_samples: int = -1  # 训练集样本上限；<=0 表示不限制
    max_valid_samples: int = -1  # 验证集样本上限；<=0 表示不限制
    max_test_samples: int = -1  # 测试集样本上限；<=0 表示不限制

    enable_source_chunking: bool = False  # 是否对超长训练文本分段
    chunk_overlap_tokens: int = 64  # 相邻分段 token 重叠数量
    chunk_min_sentences: int = 2  # 触发重叠回填的最小句子数
    chunk_relevance_filter_enabled: bool = True  # 是否筛掉与摘要弱相关的 chunk，降低弱监督噪声
    chunk_relevance_top_k: int = 3  # 每篇长文最多保留相关度最高的 chunk 数
    chunk_relevance_min_score: float = 0.05  # chunk 与摘要相关度最低阈值；若全低于阈值仍保留最佳 chunk


@dataclass
class ChunkPreprocessConfig:
    """第一阶段离线 chunk 数据构造参数（build_chunk_dataset.py）。"""

    output_dataset_dir: Path = DATA_DIR / "CLTS+_chunk_relevant"  # 输出的新 CLTS+ 格式数据目录
    splits: str = "train,valid,test"  # 要处理的数据 split
    max_samples_per_split: int = -1  # 每个 split 最大样本数；<=0 表示不限制
    num_workers: int = 8  # CPU 多进程 worker 数；0 表示单进程，Linux 云端可设 4/8
    enable_relevance_filter: bool = True  # 是否保留与摘要最相关的 chunk
    relevance_top_k: int = 3  # 每篇长文最多保留 top-k chunk
    relevance_min_score: float = 0.3  # 相关度阈值；若全低于阈值仍保留最佳 chunk


@dataclass
class EvaluationConfig:
    """评估参数（evaluate.py）。"""

    dataset_dir: Path = DEFAULT_DATASET_DIR  # 评估数据目录；evaluate.py 只读取 test split
    model_path: Optional[str] = str(FINAL_MODELS_DIR / "pegasus_clts_lora_merged")  # 待评估 merged 模型路径；None 表示自动选最新
    model_dir: Optional[str] = None  # 兼容旧参数名；建议优先使用 model_path
    max_test_samples: int = 3000  # 评估样本数；<=0 表示全量
    report_name: str = "clts_eval"  # 报告文件名前缀

    compute_bertscore: bool = True  # 是否计算 BERTScore
    bertscore_model_type: str = "bert-base-chinese"  # BERTScore 模型
    bertscore_lang: str = "zh"  # BERTScore 语言
    bertscore_batch_size: int = 16  # BERTScore batch size
    bertscore_idf: bool = False  # BERTScore 是否使用 IDF

    force_cpu: bool = False  # 评估时是否强制 CPU


@dataclass
class PseudoSummaryConfig:
    """第二阶段伪子摘要数据构造参数（build_pseudo_summary_dataset.py）。"""

    model_path: Optional[str] = str(FINAL_MODELS_DIR / "pegasus_clts_lora_merged")  # 第一阶段 merged 模型
    output_dataset_dir: Path = DATA_DIR / "CLTS+_pseudo_reduce"  # 输出的新 CLTS+ 格式数据目录
    splits: str = "train,valid,test"  # 要处理的数据 split
    max_samples_per_split: int = -1  # 每个 split 最大样本数；<=0 表示不限制
    child_summary_max_length: int = 96  # 单个 chunk 生成伪子摘要的最大长度
    reduce_source_max_length: int = 768  # 拼接后的子摘要源文本最大 token 长度
    generation_batch_size: int = 4  # GPU/CPU 生成伪子摘要时的 batch size
    force_cpu: bool = False  # 是否强制 CPU 生成


@dataclass
class InferenceConfig:
    """推理参数（inference.py）。"""

    dataset_dir: Path = DEFAULT_DATASET_DIR  # 可选：从数据集取样本推理时的数据目录
    dataset_split: str = "test"  # 可选：从数据集取样本推理时的 split
    dataset_index: int = 0  # 可选：>=0 时从 dataset_split 读取该行 src 作为输入
    model_dir: Optional[str] = None  # merged 模型目录；None 表示自动选最新
    base_model_dir: Optional[str] = None  # adapter 推理模式下的基座模型目录
    adapter_dir: Optional[str] = None  # adapter 目录；设置后走 base+adapter 推理

    temperature: float = 1.0  # 采样温度；=1 且 top_p=1 时近似关闭采样
    top_p: float = 1.0  # nucleus sampling 的 p
    force_cpu: bool = False  # 推理时是否强制 CPU
    json_output: bool = True  # 是否输出 JSON 结构


 
