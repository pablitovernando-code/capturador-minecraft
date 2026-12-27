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
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Gestiona las solicitudes de captura y el guardado PNG.
 *
 * Minecraft realiza la lectura del objetivo gráfico mediante su propia API
 * de captura. La codificación y escritura del archivo se trasladan a un
 * único hilo de trabajo para no hacer E/S de disco durante el renderizado.
 */
public final class ServicioCapturas {
    private static final Logger LOGGER =
            LoggerFactory.getLogger("capturador_minecraft/capturas");

    private static final DateTimeFormatter FORMATO_FECHA =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT);

    /*
     * Una imagen puede ocupar bastantes megabytes. Limitamos las capturas
     * pendientes para evitar que una ráfaga de pulsaciones acumule demasiada
     * memoria si el disco o la codificación PNG van más lentos que el juego.
     */
    private static final int MAX_CAPTURAS_PENDIENTES = 2;
    private static final AtomicInteger CAPTURAS_PENDIENTES = new AtomicInteger();
    private static final AtomicLong SECUENCIA_ARCHIVOS = new AtomicLong();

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

    /**
     * Solicita una captura del fotograma actual.
     * Debe invocarse desde el hilo del cliente/renderizado.
     */
    public static void solicitarCaptura(Minecraft cliente) {
        if (!reservarPlaza()) {
            LOGGER.warn("Captura omitida: ya hay demasiadas capturas pendientes.");
            return;
        }

        try {
            RenderTarget objetivo = AdaptadorRenderPrincipal.obtener(cliente);
            if (objetivo == null) {
                throw new IllegalStateException("El objetivo principal de renderizado no está disponible.");
            }

            Path directorio = cliente.gameDirectory.toPath()
                    .resolve("screenshots")
                    .resolve("CapturadorMinecraft");

            /*
             * Esta API de Minecraft obtiene el NativeImage sin que el mod
             * tenga que leer píxeles mediante llamadas directas a OpenGL.
             * No aplicamos escalado ni filtros: se conserva el tamaño nativo.
             */
            Screenshot.takeScreenshot(objetivo, imagen ->
                    enviarAlEscritor(imagen, directorio)
            );
        } catch (RuntimeException error) {
            CAPTURAS_PENDIENTES.decrementAndGet();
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

    private static void enviarAlEscritor(NativeImage imagen, Path directorio) {
        if (imagen == null) {
            CAPTURAS_PENDIENTES.decrementAndGet();
            LOGGER.error("Minecraft devolvió una imagen de captura vacía.");
            return;
        }

        try {
            ESCRITOR_PNG.execute(() -> guardarImagen(imagen, directorio));
        } catch (RejectedExecutionException error) {
            cerrarImagen(imagen);
            CAPTURAS_PENDIENTES.decrementAndGet();
            LOGGER.warn("Captura omitida: la cola de guardado está llena.");
        }
    }

    private static void guardarImagen(NativeImage imagen, Path directorio) {
        Path archivo = null;

        try {
            archivo = crearArchivoUnico(directorio);
            imagen.writeToFile(archivo);
            LOGGER.info(
                    "Captura guardada: {} ({} × {})",
                    archivo,
                    imagen.getWidth(),
                    imagen.getHeight()
            );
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
            CAPTURAS_PENDIENTES.decrementAndGet();
        }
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
                // Si ya existe, se prueba con el siguiente número.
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
