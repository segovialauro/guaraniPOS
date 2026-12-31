ALTER TABLE usuario DROP CONSTRAINT ck_usuario_pin;
ALTER TABLE usuario ADD CONSTRAINT ck_usuario_pin CHECK (
    quick_pin IS NULL OR (
        rol_codigo IN ('CAJERO', 'SUPERVISOR', 'VENDEDOR', 'DEPOSITO')
        AND quick_pin ~ '^[a-f0-9]{64}$'
    )
);
