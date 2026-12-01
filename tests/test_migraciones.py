import shutil

import psycopg
import pytest

from app.migrador import CARPETA_MIGRACIONES, ErrorMigracion, migrar
from tests.ayudas import URL_TEST, sembrar_local, sql


def _conteo_registradas() -> int:
    return sql("SELECT count(*) AS n FROM schema_migrations")[0]["n"]


def test_migrador_es_idempotente_y_no_borra_datos():
    local = sembrar_local("Local persistente")
    antes = _conteo_registradas()

    aplicadas = migrar(URL_TEST)

    assert aplicadas == []
    assert _conteo_registradas() == antes == len(list(CARPETA_MIGRACIONES.glob("*.sql")))
    assert sql("SELECT id FROM locales WHERE id = %s", (local,))  # el dato sigue ahí


def test_migracion_editada_despues_de_aplicarse_se_rechaza(tmp_path):
    carpeta = tmp_path / "mig"
    shutil.copytree(CARPETA_MIGRACIONES, carpeta)
    archivo = carpeta / "001_locales_y_usuarios.sql"
    archivo.write_text(archivo.read_text() + "\n-- cambio ilegal\n", encoding="utf-8")

    with pytest.raises(ErrorMigracion, match="modificada"):
        migrar(URL_TEST, carpeta)


def test_migracion_nueva_se_aplica_una_sola_vez(tmp_path):
    carpeta = tmp_path / "mig"
    shutil.copytree(CARPETA_MIGRACIONES, carpeta)
    (carpeta / "099_prueba.sql").write_text("CREATE TABLE prueba_migracion (id int);", encoding="utf-8")
    try:
        assert migrar(URL_TEST, carpeta) == ["099_prueba.sql"]
        assert migrar(URL_TEST, carpeta) == []
    finally:
        sql("DROP TABLE IF EXISTS prueba_migracion")
        sql("DELETE FROM schema_migrations WHERE version = 99")


def test_columnas_de_tiempo_son_timestamptz():
    filas = sql("""
        SELECT table_name, column_name, data_type FROM information_schema.columns
        WHERE table_schema = 'public' AND column_name IN ('creado_en', 'aplicada_en', 'hora_retiro')
    """)
    assert filas, "No se encontraron columnas de tiempo"
    for fila in filas:
        assert fila["data_type"] == "timestamp with time zone", fila


def test_checks_rechazan_montos_negativos_y_estados_invalidos():
    local = sembrar_local("Local checks")
    with pytest.raises(psycopg.errors.CheckViolation):
        sql("INSERT INTO insumos (local_id, nombre, stock) VALUES (%s, 'Arroz', -1)", (local,))
    with pytest.raises(psycopg.errors.CheckViolation):
        sql("UPDATE locales SET estado = 'borrado' WHERE id = %s", (local,))


def test_usuario_sin_local_solo_puede_ser_superadmin():
    local = sembrar_local("Local rol")
    with pytest.raises(psycopg.errors.CheckViolation):
        sql("INSERT INTO usuarios (local_id, email, password_hash, rol) VALUES (NULL, 'x@x.cl', 'h', 'dueno')")
    with pytest.raises(psycopg.errors.CheckViolation):
        sql("INSERT INTO usuarios (local_id, email, password_hash, rol) VALUES (%s, 'y@y.cl', 'h', 'superadmin')", (local,))


def test_fk_compuesta_impide_receta_con_insumo_de_otro_local():
    a = sembrar_local("Local A fk")
    b = sembrar_local("Local B fk")
    almuerzo = sql("INSERT INTO almuerzos (local_id, nombre, precio) VALUES (%s, 'Pollo', 3000) RETURNING id", (a,))[0]["id"]
    insumo_b = sql("INSERT INTO insumos (local_id, nombre) VALUES (%s, 'Arroz') RETURNING id", (b,))[0]["id"]
    with pytest.raises(psycopg.errors.ForeignKeyViolation):
        sql("INSERT INTO receta (local_id, almuerzo_id, insumo_id, cantidad) VALUES (%s, %s, %s, 1)",
            (a, almuerzo, insumo_b))


def test_idempotencia_por_local_y_client_uuid_en_bd():
    local = sembrar_local("Local uuid")
    usuario = sql("INSERT INTO usuarios (local_id, email, password_hash, rol) VALUES (%s, 'v@uuid.cl', 'h', 'vendedor') RETURNING id", (local,))[0]["id"]
    uuid_cliente = "11111111-1111-1111-1111-111111111111"
    insertar = "INSERT INTO ventas (local_id, client_uuid, vendedor_id, medio_pago, estado_pago, total) VALUES (%s, %s, %s, 'efectivo', 'pagado', 0)"
    sql(insertar, (local, uuid_cliente, usuario))
    with pytest.raises(psycopg.errors.UniqueViolation):
        sql(insertar, (local, uuid_cliente, usuario))


def test_indices_compuestos_existen():
    nombres = {fila["indexname"] for fila in sql("SELECT indexname FROM pg_indexes WHERE schemaname = 'public'")}
    esperados = {
        "ventas_local_creado_idx", "ventas_fiado_pendiente_idx", "movimientos_local_creado_idx",
        "pagos_fiado_local_creado_idx", "encargos_local_retiro_idx",
    }
    assert esperados <= nombres
