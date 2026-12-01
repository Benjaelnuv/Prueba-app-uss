def test_health_verifica_base_de_datos(client):
    respuesta = client.get("/health")
    assert respuesta.status_code == 200
    cuerpo = respuesta.json()
    assert cuerpo["status"] == "ok"
    assert cuerpo["base_de_datos"] == "ok"
    assert cuerpo["migracion"] == 5


def test_documentacion_openapi_disponible(client):
    assert client.get("/docs").status_code == 200
    assert client.get("/openapi.json").json()["info"]["title"].startswith("Mi Tienda")
