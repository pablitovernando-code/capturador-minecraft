package es.roy.capturadorminecraft;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.CommandEncoder;
import com.mojang.renderpearl.api.commands.GpuFence;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.GpuTexture;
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
 * Motor alternativo experimental para Minecraft 26.4.1.
 * Reutiliza búferes de lectura GPU y consulta una valla sin bloquear.
 * La codificación y escritura PNG se ejecutan en un trabajador independiente.
 *
 * Está desactivado por defecto y necesita validación visual y de rendimiento.
 */
public final class MotorCapturaExperimental {
    private static final Logger LOGGER =
            LoggerFactory.getLogger("capturador_minecraft/experimental");

    private static final DateTimeFormatter FORMATO_FECHA =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT);

    private static final int MAX_RANURAS = 2;
    private static final int MAX_CAPTURAS_PENDIENTES = 2;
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
    private static GpuDevice dispositivoPool;
    private static boolean cerrando;

    private MotorCapturaExperimental() {
    }

    private static final class Ranura {
        private GpuBuffer buffer;
        private GpuFence valla;
        private boolean enVuelo;
        private boolean invalidada;
        private long capacidad;
        private int ancho;
        private int alto;
        private Path directorio;
    }

    /** Debe invocarse desde el hilo gráfico. */
    public static void solicitarCaptura(Minecraft cliente) {
        if (cerrando) {
            return;
        }

        if (!RenderSystem.isOnRenderThread()) {
            LOGGER.warn("La solicitud experimental llegó fuera del hilo gráfico; se usará la captura estable.");
            ServicioCapturas.solicitarCaptura(cliente);
            return;
        }

        RenderTarget objetivo;
        GpuTexture textura;
        GpuDevice dispositivo;
        try {
            objetivo = AdaptadorRenderPrincipal.obtener(cliente);
            textura = objetivo == null ? null : objetivo.getColorTexture();
            dispositivo = RenderSystem.getDevice();
        } catch (RuntimeException error) {
            LOGGER.warn("No se pudo consultar el objetivo o dispositivo gráfico; se usará la captura estable.", error);
            ServicioCapturas.solicitarCaptura(cliente);
            return;
        }

        if (textura == null
                || textura.isClosed()
                || textura.getFormat() != GpuFormat.RGBA8_UNORM
                || (textura.usage() & GpuTexture.USAGE_COPY_SRC) == 0) {
            LOGGER.warn("La textura principal no permite una copia RGBA8 compatible; se usará la captura estable.");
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
            LOGGER.warn("Las dimensiones no son compatibles con el prototipo; se usará la captura estable.", error);
            ServicioCapturas.solicitarCaptura(cliente);
            return;
        }

        if (bytes > MAX_BYTES_POR_RANURA) {
            LOGGER.warn(
                    "La imagen requiere {} MiB y supera el límite experimental; se usará la captura estable.",
                    bytes / (1024.0 * 1024.0)
            );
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
            if (!prepararPool(ancho, alto, dispositivo)) {
                liberarCaptura();
                LOGGER.warn("Hay una transferencia anterior usando el pool gráfico; se usará la captura estable.");
                ServicioCapturas.solicitarCaptura(cliente);
                return;
            }

            ranura = obtenerRanuraLibre(bytes, dispositivo);
            if (ranura == null) {
                liberarCaptura();
                LOGGER.warn("No hay una ranura de lectura libre; se usará la captura estable.");
                ServicioCapturas.solicitarCaptura(cliente);
                return;
            }

            CommandEncoder encoder = dispositivo.createCommandEncoder();
            encoder.copyTextureToBuffer(textura, ranura.buffer, 0L, 0);
            vallaCreada = encoder.createFence();
            encoder.submit();

            ranura.valla = vallaCreada;
            ranura.ancho = ancho;
            ranura.alto = alto;
            ranura.directorio = directorioCapturas(cliente);
            ranura.enVuelo = true;
        } catch (RuntimeException error) {
            if (vallaCreada != null) {
                cerrarValla(vallaCreada);
            }
            if (ranura != null) {
                ranura.valla = null;
                ranura.enVuelo = false;
                ranura.invalidada = true;
            }

            liberarCaptura();
            LOGGER.error("Falló la copia GPU experimental; se usará la captura estable.", error);
            ServicioCapturas.solicitarCaptura(cliente);
        }
    }

    /**
     * Consulta las vallas sin espera. Solo mapea el búfer después de confirmar
     * que la copia de textura ha finalizado.
     */
    public static void procesarCapturasPendientes(Minecraft cliente) {
        if (cerrando || !RenderSystem.isOnRenderThread()) {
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
                finalizarRanuraConError(ranura, "No se pudo consultar la valla de GPU.", error, cliente);
                continue;
            }

            if (!completada) {
                continue;
            }

            GpuFence vallaTerminada = ranura.valla;
            ranura.valla = null;
            ranura.enVuelo = false;
            cerrarValla(vallaTerminada);

            NativeImage imagen = null;
            try {
                if (ranura.buffer == null || ranura.buffer.isClosed() || ranura.invalidada) {
                    throw new IllegalStateException("El búfer de lectura dejó de estar disponible.");
                }

                long bytesImagen = Math.multiplyExact(
                        Math.multiplyExact((long) ranura.ancho, (long) ranura.alto),
                        4L
                );

                if (ranura.buffer.size() < bytesImagen
                        || (ranura.buffer.usage() & GpuBuffer.USAGE_MAP_READ) == 0) {
                    throw new IllegalStateException("El búfer no tiene tamaño o permisos de lectura suficientes.");
                }

                imagen = new NativeImage(ranura.ancho, ranura.alto, false);
                try (GpuBufferSlice.MappedView mapeado = ranura.buffer.map(true, false)) {
                    ByteBuffer origen = mapeado.data().slice();
                    if (!origen.isDirect() || (long) origen.remaining() < bytesImagen) {
                        throw new IllegalStateException(
                                "El búfer mapeado no es directo o contiene menos bytes de los esperados."
                        );
                    }

                    /*
                     * RGBA8_UNORM y NativeImage RGBA usan cuatro bytes por
                     * píxel. El ancho * 4 también cumple alineación de 4 bytes.
                     * La orientación visual todavía requiere prueba real en
                     * Vulkan y OpenGL.
                     */
                    MemoryUtil.memCopy(
                            MemoryUtil.memAddress(origen),
                            imagen.getPointer(),
                            bytesImagen
                    );
                }

                enviarAlEscritor(imagen, ranura.directorio);
                imagen = null;
            } catch (RuntimeException error) {
                LOGGER.error("No se pudo convertir el búfer GPU en una imagen PNG; se repetirá por la ruta estable.", error);
                if (imagen != null) {
                    imagen.close();
                }
                ranura.invalidada = true;
                liberarCaptura();
                ServicioCapturas.solicitarCaptura(cliente);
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

    private static Path directorioCapturas(Minecraft cliente) {
        return cliente.gameDirectory.toPath()
                .resolve("screenshots")
                .resolve("CapturadorMinecraft");
    }

    private static boolean prepararPool(int ancho, int alto, GpuDevice dispositivo) {
        boolean cambios = anchoPool != ancho
                || altoPool != alto
                || dispositivoPool != dispositivo;

        for (Ranura ranura : RANURAS) {
            if (ranura.invalidada || (ranura.buffer != null && ranura.buffer.isClosed())) {
                cambios = true;
            }
        }

        if (!cambios) {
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
        dispositivoPool = dispositivo;
        return true;
    }

    private static Ranura obtenerRanuraLibre(long bytes, GpuDevice dispositivo) {
        for (Ranura ranura : RANURAS) {
            if (ranura.enVuelo) {
                continue;
            }

            if (ranura.invalidada || (ranura.buffer != null && ranura.buffer.isClosed())) {
                liberarBuffer(ranura);
            }

            if (ranura.buffer != null) {
                boolean puedeReutilizar = ranura.buffer.size() >= bytes
                        && (ranura.buffer.usage() & GpuBuffer.USAGE_MAP_READ) != 0
                        && (ranura.buffer.usage() & GpuBuffer.USAGE_COPY_DST) != 0;

                if (puedeReutilizar) {
                    return ranura;
                }
                liberarBuffer(ranura);
            }
        }

        for (Ranura ranura : RANURAS) {
            if (ranura.buffer != null || ranura.enVuelo) {
                continue;
            }

            if (bytesAsignados + bytes > MAX_BYTES_TOTALES) {
                return null;
            }

            GpuBuffer buffer = dispositivo.createBuffer(
                    () -> "Capturador Minecraft lectura " + anchoPool + "x" + altoPool,
                    GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
                    bytes
            );

            if (buffer == null
                    || buffer.isClosed()
                    || buffer.size() < bytes
                    || (buffer.usage() & GpuBuffer.USAGE_MAP_READ) == 0
                    || (buffer.usage() & GpuBuffer.USAGE_COPY_DST) == 0) {
                if (buffer != null && !buffer.isClosed()) {
                    buffer.close();
                }
                throw new IllegalStateException("El dispositivo creó un búfer incompatible.");
            }

            ranura.buffer = buffer;
            ranura.capacidad = buffer.size();
            ranura.invalidada = false;
            bytesAsignados += ranura.capacidad;
            return ranura;
        }

        return null;
    }

    private static void enviarAlEscritor(NativeImage imagen, Path directorio) {
        try {
            ESCRITOR_PNG.execute(() -> guardarImagen(imagen, directorio));
        } catch (RejectedExecutionException error) {
            imagen.close();
            liberarCaptura();
            LOGGER.warn("Captura omitida: la cola PNG experimental está llena.");
        }
    }

    private static void guardarImagen(NativeImage imagen, Path directorio) {
        Path archivo = null;
        try {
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
                // Prueba el siguiente número sin sobrescribir una captura previa.
            }
        }
    }

    private static void finalizarRanuraConError(
            Ranura ranura,
            String mensaje,
            RuntimeException error,
            Minecraft cliente
    ) {
        if (ranura.valla != null) {
            cerrarValla(ranura.valla);
        }
        ranura.valla = null;
        ranura.enVuelo = false;
        ranura.invalidada = true;
        liberarCaptura();
        LOGGER.error(mensaje + " Se recurrirá a la captura estable.", error);
        ServicioCapturas.solicitarCaptura(cliente);
    }

    private static void cerrarValla(GpuFence valla) {
        try {
            valla.close();
        } catch (RuntimeException error) {
            LOGGER.warn("No se pudo liberar una valla GPU.", error);
        }
    }

    private static void liberarBuffer(Ranura ranura) {
        if (ranura.enVuelo) {
            return;
        }

        if (ranura.buffer != null) {
            try {
                if (!ranura.buffer.isClosed()) {
                    ranura.buffer.close();
                }
            } catch (RuntimeException error) {
                LOGGER.warn("No se pudo liberar un búfer GPU invalidado.", error);
            }
            bytesAsignados = Math.max(0L, bytesAsignados - ranura.capacidad);
        }

        ranura.buffer = null;
        ranura.capacidad = 0L;
        ranura.invalidada = false;
        ranura.ancho = 0;
        ranura.alto = 0;
        ranura.directorio = null;
    }

    /**
     * Espera de forma limitada al escritor PNG y libera solo los recursos
     * gráficos sin transferencias pendientes. El backend gestiona lo restante.
     */
    public static void cerrar(Minecraft cliente) {
        if (cerrando) {
            return;
        }
        cerrando = true;

        ESCRITOR_PNG.shutdown();
        try {
            if (!ESCRITOR_PNG.awaitTermination(5, TimeUnit.SECONDS)) {
                LOGGER.warn(
                        "El escritor PNG experimental sigue ocupado al cerrar (activas={}, en cola={}).",
                        ESCRITOR_PNG.getActiveCount(),
                        ESCRITOR_PNG.getQueue().size()
                );
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Se interrumpió la espera del escritor PNG experimental.", error);
        }

        if (!RenderSystem.isOnRenderThread()) {
            LOGGER.warn("El cliente se cerró fuera del hilo gráfico; el backend liberará los recursos GPU restantes.");
            return;
        }

        int transferenciasPendientes = 0;
        for (Ranura ranura : RANURAS) {
            if (ranura.enVuelo && ranura.valla != null) {
                boolean completada;
                try {
                    completada = ranura.valla.awaitCompletion(0L);
                } catch (RuntimeException error) {
                    completada = false;
                }

                if (!completada) {
                    transferenciasPendientes++;
                    continue;
                }

                cerrarValla(ranura.valla);
                ranura.valla = null;
                ranura.enVuelo = false;
                liberarCaptura();
            }

            if (!ranura.enVuelo) {
                liberarBuffer(ranura);
            } else {
                transferenciasPendientes++;
            }
        }

        anchoPool = -1;
        altoPool = -1;
        dispositivoPool = null;

        if (transferenciasPendientes > 0) {
            LOGGER.warn(
                    "Quedaban {} transferencias GPU pendientes al cerrar; se dejan al cierre del backend.",
                    transferenciasPendientes
            );
        }
    }

    private static void liberarBuffers() {
        for (Ranura ranura : RANURAS) {
            if (ranura.valla != null) {
                cerrarValla(ranura.valla);
                ranura.valla = null;
            }
            ranura.enVuelo = false;
            liberarBuffer(ranura);
        }

        bytesAsignados = 0L;
        dispositivoPool = null;
    }
}
