"""Comandos de administración. Uso: DATABASE_URL=... python -m app.cli crear-superadmin EMAIL"""
import getpass
import os
import sys

import psycopg

from app.seguridad import hashear_password


def crear_superadmin(email: str, password: str) -> None:
    with psycopg.connect(os.environ["DATABASE_URL"], autocommit=True) as conn:
        conn.execute(
            "INSERT INTO usuarios (local_id, email, password_hash, rol) VALUES (NULL, %s, %s, 'superadmin')",
            (email.lower(), hashear_password(password)),
        )


if __name__ == "__main__":
    if len(sys.argv) != 3 or sys.argv[1] != "crear-superadmin":
        sys.exit("Uso: python -m app.cli crear-superadmin EMAIL")
    clave = getpass.getpass("Contraseña (mínimo 10 caracteres): ")
    if len(clave) < 10:
        sys.exit("Contraseña demasiado corta")
    crear_superadmin(sys.argv[2], clave)
    print("Superadmin creado")
