FROM python:3.12-slim

WORKDIR /app

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1

RUN groupadd -g 10001 appuser \
    && useradd -u 10001 -g 10001 -m -s /sbin/nologin appuser

COPY requirements.txt .
RUN pip install --no-cache-dir -r requirements.txt

COPY --chown=10001:10001 app ./app

USER 10001:10001

CMD ["uvicorn", "app.main:app", "--host", "127.0.0.1", "--port", "8080", "--workers", "1"]
