package es.roy.capturadorminecraft;

import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.GpuFormat;
import net.minecraft.client.Minecraft;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.ByteBuffer;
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
 * Prototipo opcional de lectura de pantalla para Minecraft 26.4.1.
 *
 * Reutiliza búferes de lectura GPU entre capturas y consulta una valla sin
 * espera antes de mapear cada búfer. La escritura PNG se hace en segundo plano.
 *
 * No se activa por defecto: todavía necesita pruebas reales frente a F2.
 */
public final class MotorCapturaExperimental {
    private static final Logger LOGGER =
            LoggerFactory.getLogger("capturador_minecraft/experimental");

    private static final DateTimeFormatter FORMATO_FECHA =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT);

    private static final int MAX_RANURAS = 2;
    private static final int MAX_CAPTURAS_PENDIENTES = 2;

    /*
     * Limita el uso de memoria de la GPU. Si una captura supera 48 MiB,
     * se usa la ruta estable de Minecraft.
     */
    private static final long MAX_BYTES_POR_RANURA = 48L * 1024L * 1024L;
    private static final long MAX_BYTES_TOTALES = MAX_BYTES_POR_RANURA * MAX_RANURAS;

    private static final AtomicInteger CAPTURAS_PENDIENTES = new AtomicInteger();
    private static final AtomicLong SECUENCIA_ARCHIVOS = new AtomicLong();

    private static final ThreadPoolExecutor ESCRITOR_PNG =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0L,
                    TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(1),
                    tarea -> {
                        Thread hilo = new Thread(tarea, "Capturador-Minecraft-Experimental-PNG");
                        hilo.setDaemon(true);
                        return hilo;
                    },
                    new ThreadPoolExecutor.AbortPolicy()
            );

    private static final Ranura[] RANURAS = {
            new Ranura(),
            new Ranura()
    };

    private static int anchoPool = -1;
    private static int altoPool = -1;
    private static long bytesAsignados;

    private MotorCapturaExperimental() {
    }

    private static final class Ranura {
        private GpuBuffer buffer;
        private GpuFence valla;
        private boolean enVuelo;
        private int ancho;
        private int alto;
    }

    /**
     * Inicia una lectura GPU. Debe llamarse desde el hilo de renderizado.
     * Si el backend/formato no es compatible, utiliza el capturador estable.
     */
    public static void solicitarCaptura(Minecraft cliente) {
        if (!RenderSystem.isOnRenderThread()) {
            LOGGER.warn("El prototipo no está en el hilo de renderizado; se usará la captura estable.");
            ServicioCapturas.solicitarCaptura(cliente);
            return;
        }

        RenderTarget objetivo;
        GpuTexture textura;
        try {
            objetivo = AdaptadorRenderPrincipal.obtener(cliente);
            textura = objetivo == null ? null : objetivo.getColorTexture();
        } catch (RuntimeException error) {
            LOGGER.warn("No se pudo consultar la textura principal; se usará la captura estable.", error);
            ServicioCapturas.solicitarCaptura(cliente);
            return;
        }

        if (textura == null
                || textura.isClosed()
                || textura.getFormat() != GpuFormat.RGBA8_UNORM) {
            LOGGER.warn("Formato de textura no compatible con el prototipo; se usará la captura estable.");
            ServicioCapturas.solicitarCaptura(cliente);
            return;
        }

        int ancho = textura.getWidth(0);
        int alto = textura.getHeight(0);
        long bytes;

        try {
            if (ancho <= 0 || alto <= 0) {
                throw new IllegalArgumentException("La textura tiene dimensiones no válidas.");
            }
            bytes = Math.multiplyExact(Math.multiplyExact((long) ancho, (long) alto), 4L);
        } catch (ArithmeticException | IllegalArgumentException error) {
            LOGGER.warn("Dimensiones no compatibles con el prototipo; se usará la captura estable.", error);
            ServicioCapturas.solicitarCaptura(cliente);
            return;
        }

        if (bytes > MAX_BYTES_POR_RANURA) {
            LOGGER.warn("La imagen requiere {} MiB; supera el límite del prototipo. Se usará la captura estable.",
                    bytes / (1024.0 * 1024.0));
            ServicioCapturas.solicitarCaptura(cliente);
            return;
        }

        if (!reservarCaptura()) {
            LOGGER.warn("Captura experimental omitida: ya hay dos solicitudes pendientes.");
            return;
        }

        Ranura ranura = null;
        GpuFence vallaCreada = null;

        try {
            if (!prepararResolucion(ancho, alto)) {
                liberarCaptura();
                LOGGER.warn("Hay una lectura anterior pendiente; se usará la captura estable.");
                ServicioCapturas.solicitarCaptura(cliente);
                return;
            }

            ranura = obtenerRanuraLibre(bytes);
            if (ranura == null) {
                liberarCaptura();
                LOGGER.warn("No hay ranuras de lectura libres; se omite esta captura.");
                return;
            }

            CommandEncoder encoder = RenderSystem.getDevice().createCommandEncoder();
            encoder.copyTextureToBuffer(textura, ranura.buffer, 0L, 0);
            vallaCreada = encoder.createFence();
            encoder.submit();

            ranura.valla = vallaCreada;
            ranura.ancho = ancho;
            ranura.alto = alto;
            ranura.enVuelo = true;
        } catch (RuntimeException error) {
            if (vallaCreada != null) {
                try {
                    vallaCreada.close();
                } catch (RuntimeException cierre) {
                    error.addSuppressed(cierre);
                }
            }
            if (ranura != null) {
                ranura.enVuelo = false;
                ranura.valla = null;
            }

            liberarCaptura();
            LOGGER.error("Falló la copia GPU experimental; se usará la captura estable.", error);
            ServicioCapturas.solicitarCaptura(cliente);
        }
    }

    /**
     * Consulta las vallas sin esperar. Solo mapea el búfer cuando la GPU
     * confirma que la copia ha terminado.
     */
    public static void procesarCapturasPendientes(Minecraft cliente) {
        if (!RenderSystem.isOnRenderThread()) {
            return;
        }

        for (Ranura ranura : RANURAS) {
            if (!ranura.enVuelo || ranura.valla == null) {
                continue;
            }

            boolean completada;
            try {
                completada = ranura.valla.awaitCompletion(0L);
            } catch (RuntimeException error) {
                finalizarRanuraConError(ranura, "No se pudo consultar la valla de GPU.", error);
                continue;
            }

            if (!completada) {
                continue;
            }

            try {
                ranura.valla.close();
            } catch (RuntimeException error) {
                LOGGER.warn("No se pudo liberar una valla de GPU.", error);
            }
            ranura.valla = null;
            ranura.enVuelo = false;

            NativeImage imagen = null;
            try {
                imagen = new NativeImage(ranura.ancho, ranura.alto, false);

                try (GpuBufferSlice.MappedView mapeado = ranura.buffer.map(true, false)) {
                    ByteBuffer origen = mapeado.data().slice();
                    if ((long) origen.remaining() < (long) ranura.ancho * ranura.alto * 4L) {
                        throw new IllegalStateException(
                                "El búfer mapeado contiene menos bytes de los esperados."
                        );
                    }

                    /*
                     * La textura se comprueba como RGBA8_UNORM y NativeImage
                     * usa formato RGBA. La igualdad final de píxeles y la
                     * orientación deben verificarse en el juego por backend.
                     */
                    long bytesImagen = (long) ranura.ancho * ranura.alto * 4L;
                    MemoryUtil.memCopy(
                            MemoryUtil.memAddress(origen),
                            imagen.getPointer(),
                            bytesImagen
                    );
                }

                enviarAlEscritor(imagen, cliente);
                imagen = null;
            } catch (RuntimeException error) {
                LOGGER.error("No se pudo convertir el búfer GPU en una imagen PNG.", error);
                if (imagen != null) {
                    imagen.close();
                }
                liberarCaptura();
            }
        }
    }

    private static boolean reservarCaptura() {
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

    private static void liberarCaptura() {
        CAPTURAS_PENDIENTES.decrementAndGet();
    }

    private static boolean prepararResolucion(int ancho, int alto) {
        if (anchoPool == ancho && altoPool == alto) {
            return true;
        }

        for (Ranura ranura : RANURAS) {
            if (ranura.enVuelo) {
                return false;
            }
        }

        liberarBuffers();
        anchoPool = ancho;
        altoPool = alto;
        return true;
    }

    private static Ranura obtenerRanuraLibre(long bytes) {
        for (Ranura ranura : RANURAS) {
            if (ranura.buffer != null && !ranura.enVuelo) {
                return ranura;
            }
        }

        for (Ranura ranura : RANURAS) {
            if (ranura.buffer == null && !ranura.enVuelo) {
                if (bytesAsignados + bytes > MAX_BYTES_TOTALES) {
                    return null;
                }

                ranura.buffer = RenderSystem.getDevice().createBuffer(
                        () -> "Capturador Minecraft lectura " + anchoPool + "x" + altoPool,
                        GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
                        bytes
                );
                bytesAsignados += bytes;
                return ranura;
            }
        }

        return null;
    }

    private static void enviarAlEscritor(NativeImage imagen, Minecraft cliente) {
        try {
            ESCRITOR_PNG.execute(() -> guardarImagen(imagen, cliente));
        } catch (RejectedExecutionException error) {
            imagen.close();
            liberarCaptura();
            LOGGER.warn("Captura omitida: la cola PNG experimental está llena.");
        }
    }

    private static void guardarImagen(NativeImage imagen, Minecraft cliente) {
        Path archivo = null;
        try {
            Path directorio = cliente.gameDirectory.toPath()
                    .resolve("screenshots")
                    .resolve("CapturadorMinecraft");

            archivo = crearArchivoUnico(directorio);
            imagen.writeToFile(archivo);

            LOGGER.debug(
                    "Captura experimental guardada: {} ({} × {}).",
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
            LOGGER.error("No se pudo guardar la captura PNG experimental.", error);
        } finally {
            imagen.close();
            liberarCaptura();
        }
    }

    private static Path crearArchivoUnico(Path directorio) throws IOException {
        Files.createDirectories(directorio);
        String marcaTiempo = LocalDateTime.now().format(FORMATO_FECHA);

        while (true) {
            long numero = SECUENCIA_ARCHIVOS.incrementAndGet();
            String nombre = String.format(
                    Locale.ROOT,
                    "captura_%s_exp_%04d.png",
                    marcaTiempo,
                    numero
            );
            Path candidato = directorio.resolve(nombre);

            try {
                return Files.createFile(candidato);
            } catch (FileAlreadyExistsException ignorado) {
                // Se prueba con el siguiente número sin sobrescribir archivos.
            }
        }
    }

    private static void finalizarRanuraConError(
            Ranura ranura,
            String mensaje,
            RuntimeException error
    ) {
        if (ranura.valla != null) {
            try {
                ranura.valla.close();
            } catch (RuntimeException cierre) {
                error.addSuppressed(cierre);
            }
        }
        ranura.valla = null;
        ranura.enVuelo = false;
        liberarCaptura();
        LOGGER.error(mensaje, error);
    }

    /**
     * Libera las ranuras que no tengan una copia GPU pendiente al cerrar.
     * Las transferencias restantes se dejan al proceso de cierre del backend.
     */
    public static void cerrar(Minecraft cliente) {
        ESCRITOR_PNG.shutdown();

        if (!RenderSystem.isOnRenderThread()) {
            LOGGER.warn("El cliente se cerró fuera del hilo de renderizado; el backend liberará los recursos GPU restantes.");
            return;
        }

        for (Ranura ranura : RANURAS) {
            if (ranura.valla != null) {
                boolean completada;
                try {
                    completada = ranura.valla.awaitCompletion(0L);
                } catch (RuntimeException ignorado) {
                    completada = false;
                }

                if (!completada) {
                    continue;
                }

                ranura.valla.close();
                ranura.valla = null;
                ranura.enVuelo = false;
            }

            if (ranura.buffer != null && !ranura.enVuelo) {
                ranura.buffer.close();
                ranura.buffer = null;
            }
        }

        bytesAsignados = 0L;
        anchoPool = -1;
        altoPool = -1;
    }

    private static void liberarBuffers() {
        for (Ranura ranura : RANURAS) {
            if (ranura.buffer != null) {
                ranura.buffer.close();
                ranura.buffer = null;
            }
            ranura.valla = null;
            ranura.enVuelo = false;
            ranura.ancho = 0;
            ranura.alto = 0;
        }

        bytesAsignados = 0L;
    }
}
