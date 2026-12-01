"""Pool de conexiones asíncrono a PostgreSQL (psycopg v3)."""
from psycopg.rows import dict_row
from psycopg_pool import AsyncConnectionPool


def crear_pool(database_url: str, minimo: int, maximo: int) -> AsyncConnectionPool:
    return AsyncConnectionPool(
        conninfo=database_url,
        min_size=minimo,
        max_size=maximo,
        kwargs={"row_factory": dict_row},
        open=False,
    )
