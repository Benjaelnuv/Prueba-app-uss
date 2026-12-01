-- 006: anulación de ventas. Nunca se borra una venta: se marca como anulada con trazabilidad.
-- Una venta anulada no cuenta en métricas, CSV, fiados ni cierres de caja.

ALTER TABLE ventas ADD COLUMN anulada boolean NOT NULL DEFAULT false;
ALTER TABLE ventas ADD COLUMN anulada_en timestamptz;
ALTER TABLE ventas ADD COLUMN anulada_por uuid;
ALTER TABLE ventas ADD COLUMN motivo_anulacion text
    CHECK (motivo_anulacion IS NULL OR length(trim(motivo_anulacion)) BETWEEN 5 AND 200);
ALTER TABLE ventas ADD CONSTRAINT ventas_anulacion_completa CHECK (
    anulada = false OR (anulada_en IS NOT NULL AND anulada_por IS NOT NULL AND motivo_anulacion IS NOT NULL)
);
ALTER TABLE ventas ADD CONSTRAINT ventas_anulada_por_fk
    FOREIGN KEY (local_id, anulada_por) REFERENCES usuarios (local_id, id);

CREATE INDEX ventas_anuladas_idx ON ventas (local_id, creado_en) WHERE anulada;
