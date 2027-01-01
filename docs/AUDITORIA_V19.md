# Guaraní POS: revisión técnica V19

Base revisada: backend fcc9685 y frontend fe87c5d. Trabajo local, sin leer datos de Neon ni cambiar Render. No es una certificación de seguridad ni una conciliación de saldos reales.

## Hallazgos y cambios

- Alta prioridad: editar o anular desde Caja un movimiento generado por Cobranza o Compras podía alterar el efectivo sin corregir la deuda. Se guarda el origen al crear el movimiento y solo se permiten cambios manuales. No se implementa una reversión contable.
- Planes: el servidor ahora exige la opción Bancard QR al registrar pagos iniciales y posteriores a proveedores, independientemente del menú.
- Caja: filtros de apertura independientes, fin de día exclusivo del día siguiente y rechazo de rangos invertidos. Los rótulos del cierre y PDF ya no describen como manuales todos los movimientos.
- Precisión: límites de 13 enteros y 2 decimales en importes de movimientos, cantidades y costos de compras y pago inicial.
- Rendimiento: lectura por lotes de hasta 50 colecciones de detalles o pagos de compras. Falta medir con volumen real y paginar compras e historial de caja. No hay medición de latencia en producción.
- Interfaz: fichas de movimientos hasta 680 px. Falta validar en teléfono, modo oscuro y escritorio con descripciones largas.

## Verificación reproducible

Ejecutar mvn test con PostgreSQL de pruebas local y POS_TEST_PG_PASSWORD definido. Sin esa variable se omiten pruebas de integración. Revisar los conteos de Surefire.
AccessTest cubre permisos de depósito y vendedor, separación de empresas, suscripciones, PIN, aprobación de inventario, pagos y cobranza.
SaleFlowTest cubre stock, concurrencia, devoluciones, crédito, comisiones y margen. Regresiones nuevas: protección de cobros, pago Bancard no habilitado y fechas de caja con fracciones de segundo y otra empresa.
En frontend ejecutar npm run build. Una compilación no sustituye las pruebas de navegador.

## Seguimiento de dependencias

La revisión posterior a V19 actualizó Spring Boot a 4.2.1, Spring Framework a 7.1.1,
Spring Security a 7.2.1 y Flyway a 12.11.0 en Java 17. Auth0 Java JWT 4.6.2
reemplaza JJWT. La verificación usa la longitud de la clave configurada para elegir
el mismo algoritmo que antes, no el encabezado recibido. Mantener APP_JWT_SECRET
(mínimo 32 bytes) para conservar las sesiones. No hay migraciones SQL adicionales.

Resultado local: 43 pruebas pasaron sin omisiones con PostgreSQL, incluidas firmas
anteriores HS256, HS384 y HS512 y arranque con perfil prod en esquema de prueba.
OSV no informó coincidencias para las 110 coordenadas Maven de ejecución.
Angular 22 y TypeScript 6 compilaron con Node 24.24.0. npm informó cero avisos.
Esto no cubre imágenes Docker, plugins de compilación Maven ni fallos sin publicar.

Antes del despliegue confirmar Node 24.15 o superior de la rama 24 en Render.
Validar en pruebas con una copia de la base existente: Flyway, inicio por contraseña
y PIN, carga de clientes, cobro e impresión. No se probó el despliegue remoto.

## Hallazgos anteriores a la actualización

- [npm audit](https://docs.npmjs.com/cli/v11/commands/npm-audit/): 24 avisos (5 altos, 19 moderados), 0 al excluir desarrollo. Revisar cadena de compilación Angular CLI/build antes de actualizar; no se forzaron cambios incompatibles.
- [OSV querybatch](https://google.github.io/osv.dev/api/): 94 coordenadas Maven de ejecución consultadas, 7 artefactos con 10 identificadores distintos. Son coincidencias de versión, no evidencia de explotación. Revisar aplicabilidad y versiones corregidas en una rama, actualizar el conjunto Spring y probar autenticación, permisos y migraciones antes de publicar.

- spring-boot-autoconfigure 3.5.16: [GHSA-qrf8-rpgm-gx6r](https://osv.dev/vulnerability/GHSA-qrf8-rpgm-gx6r)
- spring-web 6.2.19: [GHSA-53cv-4frm-9p27](https://osv.dev/vulnerability/GHSA-53cv-4frm-9p27), [GHSA-549f-4rpc-3rw9](https://osv.dev/vulnerability/GHSA-549f-4rpc-3rw9)
- spring-beans 6.2.19: [GHSA-96vf-qc2m-7q49](https://osv.dev/vulnerability/GHSA-96vf-qc2m-7q49)
- spring-webmvc 6.2.19: [GHSA-cqhh-73qg-8434](https://osv.dev/vulnerability/GHSA-cqhh-73qg-8434), [GHSA-j9f9-w8pj-32f8](https://osv.dev/vulnerability/GHSA-j9f9-w8pj-32f8), [GHSA-pc63-qcmh-9cmg](https://osv.dev/vulnerability/GHSA-pc63-qcmh-9cmg)
- spring-security-core 6.5.11: [GHSA-vj7f-9q44-g5xv](https://osv.dev/vulnerability/GHSA-vj7f-9q44-g5xv)
- spring-security-web 6.5.11: [GHSA-jvvm-h938-83p5](https://osv.dev/vulnerability/GHSA-jvvm-h938-83p5), [GHSA-vj7f-9q44-g5xv](https://osv.dev/vulnerability/GHSA-vj7f-9q44-g5xv)
- jjwt-impl 0.13.0: [GHSA-j78m-9g88-c867](https://osv.dev/vulnerability/GHSA-j78m-9g88-c867)

## Antes de publicar

1. Verificar un respaldo recuperable. Probar V19 con copia de datos de prueba. No modificar migraciones anteriores.
2. Revisar movimientos viejos: V19 marca HISTORICO por prefijos de descripción, sin alterar montos. Un texto manual idéntico podría quedar protegido o un automático editado podría pasar por manual. Comparar con pagos y cobros originales antes de corregir excepciones. No se reparan diferencias previas.
3. Publicar primero backend con V19 y verificar Flyway. Luego publicar frontend. El frontend nuevo no ofrece edición si el backend todavía no informa el origen.
4. Con empresa de prueba verificar ingreso manual editable, cobro y pago en efectivo de solo lectura, cierre y PDF. Comparar saldos antes y después y confirmar que otra empresa no ve los movimientos.
