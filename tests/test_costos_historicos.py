"""Integridad histórica: cambios de precio, costo o receta no alteran ventas pasadas ni sus métricas."""
from tests.ayudas import auth, sql
from tests.fabrica import crear_almuerzo, crear_insumo, fijar_receta, vender


def test_snapshot_de_precio_y_costo_se_conserva(client, escenario):
    t = escenario["tokens"]
    arroz = crear_insumo(client, t["a_dueno"], "Arroz", 100, 100)
    pollo = crear_almuerzo(client, t["a_dueno"], "Pollo arroz", 5000, 20)
    fijar_receta(client, t["a_dueno"], pollo, [(arroz, 2)])  # costo porción = 2 x 100 = 200

    v = vender(client, t["a_vendedor"], pollo, cantidad=2)
    assert v.status_code == 201
    venta_id = v.json()["id"]

    # Cambios posteriores: costo del insumo, precio del plato y la receta
    assert client.patch(f"/api/insumos/{arroz}", headers=auth(t["a_dueno"]), json={"costo_unitario": 500}).status_code == 200
    assert client.patch(f"/api/almuerzos/{pollo}", headers=auth(t["a_dueno"]), json={"precio": 9000}).status_code == 200
    fijar_receta(client, t["a_dueno"], pollo, [(arroz, 4)])

    item = sql("SELECT precio_unitario, costo_unitario, cantidad FROM venta_items WHERE venta_id = %s", (venta_id,))[0]
    assert float(item["precio_unitario"]) == 5000
    assert float(item["costo_unitario"]) == 200
    assert item["cantidad"] == 2


def test_metricas_del_pasado_no_cambian_tras_subir_precios(client, escenario):
    t = escenario["tokens"]
    arroz = crear_insumo(client, t["a_dueno"], "Arroz", 100, 100)
    plato = crear_almuerzo(client, t["a_dueno"], "Plato del día", 5000, 50)
    fijar_receta(client, t["a_dueno"], plato, [(arroz, 2)])
    vender(client, t["a_vendedor"], plato, cantidad=3)

    antes = client.get("/api/almuerzos/costos", headers=auth(t["a_dueno"])).json()
    ranking_antes = client.get("/api/metricas?periodo=dia", headers=auth(t["a_dueno"])).json()["ranking_rentabilidad"]

    client.patch(f"/api/insumos/{arroz}", headers=auth(t["a_dueno"]), json={"costo_unitario": 900})
    client.patch(f"/api/almuerzos/{plato}", headers=auth(t["a_dueno"]), json={"precio": 12000})

    ranking_despues = client.get("/api/metricas?periodo=dia", headers=auth(t["a_dueno"])).json()["ranking_rentabilidad"]
    assert ranking_antes == ranking_despues  # el pasado es inmutable
    assert float(ranking_despues[0]["ingresos"]) == 15000 and float(ranking_despues[0]["costo"]) == 600
    # Pero el costo ACTUAL sí refleja los cambios
    assert float(antes[0]["costo_porcion"]) == 200
    actual = client.get("/api/almuerzos/costos", headers=auth(t["a_dueno"])).json()
    assert float(actual[0]["costo_porcion"]) == 1800 and float(actual[0]["precio"]) == 12000
