-- Only promote the original V2 account. Never infer ownership from a role alone.
DO $$
BEGIN
    UPDATE usuario u
       SET rol_codigo = 'SUPER_ADMIN', session_version = session_version + 1
      FROM empresa e
     WHERE e.id = u.empresa_id AND e.id = 1 AND e.codigo = 'principal'
       AND u.id = 1 AND u.cedula = '1000001' AND u.rol_codigo = 'ADMIN_EMPRESA';

    IF NOT FOUND AND EXISTS (SELECT 1 FROM empresa WHERE codigo = 'principal') THEN
        RAISE EXCEPTION 'No se pudo verificar la cuenta original de principal. Revisar antes de asignar SUPER_ADMIN.';
    END IF;
END $$;

ALTER TABLE usuario ADD CONSTRAINT ck_usuario_platform_owner
    CHECK (rol_codigo <> 'SUPER_ADMIN' OR (id = 1 AND empresa_id = 1 AND cedula = '1000001'));
