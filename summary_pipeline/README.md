# Summary Pipeline

该目录是摘要生成的离线逻辑模块，用于在已训练好的 Pegasus 摘要模型之上完成：

```text
书籍父 chunk -> chunk 摘要 -> 章节摘要 -> 全书摘要
```

当前只实现 pipeline 逻辑和命令行脚本，暂时没有接 Spring Boot API，也没有给前端调用。

## 目录结构

```text
summary_pipeline/
  config.py          # 摘要流水线默认参数
  text_utils.py      # 分句、分词、token 估算、文本清洗
  optimizers.py      # LtoG 块级筛选、TRMMA 关键句筛选
  summarizer.py      # Pegasus 模型加载与批量生成封装
  pipeline.py        # chunk/章节/全书分层摘要主流程
  io.py              # chunk JSON 输入、summary JSON 输出
  run_pipeline.py    # 离线命令行入口
```

## LtoG 与 TRMMA

`LtoG` 是 Local-to-Global 块级筛选。它用于从多个候选块里选出最能代表整体主题的块，例如从一章的多个 chunk 中选出重点 chunk，或从全书的多个章节摘要中选出重点章节。

`TRMMA` 是 TextRank 风格的多因子关键句筛选。它用于在一个较长文本内部选关键句，综合句子相似度、标题相关性、位置权重等因素，把输入压缩到 Pegasus 能处理的长度。

二者分工：

```text
LtoG：决定保留哪些块
TRMMA：决定一个长块里保留哪些句子
Pegasus：把筛选后的内容生成自然语言摘要
```

## Chunk 上限关系

当前项目有三种长度概念：

```text 
书籍导入父 chunk：1024 token
检索子 chunk：220 token
摘要模型输入：768 token
```

位置：

- 父 chunk：`reading-system-spring/src/main/resources/application.yml`
  - `book.pipeline.max-chunk-tokens: 1024`
- 检索子 chunk：
  - `book.pipeline.retrieval.max-chunk-tokens: 220`
- 摘要模型：
  - `summary_model/src/utils/config_pegasus.py`
  - `ModelConfig.max_source_length = 768`

本模块使用的是书籍导入时生成的“父 chunk”，不是 retrieval 子 chunk。由于父 chunk 可能超过摘要模型输入上限，所以默认会在送入 Pegasus 前把输入压缩到约 `720 token`。

## 两种模式

当前支持两种摘要模式，由 `summary_mode` 或命令行 `--summary-mode` 控制。

### quality 模式

默认模式，质量优先。

```text
章节内所有原始 chunk
  -> 每个 chunk 先用 TRMMA 压缩
  -> Pegasus 生成每个 chunk 摘要
  -> LtoG 在 chunk 摘要层筛选重点
  -> TRMMA 压缩章节聚合输入
  -> Pegasus 生成章节摘要
```

优点：

- 每个 chunk 都有机会被模型读到。
- 信息损失更小。
- 更适合正式章节摘要和全书摘要。

缺点：

- 需要对所有 chunk 调 Pegasus，速度较慢。

### fast 模式

速度优先。

```text
章节内所有原始 chunk
  -> LtoG 先筛选重点原始 chunk
  -> 只对被选中的 chunk 用 TRMMA + Pegasus 生成 chunk 摘要
  -> TRMMA 压缩章节聚合输入
  -> Pegasus 生成章节摘要
```

优点：

- Pegasus 调用次数更少。
- 章节很多或 chunk 很多时明显更快。

缺点：

- 在生成 chunk 摘要之前就丢弃了一部分原文块，可能漏掉局部细节。

建议：

```text
正式摘要：quality
快速预览：fast
```

## 全书摘要流程

无论 `quality` 还是 `fast`，全书层流程一致：

```text
所有章节摘要
  -> LtoG 筛选重要章节摘要
  -> TRMMA 压缩全书聚合输入
  -> Pegasus 生成全书摘要
```

输出 JSON 中会包含：

```text
summary_mode
selected_chapter_nos
每章 selected_chunk_nos
chunk / chapter / book 三层摘要
```

## 参数在哪里改

默认参数在：

```text
summary_pipeline/config.py
```

常用参数：

```python
summary_mode = "quality"  # "quality" 或 "fast"
model_dir = "summary_model/models/final_models/pegasus_clts_lora_merged"
batch_size = 1
force_cpu = False
num_beams = 3

chunk_input_token_budget = 720
chapter_input_token_budget = 720
book_input_token_budget = 720

chunk_summary_max_length = 128
chapter_summary_max_length = 192
book_summary_max_length = 256

chapter_ltog_max_chunks = 12
book_ltog_max_chapters = 16
```

含义：

- `summary_mode`：`quality` 先摘要所有 chunk，`fast` 先 LtoG 筛原始 chunk。
- `model_dir`：使用哪个 merged Pegasus 摘要模型。
- `batch_size`：推理 batch size。本地显存不足时保持 `1`。
- `num_beams`：生成时 beam search 宽度。`1` 最快，`3/4` 通常质量更好。
- `chunk_input_token_budget`：单个父 chunk 送入模型前的压缩上限。
- `chapter_input_token_budget`：章节聚合摘要输入上限。
- `book_input_token_budget`：全书聚合摘要输入上限。
- `chunk_summary_max_length`：chunk 摘要最大生成长度。
- `chapter_summary_max_length`：章节摘要最大生成长度。
- `book_summary_max_length`：全书摘要最大生成长度。
- `chapter_ltog_max_chunks`：每章最多保留多少个 chunk 参与章节摘要。
- `book_ltog_max_chapters`：全书最多保留多少章摘要参与全书摘要。

也可以在命令行临时覆盖这些参数。

后端调用 Python 的路径参数在：

```text
reading-system-spring/src/main/resources/application.yml
```

当前配置项：

```yaml
summary:
  model:
    path: D:\\pythonprojects\\smart_reading_system\\summary_model\\models\\final_models\\pegasus_clts_lora_merged
  python:
    script:
      path: D:\\pythonprojects\\smart_reading_system\\summary_pipeline\\api_service.py
    executable: D:\\Miniconda\\envs\\summary_model\\python.exe
    timeout:
      seconds: 1800
```

如果你要换模型，优先改 `summary.model.path`。

如果你要换 Python 环境，改 `summary.python.executable`。

如果全书摘要时间很长，改 `summary.python.timeout.seconds`。

## 后端 API

Spring Boot 当前暴露了摘要接口：

```text
POST /api/summary/generate/text
POST /api/summary/generate/chapter
POST /api/summary/generate/book
```

前端的 axios `baseURL` 是 `/api`，所以前端实际调用时写：

```js
request.post('/summary/generate/book', payload)
```

不要写成：

```js
request.post('/api/summary/generate/book', payload)
```

否则会变成 `/api/api/summary/...`。

### 全书摘要请求

前端只需要传 `bookId`，后端会自己从数据库读取该书的 chapters 和父 chunk。

```json
{
  "type": "book",
  "scope": "book",
  "bookId": 1,
  "summaryMode": "quality",
  "profile": "balanced"
}
```

字段说明：

- `bookId`：书籍 ID。
- `summaryMode`：`quality` 或 `fast`。
- `profile`：`fast`、`balanced` 或 `quality`。

### 章节摘要请求

可以传 `chapterId`：

```json
{
  "type": "chapter",
  "scope": "chapter",
  "chapterId": 10,
  "summaryMode": "quality",
  "profile": "balanced"
}
```

也可以传 `bookId + chapterNo`：

```json
{
  "type": "chapter",
  "scope": "chapter",
  "bookId": 1,
  "chapterNo": 2,
  "summaryMode": "fast",
  "profile": "fast"
}
```

### 文本摘要请求

```json
{
  "type": "text",
  "scope": "text",
  "title": "可选标题",
  "content": "待摘要文本",
  "maxLength": 128,
  "profile": "balanced"
}
```

## Profile 预设

API 调用时，`profile` 会映射为一组默认参数。

```text
fast:
  summary_mode = fast
  num_beams = 1
  chapter_ltog_max_chunks = 8
  book_ltog_max_chapters = 10

balanced:
  summary_mode = quality
  num_beams = 3
  chapter_ltog_max_chunks = 12
  book_ltog_max_chapters = 16

quality:
  summary_mode = quality
  num_beams = 4
  chapter_ltog_max_chunks = 16
  book_ltog_max_chapters = 24
```

这些预设定义在：

```text
summary_pipeline/api_service.py
```

如果请求里同时传了 `summaryMode`，会覆盖 profile 中的 `summary_mode`。

## 输入 JSON 格式

支持两种结构。

### chunk_manager 导出格式

```json
{
  "book_id": 1,
  "title": "测试书籍",
  "chapters": [
    {
      "chapter_idx": 1,
      "title": "第一章",
      "sections": [
        {
          "section_idx": 1,
          "chunks": [
            {
              "chunk_idx": 1,
              "token_count": 800,
              "content": "chunk 正文",
              "char_start": 0,
              "char_end": 1200
            }
          ]
        }
      ]
    }
  ]
}
```

### Spring 风格扁平格式

```json
{
  "bookId": 1,
  "title": "测试书籍",
  "chapters": [
    {
      "chapterId": 10,
      "chapterNo": 1,
      "chapterTitle": "第一章",
      "chunks": [
        {
          "chunkId": 100,
          "chunkNo": 1,
          "tokenCount": 800,
          "chunkContent": "chunk 正文",
          "charStart": 0,
          "charEnd": 1200
        }
      ]
    }
  ]
}
```

## 输出 JSON 格式

```json
{
  "book_id": 1,
  "title": "测试书籍",
  "summary_mode": "quality",
  "selected_chapter_nos": [1, 2],
  "summary": "全书摘要",
  "chapters": [
    {
      "chapter_id": 10,
      "chapter_no": 1,
      "title": "第一章",
      "selected_chunk_nos": [1, 2, 4],
      "source_tokens": 3200,
      "optimized_tokens": 650,
      "summary": "章节摘要",
      "chunks": [
        {
          "chunk_id": 100,
          "chapter_no": 1,
          "chunk_no": 1,
          "source_tokens": 800,
          "optimized_tokens": 620,
          "summary": "chunk 摘要"
        }
      ]
    }
  ]
}
```

说明：

- `quality` 模式下，`chunks` 通常包含该章所有 chunk 的摘要。
- `fast` 模式下，`chunks` 只包含 LtoG 选中的 chunk 摘要。

## 运行方式

在项目根目录执行。

默认质量模式：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_pipeline.run_pipeline `
  --input D:/path/to/book_chunks.json `
  --output D:/path/to/book_summary.json
```

速度模式：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_pipeline.run_pipeline `
  --input D:/path/to/book_chunks.json `
  --output D:/path/to/book_summary_fast.json `
  --summary-mode fast
```

指定模型路径：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_pipeline.run_pipeline `
  --input D:/path/to/book_chunks.json `
  --output D:/path/to/book_summary.json `
  --model-dir D:/pythonprojects/smart_reading_system/summary_model/models/final_models/pegasus_clts_lora_merged
```

快速测试逻辑，不加载 Pegasus：

```powershell
& D:\Miniconda\envs\summary_model\python.exe -m summary_pipeline.run_pipeline `
  --input D:/path/to/book_chunks.json `
  --output D:/path/to/book_summary.json `
  --dry-run
```

## 调参建议

速度优先：

```powershell
--summary-mode fast `
--num-beams 1 `
--batch-size 1 `
--chapter-ltog-max-chunks 8 `
--book-ltog-max-chapters 10
```

质量优先：

```powershell
--summary-mode quality `
--num-beams 3 `
--chunk-input-token-budget 720 `
--chapter-ltog-max-chunks 12 `
--book-ltog-max-chapters 16
```

如果显存不足：

```powershell
--batch-size 1
```

如果章节摘要覆盖不足，可以提高：

```powershell
--chapter-ltog-max-chunks 16
```

如果全书摘要遗漏章节较多，可以提高：

```powershell
--book-ltog-max-chapters 24
```

## 当前边界

- 目前没有数据库读取逻辑，需要先准备 chunk JSON。
- 目前没有 API，后端接入时可以直接调用 `BookSummaryPipeline` 或执行 `run_pipeline.py`。
- 当前 LtoG/TRMMA 是轻量工程实现，主要用于控制输入长度和提升信息密度。
- Pegasus 模型仍有 `max_source_length` 限制，不能把整章或全书原文一次性直接送入模型。
