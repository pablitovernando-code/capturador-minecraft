package es.roy.capturadorminecraft;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Gestiona las solicitudes de captura y el guardado PNG.
 *
 * Minecraft realiza la lectura gráfica mediante su propia API. El mod no
 * implementa un segundo sistema de lectura de GPU ni copia los píxeles a
 * arrays Java. La codificación PNG y la escritura de disco se ejecutan en
 * un único hilo de trabajo.
 */
public final class ServicioCapturas {
    private static final Logger LOGGER =
            LoggerFactory.getLogger("capturador_minecraft/capturas");

    private static final DateTimeFormatter FORMATO_FECHA =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT);

    private static final int MAX_CAPTURAS_PENDIENTES = 2;
    private static final AtomicInteger CAPTURAS_PENDIENTES = new AtomicInteger();
    private static final AtomicLong SECUENCIA_ARCHIVOS = new AtomicLong();
    private static final AtomicBoolean CERRANDO = new AtomicBoolean();

    private static final boolean MEDIR_RENDIMIENTO =
            Boolean.getBoolean("capturador.debugCapturas");

    private static final ThreadPoolExecutor ESCRITOR_PNG =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0L,
                    TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(MAX_CAPTURAS_PENDIENTES - 1),
                    tarea -> {
                        Thread hilo = new Thread(tarea, "Capturador-Minecraft-PNG");
                        hilo.setDaemon(true);
                        return hilo;
                    },
                    new ThreadPoolExecutor.AbortPolicy()
            );

    private ServicioCapturas() {
    }

    private static final class Solicitud {
        private final long inicioNanos;
        private final AtomicBoolean liberada = new AtomicBoolean();

        private Solicitud(long inicioNanos) {
            this.inicioNanos = inicioNanos;
        }

        private void liberar() {
            if (liberada.compareAndSet(false, true)) {
                CAPTURAS_PENDIENTES.decrementAndGet();
            }
        }
    }

    /** Debe invocarse desde el hilo del cliente. */
    public static void solicitarCaptura(Minecraft cliente) {
        if (CERRANDO.get()) {
            return;
        }

        if (!reservarPlaza()) {
            LOGGER.warn("Captura omitida: ya hay dos capturas pendientes.");
            return;
        }

        Solicitud solicitud = new Solicitud(
                MEDIR_RENDIMIENTO ? System.nanoTime() : 0L
        );

        try {
            RenderTarget objetivo = AdaptadorRenderPrincipal.obtener(cliente);
            if (objetivo == null) {
                throw new IllegalStateException(
                        "El objetivo principal de renderizado no está disponible."
                );
            }

            Path directorio = cliente.gameDirectory.toPath()
                    .resolve("screenshots")
                    .resolve("CapturadorMinecraft");

            Screenshot.takeScreenshot(objetivo, imagen ->
                    enviarAlEscritor(imagen, directorio, solicitud)
            );
        } catch (RuntimeException error) {
            solicitud.liberar();
            LOGGER.error("No se pudo iniciar la captura de pantalla.", error);
        }
    }

    private static boolean reservarPlaza() {
        while (true) {
            int pendientes = CAPTURAS_PENDIENTES.get();
            if (pendientes >= MAX_CAPTURAS_PENDIENTES) {
                return false;
            }
            if (CAPTURAS_PENDIENTES.compareAndSet(pendientes, pendientes + 1)) {
                return true;
            }
        }
    }

    private static void enviarAlEscritor(
            NativeImage imagen,
            Path directorio,
            Solicitud solicitud
    ) {
        if (imagen == null) {
            solicitud.liberar();
            LOGGER.error("Minecraft devolvió una imagen de captura vacía.");
            return;
        }

        long imagenDisponibleNanos =
                MEDIR_RENDIMIENTO ? System.nanoTime() : 0L;

        try {
            ESCRITOR_PNG.execute(() ->
                    guardarImagen(imagen, directorio, solicitud, imagenDisponibleNanos)
            );
        } catch (RejectedExecutionException error) {
            cerrarImagen(imagen);
            solicitud.liberar();
            LOGGER.warn("Captura omitida: la cola de guardado está llena.");
        }
    }

    private static void guardarImagen(
            NativeImage imagen,
            Path directorio,
            Solicitud solicitud,
            long imagenDisponibleNanos
    ) {
        Path archivo = null;
        int ancho = 0;
        int alto = 0;
        long inicioEscrituraNanos =
                MEDIR_RENDIMIENTO ? System.nanoTime() : 0L;

        try {
            ancho = imagen.getWidth();
            alto = imagen.getHeight();
            archivo = crearArchivoUnico(directorio);
            imagen.writeToFile(archivo);

            if (MEDIR_RENDIMIENTO) {
                long finEscrituraNanos = System.nanoTime();
                LOGGER.info(
                        "Medición de captura: {} × {}; lectura hasta imagen={} ms; " +
                        "espera de cola={} ms; escritura PNG={} ms; total={} ms.",
                        ancho,
                        alto,
                        milisegundos(imagenDisponibleNanos - solicitud.inicioNanos),
                        milisegundos(inicioEscrituraNanos - imagenDisponibleNanos),
                        milisegundos(finEscrituraNanos - inicioEscrituraNanos),
                        milisegundos(finEscrituraNanos - solicitud.inicioNanos)
                );
            } else {
                LOGGER.debug("Captura guardada: {} ({} × {}).", archivo, ancho, alto);
            }
        } catch (IOException | RuntimeException error) {
            if (archivo != null) {
                try {
                    Files.deleteIfExists(archivo);
                } catch (IOException errorAlLimpiar) {
                    error.addSuppressed(errorAlLimpiar);
                }
            }
            LOGGER.error("No se pudo guardar la captura PNG.", error);
        } finally {
            cerrarImagen(imagen);
            solicitud.liberar();
        }
    }

    /**
     * Apaga el trabajador y espera de forma limitada a que termine el PNG
     * que ya se esté escribiendo. Nunca interrumpe una escritura a mitad.
     */
    public static void cerrar(Minecraft cliente) {
        if (!CERRANDO.compareAndSet(false, true)) {
            return;
        }

        ESCRITOR_PNG.shutdown();
        try {
            if (!ESCRITOR_PNG.awaitTermination(5, TimeUnit.SECONDS)) {
                LOGGER.warn(
                        "El escritor PNG sigue ocupado al cerrar (activas={}, en cola={}).",
                        ESCRITOR_PNG.getActiveCount(),
                        ESCRITOR_PNG.getQueue().size()
                );
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Se interrumpió la espera del guardado PNG durante el cierre.", error);
        }

        int pendientes = CAPTURAS_PENDIENTES.get();
        if (pendientes > 0) {
            LOGGER.warn(
                    "Quedaban {} capturas pendientes al cerrar; puede haber solicitudes gráficas aún no entregadas.",
                    pendientes
            );
        }
    }

    private static double milisegundos(long nanosegundos) {
        return nanosegundos / 1_000_000.0;
    }

    private static Path crearArchivoUnico(Path directorio) throws IOException {
        Files.createDirectories(directorio);
        String marcaTiempo = LocalDateTime.now().format(FORMATO_FECHA);

        while (true) {
            long numero = SECUENCIA_ARCHIVOS.incrementAndGet();
            String nombre = String.format(
                    Locale.ROOT,
                    "captura_%s_%04d.png",
                    marcaTiempo,
                    numero
            );
            Path candidato = directorio.resolve(nombre);
            try {
                return Files.createFile(candidato);
            } catch (FileAlreadyExistsException ignorado) {
                // Prueba el siguiente número sin sobrescribir capturas previas.
            }
        }
    }

    private static void cerrarImagen(NativeImage imagen) {
        try {
            imagen.close();
        } catch (RuntimeException error) {
            LOGGER.warn("No se pudo liberar correctamente la imagen de captura.", error);
        }
    }
}
