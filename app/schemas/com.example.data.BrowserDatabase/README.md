# Esquemas Room exportados

Room exporta aquí el esquema de cada versión al compilar
(`app/schemas/com.example.data.BrowserDatabase/<version>.json`, configurado
con `room.schemaLocation` en `app/build.gradle.kts` y `exportSchema = true`
en `BrowserDatabase`).

No hay que compilar localmente ni commitear los JSON a mano: en cada push a
`main`, el workflow de CI (`.github/workflows/android-ci.yml`) compila la
app y el job `commit-schemas` commitea automáticamente cualquier cambio en
`app/schemas/**` con el mensaje
`chore(data): commit generated Room schemas [skip ci]`. Así, al mergear un
cambio de esquema, su JSON queda guardado en el repo sin pasos manuales.

El `4.json` es un caso especial: Room solo genera el esquema de la versión
vigente (v5 desde el historial por perfil), así que para recuperarlo se
compila el commit de merge del PR #11, cuando el esquema era v4. Eso lo hace
el job `recover-schema-v4`, que se dispara una sola vez a mano desde
Actions > Android CI Build > Run workflow; una vez commiteado el `4.json`,
ese job puede borrarse.

Cada versión nueva debe traer su migración en
`BrowserDatabase.ALL_MIGRATIONS`; no hay fallback destructivo, así que un
salto sin migración muestra un error y conserva los datos en vez de borrar
perfiles y proxies.

> Nota: los JSON de esquema son la referencia para escribir y probar
> migraciones futuras; no los edites a mano.
