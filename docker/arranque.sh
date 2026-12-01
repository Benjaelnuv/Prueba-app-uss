#!/bin/sh
# Arranque de la API: aplica las migraciones pendientes (idempotente, con bloqueo advisory)
# y luego levanta uvicorn en el puerto que indique la plataforma.
set -eu

python -m app.migrador

exec uvicorn app.main:crear_app --factory \
    --host 0.0.0.0 \
    --port "${PORT:-8000}" \
    --proxy-headers \
    --workers 1
