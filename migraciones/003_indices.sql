-- 003: índices compuestos por tenant y tiempo para consultas y métricas.

CREATE INDEX ventas_local_creado_idx        ON ventas (local_id, creado_en);
CREATE INDEX ventas_fiado_pendiente_idx     ON ventas (local_id, creado_en) WHERE estado_pago = 'pendiente';
CREATE INDEX venta_items_local_almuerzo_idx ON venta_items (local_id, almuerzo_id);
CREATE INDEX movimientos_local_creado_idx   ON movimientos (local_id, creado_en);
CREATE INDEX pagos_fiado_local_creado_idx   ON pagos_fiado (local_id, creado_en);
CREATE INDEX encargos_local_retiro_idx      ON encargos (local_id, estado, hora_retiro);
CREATE INDEX usuarios_local_idx             ON usuarios (local_id);
