-- 002: tablas del negocio. Todas llevan local_id NOT NULL y FKs compuestas
-- (local_id, x) para impedir referencias cruzadas entre locales a nivel SQL.

CREATE TABLE insumos (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id        uuid        NOT NULL REFERENCES locales(id) ON DELETE RESTRICT,
    nombre          text        NOT NULL CHECK (length(trim(nombre)) > 0),
    unidad          text        NOT NULL DEFAULT 'unidad',
    stock           numeric(12,3) NOT NULL DEFAULT 0 CHECK (stock >= 0),
    stock_minimo    numeric(12,3) NOT NULL DEFAULT 0 CHECK (stock_minimo >= 0),
    costo_unitario  numeric(12,2) NOT NULL DEFAULT 0 CHECK (costo_unitario >= 0),
    creado_en       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT insumos_local_id_uk UNIQUE (local_id, id)
);
CREATE UNIQUE INDEX insumos_local_nombre_uk ON insumos (local_id, lower(nombre));

CREATE TABLE almuerzos (
    id                      bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id                uuid        NOT NULL REFERENCES locales(id) ON DELETE RESTRICT,
    nombre                  text        NOT NULL CHECK (length(trim(nombre)) > 0),
    descripcion             text        NOT NULL DEFAULT '',
    precio                  numeric(12,2) NOT NULL CHECK (precio >= 0),
    porciones_disponibles   integer     NOT NULL DEFAULT 0 CHECK (porciones_disponibles >= 0),
    activo                  boolean     NOT NULL DEFAULT true,
    creado_en               timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT almuerzos_local_id_uk UNIQUE (local_id, id)
);
CREATE UNIQUE INDEX almuerzos_local_nombre_uk ON almuerzos (local_id, lower(nombre));

-- Receta: cuánto de cada insumo consume una porción.
CREATE TABLE receta (
    local_id        uuid        NOT NULL,
    almuerzo_id     bigint      NOT NULL,
    insumo_id       bigint      NOT NULL,
    cantidad        numeric(12,3) NOT NULL CHECK (cantidad > 0),
    PRIMARY KEY (almuerzo_id, insumo_id),
    FOREIGN KEY (local_id, almuerzo_id) REFERENCES almuerzos (local_id, id) ON DELETE CASCADE,
    FOREIGN KEY (local_id, insumo_id)   REFERENCES insumos (local_id, id)   ON DELETE CASCADE
);

CREATE TABLE ventas (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id        uuid        NOT NULL REFERENCES locales(id) ON DELETE RESTRICT,
    client_uuid     uuid        NOT NULL,          -- generado en el dispositivo (idempotencia)
    vendedor_id     uuid        NOT NULL,
    medio_pago      text        NOT NULL
                    CHECK (medio_pago IN ('efectivo', 'transferencia', 'tarjeta', 'fiado')),
    estado_pago     text        NOT NULL CHECK (estado_pago IN ('pagado', 'pendiente')),
    cliente_nombre  text        NOT NULL DEFAULT '',
    total           numeric(12,2) NOT NULL CHECK (total >= 0),
    creado_en       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT ventas_idempotencia_uk UNIQUE (local_id, client_uuid),
    CONSTRAINT ventas_local_id_uk UNIQUE (local_id, id),
    FOREIGN KEY (local_id, vendedor_id) REFERENCES usuarios (local_id, id)
);

CREATE TABLE venta_items (
    id                bigint    GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id          uuid      NOT NULL,
    venta_id          bigint    NOT NULL,
    almuerzo_id       bigint    NOT NULL,
    cantidad          integer   NOT NULL CHECK (cantidad > 0),
    precio_unitario   numeric(12,2) NOT NULL CHECK (precio_unitario >= 0),
    costo_unitario    numeric(12,2) NOT NULL DEFAULT 0 CHECK (costo_unitario >= 0),
    FOREIGN KEY (local_id, venta_id)    REFERENCES ventas (local_id, id) ON DELETE CASCADE,
    FOREIGN KEY (local_id, almuerzo_id) REFERENCES almuerzos (local_id, id)
);

CREATE TABLE encargos (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id        uuid        NOT NULL REFERENCES locales(id) ON DELETE RESTRICT,
    client_uuid     uuid        NOT NULL,
    cliente_nombre  text        NOT NULL CHECK (length(trim(cliente_nombre)) > 0),
    hora_retiro     timestamptz NOT NULL,
    modalidad       text        NOT NULL CHECK (modalidad IN ('servir', 'llevar')),
    estado          text        NOT NULL DEFAULT 'pendiente'
                    CHECK (estado IN ('pendiente', 'entregado', 'cancelado')),
    venta_id        bigint,
    creado_en       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT encargos_idempotencia_uk UNIQUE (local_id, client_uuid),
    CONSTRAINT encargos_local_id_uk UNIQUE (local_id, id),
    FOREIGN KEY (local_id, venta_id) REFERENCES ventas (local_id, id)
);

CREATE TABLE movimientos (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id        uuid        NOT NULL REFERENCES locales(id) ON DELETE RESTRICT,
    client_uuid     uuid        NOT NULL,
    insumo_id       bigint      NOT NULL,
    tipo            text        NOT NULL CHECK (tipo IN ('entrada', 'salida', 'merma', 'ajuste')),
    cantidad        numeric(12,3) NOT NULL CHECK (cantidad > 0),
    costo_total     numeric(12,2) NOT NULL DEFAULT 0 CHECK (costo_total >= 0),
    nota            text        NOT NULL DEFAULT '',
    creado_en       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT movimientos_idempotencia_uk UNIQUE (local_id, client_uuid),
    CONSTRAINT movimientos_local_id_uk UNIQUE (local_id, id),
    FOREIGN KEY (local_id, insumo_id) REFERENCES insumos (local_id, id)
);

CREATE TABLE pagos_fiado (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id        uuid        NOT NULL REFERENCES locales(id) ON DELETE RESTRICT,
    client_uuid     uuid        NOT NULL,
    venta_id        bigint      NOT NULL,
    monto           numeric(12,2) NOT NULL CHECK (monto > 0),
    medio_pago      text        NOT NULL CHECK (medio_pago IN ('efectivo', 'transferencia', 'tarjeta')),
    creado_en       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT pagos_fiado_idempotencia_uk UNIQUE (local_id, client_uuid),
    FOREIGN KEY (local_id, venta_id) REFERENCES ventas (local_id, id)
);

CREATE TABLE cierres_caja (
    id              bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    local_id        uuid        NOT NULL REFERENCES locales(id) ON DELETE RESTRICT,
    fecha           date        NOT NULL,           -- fecha calendario del local
    efectivo        numeric(12,2) NOT NULL DEFAULT 0 CHECK (efectivo >= 0),
    transferencia   numeric(12,2) NOT NULL DEFAULT 0 CHECK (transferencia >= 0),
    tarjeta         numeric(12,2) NOT NULL DEFAULT 0 CHECK (tarjeta >= 0),
    fiado_pendiente numeric(12,2) NOT NULL DEFAULT 0 CHECK (fiado_pendiente >= 0),
    creado_en       timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT cierres_caja_local_fecha_uk UNIQUE (local_id, fecha)
);
