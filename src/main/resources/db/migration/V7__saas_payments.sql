CREATE TABLE suscripcion_pago (
    id UUID PRIMARY KEY,
    empresa_id BIGINT NOT NULL REFERENCES empresa(id),
    usuario_id BIGINT NOT NULL REFERENCES usuario(id),
    plan_codigo VARCHAR(30) NOT NULL,
    fecha DATE NOT NULL,
    importe BIGINT NOT NULL CHECK (importe > 0),
    metodo VARCHAR(20) NOT NULL,
    referencia VARCHAR(100) NOT NULL,
    meses INTEGER NOT NULL CHECK (meses BETWEEN 0 AND 12),
    vencimiento_anterior DATE NOT NULL,
    vencimiento_nuevo DATE NOT NULL,
    creado TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE UNIQUE INDEX pago_referencia_empresa ON suscripcion_pago (empresa_id, lower(referencia));
CREATE INDEX pago_fecha ON suscripcion_pago (fecha DESC);
CREATE INDEX pago_empresa_fecha ON suscripcion_pago (empresa_id, fecha DESC);
