# Bloque C · Cuestionario técnico de concurrencia (InformeService)

> **Cómo usarlo**
> 1. Responde debajo de cada `✍️ Tu respuesta:`, sin mirar las pistas al principio.
> 2. Cita siempre **atributos y métodos reales** de `InformeService.java` (`colaPeticiones`, `estadoInformes`, `suscriptores`, `workers`, `solicitarInforme()`, `procesarInforme()`, `suscribirNotificacion()`, `notificarCliente()`…). El enunciado penaliza las definiciones genéricas.
> 3. Cuando acabes, dime "corrige el bloque C" y te lo corrijo pregunta por pregunta: lo que está bien, lo que falta, lo que es incorrecto y la nota orientativa.
>
> Archivo a tener abierto: [InformeService.java](../src/main/java/com/example/cliente/service/InformeService.java)

---

## 1 · Granularidad y `synchronized`

**Pregunta:** ¿Por qué no hemos utilizado bloques `synchronized` en `InformeService`?

**Debes justificar:** diferencia entre bloqueo de grano grueso y grano fino · serialización de lecturas · degradación del rendimiento bajo alta concurrencia.

✍️ Tu respuesta: La granularidad de un bloqueo es cuánto protege un mismo cerrojo. En el grano grueso un solo cerrojo protege todo el objeto, mientras que en el grano fino cada parte tiene el suyo y solo se bloquea lo que se está tocando. Si en `InformeService` hubiéramos puesto `synchronized` en los métodos, todos compartirían el mismo cerrojo: `this`, que además es un único objeto para toda la aplicación porque es un `@Service` de Spring. Por ejemplo, si `procesarInforme()` fuera `synchronized`, el worker que entra se quedaría con el cerrojo durante todo el `Thread.sleep(15000)`, el otro worker se quedaría BLOCKED esperando y el pool de 2 hilos funcionaría como si solo tuviera uno. Además, un `GET /api/informes/{id}` que llama a `consultarEstado()` solo quiere leer un valor del mapa, pero también tendría que esperar esos 15 segundos: las lecturas quedarían serializadas, una detrás de otra, aunque no modifiquen nada.

Por eso se ha optado por estructuras de concurrencia modernas, que llevan la sincronización dentro y con grano fino: `colaPeticiones` (`ArrayBlockingQueue`) tiene su propio cerrojo interno solo para sus operaciones, y `estadoInformes` y `suscriptores` (`ConcurrentHashMap`) bloquean como mucho un nodo y no bloquean al leer. Así el hilo de Tomcat, el Hilo-Despachador y los workers trabajan a la vez sin esperarse. Con `synchronized`, cuantas más peticiones llegaran, más hilos se acumularían bloqueados esperando al mismo cerrojo, la CPU perdería tiempo cambiando de un hilo a otro sin avanzar trabajo y el rendimiento acabaría siendo el de un solo hilo.


<details><summary>💡 Pistas (ábrelas solo si te atascas)</summary>

- ¿Qué pasaría si `solicitarInforme()`, `consultarEstado()` y `procesarInforme()` fueran `synchronized` sobre el mismo objeto (`this`, que es un singleton de Spring)?
- Un `GET /{id}` solo lee: ¿debería esperar a que otro hilo termine un `put`?
- ¿Dónde está entonces la sincronización? Piensa en las clases de los atributos.

</details>

---

## 2 · Mecanismo CAS y `ConcurrentHashMap`

**Pregunta:** ¿Cómo garantizan la seguridad entre hilos los mapas `estadoInformes` y `suscriptores`?

**Debes justificar:** el algoritmo Compare-And-Swap a nivel de CPU · operaciones atómicas sin bloqueo · bloqueo por nodo individual.

✍️ Tu respuesta: El mecanismo CAS (Compare-And-Swap) es una operación atómica que compara el valor actual de una posición de memoria con un valor esperado y, si coincide, lo reemplaza por el nuevo sin usar locks. A nivel de CPU es una sola instrucción del procesador (en x86, `LOCK CMPXCHG`), así que ningún otro hilo puede meterse a mitad. Si el valor no coincide porque otro hilo lo ha cambiado antes, la operación falla y el hilo vuelve a intentarlo con el valor actualizado, sin dormirse.

`ConcurrentHashMap` lo usa así: cuando se hace un `put` en un cubo (bin) vacío, por ejemplo `estadoInformes.put(id, "EN_COLA ...")` en `solicitarInforme()` con un id nuevo, lo inserta con CAS sin bloquear nada. Si el cubo ya tiene nodos (colisión, o cuando el worker actualiza el mismo id a `PROCESANDO` o `LISTO`), bloquea solo ese cubo, no el mapa entero, así que dos hilos que escriben en claves distintas casi nunca se esperan. Las lecturas, como `estadoInformes.get(id)` en `suscribirNotificacion()` o `getOrDefault` en `consultarEstado()`, no usan CAS ni bloquean: leen campos `volatile`, que garantizan que se ve el último valor escrito por otro hilo. Así el worker puede escribir `LISTO` mientras un hilo de Tomcat consulta el estado, sin esperarse.

Además, en `notificarCliente()` se usa `suscriptores.remove(id)`, que es atómico: saca el emitter y lo devuelve en un solo paso, así que si dos hilos lo intentan a la vez solo uno lo recibe y al otro le llega `null`. Si se hiciera `get()` y luego `remove()` por separado, los dos hilos podrían leer el mismo emitter antes de que se borre y enviar el evento dos veces.



<details><summary>💡 Pistas</summary>

- CAS recibe tres valores: posición de memoria, valor esperado y valor nuevo. ¿Qué hace si el valor actual no es el esperado?
- En `ConcurrentHashMap`, ¿qué cambia entre insertar en un *bin* (cubo) vacío y en uno que ya tiene nodos?
- ¿Las lecturas (`get`) bloquean? ¿Qué palabra clave de Java hace visibles los cambios entre hilos?
- ¿Qué operación de `suscriptores` en `notificarCliente()` es importante que sea atómica, y por qué no basta con `get` + `remove`?

</details>

---

## 3 · Gestión interna de `BlockingQueue`

**Pregunta:** ¿Qué ocurre exactamente cuando la cola `ArrayBlockingQueue(5)` está vacía o llena?

**Debes justificar:** uso interno de `ReentrantLock` y de los objetos `Condition` (`notEmpty` / `notFull`) · suspensión de hilos sin consumo de CPU (`put()` y `take()`).

✍️ Tu respuesta: `ArrayBlockingQueue` tiene dentro un `ReentrantLock` y dos objetos `Condition`: `notEmpty` (no vacía) y `notFull` (no llena). Cada `put()` y cada `take()` cogen primero ese lock, así que solo un hilo toca el array interno a la vez.

Si la cola está vacía, el Hilo-Despachador, que es el que hace `colaPeticiones.take()` en `iniciarDespachador()`, llama a `notEmpty.await()`: suelta el lock y se queda en estado WAITING hasta que alguien meta algo. Cuando un hilo de Tomcat hace `put()` en `solicitarInforme()`, después de insertar avisa con `notEmpty.signal()`, y el despachador se despierta, vuelve a coger el lock y saca el elemento.

Si la cola está llena (5/5), es al revés: el hilo de Tomcat que hace `put()` llama a `notFull.await()` y se queda en WAITING esperando a que haya al menos un hueco. Mientras tanto el cliente HTTP no recibe respuesta, porque el 202 se envía después del `put()`. Cuando el despachador hace `take()`, avisa con `notFull.signal()`, y el hilo de Tomcat se despierta y mete su petición.

Ambos hilos quedan en espera sin consumir CPU, porque el sistema operativo deja de darles turno hasta que les llega el aviso. Un bucle tipo `while (cola.isEmpty()) {}`, en cambio, estaría comprobando sin parar y gastando un núcleo entero.



<details><summary>💡 Pistas</summary>

- ¿Qué hilo hace `put()` y cuál hace `take()` en tu código?
- Cola vacía: ¿en qué `Condition` espera el Hilo-Despachador, y quién le despierta?
- Cola llena: ¿qué hilo se queda esperando y qué ve el cliente HTTP mientras tanto?
- ¿En qué estado de hilo (`Thread.State`) queda el hilo suspendido? ¿Por qué eso no consume CPU, a diferencia de un bucle `while (cola.isEmpty())`?

</details>

---

## 4 · Pool de hilos y saturación

**Pregunta:** ¿Cuántas peticiones simultáneas admite el sistema antes de saturarse y qué hace `CallerRunsPolicy`?

**Debes justificar:** cálculo de la capacidad total (cola de entrada + cola interna del pool + workers activos) · efecto de contrapresión al ejecutar la tarea en el Hilo-Despachador.

✍️ Tu respuesta: Admite 10 informes dentro del sistema a la vez (2 + 2 + 1 + 5): 2 ejecutándose en los workers, 2 esperando en la cola interna del pool (`LinkedBlockingQueue(2)`), 1 ejecutándose en el Hilo-Despachador por `CallerRunsPolicy` y 5 en la cola de entrada `colaPeticiones`. El 11.º no se rechaza: su hilo de Tomcat se queda esperando en `put()`.

Esto sale de cómo decide `ThreadPoolExecutor` qué hacer con cada `submit()`. Primero mira si hay menos hilos que el core (2) y, si es así, crea uno. Si ya hay 2, mete la tarea en la cola interna. Si la cola interna está llena, intentaría crear hilos hasta el máximo, pero como el máximo también es 2 no puede, así que aplica la política de rechazo. Con `CallerRunsPolicy` la tarea no se pierde ni da error: la ejecuta el hilo que ha llamado a `submit()`, que en este caso es el Hilo-Despachador, no Tomcat.

Mientras el despachador está haciendo ese informe (sus 15 s), deja de hacer `take()`, así que nadie saca nada de `colaPeticiones` y se va llenando hasta 5/5. Cuando está llena, el siguiente `put()` en `solicitarInforme()` deja el hilo de Tomcat esperando y el cliente no recibe el 202. Esa es la contrapresión: la saturación del pool se propaga hacia atrás, del despachador a la cola y de la cola al cliente, y frena al que produce en vez de perder peticiones.

Por eso, en el monitor, para ver la cola de entrada llena hacen falta 10 peticiones y no 8: con 8 solo quedarían 3 en `colaPeticiones` (3/5). Además, el monitor no cuenta al despachador como worker activo, porque `getActiveCount()` solo cuenta los hilos del pool.



<details><summary>💡 Pistas</summary>

- Mira los parámetros del constructor de `workers` y la capacidad de `colaPeticiones`.
- Orden de decisión de `ThreadPoolExecutor`: core → cola → max → rechazo.
- Cuando el pool rechaza, ¿qué hilo ejecuta la tarea? ¿Qué deja de hacer ese hilo mientras tanto, y qué le pasa entonces a `colaPeticiones`?
- Contrasta tu cálculo con la evidencia A4: ¿por qué hicieron falta 10 peticiones y no 8 para ver `(5/5)`?

</details>

---

## 5 · Notificaciones SSE frente a polling

**Pregunta:** ¿Qué ventaja aporta `SseEmitter` frente a consultar periódicamente `GET /api/informes/{id}`?

**Debes justificar:** conexión HTTP persistente unidireccional (`text/event-stream`) · ahorro de cabeceras y conexiones · gestión de `onCompletion` / `onTimeout`.

✍️ Tu respuesta: La notificación SSE permite que cliente y servidor mantengan una conexión HTTP persistente y unidireccional. El cliente hace una sola petición a `/api/informes/{id}/notificaciones`, la respuesta se queda abierta con el tipo `text/event-stream` (el `produces` del controller), y es el servidor el que envía el dato cuando lo tiene. Así el cliente no tiene que estar haciendo peticiones cada cierto tiempo.

Por ejemplo, si hiciera polling a `GET /api/informes/{id}` cada segundo durante los 15 s que tarda `procesarInforme()`, serían unas 15 peticiones, cada una con sus cabeceras, su `Authorization` de HTTP Basic, su comprobación de usuario y contraseña y su respuesta, y casi todas solo para recibir `PROCESANDO`. Con SSE es una petición y un evento, `informe-listo`, que llega justo cuando el informe termina, sin el retraso de esperar a la siguiente consulta.

Además, en el servidor la conexión abierta no ocupa un hilo de Tomcat: cuando el controller devuelve el `SseEmitter`, el hilo de Tomcat queda libre (Servlet asíncrono) y el emitter se queda guardado en el mapa `suscriptores` hasta que el worker lo usa en `notificarCliente()`. En `suscribirNotificacion()` se registran `onCompletion` y `onTimeout`, que borran el emitter de `suscriptores` cuando la conexión se cierra o pasan los 60 s del timeout (`new SseEmitter(60_000L)`). Así se evita que se acumulen en el mapa emitters de clientes que ya no escuchan.



<details><summary>💡 Pistas</summary>

- Con polling cada segundo durante los 15 s de `procesarInforme()`: ¿cuántas peticiones, handshakes TLS y autenticaciones HTTP Basic hay? ¿Y con SSE?
- ¿Ocupa un hilo de Tomcat la conexión SSE mientras espera? (Servlet asíncrono)
- ¿Qué pasaría con el mapa `suscriptores` si no existieran los callbacks `onCompletion` / `onTimeout`? ¿Qué timeout tiene el emisor?
- ¿Por qué SSE y no WebSocket en este caso?

</details>

---

## 6 · Condición de carrera en SSE

**Pregunta:** ¿Por qué en `suscribirNotificacion()` se comprueba si el estado ya empieza por `"LISTO"`?

**Debes justificar:** cómo se resuelve la carrera cuando un worker termina el informe antes de que el cliente abra la suscripción (la Terminal 2).

✍️ Tu respuesta: Para no perder la notificación si el informe termina antes de que el cliente se suscriba. Lo normal es que el cliente se suscriba enseguida y el worker tarde 15 s, pero no está garantizado: por ejemplo, si se tarda en abrir la Terminal 2.

Sin la comprobación, el orden sería este:
1. El worker termina en `procesarInforme()` y guarda `LISTO` en `estadoInformes`.
2. Llama a `notificarCliente()`, que hace `suscriptores.remove(id)`, pero todavía no hay ningún emitter, así que devuelve `null` y no se envía nada.
3. Después el cliente se suscribe y `suscribirNotificacion()` guarda su emitter en `suscriptores`.
4. Como el worker ya pasó, nadie le vuelve a avisar, y el cliente se queda esperando hasta el timeout de 60 s.

Con la comprobación, el cliente se suscribe igual, pero justo después de guardar el emitter se mira `estadoInformes.get(id)`. Si ya empieza por `LISTO`, se llama a `notificarCliente()` en ese mismo momento y el cliente recibe el evento al instante.

El orden de las líneas importa. La suscripción primero guarda el emitter y después mira el estado; el worker hace lo contrario, primero guarda `LISTO` y después busca el emitter. Así, se crucen como se crucen los dos hilos, al menos uno ve lo que hizo el otro: o el worker encuentra el emitter, o la suscripción ve `LISTO`. Y si los dos llegan a la vez a `notificarCliente()`, el evento no se envía dos veces, porque `suscriptores.remove(id)` es atómico: solo uno de los dos se queda con el emitter y al otro le devuelve `null`.



<details><summary>💡 Pistas</summary>

- Dibuja dos líneas de tiempo: el hilo worker (`procesarInforme()` → `notificarCliente()`) y el hilo Tomcat de la suscripción (`suscribirNotificacion()`).
- Si el worker llama a `notificarCliente()` cuando aún no hay emisor en `suscriptores`, ¿a quién notifica? ¿Qué le pasaría al cliente que se suscribe después?
- ¿Sigue habiendo una ventana de carrera por el orden *put en suscriptores → comprobar LISTO*? ¿Qué ocurre si el worker termina justo entre esas dos líneas? (pregunta de nota alta)

</details>

---

## Autoevaluación antes de pedir corrección

- [x] Cada respuesta cita al menos un atributo o método real de `InformeService`.
- [x] La 4 tiene un número concreto y cómo se obtiene.
- [x] La 6 describe el orden de los eventos, no solo "por si acaso".
- [x] No he copiado definiciones genéricas de internet.
