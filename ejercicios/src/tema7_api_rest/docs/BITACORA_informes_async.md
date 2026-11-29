# Bitácora: informes asíncronos (Productor-Consumidor + SSE)

Registro de lo hecho, paso a paso, para montar el PDF `DAM2_api_informesAsync_nombre_apellidos.pdf`.
Rama: `feature/tema7-informes-async-sse`.

---

## Paso 0: Preparar git (28-nov-2026)
- **Qué:** se rebasó la rama de HTTPS sobre `main`, se abrió y fusionó el PR #3 y se trajo `main` a la rama de informes (`git merge origin/main`, fast-forward).
- **Extra:** `.gitignore` ignora el keystore TLS (`*.p12`, `*.jks`), la configuración de Postman y el PDF de teoría del profesor (repo público).
- **Sirve para:** que la rama de informes parta de HTTPS en 8443 (lo exigen las URLs del enunciado).

## Paso 1: Integrar `InformeController` e `InformeService` del profesor
- **Archivos:** `controller/InformeController.java`, `service/InformeService.java` (copiados de Descargas).
- **Qué cambié:** `package` e imports, que apuntaban al proyecto del profesor (`es.dam.accesodatos...`), ahora apuntan a `com.example.cliente...`.
- **Trampa:** el profesor tiene el paquete `repository`; el mío es `repositories`.
- **Sirve para:** requisito 1 del enunciado.

## Paso 2: `PedidoRepository.findAllConCliente()` (HECHO)
- **Archivo:** `repositories/PedidoRepository.java`.
- **Por qué existe:** `InformeService.procesarInforme()` lo llama y usa `p.getCliente().getTipo()` dentro del **worker**.
- **Fallo que evita:** `Pedido.cliente` es `@ManyToOne(fetch = LAZY)`. El worker no es un hilo de petición: la sesión de Hibernate se cierra al volver del repositorio, el proxy del cliente ya no puede cargarse y salta `LazyInitializationException`.
- **Solución:** `JOIN FETCH` en una `@Query` JPQL, que trae pedidos y clientes en **1 consulta** (evita además el N+1). El resto del proyecto sigue en LAZY.
- **Hecho:** `@Query("SELECT p FROM Pedido p JOIN FETCH p.cliente")`. `JOIN` (no `LEFT`) excluye pedidos sin cliente; en este dominio todo pedido tiene cliente.
- **Por qué no bastaba el nombre:** Spring Data deduce por el nombre solo filtros (`WHERE`), nunca qué relaciones cargar. `findAllConCliente` sin `By` equivale a un `findAll()`.
- **Por qué nunca me había pasado:** `ClienteService` es `@Transactional` (sesión abierta en el hilo de la petición) y `open-in-view` está a `false` en el XML. El worker no tiene ninguna de las dos cosas.
- **Sirve para:** Bloque A (que el informe termine en `LISTO` y no en `ERROR`) y la defensa del Bloque B.

## Paso 3: Reglas de seguridad para `/api/informes` (HECHO)
- **Archivo:** `security/SecurityConfig.java` (reglas + Javadoc).
- **Qué:** `/api/informes/metricas` → `hasRole("ADMIN")` y, después, `/api/informes/**` → `hasAnyRole("ADMIN", "SALES", "USER")`, antes del `denyAll`.
- **Fallo que evita:** sin regla, `anyRequest().denyAll()` devolvía 403 a todos, incluido el admin.
- **Por qué ese orden:** el portero aplica la primera regla que coincide (como un `if/else if`); la ruta concreta va antes que la general.
- **Error mío corregido:** quise poner dos reglas para la misma ruta (una para admin "que ve todo" y otra para el resto). La 2ª nunca se evalúa. Además `SecurityConfig` solo decide si entras, no qué datos ves: eso lo filtra el servicio (paso 2.3).
- **Sirve para:** Bloque A (las peticiones llegan al controller) y defensa de seguridad.

---

## Decisiones pendientes
- [A] Contenido del informe: A) formato del profesor (`Pedidos: N | Total: X €`) filtrado por permisos (recomendado) · B) JSON de clientes y pedidos.
- [ ] ¿Guardar el dueño (login) de cada id para que nadie consulte informes ajenos?
- [x] Roles: `/api/informes/metricas` solo ADMIN; el resto de `/api/informes/**` ADMIN, SALES y USER.
- [ ] Pool: A) todo dentro de `InformeService` (como el profesor) · B) pool como `@Bean` leyendo 5/2/2 del XML (SRP).

## Lista de tareas (orden)
- [x] 0. Git alineado con `main`
- [x] 1. Clases integradas (package + imports)
- [x] 2.1 `findAllConCliente()` con `@Query ... JOIN FETCH`
- [x] 2.2 Regla `/api/informes/**` en `SecurityConfig` (hoy `anyRequest().denyAll()` → 403)
- [ ] 2.3 Filtro por clientes asignados: el login viaja dentro de `SolicitudInforme` (el worker no ve `SecurityContextHolder`)
- [ ] 2.4 Sección `<informes>` 5/2/2 en `infraestructura.xml` + XSD
- [ ] 2.5 Quitar los `5` y `2` fijos de `InformeService`, también del texto de `obtenerEstadoVisualCola()`
- [ ] Bloque A, Bloque B, Bloque C y montar el PDF

---

## Mapa de hilos (rellenar yo)
| Acción | Hilo | ¿Se bloquea? ¿Por qué? |
|---|---|---|
| Recibir `POST` y generar id | | |
| `colaPeticiones.put(...)` | | |
| `colaPeticiones.take()` | | |
| `procesarInforme()` (sleep + consulta) | | |
| Pool lleno → `CallerRunsPolicy` | | |
| `notificarCliente()` (evento `informe-listo`) | | |
| `GET /{id}` → `consultarEstado()` | | |

## Frases para la defensa (citando el código real)
- **ThreadLocal:** `UsuarioActual.login()` lee `SecurityContextHolder`, que es por hilo. En un worker del pool no hay usuario, así que el login tiene que viajar dentro de la tarea.
- **LAZY en el worker:** fuera del hilo de petición no hay sesión abierta. `findAllConCliente()` usa `JOIN FETCH` para traer el cliente ya cargado.
- **Contrapresión:** `colaPeticiones.put()` bloquea el hilo de Tomcat cuando la `ArrayBlockingQueue(5)` está llena. Con el pool lleno (2 workers + `LinkedBlockingQueue(2)`), `CallerRunsPolicy` ejecuta la tarea en el propio `Hilo-Despachador`, que deja de hacer `take()`. Así aparece (5/5)(2/2)(2/2).
- **Carrera del SSE:** `suscribirNotificacion()` comprueba `startsWith("LISTO")` por si el informe terminó antes de abrir el canal. Como `notificarCliente()` hace `suscriptores.remove(id)`, solo uno obtiene el emitter: nunca se envía dos veces.
- **Limitación detectada:** en estado `ERROR` no se notifica por SSE; el cliente espera al timeout de 60 s.

## Evidencias pendientes (todas con `whoami && date`)
- [ ] Terminal 1: `POST` → 202, id, `EN_COLA`
- [ ] Terminal 2: `curl -N` a `/notificaciones` → evento `informe-listo`
- [ ] Terminal 3: monitor de `/metricas` cada 0,5 s con 8+ peticiones → (5/5)(2/2)(2/2)
- [ ] `GET /{id}` mostrando `PROCESANDO en hilo: ...` y luego `LISTO [...]`

## Mis errores conceptuales (pasar también a `teoria/ERRORES_FRECUENTES.md`)
- **LinkedBlockingQueue "aguanta más":** sin capacidad es `Integer.MAX_VALUE`, riesgo de OOM. Los "dos" eran dos locks (`putLock`/`takeLock`), no dos tareas. El 9 es 5+2+2.
- **`offer()` "manda lo que sobra a la cola":** no; devuelve `false` si está llena y la petición se pierde.
- **"Mostrar el último informe de la cola":** fuga de datos; cada usuario ve solo el estado de su id.
- **LAZY "ya carga solo lo necesario":** cierto, pero necesita la sesión abierta. En el worker no la hay, así que hace falta `JOIN FETCH`.
- **Método de repositorio sin `@Query`:** Spring Data deduce consultas por nombre (`findBy<Propiedad>`), pero no un fetch join; `findAllConCliente` necesita JPQL explícita.
