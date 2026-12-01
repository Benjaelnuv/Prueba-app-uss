"""Zona horaria del local. Los rangos de fecha se calculan en SQL con AT TIME ZONE."""


async def zona_del_local(conn, local_id: str) -> str:
    cursor = await conn.execute("SELECT zona_horaria FROM locales WHERE id = %s", (local_id,))
    fila = await cursor.fetchone()
    return fila["zona_horaria"]
