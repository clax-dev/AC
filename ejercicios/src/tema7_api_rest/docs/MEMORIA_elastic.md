# Memoria: base de datos documental con Elasticsearch y Kibana (clientesAPI)

Entrega: `DAM2_bbdd_doc_elastic_nombre_apellido.pdf`
Rama: `feature/tema8-elasticsearch`
Infraestructura: `practica-elastic/docker-compose.yml` (Elasticsearch 9.5.7 en :9200, Kibana 9.5.7 en :5601)

---

## 1. Por qué conviven una base relacional y un índice documental

Vamos a implementar Elasticsearch y Kibana en nuestra API. Elasticsearch es una base de datos la cual contiene una copia de nuestra base de datos, la diferencia recae en que los datos están desnormalizados, con la finalidad de que la búsqueda sea lo más eficiente posible.

**Qué se copia es una decisión de diseño.** Técnicamente se podría tener en Elasticsearch una copia de toda la base de datos, pero en esta práctica solo se copian los **pedidos** (con los datos del cliente metidos dentro), porque son lo único que se busca y filtra. Clientes, usuarios, roles y permisos se quedan solo en PostgreSQL. El criterio es indexar solo lo que se va a buscar, porque cada dato copiado tiene un coste:
- más código de sincronización que escribir y mantener;
- más datos que se pueden desincronizar (ver sección 3);
- más espacio y más trabajo de indexación en Elasticsearch.

- **PostgreSQL es la fuente de verdad.** Ahí se crean y modifican los clientes y pedidos, con tablas normalizadas, claves ajenas y transacciones. Las tablas **no se modifican** en esta práctica.
- **Elasticsearch es una copia preparada para buscar.** Guarda cada pedido como un documento JSON plano en el índice `pedidos`.
- El reparto de consultas:
  - crear, modificar o leer por id → PostgreSQL (igual que antes)
  - buscar y filtrar pedidos (por cliente, tipo, importe o texto) → Elasticsearch
- **Kibana no forma parte de la aplicación.** Es una herramienta para mí: sirve para ver el índice, probar consultas en Dev Tools y filtrar en Discover. La API nunca habla con Kibana.
- **Por qué no todo en PostgreSQL:** para buscar una palabra dentro del nombre hacen falta JOINs entre 4 tablas y un `LIKE '%texto%'`, que no aprovecha índices. Elasticsearch trocea el texto en palabras, busca sin distinguir mayúsculas y ordena por relevancia.
- **Por qué no todo en Elasticsearch:** no tiene claves ajenas ni transacciones. Los datos de verdad tienen que estar en la base relacional.

### Flujo del dato en el sistema

**Escritura (sincronización PostgreSQL → Elasticsearch):**

```
                 POST pedido / volcado inicial
                            │
                            ▼
                   PedidoService
                     │         │
        1. save()    │         │  3. save(documento)
                     ▼         │
   PostgreSQL ◀── PedidoRepository (sql)          DocumentalPedidoRepository (elastic) ──▶ Elasticsearch
   (pedido,                    │                              ▲                            índice "pedidos"
    cliente,                   │ 2. toDocumento(pedido)       │
    persona,                   ▼                              │
    empresa)        PedidoDocumentalMapper ───────────────────┘
                     │  lee el cliente del pedido y, según su tipo,
                     │  busca en PersonaRepository o EmpresaRepository (sql)
                     └─ devuelve un PedidoDocumental plano
```

1. El pedido se guarda primero en PostgreSQL (fuente de verdad).
2. El mapper lo convierte en documento, buscando el nombre y el sector en `persona` o `empresa` según `cliente.tipo`.
3. El documento se guarda en el índice `pedidos` con el mismo id que en PostgreSQL.

**Lectura (búsquedas):**

```
Cliente HTTP ──GET /api/pedidos/buscar?...──▶ PedidoController ──▶ PedidoService ──▶ DocumentalPedidoRepository ──▶ Elasticsearch
                                                                                                                  ▲
                                                      Kibana (Dev Tools / Discover), solo para mí ──────────────────┘
```

Las búsquedas no tocan PostgreSQL: se resuelven con el índice invertido de Elasticsearch. Kibana lee el mismo índice, pero no forma parte del flujo de la API.

## 2. Desnormalización de `PedidoDocumental`

En PostgreSQL los datos de un pedido están repartidos en 4 tablas. Elasticsearch no hace JOINs, así que el documento lleva copiados dentro los datos necesarios para buscar.

Ejemplo de documento:

```json
{ "pedidoId": 7, "fecha": "2026-11-03", "total": 120.50,
  "clienteId": 3, "tipoCliente": "EMPRESA",
  "nombreCliente": "Talleres Pérez SL", "sector": "automoción" }
```

| Campo | Origen en PostgreSQL |
|---|---|
| `pedidoId` | `pedido.id` |
| `fecha` | `pedido.fecha` |
| `total` | `pedido.total` |
| `clienteId` | `pedido.cliente_id` (sin JOIN) o `cliente.id` |
| `tipoCliente` | `cliente.tipo` |
| `nombreCliente` | **depende del tipo**: EMPRESA → `empresa.razon_social` · PERSONA → `persona.nombre` + `apellidos` |
| `sector` | `empresa.sector` (solo empresas) |

**Lo que corregí al diseñarlo:**
- Primero puse `fecha` = `cliente.fecha_alta`. Es un error: el documento representa un pedido, así que su fecha es `pedido.fecha`. Kibana usa ese campo como eje temporal; con la fecha de alta, todos los pedidos de un cliente caerían en el mismo día.
- Primero puse `nombreCliente` = `persona.nombre`. Solo es cierto para personas. En relacional hay dos sitios para el nombre y en el documento hay un único campo, así que el código (mapper) tiene que elegir el origen mirando `tipo`. Esa es la lógica que introduce la desnormalización.

**Campos que no siempre existen:** `sector` solo existe en la tabla `empresa` (ni `cliente` ni `persona` tienen esa columna). En el pedido de una persona, el documento va **sin** el campo `sector`. En un índice documental, dos documentos pueden tener campos distintos; en una tabla relacional todas las filas tienen las mismas columnas (aunque sea con NULL).

_Lo que corregí:_ primero dije que el sector de una persona saldría de `cliente.sector`, pero esa columna no existe.

## 3. Riesgo de desincronización y estrategia elegida

**Problema:** Elasticsearch guarda una copia. Si en PostgreSQL cambia la razón social de la empresa 3 y no se hace nada más, al buscar el nombre nuevo en Elasticsearch **no aparecen sus pedidos**, porque el índice sigue teniendo la copia vieja. Esto es una **desincronización**: durante un tiempo los dos almacenes dicen cosas distintas, y la verdad es la de PostgreSQL.

Estrategias posibles:

| Estrategia | Cómo | Trade-off |
|---|---|---|
| Resincronización completa | Volver a volcar todos los pedidos | Simple, pero hay datos viejos hasta que se lanza |
| **Sincronizar al escribir** (elegida) | El servicio que guarda en PostgreSQL también indexa en Elasticsearch | Inmediato, pero si Elasticsearch falla después de guardar en BD, queda desincronizado |
| Eventos | Un cambio publica un evento y otro componente reindexa | El más robusto, pero añade piezas |

**Estrategia aplicada:**
1. **Volcado inicial** de los pedidos que ya existen en PostgreSQL al índice `pedidos`.
2. **Sincronizar al escribir:** cada pedido nuevo se indexa en el momento de crearlo.

**Riesgo aceptado (lo que no cubre):** modificar los datos de un cliente (nombre, razón social, sector) **no reindexa** sus pedidos. Sus documentos seguirán con los datos antiguos hasta que se repita el volcado.

## 4. Tipos de campo

- **`text`**: se trocea en palabras y se normaliza. "Talleres Pérez SL" se guarda como `talleres` · `pérez` · `sl`, y buscar "pérez" lo encuentra. No sirve para agrupar ni ordenar.
- **`keyword`**: se guarda entero y exacto. Sirve para filtrar, agrupar y ordenar.

**Regla para elegir el tipo:** depende de qué operación haré con el dato, no de si "parece" un número o un texto.

| Qué hago con el dato | Tipo en Elasticsearch |
|---|---|
| Buscar palabras sueltas dentro | `text` |
| Comparar exacto, filtrar, agrupar | `keyword` |
| Rangos y cálculos con números | numérico (`integer`, `long`, `double`, `scaled_float`) |
| Rangos de tiempo y eje temporal de Kibana | `date` |

| Campo | Tipo | Por qué |
|---|---|---|
| `pedidoId` | `keyword` | Identificador: solo se compara exacto, no se hacen cuentas con él |
| `fecha` | `date` | Permite rangos de fechas y agrupar por semana/mes; Kibana solo acepta campos `date` como campo de tiempo de la Data View. En el JSON viaja como texto `"2026-11-03"`, pero el mapeo la interpreta como fecha |
| `total` | `scaled_float` (factor 100) o `double` | Dinero con decimales (`BigDecimal` en la entidad); se filtra por rango (`> 100`) |
| `clienteId` | `keyword` | Identificador: "pedidos del cliente 3" es una comparación exacta |
| `tipoCliente` | `keyword` | Valor exacto de un conjunto cerrado (PERSONA / EMPRESA): se filtra, no se busca por palabras |
| `nombreCliente` | `text` + subcampo `keyword` | `text` para encontrarlo buscando una sola palabra del nombre; `keyword` para ordenar |
| `sector` | `text` + subcampo `sector.keyword` (multi-field) | `text` para buscarlo por palabras (lo pide el enunciado) y `keyword` para filtrar y agrupar en Kibana ("pedidos por sector") |

**Lo que corregí:**
- `sector`: primero lo puse solo `text`; así no se podría agrupar en Kibana.
- `total`: primero dije `long`. Es entero y perdería los céntimos. Como string tampoco vale: se compara carácter a carácter, y `"9"` saldría mayor que `"100"`.
- `pedidoId` / `clienteId`: primero dije `long` "porque el rango es mayor que int". Confundía los tipos de Java con los de Elasticsearch. La pregunta buena es qué operación haré con el dato: con un ID solo comparo exacto, así que `keyword`.
- Mi regla inicial ("lo que se busca tal cual es keyword, lo demás text") solo vale para campos de texto; números y fechas tienen sus propios tipos.

## 5. Separación JPA / Elasticsearch en Spring Boot

**Decisión:** separar cada capa en dos subcapas, una por almacén: `sql` (JPA/PostgreSQL) y `elastic` (Elasticsearch). El cambio se hizo en `entity`, `repositories` y `mapper`.

**Regla del proyecto: siempre se establecen las subcapas `sql` y `elastic`.** Toda capa que tenga piezas de los dos almacenes se divide así. Lo que es común a los dos (como los enums del dominio) se queda en la raíz de la capa.

**Criterio para decidir la subcapa de una clase: su responsabilidad principal**, no cualquier cosa que toque. Si necesita el otro almacén, lo usa **a través de su servicio, no de su repositorio**. La excepción es leer de la fuente de verdad (PostgreSQL) para sincronizar.

| Servicio | Responsabilidad principal | Qué toca del otro almacén | Subcapa |
|---|---|---|---|
| `ClienteService` | Lógica de negocio de clientes y pedidos sobre PostgreSQL | Solo avisa a `PedidoService.indexar()`; no ve documentos ni índices | `sql` |
| `PedidoService` | Mantener y consultar el índice de Elasticsearch | Lee de `PedidoRepository` (sql) porque necesita la fuente de verdad para copiar | `elastic` |
| `AdminService`, `InformeService` | Solo PostgreSQL | Nada | `sql` |

- Un servicio iría **directamente en `service/`** solo si fuera un coordinador cuyo único trabajo es orquestar los dos almacenes a partes iguales, sin lógica propia de ninguno.
- **Sería un error** que `ClienteService` usara directamente `DocumentalPedidoRepository` o `PedidoDocumentalMapper`: conocería cómo se construye y se guarda un documento. Llamando a `pedidoService.indexar()`, esa lógica queda encapsulada en la subcapa elastic; si cambia el índice, `ClienteService` no se toca.

_Primero planteé un único paquete `elastic` en la raíz. Lo cambié por subcapas dentro de cada capa porque así se mantiene la organización por capas del proyecto (entity, repositories, service, controller) y dentro de cada una se ve qué es de cada almacén._

```
com.example.cliente
├── entity/
│   ├── TipoCliente, TipoPermiso, TipoRol   ← enums compartidos (fuera de las subcapas)
│   ├── sql/       ← Cliente, Pedido, Persona, Empresa, PermisoCliente, Rol, Usuario (@Entity)
│   └── elastic/   ← PedidoDocumental (@Document)
├── repositories/
│   ├── sql/       ← ClienteRepository, PedidoRepository, ... (JpaRepository)
│   └── elastic/   ← DocumentalPedidoRepository (ElasticsearchRepository)
├── mapper/
│   ├── sql/       ← ClienteMapper, PedidoMapper (entidad ↔ DTO de la API)
│   └── elastic/   ← PedidoDocumentalMapper (entidad JPA → documento)
├── service/
│   ├── sql/       ← ClienteService, AdminService, InformeService
│   └── elastic/   ← PedidoService (indexar, volcado, búsquedas)
└── controller/
    ├── PruebaController   ← en la raíz: no usa ningún almacén (/hola)
    ├── sql/       ← AdminController, ClienteController, InformeController
    └── elastic/   ← PedidoController (/api/pedidos: volcado y búsquedas)
```

**Cambios hechos:**
- **`entity`:** las 7 entidades JPA se movieron a `entity/sql` (su `package` pasa a `com.example.cliente.entity.sql`). Se creó `entity/elastic/PedidoDocumental`.
- **`repositories`:** los 6 repositorios JPA se movieron a `repositories/sql` (`package com.example.cliente.repositories.sql`). Se creó `repositories/elastic/DocumentalPedidoRepository`.
- Los `import` de los servicios (`ClienteService`, `AdminService`, `InformeService`, `MigracionService`, `UsuarioDetailsService`) se actualizaron con el refactor de IntelliJ al mover.
- **`mapper`:** `ClienteMapper` y `PedidoMapper` se movieron a `mapper/sql`. Se creó `mapper/elastic/PedidoDocumentalMapper`.
- **`service`:** `ClienteService`, `AdminService` e `InformeService` se movieron a `service/sql`. Se creó `service/elastic/PedidoService`.
- **`controller`:** `AdminController`, `ClienteController` e `InformeController` se movieron a `controller/sql`. Se creó `controller/elastic/PedidoController`. `PruebaController` se queda en la raíz porque no pertenece a ningún almacén (misma regla que los enums).
- **Los enums se quedan fuera de las subcapas:** `TipoCliente` es un concepto del dominio, no de un almacén; lo usan tanto `Cliente` (JPA) como `PedidoDocumental` (Elastic).
- `PedidoRepository` (JPA) **no se modifica**: separar no es tocar lo de JPA, es añadir lo de Elastic al lado.

**Por qué:**
- **Para no mezclar responsabilidades:** `Pedido` (JPA) representa una fila de una tabla normalizada; `PedidoDocumental` representa un documento desnormalizado del índice `pedidos`. Van contra almacenes distintos y cambian por motivos distintos.
- **Escalabilidad:** si mañana se indexan más entidades (por ejemplo, clientes), sus documentos y repositorios van a las subcapas `elastic` sin tocar la parte JPA.
- **Para evitar la colisión de beans (motivo técnico):** con dos módulos de Spring Data en el proyecto, al arrancar cada uno busca interfaces de repositorio para crearles un bean. Si buscan en los mismos paquetes, los dos pueden intentar quedarse con el mismo repositorio. Con paquetes separados, a cada módulo se le indica dónde buscar, y así cada repositorio pertenece a un único módulo:

```java
@EnableJpaRepositories(basePackages = "com.example.cliente.repositories.sql")
@EnableElasticsearchRepositories(basePackages = "com.example.cliente.repositories.elastic")
```

**Evidencia del problema (arranque sin las anotaciones):** el log muestra que cada módulo encuentra los repositorios del otro y no sabe de quién son:

```
Multiple Spring Data modules found, entering strict repository configuration mode
Spring Data Elasticsearch - Could not safely identify store assignment for ... sql.PedidoRepository
Spring Data JPA - Could not safely identify store assignment for ... elastic.DocumentalPedidoRepository
```

Spring lo resuelve en "modo estricto" mirando de qué interfaz hereda cada repositorio, pero lo avisa. Con `basePackages` cada módulo solo mira su carpeta y esos avisos desaparecen.

### Decisiones en `PedidoDocumental`

| Pieza | Equivale en JPA a | Qué decide |
|---|---|---|
| `@Document(indexName = "pedidos")` | `@Entity` + `@Table` | La clase se guarda en el índice `pedidos`; si no existe, Spring lo crea al arrancar con el mapeo de los `@Field` |
| `@Id String id` | `@Id Integer id` | El `_id` del documento. No se autogenera: es el mismo id del pedido en PostgreSQL |
| `@Field(...)` / `@MultiField` | `@Column` | El tipo de cada campo en Elasticsearch (sección 4) |

- **Por qué el id del documento es el mismo que el del pedido:**
  1. **No duplicar:** indexar dos veces el pedido 7 sobrescribe el documento `"7"` en lugar de crear otro. Así el volcado inicial se puede repetir sin pedidos repetidos.
  2. **Trazabilidad:** desde un resultado de búsqueda se sabe qué fila de PostgreSQL es.
- **Por qué el id es `String` y no `Integer`:** en Elasticsearch el `_id` de un documento siempre es texto. Por eso el repositorio es `ElasticsearchRepository<PedidoDocumental, String>`, mientras que el JPA es `JpaRepository<Pedido, Integer>`.
- **Por qué `total` es `Double` y no `BigDecimal` (como en `Pedido`):** Spring Data Elasticsearch no convierte bien `BigDecimal`. La precisión del dinero la garantiza el tipo `scaled_float` (factor 100) en Elasticsearch. La conversión `BigDecimal → Double` la hace el mapper.
- **Sin rastro de `Cliente`, `Persona` ni `Empresa`:** el documento solo tiene tipos simples. Es la desnormalización vista en código.

_Lo que corregí:_
- Primero escribí que el id era el mismo "para saber los pedidos de lo que llamamos"; el motivo principal es no duplicar al reindexar (y la trazabilidad).
- Primero escribí "BigDecimal para mayor eficiencia"; en el documento se usa `Double`, y es por compatibilidad con Spring Data Elasticsearch, no por eficiencia.

### `PedidoDocumentalMapper`: de entidad JPA a documento

**Por qué un mapper nuevo y no ampliar `PedidoMapper`:** `PedidoMapper` convierte `Pedido ↔ PedidoDTO` (lo que devuelve la API en JSON); `PedidoDocumentalMapper` convierte `Pedido → PedidoDocumental` (lo que se guarda en Elasticsearch). Son responsabilidades distintas que cambian por motivos distintos (SRP): si cambia la respuesta de la API se toca uno, si cambia el índice se toca el otro.

**Flujo del dato:**

```
Pedido (JPA) ──getCliente()──▶ Cliente ── tipo ──┬─ EMPRESA → empresaRepository → razon_social, sector
                                                 └─ PERSONA → personaRepository → nombre + apellidos
                         ▼
          PedidoDocumental (plano, 7 campos simples)
```

- Es la desnormalización de la sección 2 hecha código: aquí se decide de dónde sale `nombreCliente` según `tipo`.
- `sector` se queda `null` para las personas; Elasticsearch no guarda campos `null`, así que su documento sale sin `sector`.
- Conversiones: `id` → `String` (mismo id que en PostgreSQL) y `total` `BigDecimal` → `Double`.

**Cambios necesarios para poder escribirlo:**
- `EmpresaRepository` y `PersonaRepository`: `Optional<...> findByClienteId(Long clienteId)`. Spring Data genera la consulta a partir del nombre (`WHERE cliente_id = ?`). Devuelve `Optional` porque la fila puede no existir.
- `Empresa`: no tenía getters; se añadieron `getRazonSocial()` y `getSector()`.

**Trade-off:** este mapper consulta la base de datos (tiene repositorios inyectados), cosa que `PedidoMapper` no hace. La alternativa es que el servicio busque la persona/empresa y se la pase al mapper: el mapper quedaría sin dependencias, pero el servicio tendría que conocer los detalles de la desnormalización. Se elige concentrar esa lógica en el mapper.

**Riesgo:** `Pedido.cliente` es `LAZY`. Si el mapper se usa fuera de una transacción, `pedido.getCliente()` lanza `LazyInitializationException`. El servicio que lo use debe cargar el cliente antes (`findAllConCliente()` con `JOIN FETCH`) o trabajar dentro de una transacción.

### `PedidoService` (service/elastic): sincronización

**Punto único de escritura:** antes de esta práctica no existía `PedidoService`; los pedidos se crean en `ClienteService.crearPedido()`, al que llegan las dos rutas de alta (`POST /api/clientes/{id}/pedidos` y `POST /api/clientes/con-pedido`). Indexando ahí se cubren todas las altas.

| Método | Qué hace | Quién lo llama |
|---|---|---|
| `indexar(Pedido)` | mapper → `documentalPedidoRepository.save()` | `ClienteService.crearPedido()`, justo después de guardar en PostgreSQL |
| `sincronizarTodos()` | `pedidoRepository.findAllConCliente()` → mapper → `saveAll()`; devuelve `count()` | Endpoint de volcado inicial (`PedidoController`) |
| `buscarPorCliente`, `filtrarPorTipoYTotal`, `buscarPorTexto` | delegan en las búsquedas del repositorio | `PedidoController` |

**Cambio en `ClienteService.crearPedido()`:** se inyecta `PedidoService` y, después de `pedidoRepository.save(...)`, se llama a `pedidoService.indexar(pedido)`. `ClienteService` sigue siendo el dueño de la escritura en PostgreSQL y solo avisa al servicio elastic.

```
ClienteService.crearPedido()
   1. pedidoRepository.save(pedido)    → PostgreSQL
   2. pedidoService.indexar(pedido)    → Elasticsearch
```

**Decisión: qué pasa si Elasticsearch falla al indexar (opción B).**

| Opción | Qué pasa | Gana | Pierde |
|---|---|---|---|
| A. Dejar que la excepción suba | `ClienteService` es `@Transactional`: rollback, el pedido no se guarda en PostgreSQL | Nunca hay desincronización | Si Elasticsearch cae, no se pueden crear pedidos: un buscador secundario tumba la escritura principal |
| **B. Capturar y registrar en el log** (elegida) | El pedido se guarda en PostgreSQL; el error queda en el log | La aplicación sigue funcionando aunque Elasticsearch caiga | Ese pedido queda desincronizado hasta el siguiente volcado |

Se elige B porque PostgreSQL es la fuente de verdad y Elasticsearch una copia: la copia no debe impedir escribir en la fuente. El desfase se repara con `sincronizarTodos()`, que sobrescribe por id sin duplicar.

**Detalles del volcado (`sincronizarTodos()`):**
- `findAllConCliente()` trae los pedidos con el cliente cargado (`JOIN FETCH`): el mapper puede leer `getCliente().getTipo()` sin `LazyInitializationException`.
- `@Transactional(readOnly = true)`: mantiene abierta la sesión de Hibernate durante el volcado; `readOnly` indica que no se escribe en PostgreSQL.
- Se puede ejecutar varias veces: mismo id → sobrescribe, no duplica.

**Limitación conocida (N+1):** el mapper consulta `persona` o `empresa` una vez por pedido. Con 100 pedidos son 101 consultas. Aceptable en la práctica; con miles de pedidos convendría traerlo todo en una sola consulta.

### Búsquedas y `PedidoController` (controller/elastic)

**Por qué un controlador nuevo y no ampliar `ClienteController`:**
- Lo pide el enunciado (`PedidoController`).
- Por la regla de subcapas: `ClienteController` habla con `ClienteService` (PostgreSQL); las búsquedas hablan con `PedidoService` (Elasticsearch). Juntarlos haría depender un controlador de los dos almacenes.
- Es otro recurso REST: `ClienteController` atiende `/api/clientes/...`; las búsquedas son `/api/pedidos/...`. Las altas de pedidos siguen en `ClienteController` y desde ahí se indexan; `PedidoController` es solo de lectura (más el volcado).

**Búsquedas en `DocumentalPedidoRepository`:** cada una usa el tipo de campo elegido en la sección 4.

| Método | Tipo de consulta | Campo y tipo |
|---|---|---|
| `findByClienteId(String)` | Consulta derivada (Spring Data construye la consulta a partir del nombre) | `clienteId` (`keyword`): comparación exacta |
| `findByTipoClienteAndTotalGreaterThanEqual(TipoCliente, Double)` | Consulta derivada | `tipoCliente` (`keyword`) exacto + `total` (numérico) por rango |
| `buscarPorTexto(String)` | `@Query` con `multi_match` | `nombreCliente` y `sector` (`text`): busca palabras en los dos campos |

- Las consultas derivadas funcionan como en JPA, pero en lugar de SQL generan una consulta JSON para Elasticsearch.
- `buscarPorTexto` necesita `@Query` porque "buscar palabras en dos campos a la vez" no se puede expresar con un nombre de método. `?0` es el primer parámetro. La anotación es `org.springframework.data.elasticsearch.annotations.Query`, no la de JPA.

**Endpoints:**

| Endpoint | Qué hace | Ejemplo |
|---|---|---|
| `POST /api/pedidos/sincronizar` | Volcado inicial → `{"documentosEnIndice": N}` | |
| `GET /api/pedidos/cliente/{clienteId}` | Pedidos de un cliente | `/api/pedidos/cliente/3` |
| `GET /api/pedidos/filtrar?tipo=&totalMin=` | Tipo de cliente + importe mínimo | `/api/pedidos/filtrar?tipo=EMPRESA&totalMin=100` |
| `GET /api/pedidos/buscar?texto=` | Texto en nombre o sector | `/api/pedidos/buscar?texto=talleres` |

**Flujo:** `PedidoController` → `PedidoService` → `DocumentalPedidoRepository` → Elasticsearch. El controlador no habla con el repositorio directamente.

**Simplificación consciente: se devuelve `PedidoDocumental` sin DTO.** Ya es un objeto plano de lectura, sin relaciones ni datos sensibles; un DTO duplicaría la misma clase campo a campo.

**Seguridad (`SecurityConfig`):** la configuración termina en `.anyRequest().denyAll()`, así que toda ruta no listada da 403. Se añadieron dos reglas **antes** del `denyAll` (Spring Security aplica la primera regla que coincide):

```java
// volcado completo: operación de administración
.requestMatchers(HttpMethod.POST, "/api/pedidos/sincronizar").hasRole("ADMIN")
// búsquedas: solo lectura, como los informes
.requestMatchers(HttpMethod.GET, "/api/pedidos/**").hasAnyRole("ADMIN", "SALES", "USER")
```

- El volcado reescribe todo el índice: solo ADMIN.
- Las búsquedas son de solo lectura: los tres roles, igual que los informes.

### Configuración de la conexión con Elasticsearch

Sin configurar nada, Spring Boot usa por defecto `http://localhost:9200`, que coincide con el puerto del `docker-compose`. Aun así se declara explícitamente para ser coherente con la arquitectura del tema 7: **toda la infraestructura vive en `infraestructura.xml`**, y `application.properties` solo indica dónde está ese XML. Por eso `application.properties` no se modifica: poner ahí `spring.elasticsearch.uris` repartiría la infraestructura en dos sitios.

Cambios, en este orden (el loader valida el XML contra el XSD antes de leerlo; si el XML tiene una sección que el XSD no declara, la app no arranca):

1. **`infraestructura.xsd`** (el contrato): nueva sección `<elasticsearch>` con `host` (string) y `puerto` (entero positivo).
2. **`infraestructura.xml`** (el valor): `<elasticsearch><host>localhost</host><puerto>9200</puerto></elasticsearch>`.
3. **`XMLConfigurationLoader`** (la traducción a Spring): lee la sección y construye `spring.elasticsearch.uris = http://localhost:9200`.

```
infraestructura.xml ──valida──▶ infraestructura.xsd
        │
        ▼ XMLConfigurationLoader lee <elasticsearch>
spring.elasticsearch.uris = http://localhost:9200
        │
        ▼
Spring Data Elasticsearch crea el cliente HTTP contra esa URI
```

Es el mismo camino que sigue `spring.datasource.url` para PostgreSQL. Si Elasticsearch cambia de servidor, solo se toca el XML, sin recompilar. No hay secreto que guardar porque el `docker-compose` desactiva la seguridad (`xpack.security.enabled=false`); si se activara, la contraseña iría en un `passwordFile` dentro de `secrets/`, como la de la BD.

### Error al arrancar: genérico mal declarado en el repositorio

```
Error creating bean with name 'documentalPedidoRepository' ... Couldn't find PersistentEntity for type class java.lang.Object
```

- **Causa:** escribí `public interface DocumentalPedidoRepository<PedidoDocumental> extends ...`. Poner `<PedidoDocumental>` detrás del nombre de la interfaz **declara un genérico nuevo** con ese nombre (como `T` en `List<T>`), que tapa a la clase real. Sin valor asignado, Java lo borra a `Object`, y Spring Data no sabe a qué índice va un repositorio de `Object`.
- **Solución:** quitar `<PedidoDocumental>` del nombre de la interfaz. El genérico solo va dentro de `ElasticsearchRepository<PedidoDocumental, String>`.

## 6. Pruebas y evidencias

### 6.1 Resultados de las pruebas (10/12/2026)

| # | Prueba | Resultado | Qué demuestra |
|---|---|---|---|
| 1 | `GET :9200/_cluster/health` | `status: yellow`, 1 nodo | El clúster está vivo. Amarillo es lo esperado en un solo nodo: la réplica del índice no tiene otro nodo donde colocarse. |
| 2 | `GET :9200/pedidos/_mapping` | `fecha` date, `total` scaled_float (100), `clienteId`/`tipoCliente` keyword, `nombreCliente`/`sector` text + `.keyword` | El índice se creó con los tipos decididos en la sección 4, no con los que Elasticsearch habría adivinado. |
| 3 | `POST /api/pedidos/sincronizar` (ADMIN) | `200 {"documentosEnIndice":7}` | El volcado inicial copia los 7 pedidos de PostgreSQL. |
| 4 | `GET :9200/_cat/indices?v` | `pedidos`, `docs.count 8` | Hay 8 documentos: los 7 del volcado + el creado en la prueba 6. |
| 5 | `GET /api/pedidos/filtrar?tipo=EMPRESA&totalMin=100` | Pedidos 5, 6 y 7 | Filtro exacto (keyword) + rango numérico (scaled_float). |
| 6 | `POST /api/clientes/4/pedidos` y luego `GET /api/pedidos/cliente/4` | `docs.count` pasa de 7 a 8 sin llamar a `/sincronizar`; el pedido 9 aparece con el nombre y sector de la empresa | La sincronización al escribir funciona: `ClienteService.crearPedido()` guarda en PostgreSQL y llama a `PedidoService.indexar()`. |
| 7 | `GET /api/pedidos/buscar?texto=transporte` | Pedido 6 (sector "Transporte") | Búsqueda de texto completo: encuentra con minúsculas porque `sector` es `text` (analizado). |
| 8 | `GET /api/pedidos/buscar?texto=carlos` | Pedidos 1 y 2 de "Carlos Gómez Pérez" | Encuentra por una sola palabra del nombre: el índice invertido trocea el texto en palabras. |
| 9 | `GET :9200/pedidos/_search?q=sector:transporte` | 2 resultados (pedidos 6 y 9) | La misma búsqueda directamente contra Elasticsearch, sin pasar por la API. |
| 10 | Kibana: Data View `pedidos` | Campo de tiempo `fecha` | Kibana reconoce `fecha` como `date` y permite filtrar por rango de tiempo. |
| 11 | Kibana: Discover (2023 → hoy) | 8 documentos, histograma por fecha | Los documentos desnormalizados se ven tal cual están en el índice. |

### 6.2 Observaciones y limitaciones encontradas en las pruebas

- **Acentos:** `buscar?texto=TECNOLOGIA` no encuentra nada, pero `tecnología` sí. El analizador estándar pasa a minúsculas pero **no quita tildes**. Mejora posible: un analizador con el filtro `asciifolding`.
- **Campo `id` duplicado:** además del `_id` del documento, Spring guarda el atributo `id` dentro de `_source`, y Elasticsearch lo mapeó dinámicamente como `text`. No afecta a las búsquedas, pero lo correcto sería anotarlo como `keyword`.
- **Campo `_class`:** Spring Data añade `_class` a cada documento para saber a qué clase Java convertirlo al leer. Es un detalle del framework, no un dato del negocio.
- **Ruido de Kibana:** el aviso "Your data is not secure" aparece porque el `docker-compose` desactiva la seguridad (`xpack.security.enabled=false`). Es aceptable en local, no en producción.
- **Riesgo aceptado (sección 3):** si cambia el nombre de un cliente, sus pedidos en el índice siguen con el nombre viejo hasta el siguiente `/sincronizar`.

### 6.3 Capturas

| Archivo (`evidencias/`) | Contenido |
|---|---|
| `elastic_01_cluster_health.png` | `/_cluster/health` |
| `elastic_02_mapping_pedidos.png` | `/pedidos/_mapping` |
| `elastic_03_cat_indices.png` | `/_cat/indices?v` con `docs.count` |
| `elastic_04_kibana_dataview.png` | Data View `pedidos` con time field `fecha` |
| `elastic_05_kibana_discover.png` | Discover con los 8 pedidos |
| `elastic_06_busqueda_9200.png` | Búsqueda directa en :9200 |
| `elastic_07_*` (IntelliJ) | Árbol, código comentado y `pom.xml` |
| `elastic_08_*` (IntelliJ) | App arrancada sin errores |
| `elastic_09_*` (Postman) | Sincronizar y una búsqueda vía API |
