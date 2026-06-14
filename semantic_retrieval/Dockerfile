# ============================================================
# Embedding Service — Python FastAPI
# ============================================================

FROM python:3.11-slim

WORKDIR /app

# Install system dependencies
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
    curl \
    && rm -rf /var/lib/apt/lists/*

# Install Python dependencies
COPY requirements_embedding_service.txt .
RUN pip install --no-cache-dir -r requirements_embedding_service.txt

# Copy source code
COPY embedding_service.py .
COPY __init__.py .
COPY chunk_manager.py .
COPY text_splitter.py .

# Models should be mounted as a volume at runtime
# COPY models/ ./models/

EXPOSE 8002

HEALTHCHECK --interval=30s --timeout=10s --retries=3 \
  CMD curl -f http://localhost:8002/health || exit 1

# Bind to 0.0.0.0 so Docker can route traffic
CMD ["sh", "-c", "python -c \"import uvicorn; from embedding_service import app; uvicorn.run(app, host='0.0.0.0', port=8002)\""]
