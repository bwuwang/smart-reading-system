# Embedding Service Guide

This service provides embedding vectors for the Spring `book pipeline`.
Current default model is `bge-m3` (1024-dim).

## 1) Install dependencies

```powershell
cd D:\pythonprojects\smart_reading_system
D:\Miniconda\envs\reading_system\python.exe -m pip install -r semantic_retrieval\requirements_embedding_service.txt
```

## 2) Start service

```powershell
cd D:\pythonprojects\smart_reading_system
D:\Miniconda\envs\reading_system\python.exe semantic_retrieval\embedding_service.py
```

Default URLs:
- `GET  http://127.0.0.1:8002/health`
- `POST http://127.0.0.1:8002/api/embed`

## 3) Request format

```json
{
  "text": "要向量化的文本",
  "model": "bge-m3"
}
```

Response format:

```json
{
  "model": "bge-m3",
  "dim": 1024,
  "vector": [0.01, -0.02, ...]
}
```

## 4) Spring config

`reading-system-spring/src/main/resources/application.yml` already points to:
- `embedding.service.url: http://127.0.0.1:8002/api/embed`
- `embedding.service.model: bge-m3`
- `embedding.vector-dimension: 1024`

## 5) Local model path

When request model is `bge-m3`, `embedding_service.py` will first try local model directory:

```text
D:\pythonprojects\smart_reading_system\semantic_retrieval\models\bge-m3
```

If local files do not exist, it falls back to remote `BAAI/bge-m3` from Hugging Face.

When `embedding.service.enabled=true`, importing a book will automatically attempt chapter/chunk/vector build.
