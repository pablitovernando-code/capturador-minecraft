package es.roy.capturadorminecraft;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.pipeline.RenderTarget;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import org.lwjgl.stb.STBImageWrite;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Benchmark opt-in de formatos para Minecraft 26.4.x.
 *
 * Captura una sola imagen mediante la API de Minecraft y entrega exactamente
 * los mismos píxeles a todos los codificadores. No cambia el comportamiento
 * normal de F9 ni el formato PNG de producción.
 */
public final class ComparadorFormatos {
    private static final Logger LOGGER =
            LoggerFactory.getLogger("capturador_minecraft/benchmark_formatos");

    private static final boolean ACTIVADO =
            Boolean.getBoolean("capturador.benchmarkFormatos");

    private static final int CALENTAMIENTOS = 2;
    private static final int REPETICIONES = 20;
    private static final int BYTES_POR_PIXEL = 4;
    private static final DateTimeFormatter FORMATO_FECHA =
            DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss_SSS", Locale.ROOT);

    private static final AtomicBoolean EN_CURSO = new AtomicBoolean();
    private static final AtomicBoolean CERRANDO = new AtomicBoolean();

    private static final ThreadPoolExecutor TRABAJADOR =
            new ThreadPoolExecutor(
                    1,
                    1,
                    0L,
                    TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(1),
                    tarea -> {
                        Thread hilo = new Thread(tarea, "Capturador-Minecraft-Benchmark");
                        hilo.setDaemon(true);
                        return hilo;
                    },
                    new ThreadPoolExecutor.AbortPolicy()
            );

    @FunctionalInterface
    private interface Codificador {
        void codificar(NativeImage imagen, Path salida) throws Exception;
    }

    private record Variante(String nombre, String extension, Codificador codificador) {
    }

    private static final class Resultado {
        private final Variante variante;
        private final Path archivo;
        private final List<Long> tiemposPared = new ArrayList<>(REPETICIONES);
        private final List<Long> tiemposCpu = new ArrayList<>(REPETICIONES);
        private long bytes;

        private Resultado(Variante variante, Path directorio) {
            this.variante = variante;
            this.archivo = directorio.resolve("captura_" + variante.nombre() + "." + variante.extension());
        }
    }

    private ComparadorFormatos() {
    }

    public static boolean estaActivado() {
        return ACTIVADO;
    }

    /** Debe invocarse desde el hilo del cliente. */
    public static void solicitar(Minecraft cliente) {
        if (!ACTIVADO || CERRANDO.get()) {
            return;
        }

        if (!EN_CURSO.compareAndSet(false, true)) {
            LOGGER.warn("El benchmark de formatos ya está en curso; se ignora esta solicitud.");
            return;
        }

        try {
            RenderTarget objetivo = AdaptadorRenderPrincipal.obtener(cliente);
            if (objetivo == null) {
                throw new IllegalStateException("El objetivo principal de renderizado no está disponible.");
            }

            Path directorioBase = cliente.gameDirectory.toPath()
                    .resolve("screenshots")
                    .resolve("CapturadorMinecraft")
                    .resolve("benchmarks");

            Screenshot.takeScreenshot(objetivo, imagen -> entregarImagen(imagen, directorioBase));
        } catch (RuntimeException error) {
            EN_CURSO.set(false);
            LOGGER.error("No se pudo iniciar la captura de referencia del benchmark.", error);
        }
    }

    private static void entregarImagen(NativeImage imagen, Path directorioBase) {
        if (imagen == null) {
            EN_CURSO.set(false);
            LOGGER.error("Minecraft devolvió una imagen vacía para el benchmark.");
            return;
        }

        try {
            TRABAJADOR.execute(() -> ejecutarBenchmark(imagen, directorioBase));
        } catch (RejectedExecutionException error) {
            cerrarImagen(imagen);
            EN_CURSO.set(false);
            LOGGER.warn("El trabajador del benchmark no está disponible; se ha descartado la prueba.");
        }
    }

    private static void ejecutarBenchmark(NativeImage imagen, Path directorioBase) {
        try {
            if (imagen.format() != NativeImage.Format.RGBA) {
                throw new IllegalStateException(
                        "La captura de referencia no está en RGBA; formato recibido: " + imagen.format()
                );
            }

            int ancho = imagen.getWidth();
            int alto = imagen.getHeight();
            long bytesEsperados = Math.multiplyExact(
                    Math.multiplyExact((long) ancho, (long) alto),
                    BYTES_POR_PIXEL
            );
            if (bytesEsperados > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("La captura es demasiado grande para el benchmark.");
            }

            ByteBuffer pixeles = imagen.getPixelBytes().duplicate();
            if (!pixeles.isDirect() || pixeles.capacity() < bytesEsperados) {
                throw new IllegalStateException(
                        "NativeImage no devolvió un ByteBuffer directo con todos los píxeles."
                );
            }
            pixeles.position(0);
            pixeles.limit((int) bytesEsperados);

            boolean alfaOpaco = alfaEsOpaco(pixeles, ancho, alto);
            Path directorio = directorioBase.resolve(
                    "formatos_" + LocalDateTime.now().format(FORMATO_FECHA)
            );
            Files.createDirectories(directorio);

            List<Variante> variantes = crearVariantes(alfaOpaco);
            List<Resultado> resultados = new ArrayList<>(variantes.size());
            for (Variante variante : variantes) {
                resultados.add(new Resultado(variante, directorio));
            }

            LOGGER.info(
                    "Benchmark de formatos iniciado: {} × {}, alfa opaco={}, calentamientos={}, repeticiones={}, variantes={}.",
                    ancho, alto, alfaOpaco, CALENTAMIENTOS, REPETICIONES, variantes.size()
            );

            for (int vuelta = 0; vuelta < CALENTAMIENTOS; vuelta++) {
                for (Resultado resultado : resultados) {
                    resultado.variante.codificador().codificar(imagen, resultado.archivo);
                }
            }

            ThreadMXBean beanCpu = ManagementFactory.getThreadMXBean();
            boolean medirCpu = beanCpu.isCurrentThreadCpuTimeSupported()
                    && beanCpu.isThreadCpuTimeEnabled();

            for (int vuelta = 0; vuelta < REPETICIONES; vuelta++) {
                // Se rota el orden para que el mismo formato no mida siempre
                // con el SSD/CPU más frío o más caliente.
                for (int desplazamiento = 0; desplazamiento < resultados.size(); desplazamiento++) {
                    int indice = (vuelta + desplazamiento) % resultados.size();
                    Resultado resultado = resultados.get(indice);

                    long cpuInicio = medirCpu ? beanCpu.getCurrentThreadCpuTime() : -1L;
                    long inicio = System.nanoTime();
                    resultado.variante.codificador().codificar(imagen, resultado.archivo);
                    long fin = System.nanoTime();
                    long cpuFin = medirCpu ? beanCpu.getCurrentThreadCpuTime() : -1L;

                    resultado.tiemposPared.add(fin - inicio);
                    resultado.tiemposCpu.add(
                            medirCpu && cpuInicio >= 0L && cpuFin >= cpuInicio
                                    ? cpuFin - cpuInicio
                                    : -1L
                    );
                }
            }

            StringBuilder csv = new StringBuilder(
                    "formato,ancho,alto,repeticiones,mediana_ms,p95_ms,maximo_ms,mediana_cpu_ms,tamano_bytes\n"
            );

            for (Resultado resultado : resultados) {
                resultado.bytes = Files.size(resultado.archivo);
                double mediana = percentil(resultado.tiemposPared, 0.50);
                double p95 = percentil(resultado.tiemposPared, 0.95);
                double maximo = resultado.tiemposPared.stream()
                        .mapToLong(Long::longValue)
                        .max()
                        .orElse(0L) / 1_000_000.0;
                double medianaCpu = percentilValidos(resultado.tiemposCpu, 0.50);

                csv.append(String.format(
                        Locale.ROOT,
                        "%s,%d,%d,%d,%.3f,%.3f,%.3f,%.3f,%d%n",
                        resultado.variante.nombre(),
                        ancho,
                        alto,
                        REPETICIONES,
                        mediana,
                        p95,
                        maximo,
                        medianaCpu,
                        resultado.bytes
                ));

                LOGGER.info(
                        "Formato {}: mediana={} ms, p95={} ms, CPU mediana={} ms, tamaño={} bytes.",
                        resultado.variante.nombre(),
                        String.format(Locale.ROOT, "%.3f", mediana),
                        String.format(Locale.ROOT, "%.3f", p95),
                        String.format(Locale.ROOT, "%.3f", medianaCpu),
                        resultado.bytes
                );
            }

            Files.writeString(
                    directorio.resolve("resultados.csv"),
                    csv,
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE
            );
            Files.writeString(
                    directorio.resolve("LEEME.txt"),
                    "Benchmark de formatos Capturador de Minecraft 26.4.x\n"
                            + "Una única captura RGBA se reutilizó como entrada para todos los codificadores.\n"
                            + "Alfa completamente opaco: " + alfaOpaco + "\n"
                            + "Calentamientos por variante: " + CALENTAMIENTOS + "\n"
                            + "Repeticiones medidas por variante: " + REPETICIONES + "\n"
                            + "Los tiempos incluyen codificación y escritura al archivo.\n"
                            + "La columna mediana_cpu_ms mide CPU del hilo trabajador si la JVM lo permite; -1 indica que no está disponible.\n"
                            + "QOI se escribe directamente desde ByteBuffer y usa un búfer de salida de 8 KiB.\n"
                            + "RAW RGBA no incluye cabecera: ancho/alto/canales se registran aquí y en el CSV.\n"
                            + "JPEG es con pérdida. Los demás formatos de esta prueba son sin pérdida.\n",
                    StandardOpenOption.CREATE_NEW,
                    StandardOpenOption.WRITE
            );

            LOGGER.info("Benchmark terminado. Resultados y archivos de muestra: {}", directorio);
        } catch (Exception error) {
            LOGGER.error("El benchmark de formatos no pudo completarse.", error);
        } finally {
            cerrarImagen(imagen);
            EN_CURSO.set(false);
        }
    }

    private static List<Variante> crearVariantes(boolean alfaOpaco) {
        List<Variante> variantes = new ArrayList<>();
        variantes.add(new Variante(
                "PNG-STB-actual",
                "png",
                (imagen, salida) -> imagen.writeToFile(salida)
        ));
        variantes.add(new Variante(
                "QOI-RGBA",
                "qoi",
                (imagen, salida) -> escribirQoi(imagen, salida, 4)
        ));
        variantes.add(new Variante(
                "BMP-RGBA",
                "bmp",
                (imagen, salida) -> {
                    ByteBuffer datos = obtenerPixeles(imagen);
                    comprobarStb(
                            STBImageWrite.stbi_write_bmp(
                                    salida.toString(), imagen.getWidth(), imagen.getHeight(), 4, datos
                            ),
                            "BMP"
                    );
                }
        ));
        variantes.add(new Variante(
                "TGA-RGBA-configuracion-STB",
                "tga",
                (imagen, salida) -> {
                    ByteBuffer datos = obtenerPixeles(imagen);
                    comprobarStb(
                            STBImageWrite.stbi_write_tga(
                                    salida.toString(), imagen.getWidth(), imagen.getHeight(), 4, datos
                            ),
                            "TGA"
                    );
                }
        ));
        variantes.add(new Variante(
                "RAW-RGBA",
                "rgba",
                ComparadorFormatos::escribirRaw
        ));

        if (alfaOpaco) {
            variantes.add(new Variante(
                    "QOI-RGB",
                    "qoi",
                    (imagen, salida) -> escribirQoi(imagen, salida, 3)
            ));
            variantes.add(new Variante(
                    "JPG-q95",
                    "jpg",
                    (imagen, salida) -> escribirJpeg(imagen, salida, 95)
            ));
            variantes.add(new Variante(
                    "JPG-q90",
                    "jpg",
                    (imagen, salida) -> escribirJpeg(imagen, salida, 90)
            ));
        } else {
            LOGGER.warn("Se omiten QOI-RGB y JPEG: la imagen contiene alfa no opaco y esos formatos no lo conservan.");
        }

        return variantes;
    }

    private static ByteBuffer obtenerPixeles(NativeImage imagen) {
        ByteBuffer datos = imagen.getPixelBytes().duplicate();
        long longitud = Math.multiplyExact(
                Math.multiplyExact((long) imagen.getWidth(), (long) imagen.getHeight()),
                BYTES_POR_PIXEL
        );
        if (!datos.isDirect() || longitud > Integer.MAX_VALUE || datos.capacity() < longitud) {
            throw new IllegalStateException("El buffer RGBA de NativeImage no es válido para STB.");
        }
        datos.position(0);
        datos.limit((int) longitud);
        return datos;
    }

    private static void escribirJpeg(NativeImage imagen, Path salida, int calidad) throws IOException {
        ByteBuffer datos = obtenerPixeles(imagen);
        comprobarStb(
                STBImageWrite.stbi_write_jpg(
                        salida.toString(), imagen.getWidth(), imagen.getHeight(), 4, datos, calidad
                ),
                "JPEG calidad " + calidad
        );
    }

    private static void escribirRaw(NativeImage imagen, Path salida) throws IOException {
        ByteBuffer datos = obtenerPixeles(imagen);
        try (FileChannel canal = FileChannel.open(
                salida,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE
        )) {
            while (datos.hasRemaining()) {
                canal.write(datos);
            }
        }
    }

    private static void escribirQoi(NativeImage imagen, Path salida, int canales) throws IOException {
        int ancho = imagen.getWidth();
        int alto = imagen.getHeight();
        ByteBuffer pixeles = obtenerPixeles(imagen);
        long totalPixeles = Math.multiplyExact((long) ancho, (long) alto);

        try (FileOutputStream archivo = new FileOutputStream(salida.toFile())) {
            QoiOutput out = new QoiOutput(archivo);
            out.write('q');
            out.write('o');
            out.write('i');
            out.write('f');
            out.writeInt(ancho);
            out.writeInt(alto);
            out.write(canales);
            out.write(0); // QOI_SRGB

            int[] indice = new int[64];
            int anteriorR = 0;
            int anteriorG = 0;
            int anteriorB = 0;
            int anteriorA = 255;
            int run = 0;

            for (long pixel = 0; pixel < totalPixeles; pixel++) {
                int offset = Math.toIntExact(pixel * BYTES_POR_PIXEL);
                int r = pixeles.get(offset) & 0xFF;
                int g = pixeles.get(offset + 1) & 0xFF;
                int b = pixeles.get(offset + 2) & 0xFF;
                int a = canales == 4 ? pixeles.get(offset + 3) & 0xFF : 255;

                int empaquetado = (r << 24) | (g << 16) | (b << 8) | a;
                int anterior = (anteriorR << 24) | (anteriorG << 16) | (anteriorB << 8) | anteriorA;

                if (empaquetado == anterior) {
                    run++;
                    if (run == 62 || pixel == totalPixeles - 1) {
                        out.write(0xC0 | (run - 1));
                        run = 0;
                    }
                    continue;
                }

                if (run > 0) {
                    out.write(0xC0 | (run - 1));
                    run = 0;
                }

                int hash = (r * 3 + g * 5 + b * 7 + a * 11) & 63;
                if (indice[hash] == empaquetado) {
                    out.write(hash);
                } else {
                    indice[hash] = empaquetado;

                    if (a == anteriorA) {
                        int dr = r - anteriorR;
                        int dg = g - anteriorG;
                        int db = b - anteriorB;

                        if (dr >= -2 && dr <= 1
                                && dg >= -2 && dg <= 1
                                && db >= -2 && db <= 1) {
                            out.write(0x40 | ((dr + 2) << 4) | ((dg + 2) << 2) | (db + 2));
                        } else {
                            int drdg = dr - dg;
                            int dbdg = db - dg;
                            if (dg >= -32 && dg <= 31
                                    && drdg >= -8 && drdg <= 7
                                    && dbdg >= -8 && dbdg <= 7) {
                                out.write(0x80 | (dg + 32));
                                out.write(((drdg + 8) << 4) | (dbdg + 8));
                            } else {
                                out.write(0xFE);
                                out.write(r);
                                out.write(g);
                                out.write(b);
                            }
                        }
                    } else {
                        out.write(0xFF);
                        out.write(r);
                        out.write(g);
                        out.write(b);
                        out.write(a);
                    }
                }

                anteriorR = r;
                anteriorG = g;
                anteriorB = b;
                anteriorA = a;
            }

            out.write(0);
            out.write(0);
            out.write(0);
            out.write(0);
            out.write(0);
            out.write(0);
            out.write(0);
            out.write(1);
            out.flush();
        }
    }

    private static boolean alfaEsOpaco(ByteBuffer pixeles, int ancho, int alto) {
        long cantidad = Math.multiplyExact((long) ancho, (long) alto);
        for (long pixel = 0; pixel < cantidad; pixel++) {
            int offset = Math.toIntExact(pixel * BYTES_POR_PIXEL + 3L);
            if ((pixeles.get(offset) & 0xFF) != 255) {
                return false;
            }
        }
        return true;
    }

    private static void comprobarStb(boolean correcto, String formato) throws IOException {
        if (!correcto) {
            throw new IOException("STB no pudo escribir el formato " + formato + ".");
        }
    }

    private static double percentil(List<Long> valores, double percentil) {
        List<Long> ordenados = new ArrayList<>(valores);
        ordenados.sort(Comparator.naturalOrder());
        int indice = Math.max(
                0,
                Math.min(ordenados.size() - 1, (int) Math.ceil(percentil * ordenados.size()) - 1)
        );
        return ordenados.get(indice) / 1_000_000.0;
    }

    private static double percentilValidos(List<Long> valores, double percentil) {
        List<Long> validos = valores.stream().filter(valor -> valor >= 0L).toList();
        return validos.isEmpty() ? -1.0 : percentil(validos, percentil);
    }

    private static void cerrarImagen(NativeImage imagen) {
        try {
            imagen.close();
        } catch (RuntimeException error) {
            LOGGER.warn("No se pudo liberar la imagen del benchmark.", error);
        }
    }

    public static void cerrar() {
        if (!ACTIVADO || !CERRANDO.compareAndSet(false, true)) {
            return;
        }

        TRABAJADOR.shutdown();
        try {
            if (!TRABAJADOR.awaitTermination(10, TimeUnit.SECONDS)) {
                LOGGER.warn(
                        "El trabajador del benchmark sigue activo al cerrar (activas={}, en cola={}).",
                        TRABAJADOR.getActiveCount(),
                        TRABAJADOR.getQueue().size()
                );
            }
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            LOGGER.warn("Se interrumpió la espera del benchmark durante el cierre.", error);
        }
    }

    /** Escritor QOI con memoria temporal fija de 8 KiB. */
    private static final class QoiOutput {
        private static final int TAMANO_BUFFER = 8192;
        private final FileOutputStream salida;
        private final byte[] buffer = new byte[TAMANO_BUFFER];
        private int usados;

        private QoiOutput(FileOutputStream salida) {
            this.salida = salida;
        }

        private void write(int valor) throws IOException {
            if (usados == buffer.length) {
                flush();
            }
            buffer[usados++] = (byte) valor;
        }

        private void writeInt(int valor) throws IOException {
            write(valor >>> 24);
            write(valor >>> 16);
            write(valor >>> 8);
            write(valor);
        }

        private void flush() throws IOException {
            if (usados > 0) {
                salida.write(buffer, 0, usados);
                usados = 0;
            }
        }
    }
}
