"""El seed demo produce dos locales aislados con historia coherente y métricas válidas."""
from datetime import date, timedelta

from scripts.seed_demo import DEMO_PASSWORD, ejecutar
from tests.ayudas import URL_TEST, auth, login, sql


def test_seed_genera_dos_locales_con_historia_coherente(client):
    resumen = ejecutar(URL_TEST, dias=21, reset=True)
    assert len(resumen) == 2
    assert len({r["local_id"] for r in resumen}) == 2
    for r in resumen:
        assert r["cuentas"]["ventas"] > 50
        assert r["cuentas"]["fiados"] > 0 and r["cuentas"]["pagos"] >= 0
        assert r["cuentas"]["encargos_entregados"] > 0

    # Stock nunca negativo y cierres por cada día (sin el día actual)
    assert sql("SELECT count(*) AS n FROM insumos WHERE stock < 0")[0]["n"] == 0
    for r in resumen:
        dias_cerrados = sql("SELECT count(*) AS n FROM cierres_caja WHERE local_id = %s", (r["local_id"],))[0]["n"]
        assert dias_cerrados == 21


def test_metricas_del_seed_por_local_y_aislamiento(client):
    ejecutar(URL_TEST, dias=21, reset=True)
    token_a = login(client, "dueno@elcruce.demo", DEMO_PASSWORD).json()["access_token"]
    token_b = login(client, "dueno@losrobles.demo", DEMO_PASSWORD).json()["access_token"]

    # Fecha de referencia dentro del período sembrado (no depende de la hora en que se ejecute la prueba)
    ref = (date.today() - timedelta(days=10)).isoformat()
    ma = client.get(f"/api/metricas?periodo=mes&fecha={ref}", headers=auth(token_a)).json()
    mb = client.get(f"/api/metricas?periodo=mes&fecha={ref}", headers=auth(token_b)).json()
    assert ma["metricas"]["n_ventas"] > 0 and mb["metricas"]["n_ventas"] > 0
    assert ma["ranking_rentabilidad"] and mb["ranking_rentabilidad"]
    assert ma["zona_horaria"] == "America/Santiago" and mb["zona_horaria"] == "America/Punta_Arenas"
    assert {r["nombre"] for r in ma["ranking_rentabilidad"]}.isdisjoint({r["nombre"] for r in mb["ranking_rentabilidad"]})

    csv = client.get(f"/api/exportes/ventas.csv?desde=2000-01-01&hasta=2100-01-01", headers=auth(token_a))
    assert csv.status_code == 422  # rango demasiado amplio: protección contra exportes gigantes
