# Esquemas Room exportados

Room exporta aquí el esquema de cada versión al compilar
(`app/schemas/com.example.data.BrowserDatabase/<version>.json`, configurado
con `room.schemaLocation` en `app/build.gradle.kts` y `exportSchema = true`
en `BrowserDatabase`).

Al compilar por primera vez con esta configuración se genera `4.json`:
commitealo junto con cualquier cambio de esquema. Cada versión nueva debe
traer su JSON y su migración en `BrowserDatabase.ALL_MIGRATIONS`; no hay
fallback destructivo, así que un salto sin migración muestra un error y
conserva los datos en vez de borrar perfiles y proxies.

> Nota: los JSON de esquema son la referencia para escribir y probar migraciones futuras; no los edites a mano.

