# Diagrama de secuencia: informe asíncrono con SSE

```mermaid
sequenceDiagram
    participant C as Cliente
    participant T as Hilo Tomcat
    participant E as estadoInformes (CHM)
    participant S as suscriptores (CHM)
    participant Q as colaPeticiones (ABQ 5)
    participant D as Hilo-Despachador
    participant W as Workers (pool 2)

    Note over D: take() espera mientras la cola está vacía
    C->>T: POST /api/informes?tipoCliente=PERSONA
    Note over T: pedirInforme() → solicitarInforme()<br/>genera id
    T->>E: put(id, "EN_COLA")
    T->>Q: put(SolicitudInforme) (espera si está llena)
    T-->>C: 202 Accepted + id
    C->>T: GET /{id}/notificaciones (SSE)
    T->>S: put(id, SseEmitter)
    Note over T: devuelve el emitter: el hilo Tomcat queda libre
    Note over C: conexión abierta esperando (máx. 60 s)
    Q->>D: take()
    D->>W: submit(procesarInforme)
    W->>E: put(id, "PROCESANDO en hilo: ...")
    Note over W: sleep 15 s<br/>findAllConCliente · filtra · suma
    W->>E: put(id, "LISTO [...]")
    W->>S: remove(id) → emitter
    W-->>C: send() evento informe-listo + complete()
```
