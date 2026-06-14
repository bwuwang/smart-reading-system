"""BERT embedding HTTP service for chunk vectorization.

Run:
  D:\\Miniconda\\envs\\reading_system\\python.exe semantic_retrieval\\embedding_service.py

Default endpoint:
  POST http://127.0.0.1:8002/api/embed
"""

from __future__ import annotations

from functools import lru_cache
from pathlib import Path
from typing import List

import torch
import torch.nn.functional as F
from fastapi import FastAPI, HTTPException
from pydantic import BaseModel, Field
from transformers import AutoModel, AutoTokenizer
import uvicorn


DEFAULT_MODEL = "bge-m3"
DEFAULT_HOST = "127.0.0.1"
DEFAULT_PORT = 8002
MAX_TEXT_LENGTH = 8000
LOCAL_BGE_M3_DIR = Path(__file__).resolve().parent / "models" / "bge-m3"


class EmbedRequest(BaseModel):
    text: str = Field(default="")
    model: str = Field(default=DEFAULT_MODEL)


class EmbedBatchRequest(BaseModel):
    texts: List[str] = Field(default_factory=list)
    model: str = Field(default=DEFAULT_MODEL)


class EmbedResponse(BaseModel):
    model: str
    dim: int
    vector: List[float]


class EmbedBatchResponse(BaseModel):
    model: str
    dim: int
    vectors: List[List[float]]


app = FastAPI(title="Embedding Service", version="1.1.0")


def resolve_model_name(model_name: str) -> str:
    requested = (model_name or DEFAULT_MODEL).strip()
    lowered = requested.lower()
    if lowered in {"bge-m3", "baai/bge-m3"}:
        if LOCAL_BGE_M3_DIR.exists():
            return str(LOCAL_BGE_M3_DIR)
        return "BAAI/bge-m3"
    return requested


def is_bge_m3(model_name: str) -> bool:
    return "bge-m3" in (model_name or "").lower()


@lru_cache(maxsize=2)
def load_encoder(model_name: str):
    resolved_name = resolve_model_name(model_name)
    tokenizer = AutoTokenizer.from_pretrained(resolved_name)
    model = AutoModel.from_pretrained(resolved_name)
    device = torch.device("cuda" if torch.cuda.is_available() else "cpu")
    model.to(device)
    model.eval()
    return tokenizer, model, device


def _prepare_text(text: str) -> str:
    text = (text or "").strip()
    if len(text) > MAX_TEXT_LENGTH:
        text = text[:MAX_TEXT_LENGTH]
    return text if text else "空"


def embed_texts(texts: List[str], model_name: str) -> List[List[float]]:
    tokenizer, model, device = load_encoder(model_name)
    prepared = [_prepare_text(t) for t in texts]
    use_bge_pooling = is_bge_m3(model_name)
    max_length = 8192 if use_bge_pooling else 512
    tokenizer_max = getattr(tokenizer, "model_max_length", max_length)
    if isinstance(tokenizer_max, int) and 0 < tokenizer_max < 100000:
        max_length = min(max_length, tokenizer_max)

    with torch.no_grad():
        encoded = tokenizer(
            prepared,
            truncation=True,
            padding=True,
            max_length=max_length,
            return_tensors="pt",
        )
        encoded = {k: v.to(device) for k, v in encoded.items()}
        output = model(**encoded)

        if use_bge_pooling:
            pooled = output.last_hidden_state[:, 0]
        else:
            last_hidden = output.last_hidden_state
            mask = encoded["attention_mask"].unsqueeze(-1).float()
            pooled = (last_hidden * mask).sum(dim=1) / torch.clamp(mask.sum(dim=1), min=1e-9)
        pooled = F.normalize(pooled, p=2, dim=1)

    return pooled.cpu().tolist()


@app.get("/health")
def health():
    return {"ok": True}


@app.post("/api/embed", response_model=EmbedResponse)
def embed(req: EmbedRequest):
    try:
        vectors = embed_texts([req.text], req.model)
    except Exception as ex:  # pragma: no cover
        raise HTTPException(status_code=500, detail=f"Embedding failed: {ex}") from ex

    vector = vectors[0]
    return EmbedResponse(model=req.model, dim=len(vector), vector=vector)


@app.post("/api/embed/batch", response_model=EmbedBatchResponse)
def embed_batch(req: EmbedBatchRequest):
    if not req.texts:
        return EmbedBatchResponse(model=req.model, dim=0, vectors=[])
    try:
        vectors = embed_texts(req.texts, req.model)
    except Exception as ex:  # pragma: no cover
        raise HTTPException(status_code=500, detail=f"Embedding failed: {ex}") from ex

    dim = len(vectors[0]) if vectors else 0
    return EmbedBatchResponse(model=req.model, dim=dim, vectors=vectors)


if __name__ == "__main__":
    uvicorn.run(app, host=DEFAULT_HOST, port=DEFAULT_PORT)
