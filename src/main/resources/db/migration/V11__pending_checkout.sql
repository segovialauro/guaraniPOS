ALTER TABLE presupuesto
    ADD COLUMN envio_caja UUID,
    ADD COLUMN enviado_en TIMESTAMP,
    ADD CONSTRAINT ck_presupuesto_en_caja CHECK (
        estado <> 'EN_CAJA' OR
        (envio_caja IS NOT NULL AND enviado_en IS NOT NULL AND venta_id IS NULL AND creado_por_usuario_id IS NOT NULL)
    );
CREATE INDEX ix_presupuesto_cola ON presupuesto (empresa_id, enviado_en) WHERE estado = 'EN_CAJA';
