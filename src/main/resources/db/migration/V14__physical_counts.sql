CREATE TABLE inventario_conteo (
    id BIGSERIAL PRIMARY KEY,
    empresa_id BIGINT NOT NULL REFERENCES empresa(id),
    producto_id BIGINT NOT NULL REFERENCES producto(id),
    contado_por BIGINT NOT NULL REFERENCES usuario(id),
    fecha TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    unidad VARCHAR(30) NOT NULL,
    sistema NUMERIC(15,2) NOT NULL,
    fisico NUMERIC(15,2) NOT NULL CHECK (fisico >= 0),
    observacion VARCHAR(300),
    estado VARCHAR(20) NOT NULL CHECK (estado IN ('PENDIENTE','COINCIDE','APROBADO','RECHAZADO','DESACTUALIZADO')),
    revisado_por BIGINT REFERENCES usuario(id),
    resuelto TIMESTAMPTZ,
    motivo VARCHAR(300),
    movimiento_id BIGINT UNIQUE REFERENCES inventario_movimiento(id),
    CHECK (contado_por <> revisado_por)
);
CREATE UNIQUE INDEX ix_conteo_pendiente ON inventario_conteo(empresa_id,producto_id) WHERE estado='PENDIENTE';
CREATE INDEX ix_conteo_historial ON inventario_conteo(empresa_id,id DESC);

-- A count is stale even if a later movement happens to bring stock back to its old value.
CREATE FUNCTION invalidar_conteo_pendiente() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    UPDATE inventario_conteo SET estado='DESACTUALIZADO', resuelto=clock_timestamp(),
        motivo='Cambió el stock, la unidad o el estado del producto. Volvé a contar.'
    WHERE empresa_id=NEW.empresa_id AND producto_id=NEW.id AND estado='PENDIENTE';
    RETURN NEW;
END;
$$;
CREATE TRIGGER producto_invalida_conteo AFTER UPDATE OF stock_actual, activo, unidad_medida ON producto
FOR EACH ROW WHEN (OLD.stock_actual IS DISTINCT FROM NEW.stock_actual OR OLD.activo IS DISTINCT FROM NEW.activo
    OR OLD.unidad_medida IS DISTINCT FROM NEW.unidad_medida)
EXECUTE FUNCTION invalidar_conteo_pendiente();
