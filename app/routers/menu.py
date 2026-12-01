"""Menú del día con cupos, costos y recetas de almuerzos, y texto listo para WhatsApp."""
from decimal import Decimal

import psycopg
from fastapi import APIRouter, Depends, HTTPException, Request, status
from fastapi.responses import PlainTextResponse

from app.dependencias import Principal, requiere_roles
from app.schemas import AlmuerzoIn, AlmuerzoPatch, MenuIn, RecetaIn
from app.servicios.tiempo import zona_del_local

router = APIRouter(prefix="/api", tags=["menu"])
operativos = requiere_roles("dueno", "vendedor")
solo_dueno = requiere_roles("dueno")


@router.get("/almuerzos")
async def listar_almuerzos(request: Request, p: Principal = Depends(operativos)):
    """Vista operativa: sin costos."""
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, nombre, descripcion, precio, porciones_disponibles, activo
            FROM almuerzos WHERE local_id = %s ORDER BY nombre
            """,
            (p.local_id,),
        )
        return await cursor.fetchall()


@router.post("/almuerzos", status_code=status.HTTP_201_CREATED)
async def crear_almuerzo(body: AlmuerzoIn, request: Request, p: Principal = Depends(solo_dueno)):
    try:
        async with request.app.state.pool.connection() as conn:
            cursor = await conn.execute(
                """
                INSERT INTO almuerzos (local_id, nombre, descripcion, precio, porciones_disponibles)
                VALUES (%s, %s, %s, %s, %s)
                RETURNING id, nombre, descripcion, precio, porciones_disponibles, activo
                """,
                (p.local_id, body.nombre, body.descripcion, body.precio, body.porciones_disponibles),
            )
            return await cursor.fetchone()
    except psycopg.errors.UniqueViolation:
        raise HTTPException(status.HTTP_409_CONFLICT, "Ya existe un almuerzo con ese nombre")


@router.patch("/almuerzos/{almuerzo_id}")
async def editar_almuerzo(almuerzo_id: int, body: AlmuerzoPatch, request: Request, p: Principal = Depends(solo_dueno)):
    """Cambiar precio no altera ventas pasadas: cada ítem conserva su precio congelado."""
    campos = body.model_dump(exclude_unset=True)
    if not campos:
        raise HTTPException(422, "Nada que actualizar")
    sets = ", ".join(f"{c} = %s" for c in campos)
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            f"UPDATE almuerzos SET {sets} WHERE local_id = %s AND id = %s "
            "RETURNING id, nombre, descripcion, precio, porciones_disponibles, activo",
            (*campos.values(), p.local_id, almuerzo_id),
        )
        fila = await cursor.fetchone()
    if fila is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "Almuerzo no encontrado")
    return fila


@router.get("/almuerzos/costos")
async def costos_almuerzos(request: Request, p: Principal = Depends(solo_dueno)):
    """Costo-beneficio actual por porción (receta x costo de insumos de hoy)."""
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT a.id, a.nombre, a.precio,
                   COALESCE(SUM(r.cantidad * i.costo_unitario), 0) AS costo_porcion
            FROM almuerzos a
            LEFT JOIN receta r ON r.local_id = a.local_id AND r.almuerzo_id = a.id
            LEFT JOIN insumos i ON i.local_id = r.local_id AND i.id = r.insumo_id
            WHERE a.local_id = %s
            GROUP BY a.id, a.nombre, a.precio
            ORDER BY a.nombre
            """,
            (p.local_id,),
        )
        filas = await cursor.fetchall()
    centavos = Decimal("0.01")
    for f in filas:
        f["costo_porcion"] = f["costo_porcion"].quantize(centavos)
        f["margen"] = (f["precio"] - f["costo_porcion"]).quantize(centavos)
        f["margen_pct"] = float(round(f["margen"] / f["precio"] * 100, 1)) if f["precio"] else None
    return filas


@router.get("/almuerzos/{almuerzo_id}/receta")
async def ver_receta(almuerzo_id: int, request: Request, p: Principal = Depends(solo_dueno)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT r.insumo_id, i.nombre, r.cantidad, i.costo_unitario,
                   r.cantidad * i.costo_unitario AS costo_linea
            FROM receta r JOIN insumos i ON i.local_id = r.local_id AND i.id = r.insumo_id
            WHERE r.local_id = %s AND r.almuerzo_id = %s ORDER BY i.nombre
            """,
            (p.local_id, almuerzo_id),
        )
        filas = await cursor.fetchall()
    for f in filas:
        f["costo_linea"] = f["costo_linea"].quantize(Decimal("0.01"))
    return filas


@router.put("/almuerzos/{almuerzo_id}/receta")
async def reemplazar_receta(almuerzo_id: int, body: RecetaIn, request: Request, p: Principal = Depends(solo_dueno)):
    """Reemplaza la receta completa. Afecta costos FUTUROS; las ventas pasadas no cambian."""
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            cursor = await conn.execute(
                "SELECT 1 FROM almuerzos WHERE local_id = %s AND id = %s", (p.local_id, almuerzo_id))
            if await cursor.fetchone() is None:
                raise HTTPException(status.HTTP_404_NOT_FOUND, "Almuerzo no encontrado")
            await conn.execute("DELETE FROM receta WHERE local_id = %s AND almuerzo_id = %s", (p.local_id, almuerzo_id))
            try:
                for ing in body.ingredientes:
                    await conn.execute(
                        "INSERT INTO receta (local_id, almuerzo_id, insumo_id, cantidad) VALUES (%s, %s, %s, %s)",
                        (p.local_id, almuerzo_id, ing.insumo_id, ing.cantidad),
                    )
            except psycopg.errors.ForeignKeyViolation:
                raise HTTPException(422, "Uno de los insumos no existe en tu local")
            except psycopg.errors.UniqueViolation:
                raise HTTPException(422, "Un insumo aparece repetido en la receta")
    return {"almuerzo_id": almuerzo_id, "ingredientes": len(body.ingredientes)}


@router.put("/menu-del-dia")
async def fijar_menu_del_dia(body: MenuIn, request: Request, p: Principal = Depends(solo_dueno)):
    """Define las porciones de hoy. Los almuerzos no listados quedan sin cupo."""
    ids = [item.almuerzo_id for item in body.porciones]
    async with request.app.state.pool.connection() as conn:
        async with conn.transaction():
            await conn.execute(
                "UPDATE almuerzos SET porciones_disponibles = 0 WHERE local_id = %s AND NOT (id = ANY(%s))",
                (p.local_id, ids),
            )
            for item in body.porciones:
                cursor = await conn.execute(
                    """
                    UPDATE almuerzos SET porciones_disponibles = %s, activo = true
                    WHERE local_id = %s AND id = %s RETURNING id
                    """,
                    (item.porciones, p.local_id, item.almuerzo_id),
                )
                if await cursor.fetchone() is None:
                    raise HTTPException(422, f"El almuerzo {item.almuerzo_id} no existe en tu local")
    request.app.state.bus.publicar(p.local_id, "menu.actualizado", {"almuerzos": len(ids)})
    return {"almuerzos_en_menu": len(ids)}


@router.get("/menu-del-dia")
async def ver_menu_del_dia(request: Request, p: Principal = Depends(operativos)):
    async with request.app.state.pool.connection() as conn:
        cursor = await conn.execute(
            """
            SELECT id, nombre, descripcion, precio, porciones_disponibles
            FROM almuerzos WHERE local_id = %s AND activo AND porciones_disponibles > 0
            ORDER BY nombre
            """,
            (p.local_id,),
        )
        return await cursor.fetchall()


def _precio_clp(valor: Decimal) -> str:
    return "$" + f"{int(valor):,}".replace(",", ".")


@router.get("/menu-del-dia/whatsapp", response_class=PlainTextResponse)
async def menu_para_whatsapp(request: Request, p: Principal = Depends(operativos)):
    """Texto listo para copiar y pegar en WhatsApp (puente sin API de Meta)."""
    async with request.app.state.pool.connection() as conn:
        zona = await zona_del_local(conn, p.local_id)
        cursor = await conn.execute(
            """
            SELECT l.nombre AS local, (now() AT TIME ZONE l.zona_horaria)::date AS hoy
            FROM locales l WHERE l.id = %s
            """,
            (p.local_id,),
        )
        cabecera = await cursor.fetchone()
        cursor = await conn.execute(
            """
            SELECT nombre, descripcion, precio, porciones_disponibles
            FROM almuerzos WHERE local_id = %s AND activo AND porciones_disponibles > 0
            ORDER BY nombre
            """,
            (p.local_id,),
        )
        platos = await cursor.fetchall()
    lineas = [f"*MENÚ DEL DÍA · {cabecera['local']}*",
              f"📅 {cabecera['hoy'].strftime('%d/%m/%Y')} ({zona})", ""]
    if not platos:
        lineas.append("Hoy no hay porciones disponibles.")
    for plato in platos:
        detalle = f" – {plato['descripcion']}" if plato["descripcion"] else ""
        lineas.append(f"🍲 *{plato['nombre']}*{detalle}")
        lineas.append(f"   {_precio_clp(plato['precio'])} · quedan {plato['porciones_disponibles']} porciones")
    lineas += ["", "Encargos y reservas: responda este mensaje."]
    return "\n".join(lineas)
