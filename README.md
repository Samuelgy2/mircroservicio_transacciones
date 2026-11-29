# Microservicio de transacciones de Ruta contable

Microservicio en Java 21 y Spring Boot 4 que trabaja sobre la tabla real `transactions` de la base de datos de Ruta contable (PostgreSQL en Supabase). Se usa de dos maneras:

- **Bot de Telegram**: registra, consulta, edita, anula y elimina transacciones desde el celular. Lo que se hace en el bot aparece de inmediato en el panel de Ruta contable, porque ambos usan la misma base.
- **API REST** (`/api/transacciones`): el mismo CRUD por HTTP, protegido con una clave.

Cada cambio, venga del bot o de la API, se notifica por Telegram a los demás chats autorizados.

## Contenido

- [Arquitectura](#arquitectura)
- [Comandos del bot](#comandos-del-bot)
- [API REST](#api-rest)
- [Base de datos](#base-de-datos)
- [Variables de entorno](#variables-de-entorno)
- [Correrlo en IntelliJ](#correrlo-en-intellij)
- [Tests](#tests)
- [Despliegue en Render](#despliegue-en-render-plan-free)

## Arquitectura

```
Telegram ──(long polling en local / webhook en Render)──► BotService ─┐
Cliente HTTP ──X-API-Key──► TransaccionController ────────────────────┤
                                                                      ▼
                                       TransaccionService (validaciones)
                                                                      │
                                    TransaccionRepository (JdbcTemplate)
                                                                      ▼
                       Supabase: transactions (lectura/escritura), categories (lectura)
                                                                      │
                     NotificacionService ──► Telegram (resto de chats autorizados)
```

| Paquete | Contenido |
|---|---|
| `controller` | API REST `/api/transacciones` |
| `service` | Reglas de negocio y notificaciones |
| `repository` | SQL con `JdbcTemplate` sobre `transactions` y `categories` |
| `telegram` | Cliente de la Bot API (sin librerías externas), intérprete de comandos, conversación con botones, webhook y long polling |
| `config` | CORS y filtro de la clave de la API |
| `exception` | Errores 400, 401, 404, 409 y 500 con respuesta JSON uniforme |

**Tecnologías**: Java 21, Spring Boot 4.2 (Web MVC, JDBC, Validation, Actuator), PostgreSQL, Maven, Docker.

## Comandos del bot

| Comando | Qué hace |
|---|---|
| `/gasto 45000 arbitraje partido del sábado` | Registra un gasto; la categoría se reconoce por nombre |
| `/ingreso 100.000 cuotas Juan Pérez` | Registra un ingreso |
| `/nuevo` | Registro paso a paso con botones: tipo, monto, categoría, método y descripción |
| `/ultimas 10` | Últimas transacciones |
| `/ver 12` | Detalle con botones para editar, anular y eliminar |
| `/buscar arbitraje` | Busca en la descripción y la referencia |
| `/resumen`, `/resumen octubre`, `/resumen todo` | Ingresos, gastos y saldo |
| `/editar 12 monto 50000` o `/editar 12` | Cambia un campo y pide confirmación |
| `/anular 12` | Pasa a estado anulada, con confirmación |
| `/eliminar 12` | Borra, con confirmación. Si la transacción está ligada a un pago o una factura, ofrece anularla |
| `/cancelar`, `/omitir`, `/id`, `/ayuda` | Utilidades |

- **Montos**: se aceptan como `45000`, `45.000`, `45k` o `1.5m`.
- **Categoría**: se busca por nombre completo o por una palabra (por ejemplo, `cuotas` encuentra *Cuotas de Socios*). Si no la reconoce, el bot muestra botones para elegirla.

**Seguridad**:
- Solo responden los chats de `TELEGRAM_USUARIOS`.
- Cada chat queda asociado a un usuario de Ruta contable, que se guarda en `created_by`.
- Todo lo destructivo pide confirmación con un botón.

## API REST

Base: `/api/transacciones`. Cuando `API_KEY` está definida, todas las rutas exigen el header `X-API-Key`.

| Método | Ruta | Descripción | Éxito |
|---|---|---|---|
| GET | `/api/transacciones?page=0&size=10` | Lista paginada (más recientes primero) | 200 |
| GET | `/api/transacciones/{id}` | Una transacción | 200 |
| GET | `/api/transacciones/resumen` | Totales de las confirmadas: ingresos, gastos y saldo | 200 |
| POST | `/api/transacciones` | Crea una transacción | 201 |
| PUT | `/api/transacciones/{id}` | Reemplaza los campos editables | 200 |
| DELETE | `/api/transacciones/{id}` | Elimina (409 si está ligada a pagos, facturas o compras) | 200 |

Cuerpo de POST y PUT:

```json
{
  "tipo": "gasto", "monto": 45000, "fecha": "2026-11-28",
  "descripcion": "Arbitraje", "metodoPago": "efectivo", "categoriaId": 2,
  "referencia": "ARB-001", "createdBy": 1, "idSocio": null, "estado": "confirmada"
}
```

- `tipo`: `ingreso` o `gasto`.
- `metodoPago`: `efectivo`, `transferencia`, `tarjeta` o `cheque`.
- `estado`: `pendiente`, `confirmada` o `anulada`.

Errores:
- **400**: datos inválidos, o categoría, usuario o socio inexistente.
- **401**: falta la clave o es incorrecta.
- **404**: la transacción no existe.
- **409**: referencia duplicada, o transacción ligada a otros registros.

Otras rutas:
- `/`: página web de prueba de la API.
- `/actuator/health`: estado del servicio, sin clave.

## Base de datos

El microservicio **no crea tablas**. Usa la tabla real `transactions` y lee `categories`.

Se conecta con un rol propio, `microservicio_rt`, que crea la migración `backend/migrations/20261128_rol_microservicio.up.sql` del repositorio de Ruta contable. Ese rol:
- Lee y escribe `transactions`.
- Solo lee `categories`.
- No tiene acceso a ninguna otra tabla (ni `users` ni `socio`).
- No salta la seguridad por filas (RLS): solo ve las tablas que tienen una política para él.

La contraseña del rol se asigna aparte, en el **SQL Editor** de Supabase, para que no quede en git:

```sql
ALTER ROLE microservicio_rt PASSWORD 'una-contraseña-larga';
```

Para conectarse desde fuera de Supabase hay que usar el *session pooler*:

```
DB_URL=jdbc:postgresql://aws-<n>-<región>.pooler.supabase.com:5432/postgres?sslmode=require
DB_USER=microservicio_rt.<ref-del-proyecto>
```

El host y la región están en Supabase, en **Connect → Session pooler**. No sirve el host directo `db.<ref>.supabase.co`, porque es solo IPv6.

## Variables de entorno

| Variable | Obligatoria | Descripción |
|---|---|---|
| `DB_URL` | sí | URL JDBC del session pooler (ver arriba) |
| `DB_USER` | sí | `microservicio_rt.<ref-del-proyecto>` |
| `DB_PASSWORD` | sí | Contraseña del rol `microservicio_rt` |
| `TELEGRAM_TOKEN` | para el bot | Token de @BotFather. Vacío = bot apagado |
| `TELEGRAM_USUARIOS` | para el bot | `chatId:users.id,chatId:users.id` (por ejemplo `8273700401:1`) |
| `TELEGRAM_MODO` | no | `polling` (por defecto, local), `webhook` (Render) u `off` |
| `TELEGRAM_WEBHOOK_SECRET` | en webhook | Texto aleatorio; Telegram lo envía en cada llamada |
| `TELEGRAM_WEBHOOK_URL` | no | URL pública. En Render se toma sola de `RENDER_EXTERNAL_URL` |
| `API_KEY` | en Render | Clave del header `X-API-Key`. Vacía = API abierta (solo local) |
| `CORS_ORIGINS` | no | Orígenes permitidos, separados por comas |

**Nunca subas tokens ni contraseñas al repositorio.** La carpeta `.run/`, donde IntelliJ guarda las configuraciones con variables, y los archivos `.env` están en `.gitignore`.

## Correrlo en IntelliJ

1. Abre la carpeta del proyecto y revisa que **File → Project Structure → SDK** sea Java 21.
2. En Telegram, abre **@BotFather**, envía `/newbot` y copia el token.
3. Elige **Run → Edit Configurations → MicroserviceApplication → Environment variables** (si no aparece el campo, actívalo en **Modify options**). Pega las variables en una sola línea, separadas por `;`:
   ```
   DB_URL=...;DB_USER=...;DB_PASSWORD=...;TELEGRAM_TOKEN=...
   ```
4. Dale **Run** y abre tu bot en Telegram (`t.me/<usuario_del_bot>`). Al tocar **Iniciar** te responde con tu chat id.
5. Agrega `;TELEGRAM_USUARIOS=<tu chat id>:<tu id en users>` y vuelve a arrancar. En la consola debe salir `Bot de Telegram en modo long polling`.
6. Prueba `/ayuda`, `/resumen` y `/gasto 1000 prueba`, y revisa la transacción en Ruta contable o en `http://localhost:8000/api/transacciones`.

**Para probar sin tocar producción**, crea una base local con el esquema de Ruta contable y apunta `DB_URL` a ella:
- Corre `0000_baseline.sql` y luego las migraciones `*.up.sql` en orden.
- Agrega datos ficticios.
- Asígnale una contraseña al rol `microservicio_rt`.

## Tests

```
./mvnw test
```

Cubren:
- **El intérprete de comandos**: montos, fechas y meses.
- **La lógica del bot**: autorización, registro rápido y paso a paso, confirmaciones, edición que conserva los demás campos y eliminación bloqueada que ofrece anular.
- **Las validaciones del servicio.**

## Despliegue en Render (plan free)

El repositorio trae un `render.yaml` (Blueprint) con todo configurado: Docker, plan free, región Oregon (la misma del pooler de Supabase) y health check en `/actuator/health`.

1. En Render, elige **New → Blueprint** y selecciona este repositorio.
2. Render pide los valores secretos: `DB_URL`, `DB_USER`, `DB_PASSWORD`, `TELEGRAM_TOKEN` y `TELEGRAM_USUARIOS`.
3. `TELEGRAM_WEBHOOK_SECRET` y `API_KEY` los genera Render solo. `TELEGRAM_MODO` ya viene en `webhook`.
4. Al arrancar, el servicio registra solo el webhook en Telegram con su URL pública. La `API_KEY` generada se ve en **Environment** y se usa en el header `X-API-Key`.

Render free apaga el servicio tras 15 minutos sin tráfico. Un mensaje al bot lo despierta (unos 50 segundos la primera vez) y Telegram reintenta la entrega mientras tanto.

Si cambias de vuelta a `polling` (por ejemplo, para probar en tu PC), el servicio borra el webhook al arrancar. **No corras los dos a la vez con el mismo token**: Telegram entrega cada mensaje a uno solo.
