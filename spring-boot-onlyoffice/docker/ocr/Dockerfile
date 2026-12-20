# 将 CPU 版 PaddleOCR 与 MinerU 制作为独立镜像，权重在构建时预取。@author WangYunL
FROM python:3.12-slim-bookworm AS ocr-runtime
ENV PYTHONUNBUFFERED=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1
RUN apt-get update && apt-get install -y --no-install-recommends \
      ca-certificates curl libgl1 libglib2.0-0 libgomp1 libvulkan1 \
    && rm -rf /var/lib/apt/lists/*

FROM ocr-runtime AS paddleocr
WORKDIR /opt/paddle
RUN python -m pip install --no-cache-dir \
      --extra-index-url https://www.paddlepaddle.org.cn/packages/stable/cpu/ paddlepaddle==3.3.0 \
    && python -m pip install --no-cache-dir 'paddlex[ocr-core,serving]==3.8.0'
RUN set -eu; \
    mkdir models; \
    for model in PP-OCRv6_small_det_infer PP-OCRv6_small_rec_infer; do \
      curl --fail --location --retry 2 \
        "https://paddle-model-ecology.bj.bcebos.com/paddlex/official_inference_model/paddle3.0.0/$model.tar" \
        -o "/tmp/$model.tar"; \
      tar -xf "/tmp/$model.tar" -C models; \
      test -s "models/$model/inference.yml"; \
      rm "/tmp/$model.tar"; \
    done
COPY scripts/paddleocr-offline.yml ./
ENV PADDLE_PDX_DISABLE_MODEL_SOURCE_CHECK=True
CMD ["paddlex", "--serve", "--pipeline", "./paddleocr-offline.yml", "--device", "cpu", "--host", "0.0.0.0", "--port", "8082"]

FROM ocr-runtime AS mineru
ARG MINERU_DOWNLOAD_SOURCE=modelscope
ENV MINERU_HOME=/opt/mineru \
    MINERU_CONFIG=/opt/mineru/config.yaml \
    MINERU_MODEL_SMALL_BACKEND=onnx \
    MINERU_MODEL_ONNX_DEVICE=cpu \
    MINERU_TELEMETRY_DISABLED=1
WORKDIR /opt/mineru
COPY docker/ocr/mineru.yml ./config.yaml
RUN python -m pip install --no-cache-dir 'mineru==4.4.0' \
    && MINERU_MODEL_SOURCE="$MINERU_DOWNLOAD_SOURCE" mineru-kit models download \
        --tier basic --small-backend onnx --source "$MINERU_DOWNLOAD_SOURCE" \
    && MINERU_MODEL_SOURCE=local mineru-kit models verify --tier basic --small-backend onnx
ENV MINERU_MODEL_SOURCE=local
CMD ["mineru-kit", "api-server", "--host", "0.0.0.0", "--port", "8000", "--tier", "basic", "--upload-dir", "/var/lib/mineru/tasks", "--retention-seconds", "3600"]

# 使用校验过的 Ollama Linux 发布包，复用宿主机已有权重。@author WangYunL
FROM ocr-runtime AS ollama
ARG OLLAMA_RELEASE=0.35.0
ARG OLLAMA_SHA256=1c114a6b220c5efca2ef2b1e5f01d1e535e26f6cd6d1678c8489325d2835e525
RUN apt-get update && apt-get install -y --no-install-recommends zstd \
    && rm -rf /var/lib/apt/lists/* \
    && curl --fail --location --retry 3 --retry-all-errors --connect-timeout 20 \
      "https://github.com/ollama/ollama/releases/download/v$OLLAMA_RELEASE/ollama-linux-amd64.tar.zst" \
      -o /tmp/ollama-linux-amd64.tar.zst \
    && echo "$OLLAMA_SHA256  /tmp/ollama-linux-amd64.tar.zst" | sha256sum -c - \
    && tar --zstd -xf /tmp/ollama-linux-amd64.tar.zst -C /usr \
    && rm /tmp/ollama-linux-amd64.tar.zst
ENTRYPOINT ["/usr/bin/ollama"]
CMD ["serve"]
