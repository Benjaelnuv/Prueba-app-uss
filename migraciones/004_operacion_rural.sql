-- 004: operación rural completa.
--  * payload_hash: huella del contenido de cada operación idempotente (mismo UUID + distinto
--    contenido => 409 Conflict).
--  * consumos: trazabilidad de insumos descontados, con costo unitario congelado en el momento.
--  * encargo_items: detalle de encargos con snapshot de precio y costo.
--  * venta_items.costo_unitario ya existía (snapshot de costo al vender); no se recalcula nunca.

ALTER TABLE ventas      ADD COLUMN payload_hash text;
ALTER TABLE encargos    ADD COLUMN payload_hash text;
ALTER TABLE movimientos ADD COLUMN payload_hash text;
ALTER TABLE pagos_fiado ADD COLUMN payload_hash text;

CREATE TABLE encargo_items (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id        uuid        NOT NULL,
    encargo_id      bigint      NOT NULL,
    almuerzo_id     bigint      NOT NULL,
    cantidad        integer     NOT NULL CHECK (cantidad > 0),
    precio_unitario numeric(12,2) NOT NULL CHECK (precio_unitario >= 0),
    costo_unitario  numeric(12,2) NOT NULL DEFAULT 0 CHECK (costo_unitario >= 0),
    FOREIGN KEY (local_id, encargo_id)  REFERENCES encargos (local_id, id) ON DELETE CASCADE,
    FOREIGN KEY (local_id, almuerzo_id) REFERENCES almuerzos (local_id, id)
);

CREATE TABLE consumos (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id        uuid        NOT NULL,
    venta_id        bigint,
    encargo_id      bigint,
    insumo_id       bigint      NOT NULL,
    cantidad        numeric(12,3) NOT NULL CHECK (cantidad > 0),
    costo_unitario  numeric(12,2) NOT NULL CHECK (costo_unitario >= 0),
    creado_en       timestamptz NOT NULL DEFAULT now(),
    -- Cada consumo pertenece a exactamente una operación (venta o encargo).
    CONSTRAINT consumos_un_origen CHECK (num_nonnulls(venta_id, encargo_id) = 1),
    FOREIGN KEY (local_id, venta_id)   REFERENCES ventas (local_id, id) ON DELETE CASCADE,
    FOREIGN KEY (local_id, encargo_id) REFERENCES encargos (local_id, id) ON DELETE CASCADE,
    FOREIGN KEY (local_id, insumo_id)  REFERENCES insumos (local_id, id)
);

CREATE INDEX consumos_local_creado_idx ON consumos (local_id, creado_en);
CREATE INDEX consumos_encargo_idx      ON consumos (local_id, encargo_id) WHERE encargo_id IS NOT NULL;
CREATE INDEX encargo_items_encargo_idx ON encargo_items (local_id, encargo_id);
CREATE INDEX almuerzos_menu_idx        ON almuerzos (local_id) WHERE activo AND porciones_disponibles > 0;
