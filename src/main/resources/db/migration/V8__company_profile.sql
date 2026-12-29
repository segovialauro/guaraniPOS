CREATE TABLE empresa_perfil (
    empresa_id BIGINT PRIMARY KEY REFERENCES empresa(id) ON DELETE CASCADE,
    razon_social VARCHAR(150),
    direccion VARCHAR(200),
    telefono VARCHAR(50),
    correo VARCHAR(150),
    logo TEXT
);

INSERT INTO empresa_perfil (empresa_id, razon_social, direccion, telefono)
SELECT DISTINCT ON (empresa_id) empresa_id, legal_name, left(address, 200), phone
FROM configuracion_facturacion ORDER BY empresa_id, id DESC;
