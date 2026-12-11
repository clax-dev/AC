package com.example.cliente.emulador;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Emulador de clientes de la API para la prueba de concurrencia y desconexion.
 * Vive en src/test: NO se empaqueta en el jar de la aplicacion.
 *
 * Que hace (con la API arrancada en https://localhost:8443):
 *  1. Abre 3 "dashboards" falsos por WebSocket puro (/ws/puro) que cuentan lo que reciben.
 *  2. Lanza 12 peticiones REST a la vez desde 4 hilos: POST de pedidos y PATCH de estado activo.
 *  3. A mitad de la rafaga corta 2 dashboards: uno de golpe (abort, como matar la pestaña)
 *     y otro con cierre normal (close 1000).
 *  4. Resume: codigos HTTP (deben ser todos 200) y mensajes recibidos por cada dashboard.
 * Conclusion esperada: las desconexiones NO afectan a la logica de negocio (los POST/PATCH siguen
 * respondiendo 200 y se guardan en BD), y el dashboard que sigue vivo recibe todos los avisos.
 *
 * Ejecutar desde IntelliJ (directorio de trabajo = carpeta tema7_api_rest).
 * Argumento opcional: id del cliente sobre el que crear pedidos (por defecto 1).
 * Credenciales: usuario "admin" y la clave de secrets/admin_password.txt (no se escribe en el codigo).
 */
public class APIClientsEmulator {

    private static final String BASE = "https://localhost:8443";
    private static final String WS_PURO = "wss://localhost:8443/ws/puro";
    private static final int DASHBOARDS = 3;
    private static final int PETICIONES = 12;
    private static final int HILOS = 4;
    private static final int PAUSA_MS = 250;

    public static void main(String[] args) throws Exception {
        long clienteId = args.length > 0 ? Long.parseLong(args[0]) : 1L;

        HttpClient http = HttpClient.newBuilder()
                .sslContext(confiarEnCertificadoLocal())
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        String auth = "Basic " + Base64.getEncoder().encodeToString(
                ("admin:" + leerSecreto("secrets/admin_password.txt")).getBytes(StandardCharsets.UTF_8));

        // ===== 1. dashboards falsos =====
        Map<Integer, AtomicInteger> recibidos = new ConcurrentHashMap<>();
        List<WebSocket> dashboards = new ArrayList<>();
        for (int i = 1; i <= DASHBOARDS; i++) {
            AtomicInteger contador = new AtomicInteger();
            recibidos.put(i, contador);
            dashboards.add(http.newWebSocketBuilder()
                    .buildAsync(URI.create(WS_PURO), new Oyente(i, contador))
                    .join());
        }
        Thread.sleep(500);   // dejar que llegue el mensaje CONEXION a todos

        // ===== 2. rafaga de peticiones concurrentes =====
        ExecutorService hilos = Executors.newFixedThreadPool(HILOS);
        List<Future<String>> resultados = new ArrayList<>();
        for (int n = 1; n <= PETICIONES; n++) {
            final int num = n;
            resultados.add(hilos.submit(() -> {
                HttpRequest peticion = (num % 3 == 0)
                        // cada 3 peticiones: alterna el estado activo del cliente
                        ? HttpRequest.newBuilder(URI.create(BASE + "/api/clientes/" + clienteId + "/activo?valor=" + (num % 2 == 0)))
                            .header("Authorization", auth)
                            .method("PATCH", HttpRequest.BodyPublishers.noBody()).build()
                        // el resto: crea un pedido
                        : HttpRequest.newBuilder(URI.create(BASE + "/api/clientes/" + clienteId + "/pedidos"))
                            .header("Authorization", auth)
                            .header("Content-Type", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(
                                    "{\"fecha\":\"" + LocalDate.now() + "\",\"total\":" + (10 * num) + ".50}"))
                            .build();
                HttpResponse<String> r = http.send(peticion, HttpResponse.BodyHandlers.ofString());
                return String.format("[%s] peticion %2d %-5s -> HTTP %d",
                        Thread.currentThread().getName(), num, peticion.method(), r.statusCode());
            }));
            // pequeña pausa entre envios: la rafaga dura ~3 s y los cortes caen con avisos ya recibidos
            Thread.sleep(PAUSA_MS);

            // ===== 3. desconexiones a mitad de la rafaga =====
            if (n == PETICIONES / 3) {
                dashboards.get(0).abort();   // corte brusco: sin frame de cierre (pestaña matada)
                System.out.println(">>> dashboard 1 cortado de golpe (abort)");
            }
            if (n == 2 * PETICIONES / 3) {
                dashboards.get(1).sendClose(WebSocket.NORMAL_CLOSURE, "adios");
                System.out.println(">>> dashboard 2 cerrado normalmente (1000)");
            }
        }

        // ===== 4. resumen =====
        int ok = 0;
        for (Future<String> f : resultados) {
            String linea = f.get(15, TimeUnit.SECONDS);
            System.out.println(linea);
            if (linea.endsWith("HTTP 200")) ok++;
        }
        hilos.shutdown();
        Thread.sleep(1000);   // margen para los ultimos avisos

        System.out.println();
        System.out.printf("Peticiones REST con 200: %d de %d%n", ok, PETICIONES);
        recibidos.forEach((id, c) -> System.out.printf("Dashboard %d recibio %d avisos%n", id, c.get()));
        dashboards.get(2).sendClose(WebSocket.NORMAL_CLOSURE, "fin").join();
    }

    /** Escucha de un dashboard falso: cuenta los avisos de negocio (ignora el de CONEXION). */
    private record Oyente(int id, AtomicInteger contador) implements WebSocket.Listener {
        @Override
        public CompletionStage<?> onText(WebSocket ws, CharSequence datos, boolean ultimo) {
            String texto = datos.toString();
            if (!texto.contains("\"CONEXION\"")) {
                contador.incrementAndGet();
                System.out.printf("    dashboard %d <- %s%n", id, texto.substring(0, Math.min(90, texto.length())));
            }
            ws.request(1);   // pedir el siguiente mensaje (control de flujo de java.net.http)
            return null;
        }
    }

    /** El certificado de localhost es autofirmado: en vez de desactivar la comprobacion TLS,
     * confiamos solo en NUESTRO certificado, cargado del mismo .p12 que usa el servidor. */
    private static SSLContext confiarEnCertificadoLocal() throws Exception {
        char[] clave = leerSecreto("secrets/ssl_keystore_password.txt").toCharArray();
        KeyStore almacen = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(Path.of("src/main/resources/keystore/localhost.p12"))) {
            almacen.load(in, clave);
        }
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(almacen);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, tmf.getTrustManagers(), null);
        return ctx;
    }

    private static String leerSecreto(String ruta) throws Exception {
        return Files.readString(Path.of(ruta)).trim();
    }
}
