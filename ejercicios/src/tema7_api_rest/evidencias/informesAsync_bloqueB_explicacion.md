# Bloque B: Explicación arquitectónica

Diagrama: ver `informesAsync_diagrama_secuencia.md` (exportar a PNG para el PDF).

## B.1 Roles del patrón Productor-Consumidor

El recorrido empieza con `POST /api/informes?tipoCliente=PERSONA` y termina cuando el cliente recibe el evento SSE `informe-listo`. Intervienen estos componentes, todos definidos en `InformeService`:

| Rol | Componente real                                                                                                                     | Qué hace |
|---|-------------------------------------------------------------------------------------------------------------------------------------|---|
| **Productor** | Hilo de Tomcat (`https-jsse-nio-8443-exec-N`), que ejecuta `InformeController.pedirInforme()` → `InformeService.solicitarInforme()` | Genera un id de 8 caracteres, registra `EN_COLA` en `estadoInformes`, deposita un `SolicitudInforme(id, tipoClienteFiltro)` en la cola con `put()` y responde **202 Accepted** con el id y la URL de suscripción |
| **Búfer compartido** | `colaPeticiones`, una `ArrayBlockingQueue<SolicitudInforme>(5)`                                                                     | Desacopla el ritmo de llegada de peticiones del ritmo de procesamiento. Al estar acotada a 5, frena al productor cuando se llena (contrapresión) |
| **Hilo-Despachador** | Hilo daemon (en segundo plano) creado en `iniciarDespachador()` (`@PostConstruct`)                                                  | Bucle `take()` → `workers.submit()`. Saca peticiones de la cola de entrada y las entrega al pool. Si el pool está saturado, `CallerRunsPolicy` hace que ejecute el informe él mismo; mientras tanto deja de consumir de `colaPeticiones` y la contrapresión se propaga hasta el productor |
| **Consumidores** | Los 2 hilos de `workers`, un `ThreadPoolExecutor(2, 2, 0, LinkedBlockingQueue(2), CallerRunsPolicy)`                                | Ejecutan `procesarInforme()`: estado `PROCESANDO en hilo: pool-X-thread-Y`, `sleep(15000)`, `pedidoRepository.findAllConCliente()`, filtrado por tipo de cliente, suma de totales con `BigDecimal`, estado `LISTO [...]` y `notificarCliente()` |

La consulta usa `findAllConCliente()`, con `JOIN FETCH p.cliente`, porque el worker no tiene sesión de Hibernate abierta. Con la relación `LAZY`, acceder a `getCliente().getTipo()` lanzaría `LazyInitializationException` y el informe acabaría en `ERROR`.

**Capacidad del sistema:** 2 informes en ejecución en los workers + 2 en la cola interna del pool + 1 ejecutándose en el despachador por `CallerRunsPolicy` + 5 en `colaPeticiones` = **10 informes**. La petición 11.ª deja su hilo de Tomcat bloqueado en `put()` hasta que se libere un hueco.

## B.2 Coordinación sin `synchronized`, `wait()` ni `notifyAll()`

La coordinación no la programa el servicio: la delega en estructuras de `java.util.concurrent`, que se encargan internamente de la exclusión, la visibilidad y la espera.

- **`colaPeticiones` (`ArrayBlockingQueue`)** usa internamente un `ReentrantLock` y dos `Condition`: `notFull` y `notEmpty`.
  - Si el productor hace `put()` con la cola llena, su hilo pasa a **WAITING** en `notFull` sin consumir CPU.
  - Si el despachador hace `take()` con la cola vacía, pasa a **WAITING** en `notEmpty`.
  - Cada inserción despierta a quien espera en `notEmpty`, y cada extracción a quien espera en `notFull`.
  - Además, garantiza **happens-before**: todo lo que el productor escribió antes del `put()` es visible para el despachador después del `take()`.
- **`estadoInformes` y `suscriptores` (`ConcurrentHashMap`)** permiten que varios hilos lean y escriban a la vez sin bloquear el mapa entero:
  - las lecturas (`get`, `getOrDefault`) no bloquean;
  - las escrituras usan **CAS** cuando el hueco está vacío, y un bloqueo solo del nodo afectado cuando hay colisión.

  Así, el hilo de Tomcat que consulta `GET /{id}` y el worker que escribe `LISTO` no se serializan.
- **`ThreadPoolExecutor`** coordina a sus workers con su propia `LinkedBlockingQueue(2)`: los hilos del pool esperan en ella las tareas que entrega `submit()`.
- **Notificación única:** `notificarCliente()` hace `suscriptores.remove(id)`, que es atómico. Solo un hilo obtiene el `SseEmitter`, aunque el worker y `suscribirNotificacion()` intenten notificar a la vez, así que el evento nunca se envía dos veces. `suscribirNotificacion()` comprueba si el estado ya empieza por `LISTO` para cubrir el caso de que el informe termine antes de que el cliente se suscriba.

## B.3 Consumo desde un frontend real (Angular)

1. **El usuario pulsa "Generar informe".** El componente llama a un servicio que hace `HttpClient.post('/api/informes?tipoCliente=PERSONA', null)` con la cabecera `Authorization`. La interfaz muestra "En cola" en cuanto llega el **202**, sin esperar al informe.
2. **Suscripción.** Con el `informeId` de la respuesta, el frontend abre el flujo SSE en `/api/informes/{id}/notificaciones` y escucha el evento con nombre `informe-listo`.
   - ⚠ El `EventSource` nativo del navegador **no permite enviar cabeceras**, así que no puede mandar `Authorization: Basic`. Con esta API habría que usar una librería basada en `fetch` (por ejemplo `@microsoft/fetch-event-source`), o cambiar la autenticación a cookie o token.
3. **Mientras espera,** la interfaz muestra un indicador de carga. El usuario puede seguir usando la app, porque la conexión SSE no bloquea ni el navegador ni ningún hilo de Tomcat.
4. **Llega `informe-listo`.** El componente actualiza una *signal* con el resultado (pedidos y total) y la vista se repinta sola. El servidor ya ha llamado a `complete()`, así que la conexión se cierra.
5. **Plan B:** si el SSE falla o vence el timeout de 60 s, el frontend puede consultar `GET /api/informes/{id}` una vez (polling puntual) para saber si el informe está `LISTO` o en `ERROR`.
