-- 001: tenants (locales) y usuarios con roles.
-- Convenciones: TIMESTAMPTZ para instantes, uuid como PK, CHECK para dominios.

CREATE TABLE locales (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    nombre          text        NOT NULL CHECK (length(trim(nombre)) > 0),
    zona_horaria    text        NOT NULL DEFAULT 'America/Santiago',
    estado          text        NOT NULL DEFAULT 'activo'
                                CHECK (estado IN ('activo', 'suspendido')),
    plan            text        NOT NULL DEFAULT 'basico',
    creado_en       timestamptz NOT NULL DEFAULT now()
);

CREATE TABLE usuarios (
    id              uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    local_id        uuid        REFERENCES locales(id) ON DELETE RESTRICT,
    email           text        NOT NULL UNIQUE CHECK (email = lower(email)),
    password_hash   text        NOT NULL,
    rol             text        NOT NULL CHECK (rol IN ('superadmin', 'dueno', 'vendedor')),
    activo          boolean     NOT NULL DEFAULT true,
    creado_en       timestamptz NOT NULL DEFAULT now(),
    -- superadmin no pertenece a ningún local; los demás sí.
    CONSTRAINT usuarios_local_segun_rol CHECK (
        (rol = 'superadmin' AND local_id IS NULL)
        OR (rol <> 'superadmin' AND local_id IS NOT NULL)
    ),
    -- Permite FKs compuestas (local_id, id) desde otras tablas: integridad de tenant.
    CONSTRAINT usuarios_local_id_uk UNIQUE (local_id, id)
);
