# API de Mi Tienda (FastAPI). Imagen liviana, sin dependencias de desarrollo, usuario no root.
FROM python:3.11-slim

ENV PYTHONDONTWRITEBYTECODE=1 \
    PYTHONUNBUFFERED=1 \
    PIP_NO_CACHE_DIR=1 \
    PIP_DISABLE_PIP_VERSION_CHECK=1

WORKDIR /app

RUN groupadd --system app && useradd --system --gid app --home /app app

COPY requirements.txt ./
RUN pip install --no-cache-dir -r requirements.txt

COPY app ./app
COPY migraciones ./migraciones
COPY docker/arranque.sh ./arranque.sh
RUN chmod +x ./arranque.sh && chown -R app:app /app

USER app

# El puerto lo fija la plataforma (Render, Railway...) mediante PORT; 8000 por defecto.
ENV PORT=8000
EXPOSE 8000

HEALTHCHECK --interval=30s --timeout=5s --start-period=20s --retries=3 \
    CMD python -c "import os,urllib.request; urllib.request.urlopen('http://127.0.0.1:%s/health' % os.environ.get('PORT','8000'), timeout=4)" || exit 1

CMD ["./arranque.sh"]
