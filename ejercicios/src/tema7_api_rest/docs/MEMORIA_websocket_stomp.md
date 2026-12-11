# Memoria: notificaciones en tiempo real con WebSocket puro y STOMP (clientesAPI)

Entrega: `evidencias/entregas/DAM2_websocket_stomp_Guillermo_Prat.pdf` (se genera desde `evidencias/websocket_entrega.html`)
Infraestructura necesaria para probar: PostgreSQL (5432) + Elasticsearch (`practica-elastic/docker-compose.yml`, la API no arranca sin él) + API en `https://localhost:8443`

---

## Bloque A. Explicación técnica

### A1. Qué aporta WebSocket frente a HTTP/REST en clientes y pedidos

En REST la comunicación siempre la inicia el cliente: pide y el servidor responde. Si el panel comercial quiere saber si hay pedidos nuevos, solo puede preguntar cada X segundos (polling). Así hace peticiones vacías la mayoría de las veces y aun así ve los cambios con retraso.

WebSocket abre una conexión que empieza como petición HTTP (`Upgrade: websocket` → `101 Switching Protocols`) y queda abierta en los dos sentidos. A partir de ahí el servidor puede enviar un mensaje en el momento en que ocurre algo. En esta API, cuando `ClienteService` guarda un pedido o cambia el estado de un cliente, todos los paneles abiertos lo ven al instante, sin preguntar.

REST no desaparece: crear un pedido sigue siendo `POST /api/clientes/{id}/pedidos`, con su seguridad y su código de respuesta. WebSocket solo añade un canal de salida para avisar.

**Cuándo merece la pena:** cuando varias personas trabajan sobre los mismos datos y necesitan ver los cambios de otros sin recargar (panel de pedidos entrantes, stock, estado de un envío), o cuando el polling generaría mucho tráfico inútil.

**Cuándo no:**
- operaciones puntuales de pedir y recibir respuesta (consultar un cliente, dar de alta un pedido), que REST resuelve mejor, con caché y con códigos HTTP;
- datos que cambian poco, donde un polling cada minuto basta;
- cuando solo hace falta enviar del servidor al navegador, donde SSE (lo usé en informes asíncronos) es más simple: HTTP normal y reconexión automática del navegador.

Mantener conexiones abiertas tiene un coste. Cada conexión ocupa memoria en el servidor. Con varias instancias detrás de un balanceador, un aviso que nace en una instancia no llega a las conexiones abiertas en otra si no hay un broker externo. Además, la autenticación y los proxies se complican.

### A2. Arquitectura orientada a mensajes (MOM) y papel del broker. WebSocket puro vs STOMP

En una arquitectura orientada a mensajes, quien produce un dato no llama directamente a quien lo consume: lo publica en un **destino** y un intermediario, el **message broker**, lo reparte a quien esté suscrito. El productor no sabe cuántos consumidores hay ni dónde están. Se pueden añadir o quitar consumidores sin tocar al productor, y el broker se encarga del reparto y de las suscripciones.

En esta práctica aplico esa idea en dos niveles:
- **Dentro del servidor:** `ClienteService` publica eventos de negocio (`PedidoCreadoEvento`, `ClienteEstadoCambiadoEvento`) con `ApplicationEventPublisher`. No conoce WebSocket. Los dos servicios de `service/websocket/` escuchan esos eventos con `@TransactionalEventListener(AFTER_COMMIT)`, así que solo se avisa de lo que ya está guardado en PostgreSQL.
- **Hacia el navegador:** cada versión reparte el aviso de forma distinta.

| | WebSocket puro (`/ws/puro`) | STOMP (`/ws/stomp`) |
|---|---|---|
| Quién guarda las conexiones | Yo: `WebSocketPuroService` con un `ConcurrentHashMap` de sesiones | El broker simple de Spring |
| Reparto | Broadcast manual: todas las sesiones reciben todo | Por destino: cada cliente recibe solo los `/topic/...` a los que se suscribe |
| Formato | El que yo defina (JSON con un campo `tipo`); el navegador filtra | Frames estándar (`CONNECT`, `SUBSCRIBE`, `MESSAGE`) con cabeceras y cuerpo JSON |
| Concurrencia | La gestiono yo: `sendMessage` no es thread-safe, uso `ConcurrentWebSocketSessionDecorator` | La gestiona el broker |
| Desconexiones | Las detecto en el handler (`afterConnectionClosed` y `handleTransportError`) y quito la sesión | El broker borra las suscripciones de esa sesión |
| Cliente | `new WebSocket(url)`, sin librerías | Necesita una librería (`@stomp/stompjs`) |

**Ventajas e inconvenientes:**
- **Puro:** control total, sin dependencias y fácil de depurar. A cambio, hay que reinventar el enrutado, las suscripciones y la seguridad de hilos, y cada tipo de mensaje nuevo obliga a tocar el código de envío y el del navegador.
- **STOMP:** destinos, suscripciones y un formato estándar ya resueltos, y el servicio solo hace `convertAndSend(destino, dto)`. Además, el broker simple se puede cambiar por uno externo (RabbitMQ, ActiveMQ) para escalar a varias instancias sin tocar los servicios. A cambio, es otra capa más que conocer, el cliente depende de una librería y hay más bytes por mensaje.

**Criterio de elección:**
- **Puro:** un único tipo de aviso, pocos clientes, todos quieren lo mismo, o un protocolo propio (un juego, telemetría binaria).
- **STOMP:** varios tipos de mensaje, clientes que solo quieren una parte (un comercial solo `/topic/pedidos`), previsión de crecer o de usar un broker externo.

En una API de negocio como esta elegiría STOMP.

### A3. Comprensión personal (redacción propia)

> ✏️ **Este párrafo lo escribes tú** (8-12 líneas). Debe responder, con tus palabras y nombrando tus clases, a estas tres preguntas:
>
> 1. **Diferencia entre enfoques:** ¿qué tuviste que programar tú en `WebSocketPuroService` que en `StompService` hace Spring? (Pista: la lista de sesiones y el bucle de envío.)
> 2. **Ciclo de vida de la conexión:** ¿qué pasa desde que el dashboard hace `new WebSocket(...)` hasta que se cierra la pestaña? Recorre handshake (101) → `afterConnectionEstablished` → mensajes → `afterConnectionClosed` / `handleTransportError`. ¿Qué pasaría si no quitaras la sesión al cerrarse?
> 3. **Cómo se disparan las notificaciones:** ¿por qué el `publishEvent` está en `ClienteService` y no en `ClienteController`? ¿Qué aporta `AFTER_COMMIT`? ¿Por qué un navegador caído no hace fallar el `POST`?
>
> Escríbelo aquí debajo y te lo reviso (corrijo conceptos, no te lo reescribo).

_(tu párrafo)_

---

## Bloque B. Guion de pruebas y capturas

### Preparación (una vez)

1. Abrir Docker Desktop y levantar Elasticsearch:
   `docker compose -f practica-elastic\docker-compose.yml up -d elasticsearch`
2. Arrancar `ClienteApplication` desde IntelliJ.
3. En Chrome, abrir `https://localhost:8443/dashboard/ws-puro.html`. La primera vez sale el aviso del certificado autofirmado: **Configuración avanzada → Acceder a localhost**. Con eso sirve para las dos páginas.
4. Postman: autenticación **Basic** con `admin` (o `comercial` para crear pedidos). Desactiva *SSL certificate verification* en Settings si no lo tienes ya.
5. Para las capturas de "acción + reflejo", pon Chrome y Postman **en pantalla partida** (Win + ← / Win + →). Así una sola captura enseña la petición y el dashboard actualizado.

Las capturas se guardan en `evidencias/` con el nombre indicado.

| # | Archivo | Qué capturar | Cómo preparar la prueba |
|---|---|---|---|
| 1 | `ws_01_arbol.png` | Árbol del proyecto en IntelliJ | Despliega: `pom.xml`, `ClienteApplication`, `config/websocket`, `controller/websocket`, `dto/evento` + `NotificacionDTO`, `service/websocket`, `service/sql/ClienteService`, `resources/static/dashboard`, `src/test/.../emulador` |
| 2 | `ws_02_application_consola.png` | `ClienteApplication.java` con tus comentarios + consola con `Tomcat started on port 8443 (https)` y `Started ClienteApplication` | Añade antes tus comentarios a la clase (qué arranca y qué paquetes escanea). Captura el editor arriba y la consola abajo |
| 3 | `ws_03_puro_conectado.png` | `ws-puro.html` en estado **Conectado** + DevTools | F12 → Network → filtro **WS** → `puro` → pestaña *Headers* con **101 Switching Protocols** (o *Messages* con el frame `CONEXION`) |
| 4 | `ws_04_puro_pedido.png` | Postman `POST /api/clientes/1/pedidos` (200) + dashboard con la fila `PEDIDO_CREADO` resaltada | Body JSON: `{"fecha":"2026-12-11","total":125.50}`. Pulsa Send y captura en los 1,5 s que dura el resaltado amarillo |
| 5 | `ws_05_puro_cliente.png` | Postman `PATCH /api/clientes/1/activo?valor=false` (200) + fila `CLIENTE_ESTADO … INACTIVO` | Sin body. Después vuelve a ponerlo a `true` |
| 6 | `ws_06_stomp_suscripcion.png` | `stomp.html` **Conectado** con el panel de frames mostrando `CONNECT`, `CONNECTED` y los dos `SUBSCRIBE` | Abre `https://localhost:8443/dashboard/stomp.html` y captura nada más cargar |
| 7 | `ws_07_stomp_pedido.png` | Postman `POST` de pedido (200) + tabla `/topic/pedidos` con la fila nueva y `MESSAGE` en el panel de frames | Igual que la 4 |
| 8 | `ws_08_stomp_filtro.png` | Desmarca `/topic/clientes` (sale `UNSUBSCRIBE`), lanza el `PATCH`: la tabla de clientes **no** cambia, y la de pedidos sigue recibiendo | Es la diferencia práctica de STOMP: cada cliente decide qué destinos recibe |
| 9 | `ws_09_dos_pestanas.png` | Dos pestañas (o dos ventanas lado a lado) del mismo dashboard, con identificador `pestaña xxxx` distinto, recibiendo **el mismo** pedido | Abre dos ventanas de Chrome lado a lado y lanza un `POST` |
| 10 | `ws_10_desconexion.png` | Ventana A **Desconectado** (botón *Desconectar*) y ventana B recibiendo; Postman responde 200 | Pulsa *Desconectar* en A y lanza un `POST`: 200 en Postman, fila en B y nada en A. Vuelve a *Conectar* en A |
| 11 | `ws_11_reconexion.png` | Dashboard en **Reconectando…** y luego **Conectado** con el contador *Reconexiones* = 1 | Con el dashboard abierto, para la API en IntelliJ (■): pasa a *Reconectando en 1 s, 2 s…*. Arráncala de nuevo: se reconecta sola |
| 12 | `ws_12_emulador.png` | Consola de `APIClientsEmulator`: `Peticiones REST con 200: 12 de 12` y avisos por dashboard (p. ej. 4 / 8 / 12) | Clic derecho en `src/test/java/.../emulador/APIClientsEmulator` → *Run* (directorio de trabajo: `tema7_api_rest`). Captura el resumen final |
| 13 | `ws_13_log_servidor.png` | Consola del servidor durante el emulador: `[WS puro] cerrada … -> N sesiones abiertas` y `[WS puro] PEDIDO_CREADO enviado a 1 sesiones` | Busca `WS puro` en la consola de `ClienteApplication` (Ctrl+F) |

**Qué demuestran 10 a 13:** las desconexiones (cierre limpio, corte brusco y caída del servidor) no rompen la lógica de negocio. Todos los `POST`/`PATCH` devuelven 200 y se guardan en PostgreSQL. El servidor solo quita la sesión muerta y sigue avisando a las demás.

### Generar el PDF (cuando estén las capturas)

```powershell
& "C:\Program Files\Google\Chrome\Application\chrome.exe" --headless --disable-gpu --no-pdf-header-footer --print-to-pdf="C:\DAM\Segundo\AC\ejercicios\src\tema7_api_rest\evidencias\entregas\DAM2_websocket_stomp_Guillermo_Prat.pdf" "C:\DAM\Segundo\AC\ejercicios\src\tema7_api_rest\evidencias\websocket_entrega.html"
```
