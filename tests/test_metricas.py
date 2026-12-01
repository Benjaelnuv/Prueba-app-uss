"""/api/metricas: calendario real en la zona del local, comparación de mismo tramo, ranking y costos."""
from datetime import datetime
from zoneinfo import ZoneInfo

from tests.ayudas import auth, sql, sembrar_local
from tests.fabrica import crear_almuerzo, crear_insumo, fijar_receta, vender, venta_historica

SANTIAGO = ZoneInfo("America/Santiago")


def _metricas(client, token, periodo, fecha):
    r = client.get(f"/api/metricas?periodo={periodo}&fecha={fecha}", headers=auth(token))
    assert r.status_code == 200, r.text
    return r.json()


def _local_con_historia(escenario):
    """Local A con 3 ventas de febrero de 2025 y una merma; hora local = America/Santiago (UTC-3 en marzo)."""
    local = escenario["local_a"]
    vendedor = escenario["usuarios"]["a_vendedor"]
    almuerzo = sql("INSERT INTO almuerzos (local_id, nombre, precio, porciones_disponibles) VALUES (%s, 'Hist', 5000, 0) RETURNING id", (local,))[0]["id"]
    # 2025-03-01 02:30 UTC = 2025-02-28 23:30 en Santiago -> cuenta en FEBRERO
    venta_historica(local, "2025-03-01T02:30:00+00:00", 5000, "efectivo", "pagado", vendedor, [(almuerzo, 1, 5000, 2000)])
    venta_historica(local, "2025-02-10T15:00:00+00:00", 4000, "transferencia", "pagado", vendedor, [(almuerzo, 1, 4000, 1500)])
    fiado = venta_historica(local, "2025-02-20T16:00:00+00:00", 6000, "fiado", "pendiente", vendedor, [(almuerzo, 1, 6000, 2000)])
    sql("""INSERT INTO pagos_fiado (local_id, client_uuid, venta_id, monto, medio_pago, creado_en)
           VALUES (%s, gen_random_uuid(), %s, 2000, 'efectivo', '2025-02-25T12:00:00+00:00')""", (local, fiado))
    insumo = sql("INSERT INTO insumos (local_id, nombre, stock, costo_unitario) VALUES (%s, 'Merma hist', 0, 1000) RETURNING id", (local,))[0]["id"]
    sql("""INSERT INTO movimientos (local_id, client_uuid, insumo_id, tipo, cantidad, costo_total, creado_en)
           VALUES (%s, gen_random_uuid(), %s, 'merma', 1, 1000, '2025-02-15T12:00:00+00:00')""", (local, insumo))
    return almuerzo


def test_mes_calendario_con_zona_horaria_y_totales(client, escenario):
    _local_con_historia(escenario)
    m = _metricas(client, escenario["tokens"]["a_dueno"], "mes", "2025-02-15")
    actual = m["metricas"]
    assert m["en_curso"] is False
    assert actual["n_ventas"] == 3                       # la venta de 23:30 del 28-feb local cuenta en febrero
    assert float(actual["ingresos"]) == 15000
    assert float(actual["cobrado"]) == 5000 + 4000 + 2000  # efectivo + transferencia + cobro de fiado
    assert float(actual["fiado_generado"]) == 6000       # fiado nuevo del período
    assert float(actual["cartera_pendiente"]) == 4000    # saldo real a la fecha de corte: 6000 - 2000
    assert float(actual["costo_insumos"]) == 5500 and float(actual["costo_mermas"]) == 1000
    assert float(actual["ganancia_neta"]) == 8500
    assert actual["margen_pct"] == 56.7
    assert float(actual["ticket_promedio"]) == 5000.0


def test_limite_de_mes_respeta_la_zona_horaria_del_local(client, escenario):
    _local_con_historia(escenario)
    marzo = _metricas(client, escenario["tokens"]["a_dueno"], "mes", "2025-03-10")
    assert marzo["metricas"]["n_ventas"] == 0            # la venta de las 02:30 UTC NO es de marzo
    # Cartera real: el fiado de febrero sigue pendiente al cierre de marzo aunque no sea de marzo
    assert float(marzo["metricas"]["cartera_pendiente"]) == 4000
    assert float(marzo["metricas"]["fiado_generado"]) == 0
    assert marzo["metricas_anterior"]["n_ventas"] == 3   # sí es de febrero (zona America/Santiago)


def test_inicio_de_trimestre_en_hora_local(client, escenario):
    _local_con_historia(escenario)
    q = _metricas(client, escenario["tokens"]["a_dueno"], "trimestre", "2025-05-15")
    inicio = datetime.fromisoformat(q["actual"]["inicio"]).astimezone(SANTIAGO).replace(tzinfo=None)
    assert inicio == datetime(2025, 4, 1, 0, 0)          # abr-jun empieza el 1 de abril, medianoche local


def test_semana_es_lunes_a_domingo(client, escenario):
    _local_con_historia(escenario)
    s = _metricas(client, escenario["tokens"]["a_dueno"], "semana", "2025-02-12")  # miércoles
    inicio = datetime.fromisoformat(s["actual"]["inicio"]).astimezone(SANTIAGO).replace(tzinfo=None)
    assert inicio == datetime(2025, 2, 10, 0, 0) and inicio.weekday() == 0
    assert s["metricas"]["n_ventas"] == 1


def _hora_local(iso: str) -> datetime:
    return datetime.fromisoformat(iso).astimezone(SANTIAGO).replace(tzinfo=None)


def test_periodo_en_curso_compara_mismo_tramo_transcurrido(client, escenario):
    t = escenario["tokens"]
    almuerzo = crear_almuerzo(client, t["a_dueno"], "Hoy", 3000, 10)
    vender(client, t["a_vendedor"], almuerzo)
    hoy = datetime.now(SANTIAGO).date().isoformat()
    for periodo in ("dia", "semana", "mes", "trimestre"):
        m = _metricas(client, t["a_dueno"], periodo, hoy)
        assert m["en_curso"] is True
        transcurrido = _hora_local(m["actual"]["corte"]) - _hora_local(m["actual"]["inicio"])
        duracion_anterior = _hora_local(m["actual"]["inicio"]) - _hora_local(m["anterior"]["inicio"])
        tramo_anterior = _hora_local(m["anterior"]["corte"]) - _hora_local(m["anterior"]["inicio"])
        # El tramo comparado del período anterior tiene el mismo largo que lo transcurrido
        # (o el período anterior completo si es más corto, p. ej. febrero vs. enero).
        assert tramo_anterior == min(transcurrido, duracion_anterior), periodo
        assert m["metricas"]["n_ventas"] == 1


def test_ranking_de_rentabilidad_por_almuerzo(client, escenario):
    t = escenario["tokens"]
    arroz = crear_insumo(client, t["a_dueno"], "Arroz rk", 100, 200)
    barato = crear_almuerzo(client, t["a_dueno"], "Barato", 2000, 50)
    estrella = crear_almuerzo(client, t["a_dueno"], "Estrella", 6000, 50)
    fijar_receta(client, t["a_dueno"], barato, [(arroz, 1)])     # costo 200, margen 1800
    fijar_receta(client, t["a_dueno"], estrella, [(arroz, 2)])   # costo 400, margen 5600
    vender(client, t["a_vendedor"], barato, cantidad=2)
    vender(client, t["a_vendedor"], estrella, cantidad=1)
    hoy = datetime.now(SANTIAGO).date().isoformat()
    ranking = _metricas(client, t["a_dueno"], "dia", hoy)["ranking_rentabilidad"]
    assert [r["nombre"] for r in ranking] == ["Estrella", "Barato"]
    assert float(ranking[0]["ganancia"]) == 5600 and ranking[0]["beneficio_costo"] == 15.0


def test_vendedor_no_accede_a_metricas(client, escenario):
    assert client.get("/api/metricas?periodo=mes", headers=auth(escenario["tokens"]["a_vendedor"])).status_code == 403


def test_metricas_son_aisladas_por_local(client, escenario):
    _local_con_historia(escenario)
    otro = _metricas(client, escenario["tokens"]["b_dueno"], "mes", "2025-02-15")
    assert otro["metricas"]["n_ventas"] == 0 and float(otro["metricas"]["ingresos"]) == 0


def test_periodo_invalido_se_rechaza(client, escenario):
    assert client.get("/api/metricas?periodo=anio", headers=auth(escenario["tokens"]["a_dueno"])).status_code == 422
