package com.example.cliente.service.sql;

import com.example.cliente.entity.sql.Pedido;
import com.example.cliente.repositories.sql.PedidoRepository;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;

@Service
public class InformeService {

    private final PedidoRepository pedidoRepository;

    // 1. RECURSO COMPARTIDO: Cola acotada (máximo 5 informes esperando)
    private final BlockingQueue<SolicitudInforme> colaPeticiones = new ArrayBlockingQueue<>(5);

    // 2. ALMACÉN THREAD-SAFE: Estados de informes y canales SSE abiertos
    private final Map<String, String> estadoInformes = new ConcurrentHashMap<>();
    private final Map<String, SseEmitter> suscriptores = new ConcurrentHashMap<>();

    // 3. POOL DE CONSUMIDORES: 2 hilos trabajadores + cola interna de 2 + CallerRunsPolicy
    // NOTA: Uso ThreadPoolExecutor en lugar de ExecutorService para poder leer getActiveCount() y getQueue().size()
    private final ThreadPoolExecutor workers = new ThreadPoolExecutor(
            2, 2, 0L, TimeUnit.MILLISECONDS,
            new LinkedBlockingQueue<>(2),
            new ThreadPoolExecutor.CallerRunsPolicy()
    );

    // Devuelve una representación visual del estado de la cola y los trabajadores
    public String obtenerEstadoVisualCola() {
        int enColaPrincipal = colaPeticiones.size();
        int capacidadPrincipal = 5;
        int enColaWorkers = workers.getQueue().size();
        int hilosActivos = workers.getActiveCount();

        // Dibujamos una barra visual tipo [■■■□□]
        String barra = "■".repeat(enColaPrincipal) + "□".repeat(capacidadPrincipal - enColaPrincipal);

        return String.format(
                "Cola Entrada: [%s] (%d/%d) | Cola Interna Pool: %d/2 | Workers Activos: %d/2",
                barra, enColaPrincipal, capacidadPrincipal, enColaWorkers, hilosActivos
        );
    }

    // Record auxiliar para viajar por la cola
    private record SolicitudInforme(String id, String tipoClienteFiltro) {}

    public InformeService(PedidoRepository pedidoRepository) {
        this.pedidoRepository = pedidoRepository;
    }

    // Arranca el hilo despachador automáticamente al iniciar Spring Boot
    @PostConstruct
    public void iniciarDespachador() {
        Thread despachador = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    // Se bloquea sin gastar CPU hasta que haya una petición en la cola
                    SolicitudInforme solicitud = colaPeticiones.take();
                    workers.submit(() -> procesarInforme(solicitud));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }, "Hilo-Despachador");
        despachador.setDaemon(true);
        despachador.start();
    }

    // PRODUCTOR: Añade un log al encolar
    public String solicitarInforme(String tipoClienteFiltro) {
        String id = UUID.randomUUID().toString().substring(0, 8);
        estadoInformes.put(id, "EN_COLA (Filtro: " + tipoClienteFiltro + ")");

        System.out.println(">>> [PRODUCTOR - " + Thread.currentThread().getName() + "] Encolando informe: " + id);

        try {
            colaPeticiones.put(new SolicitudInforme(id, tipoClienteFiltro));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return id;
    }

    // CONSUMIDOR: Añade logs al empezar y al terminar
    private void procesarInforme(SolicitudInforme solicitud) {
        String id = solicitud.id();
        String filtro = solicitud.tipoClienteFiltro();
        String nombreHilo = Thread.currentThread().getName();

        System.out.println("⚙️ [CONSUMIDOR - " + nombreHilo + "] INICIANDO informe: " + id + " (Filtro: " + filtro + ")");

        try {
            estadoInformes.put(id, "PROCESANDO en hilo: " + nombreHilo);
            Thread.sleep(15000); // Simula generación pesada > 5s

            List<Pedido> todos = pedidoRepository.findAllConCliente();
            List<Pedido> filtrados = todos.stream()
                    .filter(p -> filtro.equalsIgnoreCase("TODOS") ||
                            (p.getCliente() != null &&
                                    p.getCliente().getTipo() != null &&
                                    p.getCliente().getTipo().name().equalsIgnoreCase(filtro)))
                    .toList();

            BigDecimal sumaTotal = filtrados.stream()
                    .map(p -> p.getTotal() != null ? p.getTotal() : BigDecimal.ZERO)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            String resultado = String.format(
                    "LISTO [ID: %s] -> Filtro: %s | Pedidos: %d | Total: %s € (Hilo: %s)",
                    id, filtro, filtrados.size(), sumaTotal, nombreHilo
            );

            estadoInformes.put(id, resultado);
            System.out.println("✅ [CONSUMIDOR - " + nombreHilo + "] TERMINADO informe: " + id);

            notificarCliente(id, resultado);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // Captura cualquier fallo (ej. LazyInitializationException) para que no muera en silencio
            estadoInformes.put(id, "ERROR: " + e.getMessage());
            System.err.println("❌ [ERROR - " + nombreHilo + "] Fallo en informe " + id + ": " + e.getMessage());
            e.printStackTrace();
        }
    }

    // Abre el canal Server-Sent Events (SSE) para notificar cuando termine
    public SseEmitter suscribirNotificacion(String id) {
        SseEmitter emitter = new SseEmitter(60_000L); // 60 segundos de espera máxima
        suscriptores.put(id, emitter);

        emitter.onCompletion(() -> suscriptores.remove(id));
        emitter.onTimeout(() -> suscriptores.remove(id));

        // Por si el informe terminó antes de que el alumno lanzara la Terminal 2
        String estadoActual = estadoInformes.get(id);
        if (estadoActual != null && estadoActual.startsWith("LISTO")) {
            notificarCliente(id, estadoActual);
        }
        return emitter;
    }

    private void notificarCliente(String id, String mensaje) {
        SseEmitter emitter = suscriptores.remove(id);
        if (emitter != null) {
            try {
                emitter.send(SseEmitter.event().name("informe-listo").data(mensaje));
                emitter.complete();
            } catch (IOException e) {
                emitter.completeWithError(e);
            }
        }
    }

    public String consultarEstado(String id) {
        return estadoInformes.getOrDefault(id, "NO_EXISTE");
    }

    @PreDestroy
    public void apagarPool() {
        workers.shutdownNow();
    }

}

