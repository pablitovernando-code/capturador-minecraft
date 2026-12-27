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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Motor alternativo experimental para Minecraft 26.4.1.
 * Reutiliza búferes de lectura GPU, consulta una valla sin bloquear y guarda
 * PNG en segundo plano. Permanece desactivado por defecto hasta validarse
 * visualmente y medirse frente a la captura vanilla.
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
    private static boolean motorDeshabilitado;

    private MotorCapturaExperimental() {
    }

    /**
     * Una reserva por captura. Evita decrementar dos veces el contador si
     * coinciden un error de conversión, un rechazo de cola o el cierre.
     */
    private static final class Solicitud {
        private final AtomicBoolean liberada = new AtomicBoolean();

        private void liberar() {
            if (liberada.compareAndSet(false, true)) {
                CAPTURAS_PENDIENTES.decrementAndGet();
            }
        }
    }

    private static final class Ranura {
        private GpuBuffer buffer;
        private GpuFence valla;
        private Solicitud solicitud;
        private boolean enVuelo;
        private boolean invalidada;
        private long capacidad;
        private boolean capacidadContabilizada;
        private int ancho;
        private int alto;
        private Path directorio;
    }

    /** Debe invocarse desde el hilo gráfico. */
    public static void solicitarCaptura(Minecraft cliente) {
        if (cerrando) {
            return;
        }

        if (motorDeshabilitado) {
            ServicioCapturas.solicitarCaptura(cliente);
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

        Solicitud solicitud = new Solicitud();
        Ranura ranura = null;
        GpuFence vallaCreada = null;
        boolean copiaSolicitada = false;

        try {
            if (!prepararPool(ancho, alto, dispositivo)) {
                solicitud.liberar();
                LOGGER.warn("Hay una transferencia anterior usando el pool gráfico; se usará la captura estable.");
                ServicioCapturas.solicitarCaptura(cliente);
                return;
            }

            ranura = obtenerRanuraLibre(bytes, dispositivo);
            if (ranura == null) {
                solicitud.liberar();
                LOGGER.warn("No hay una ranura de lectura libre; se usará la captura estable.");
                ServicioCapturas.solicitarCaptura(cliente);
                return;
            }

            CommandEncoder encoder = dispositivo.createCommandEncoder();

            /*
             * Desde que se invoca copyTextureToBuffer, se trata el búfer como
             * potencialmente utilizado. Ante una excepción ambigua se pone
             * en cuarentena y no se reutiliza ni se libera prematuramente.
             */
            copiaSolicitada = true;
            encoder.copyTextureToBuffer(textura, ranura.buffer, 0L, 0);
            vallaCreada = encoder.createFence();
            if (vallaCreada == null) {
                throw new IllegalStateException("El dispositivo no devolvió una valla GPU.");
            }

            ranura.valla = vallaCreada;
            ranura.solicitud = solicitud;
            ranura.ancho = ancho;
            ranura.alto = alto;
            ranura.directorio = directorioCapturas(cliente);
            ranura.enVuelo = true;

            encoder.submit();
        } catch (RuntimeException error) {
            if (ranura != null) {
                if (copiaSolicitada) {
                    /*
                     * No podemos asegurar si el backend llegó a enviar la
                     * copia. Se conserva el búfer y la valla hasta que cierre
                     * el backend; no se mapea, reutiliza ni destruye.
                     */
                    ranura.valla = vallaCreada;
                    ranura.solicitud = null;
                    ranura.enVuelo = true;
                    ranura.invalidada = true;
                    motorDeshabilitado = true;
                } else {
                    if (vallaCreada != null) {
                        cerrarValla(vallaCreada);
                    }
                    ranura.solicitud = null;
                    ranura.valla = null;
                    ranura.enVuelo = false;
                    ranura.invalidada = true;
                }
            }

            solicitud.liberar();
            LOGGER.error("Falló la preparación o el envío de la copia GPU experimental; se usará la captura estable.", error);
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

        if (motorDeshabilitado) {
            limpiarCuarentenaSegura(cliente);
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
                deshabilitarPorFalloDeValla(ranura, error, cliente);
                return;
            }

            if (!completada) {
                continue;
            }

            GpuFence vallaTerminada = ranura.valla;
            Solicitud solicitud = ranura.solicitud;
            if (!cerrarValla(vallaTerminada)) {
                deshabilitarPorFalloDeValla(
                        ranura,
                        new IllegalStateException("No se pudo liberar una valla GPU ya completada."),
                        cliente
                );
                return;
            }
            ranura.valla = null;
            ranura.solicitud = null;
            ranura.enVuelo = false;

            NativeImage imagen = null;
            try {
                if (solicitud == null) {
                    throw new IllegalStateException("La solicitud asociada a la ranura ya no está disponible.");
                }
                if (ranura.buffer == null || ranura.buffer.isClosed() || ranura.invalidada) {
                    throw new IllegalStateException("El búfer de lectura dejó de estar disponible.");
                }

                long bytesImagen = Math.multiplyExact(
                        Math.multiplyExact((long) ranura.ancho, (long) ranura.alto),
                        4L
                );

                if (ranura.buffer.size() < bytesImagen
                        || (ranura.buffer.usage() & GpuBuffer.USAGE_MAP_READ) == 0
                        || (ranura.buffer.usage() & GpuBuffer.USAGE_COPY_DST) == 0) {
                    throw new IllegalStateException("El búfer no tiene tamaño o permisos suficientes.");
                }

                imagen = new NativeImage(
                        NativeImage.Format.RGBA,
                        ranura.ancho,
                        ranura.alto,
                        false
                );

                try (GpuBufferSlice.MappedView mapeado = ranura.buffer.map(true, false)) {
                    ByteBuffer origen = mapeado.data().slice();
                    if (!origen.isDirect() || (long) origen.remaining() < bytesImagen) {
                        throw new IllegalStateException(
                                "El búfer mapeado no es directo o contiene menos bytes de los esperados."
                        );
                    }

                    /*
                     * La captura vanilla invierte verticalmente las filas y
                     * fuerza el alfa a 255. Aquí solo copiamos las filas con
                     * memCopy; el ajuste del alfa se hace en el trabajador PNG
                     * para evitar un bucle por píxel en el hilo del juego.
                     *
                     * RGBA8_UNORM y NativeImage.Format.RGBA comparten el
                     * orden de canales. Para RGBA, width * 4 también satisface
                     * la alineación de filas de OpenGL y Vulkan.
                     */
                    copiarFilasComoCapturaVanilla(
                            origen,
                            imagen.getPointer(),
                            ranura.ancho,
                            ranura.alto
                    );
                }

                enviarAlEscritor(imagen, ranura.directorio, solicitud);
                imagen = null;
            } catch (RuntimeException error) {
                LOGGER.error("No se pudo convertir el búfer GPU en una imagen PNG; se repetirá por la ruta estable.", error);
                if (imagen != null) {
                    imagen.close();
                }
                ranura.invalidada = true;
                if (solicitud != null) {
                    solicitud.liberar();
                }
                ServicioCapturas.solicitarCaptura(cliente);
            }
        }
    }

    /**
     * Convierte la disposición de lectura GPU al orden de NativeImage:
     * invierte filas sin crear arrays temporales. El alfa se ajusta en el
     * trabajador PNG para no cargar el hilo del juego con trabajo por píxel.
     */
    private static void copiarFilasComoCapturaVanilla(
            ByteBuffer origen,
            long destino,
            int ancho,
            int alto
    ) {
        long bytesPorFila = Math.multiplyExact((long) ancho, 4L);
        long direccionOrigen = MemoryUtil.memAddress(origen);

        for (int y = 0; y < alto; y++) {
            long origenFila = direccionOrigen + (long) y * bytesPorFila;
            long destinoFila = destino + (long) (alto - 1 - y) * bytesPorFila;

            MemoryUtil.memCopy(origenFila, destinoFila, bytesPorFila);
        }
    }

    /**
     * Se ejecuta en el trabajador PNG: evita recorrer todos los píxeles
     * en el hilo del juego después de copiar la lectura de la GPU.
     */
    private static void forzarAlfaOpaco(NativeImage imagen) {
        long pixeles = Math.multiplyExact((long) imagen.getWidth(), (long) imagen.getHeight());
        long inicio = imagen.getPointer();
        for (long indice = 0; indice < pixeles; indice++) {
            MemoryUtil.memPutByte(inicio + indice * 4L + 3L, (byte) 0xFF);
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
            if (ranura.enVuelo || ranura.valla != null) {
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
            if (ranura.enVuelo || ranura.valla != null) {
                continue;
            }

            if (ranura.invalidada || (ranura.buffer != null && ranura.buffer.isClosed())) {
                if (!liberarBuffer(ranura)) {
                    throw new IllegalStateException("No se pudo liberar una ranura GPU invalidada.");
                }
            }

            if (ranura.buffer != null) {
                boolean puedeReutilizar = ranura.buffer.size() >= bytes
                        && (ranura.buffer.usage() & GpuBuffer.USAGE_MAP_READ) != 0
                        && (ranura.buffer.usage() & GpuBuffer.USAGE_COPY_DST) != 0;

                if (puedeReutilizar) {
                    return ranura;
                }
                if (!liberarBuffer(ranura)) {
                    throw new IllegalStateException("No se pudo liberar una ranura GPU incompatible.");
                }
            }
        }

        for (Ranura ranura : RANURAS) {
            if (ranura.buffer != null || ranura.enVuelo || ranura.valla != null) {
                continue;
            }

            if (bytesAsignados > MAX_BYTES_TOTALES - bytes) {
                return null;
            }

            GpuBuffer buffer = dispositivo.createBuffer(
                    () -> "Capturador Minecraft lectura " + anchoPool + "x" + altoPool,
                    GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
                    bytes
            );
            if (buffer == null) {
                throw new IllegalStateException("El dispositivo no devolvió un búfer GPU.");
            }

            // Registrar la referencia antes de consultar el backend para no perderla si falla.
            ranura.buffer = buffer;
            try {
                if (buffer.isClosed()) {
                    ranura.buffer = null;
                    throw new IllegalStateException("El dispositivo devolvió un búfer ya cerrado.");
                }

                ranura.capacidad = buffer.size();
                int usos = buffer.usage();
                if (ranura.capacidad < bytes
                        || (usos & GpuBuffer.USAGE_MAP_READ) == 0
                        || (usos & GpuBuffer.USAGE_COPY_DST) == 0) {
                    if (!liberarBuffer(ranura)) {
                        throw new IllegalStateException("No se pudo liberar un búfer GPU incompatible.");
                    }
                    throw new IllegalStateException("El dispositivo creó un búfer incompatible.");
                }

                if (ranura.capacidad > MAX_BYTES_POR_RANURA
                        || bytesAsignados > MAX_BYTES_TOTALES - ranura.capacidad) {
                    if (!liberarBuffer(ranura)) {
                        throw new IllegalStateException("No se pudo liberar un búfer que excedía el límite de memoria.");
                    }
                    return null;
                }

                ranura.capacidadContabilizada = true;
                bytesAsignados += ranura.capacidad;
                ranura.invalidada = false;
                return ranura;
            } catch (RuntimeException error) {
                if (ranura.buffer != null && !ranura.capacidadContabilizada) {
                    ranura.invalidada = true;
                    if (ranura.capacidad > 0L) {
                        // La memoria sigue asignada: se contabiliza hasta que pueda liberarse.
                        ranura.capacidadContabilizada = true;
                        bytesAsignados += ranura.capacidad;
                    }
                    motorDeshabilitado = true;
                }
                throw error;
            }
        }

        return null;
    }

    private static void enviarAlEscritor(
            NativeImage imagen,
            Path directorio,
            Solicitud solicitud
    ) {
        try {
            ESCRITOR_PNG.execute(() -> guardarImagen(imagen, directorio, solicitud));
        } catch (RejectedExecutionException error) {
            imagen.close();
            solicitud.liberar();
            LOGGER.warn("Captura omitida: la cola PNG experimental está llena.");
        }
    }

    private static void guardarImagen(
            NativeImage imagen,
            Path directorio,
            Solicitud solicitud
    ) {
        Path archivo = null;
        try {
            forzarAlfaOpaco(imagen);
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
            solicitud.liberar();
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

    /**
     * Si consultar la valla falla, no sabemos si la GPU sigue usando el
     * búfer. Se desactiva el motor y se conserva la ranura en cuarentena
     * hasta el cierre del backend; nunca se cierra ni reutiliza a ciegas.
     */
    private static void limpiarCuarentenaSegura(Minecraft cliente) {
        for (Ranura ranura : RANURAS) {
            if (ranura.solicitud != null) {
                ranura.solicitud.liberar();
                ranura.solicitud = null;
                ServicioCapturas.solicitarCaptura(cliente);
            }

            if (ranura.enVuelo && ranura.valla != null) {
                boolean completada;
                try {
                    completada = ranura.valla.awaitCompletion(0L);
                } catch (RuntimeException ignorado) {
                    // Se conserva: no se puede demostrar que la GPU haya terminado.
                    continue;
                }

                if (!completada || !cerrarValla(ranura.valla)) {
                    continue;
                }
                ranura.valla = null;
                ranura.enVuelo = false;
            }

            if (!ranura.enVuelo && ranura.valla == null && ranura.buffer != null) {
                liberarBuffer(ranura);
            }
        }
    }

    private static void deshabilitarPorFalloDeValla(
            Ranura ranura,
            RuntimeException error,
            Minecraft cliente
    ) {
        motorDeshabilitado = true;
        ranura.invalidada = true;

        LOGGER.error(
                "Falló la consulta o liberación de una valla GPU. El motor experimental queda deshabilitado; las solicitudes pendientes se reintentan por la ruta estable y los recursos no verificables permanecen en cuarentena.",
                error
        );
        limpiarCuarentenaSegura(cliente);
    }

    private static boolean cerrarValla(GpuFence valla) {
        try {
            valla.close();
            return true;
        } catch (RuntimeException error) {
            LOGGER.warn("No se pudo liberar una valla GPU.", error);
            return false;
        }
    }

    private static boolean liberarBuffer(Ranura ranura) {
        if (ranura.enVuelo || ranura.valla != null) {
            return false;
        }

        if (ranura.buffer != null) {
            try {
                if (!ranura.buffer.isClosed()) {
                    ranura.buffer.close();
                }
            } catch (RuntimeException error) {
                // No se pierde la referencia: el búfer queda retenido para un reintento seguro.
                ranura.invalidada = true;
                motorDeshabilitado = true;
                LOGGER.error("No se pudo liberar un búfer GPU; se conserva en cuarentena.", error);
                return false;
            }
            if (ranura.capacidadContabilizada) {
                bytesAsignados = Math.max(0L, bytesAsignados - ranura.capacidad);
            }
        }

        ranura.buffer = null;
        ranura.capacidad = 0L;
        ranura.capacidadContabilizada = false;
        ranura.invalidada = false;
        ranura.ancho = 0;
        ranura.alto = 0;
        ranura.directorio = null;
        return true;
    }

    /**
     * Espera de forma limitada al escritor PNG y libera solo los recursos
     * gráficos cuya transferencia ya se ha completado. Si la valla no se
     * puede consultar, el backend se encarga de la limpieza final.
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
                    LOGGER.warn("No se pudo consultar una valla durante el cierre; el recurso se deja al backend.", error);
                }

                if (!completada) {
                    transferenciasPendientes++;
                    continue;
                }

                if (!cerrarValla(ranura.valla)) {
                    transferenciasPendientes++;
                    continue;
                }
                ranura.valla = null;
                ranura.enVuelo = false;
                if (ranura.solicitud != null) {
                    ranura.solicitud.liberar();
                    ranura.solicitud = null;
                }
            }

            if (!ranura.enVuelo && ranura.valla == null) {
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
                    "Quedaban {} transferencias GPU pendientes o no verificables al cerrar; sus recursos se dejan al cierre del backend.",
                    transferenciasPendientes
            );
        }
    }

    private static void liberarBuffers() {
        for (Ranura ranura : RANURAS) {
            if (ranura.enVuelo || ranura.valla != null) {
                throw new IllegalStateException(
                        "No se puede reconstruir el pool mientras haya transferencias GPU pendientes."
                );
            }
        }

        for (Ranura ranura : RANURAS) {
            if (!liberarBuffer(ranura)) {
                throw new IllegalStateException(
                        "No se pudo liberar con seguridad una ranura del pool gráfico."
                );
            }
        }

        bytesAsignados = 0L;
        dispositivoPool = null;
    }
}
