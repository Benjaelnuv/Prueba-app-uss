-- 005: registro tributario liviano (Etapa 1, sin integración con el SII).
-- Documento interno por defecto; boleta o factura son opcionales. El RUT es obligatorio en factura.
-- neto e IVA (19 %) son el desglose de un precio bruto (IVA incluido). Se calculan siempre, en exacto.

ALTER TABLE ventas ADD COLUMN tipo_documento text NOT NULL DEFAULT 'interno'
    CHECK (tipo_documento IN ('interno', 'boleta', 'factura'));
ALTER TABLE ventas ADD COLUMN folio_documento text
    CHECK (folio_documento IS NULL OR length(folio_documento) BETWEEN 1 AND 20);
ALTER TABLE ventas ADD COLUMN rut_cliente text
    CHECK (rut_cliente IS NULL OR rut_cliente ~ '^[0-9]{7,8}-[0-9K]$');
ALTER TABLE ventas ADD CONSTRAINT ventas_factura_con_rut
    CHECK (tipo_documento <> 'factura' OR rut_cliente IS NOT NULL);
ALTER TABLE ventas ADD COLUMN neto numeric(12,2) NOT NULL DEFAULT 0 CHECK (neto >= 0);
ALTER TABLE ventas ADD COLUMN iva numeric(12,2) NOT NULL DEFAULT 0 CHECK (iva >= 0);

-- Ventas anteriores: se calcula el desglose a partir de su total (IVA incluido).
UPDATE ventas SET neto = round(total / 1.19, 2), iva = total - round(total / 1.19, 2);
