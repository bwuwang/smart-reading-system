# RAG QA 模块

本模块为智能阅读系统提供基于 RAG 检索结果的抽取式问答能力。后端 Agent 先复用现有“语义召回 + 关键词召回 + RRF + 轻量重排”得到候选 chunk，再把候选原文交给本模块，由 BERT Question Answering 模型抽取答案并返回证据位置。

## 接入模型

模型目录：`D:\pythonprojects\smart_reading_system\answer_model\models\Bert`

当前目录下存在 `checkpoint-1185`、`checkpoint-2370`、`checkpoint-3555`。根据各 checkpoint 的 `trainer_state.json`：

- `checkpoint-1185`: `eval_f1=83.2833`
- `checkpoint-2370`: `eval_f1=82.4796`
- `checkpoint-3555`: `eval_f1=82.7147`

因此默认接入 `checkpoint-1185`，也就是 F1 最佳的抽取式 BERT 模型。

## 输入输出

脚本从标准输入读取 JSON，向标准输出写出 JSON，便于 Spring `ProcessBuilder` 直接调用。

输入示例：

```json
{
  "question": "孙少平在哪里打工？",
  "contexts": [
    {
      "chunk_id": 1,
      "chapter_no": 2,
      "chunk_no": 4,
      "char_start": 1024,
      "char_end": 1600,
      "content": "候选原文 chunk..."
    }
  ]
}
```

输出示例：

```json
{
  "success": true,
  "answer": "黄原",
  "score": 12.34,
  "confidence": 0.77,
  "model_type": "bert_extractive_qa",
  "model_path": "D:\\pythonprojects\\smart_reading_system\\answer_model\\models\\Bert\\checkpoint-1185",
  "model_f1": 83.28329590865897,
  "best_global_step": 1185,
  "evidence": []
}
```

## 手动运行

```powershell
D:\Miniconda\envs\reading_system\python.exe rag_qa\qa_service.py --model-root answer_model\models\Bert
```

然后输入上面的 JSON。脚本只在 `stdout` 输出结果 JSON，错误信息会进入返回体的 `error` 字段，避免污染后端解析。

## 设计边界

- 不直接访问数据库。
- 不负责召回、融合、重排。
- 不改动现有 `books -> chapters -> chunks -> chunk_vectors` 主流程。
- 仅消费后端传入的候选 chunk，并返回答案、置信度和证据定位。

## 编码说明（UTF-8）

- 后端调用 Python QA 时已显式设置 `PYTHONIOENCODING=utf-8` 与 `PYTHONUTF8=1`。
- QA 脚本已兼容 UTF-8 BOM 输入（会自动去除 `\ufeff`），避免 JSON 解析失败。
- 建议 Java 源文件统一保存为 UTF-8（无 BOM）以避免编译器字符异常。

## 后端 API

前端直接调用 Spring Boot 接口：

```http
POST /api/rag-qa/ask
Content-Type: application/json
```

请求体：

```json
{
  "book_id": 15,
  "question": "孙少平是谁的弟弟？",
  "top_k": 5
}
```

该接口内部复用 Agent 的混合检索流程，并固定进入 `qa` 模块。

## 当前进度记录

已新增并维护进度文件：`rag_qa/修改进度_2026-05-06.md`。  
后续请优先参考该文件继续开发，避免重复修改和跨模块误改。
