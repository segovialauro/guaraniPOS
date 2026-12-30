# Padrón de RUC del POS

Fuente: https://www.dnit.gov.py/web/portal-institucional/listado-de-ruc-con-sus-equivalencias

El build Docker intenta generar /app/dnit-seed con los diez ZIP oficiales.
La capa puede reutilizarse entre despliegues. Al iniciar y cada 24 horas
con el backend activo, se comparan la fecha y los enlaces publicados.
Si hay cambios, se reconstruye el conjunto completo en una ranura inactiva.
En caso de error se conserva la copia disponible y se reintenta en una hora.
Render Free pierde las actualizaciones locales al suspenderse: al despertar
se usa la copia de la imagen mientras se comprueba la publicación.

- Logs: buscar "Padrón DNIT disponible al" y la fecha, o "No se actualizó".
- Prueba: con caja abierta, buscar un RUC conocido no registrado en la empresa.
  Confirmar el nombre, estado y fecha antes de crear el cliente. No es una
  verificación en línea ni un registro de todas las cédulas.
- Sin API Key ni tablas SQL. La consulta en línea es manual e independiente.
- Variables opcionales: DNIT_ENABLED=false desactiva la consulta y actualización
  del índice en ejecución; DNIT_CACHE cambia el directorio de las dos copias
  (por defecto ~/.guarani-pos/dnit); DNIT_SEED cambia el directorio inicial.
  Usar directorios exclusivos y no exponerlos como archivos públicos.
- Para refrescar la copia incluida en la imagen: Clear build cache & deploy.
  Si el sitio no responde durante el build, el backend reintenta al arrancar.
- Si Java en Windows no reconoce el certificado y Windows sí lo valida,
  ejecutar con -Djavax.net.ssl.trustStore=NONE -Djavax.net.ssl.trustStoreType=Windows-ROOT
  en esa máquina. No desactivar la validación TLS.
