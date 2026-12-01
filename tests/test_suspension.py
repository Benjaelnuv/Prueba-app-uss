from tests.ayudas import PASSWORD, auth, login, sql


def _suspender(client, token_sa, local_id, estado):
    return client.post(f"/api/admin/locales/{local_id}/estado", headers=auth(token_sa), json={"estado": estado})


def test_local_suspendido_bloquea_a_sus_usuarios(client, escenario):
    t = escenario["tokens"]
    assert _suspender(client, t["sa"], escenario["local_a"], "suspendido").status_code == 200

    assert client.get("/api/almuerzos", headers=auth(t["a_dueno"])).status_code == 403
    assert client.get("/api/stock", headers=auth(t["a_vendedor"])).status_code == 403
    assert client.post("/api/ventas", headers=auth(t["a_vendedor"]), json={
        "client_uuid": "66666666-6666-6666-6666-666666666666", "medio_pago": "efectivo",
        "items": [{"almuerzo_id": 1, "cantidad": 1}]}).status_code == 403
    assert login(client, "dueno@a.cl", PASSWORD).status_code == 403


def test_suspension_no_afecta_a_otros_locales_ni_al_superadmin(client, escenario):
    t = escenario["tokens"]
    _suspender(client, t["sa"], escenario["local_a"], "suspendido")
    assert client.get("/api/almuerzos", headers=auth(t["b_dueno"])).status_code == 200
    assert client.post("/api/admin/locales", headers=auth(t["sa"]),
                       json={"nombre": "Otro local"}).status_code == 201


def test_token_previo_queda_invalido_al_suspender_y_vuelve_al_reactivar(client, escenario):
    t = escenario["tokens"]
    assert client.get("/api/almuerzos", headers=auth(t["a_dueno"])).status_code == 200

    _suspender(client, t["sa"], escenario["local_a"], "suspendido")
    assert client.get("/api/almuerzos", headers=auth(t["a_dueno"])).status_code == 403

    _suspender(client, t["sa"], escenario["local_a"], "activo")
    assert client.get("/api/almuerzos", headers=auth(t["a_dueno"])).status_code == 200


def test_usuario_desactivado_recibe_403(client, escenario):
    t = escenario["tokens"]
    sql("UPDATE usuarios SET activo = false WHERE id = %s", (escenario["usuarios"]["a_vendedor"],))
    assert client.get("/api/stock", headers=auth(t["a_vendedor"])).status_code == 403
    assert login(client, "vendedor@a.cl", PASSWORD).status_code == 403
