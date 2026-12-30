ALTER TABLE usuario ADD COLUMN comision_pct NUMERIC(5,2) NOT NULL DEFAULT 0
    CHECK (comision_pct BETWEEN 0 AND 100);

-- NULL distinguishes orders collected before commissions were introduced.
ALTER TABLE presupuesto ADD COLUMN comision_pct NUMERIC(5,2)
    CHECK (comision_pct IS NULL OR
           (comision_pct BETWEEN 0 AND 100 AND envio_caja IS NOT NULL AND venta_id IS NOT NULL));
CREATE UNIQUE INDEX ix_comision_venta ON presupuesto(empresa_id, venta_id) WHERE comision_pct IS NOT NULL;

CREATE TABLE comision_pago (
    id BIGSERIAL PRIMARY KEY,
    empresa_id BIGINT NOT NULL REFERENCES empresa(id),
    vendedor_id BIGINT NOT NULL REFERENCES usuario(id),
    registrado_por BIGINT NOT NULL REFERENCES usuario(id),
    fecha TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    importe BIGINT NOT NULL CHECK (importe > 0),
    referencia VARCHAR(120) NOT NULL
);
CREATE INDEX ix_comision_pago ON comision_pago(empresa_id, vendedor_id, id DESC);

-- venta.total already includes discounts and refunds. Round once per order, in guaranies.
CREATE VIEW comision_pedido AS
SELECT p.empresa_id, p.creado_por_usuario_id AS vendedor_id, v.numero_operacion,
       v.fecha, v.estado, p.comision_pct,
       CASE WHEN v.estado IN ('CONFIRMADA','DEVUELTA_PARCIAL') THEN v.total ELSE 0 END AS neto,
       CASE WHEN v.estado IN ('CONFIRMADA','DEVUELTA_PARCIAL')
            THEN round(v.total * p.comision_pct / 100) ELSE 0 END AS importe
FROM presupuesto p JOIN venta v ON v.id=p.venta_id AND v.empresa_id=p.empresa_id
WHERE p.comision_pct IS NOT NULL AND p.comision_pct > 0;
