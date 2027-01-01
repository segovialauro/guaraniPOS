ALTER TABLE caja_movimiento ADD COLUMN origen VARCHAR(20) NOT NULL DEFAULT 'MANUAL';

-- Legacy rows have no source key. Protect the descriptions emitted by the services.
UPDATE caja_movimiento SET origen = 'HISTORICO'
WHERE descripcion LIKE 'Cobro de pagare %'
   OR descripcion LIKE 'Pago inicial de compra %'
   OR descripcion LIKE 'Pago a proveedor por compra %';
