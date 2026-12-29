# Investigación de formatos y consumo de capturas — Minecraft 26.4.x

## Objetivo y alcance

Reducir el coste real de F9 en CPU, memoria nativa/heap, VRAM o memoria compartida y tiempo de fotograma, manteniendo la calidad visual que se elija. El tamaño del archivo es solo una métrica: un fichero pequeño puede requerir más CPU y memoria temporal para codificarse.

Esta fase se limita a Minecraft 26.4 y 26.4.1. No se modificarán las familias 26.1.x, 26.2 ni 26.3 hasta cerrar 26.4.x.

## Conclusión ejecutiva

La línea prioritaria de investigación es:

1. **QOI RGB sin pérdida, con lectura directa de memoria nativa**: mejor candidato inicial para reducir CPU y memoria temporal sin degradar los píxeles visibles. No usar la API de `qoi-java` tal cual, porque exige un `byte[]` completo.
2. **JPEG mediante STB/LWJGL**: alternativa compacta y sencilla de integrar sin añadir un codificador nativo externo. Es con pérdida; deberá ser opcional y superar pruebas de legibilidad de la interfaz y bordes.
3. **PNG STB actual frente a PNG con compresión menor**: mantiene compatibilidad y píxeles exactos. La compresión menos intensa se evaluará en un proceso aislado, no como ajuste global en caliente.
4. **TGA y BMP mediante STB**: candidatos sin pérdida para medir el coste bajo de codificación. Sus archivos son grandes; TGA puede usar RLE. BMP RGBA puede guardar 32 bits con máscara alfa.
5. **RAW RGBA**: referencia de coste mínimo de codificación, pero produce archivos enormes y no se abre como una imagen común sin conocer dimensiones, orden de canales y orientación.
6. WebP se reserva para una segunda ronda, si los candidatos anteriores no alcanzan el equilibrio buscado.

Todavía no hay resultados medidos en el Lenovo del usuario. Estos son hallazgos de código/API y prioridades de benchmark, no una afirmación de que un formato ya haya ganado.

## 1. Ruta actual y coste real

### Ruta estable

`ServicioCapturas` solicita la captura mediante `Screenshot.takeScreenshot(...)`. Minecraft entrega un `NativeImage`; el mod lo pasa a un único trabajador con una cola limitada y guarda mediante `NativeImage.writeToFile(...)`.

La captura estable ya evita realizar la escritura desde el hilo principal, pero el hilo de trabajo sigue compitiendo por CPU con Minecraft. La espera de cola y el tiempo total ya se pueden medir con `-Dcapturador.debugCapturas=true`.

### Motor experimental 26.4.x

`MotorCapturaExperimental` reserva hasta dos slots GPU; cada uno admite hasta 48 MiB y el pool tiene un máximo configurado de 96 MiB. La copia de textura se envía de forma asíncrona y la valla se consulta sin esperar. Cuando termina, el motor mapea el búfer, crea una `NativeImage`, copia todas las filas a esa imagen y manda la imagen al trabajador PNG. El trabajador recorre los píxeles para poner el alfa a 255 y después codifica y guarda.

Por tanto, el coste no es solo PNG:
- memoria de lectura GPU;
- mapeo del búfer;
- nueva reserva de memoria nativa para `NativeImage`;
- copia completa de filas GPU → `NativeImage`;
- recorrido de todos los píxeles para forzar el alfa;
- codificación y escritura;
- retención de imágenes mientras el trabajador procesa la cola.

### Estimación de memoria del motor experimental

La imagen RGBA ocupa cuatro bytes por píxel. El tamaño de una sola imagen es:

| Resolución | Una imagen RGBA |
|---|---:|
| 1920 × 1080 | 7,91 MiB |
| 2560 × 1440 | 14,06 MiB |
| 3840 × 2160 | 31,64 MiB |

En 4K, si están ocupados los dos slots GPU y existen dos imágenes nativas pendientes de codificar, las superficies de píxeles pueden representar aproximadamente **126,6 MiB** combinados: 63,3 MiB en los dos búferes y 63,3 MiB en las dos imágenes nativas. Es una cota teórica de esos cuatro bloques, no una medición de memoria residente; no incluye alineación, metadatos ni temporales del codificador. En una iGPU, parte de la memoria GPU puede compartir la RAM del sistema.

Esto justifica probar también un modo de una sola captura pendiente y un único slot. Puede reducir el pico de memoria a cambio de rechazar capturas demasiado seguidas.

## 2. Hallazgo decisivo: PNG/STB

Minecraft 26.4 expone `NativeImage.getPointer()` y `getPixelBytes()`, y mantiene `writeToFile(Path)`/el método privado `writeToChannel(...)`. El código de Minecraft usa STB Image Write para la salida PNG; no es una ruta basada en `ImageIO`.

En la implementación de referencia de STB:
- PNG construye primero el flujo comprimido en un bloque dinámico de memoria y, al usar `stbi_write_png_to_func`, entrega ese resultado al callback. Así que el callback no significa que la compresión PNG sea necesariamente incremental ni que no haya un bloque temporal grande.
- BMP y TGA usan un contexto de escritura con un búfer interno fijo de 64 bytes y van enviando bloques al callback. Su huella de memoria temporal es mucho menor, aunque siguen teniendo que recorrer y transformar píxeles.
- El nivel de compresión PNG se expone como variable global nativa `stbi_write_png_compression_level`, con valor predeterminado 8; un valor mayor busca más compresión. No es una opción por captura.
- TGA expone `stbi_write_tga_with_rle`, también global; puede desactivarse para escribir sin RLE.
- JPEG ignora el canal alfa y usa calidad de 1 a 100; mayor calidad produce normalmente archivos mayores.

**Implicación:** además del tiempo de CPU, mediremos el pico de memoria nativa temporal del codificador. No se debe cambiar la variable global de PNG/TGA en una partida normal sin aislarla: otros mods pueden utilizar las mismas funciones STB y el ajuste podría afectarles o crear una carrera.

## 3. Comparación de formatos

| Formato / variante | Píxeles exactos | Calidad | Coste y memoria que esperamos investigar | Uso recomendado |
|---|---|---|---|---|
| PNG STB actual | Sí | Sin pérdida | Coste y temporal nativo del baseline | Compatibilidad y referencia |
| PNG STB nivel 1/3 frente a 8 | Sí | Sin pérdida | Menos compresión puede acelerar, a cambio de archivo mayor; variable global | Solo benchmark controlado |
| QOI RGB | Sí si el alfa de la captura es 255 | Sin pérdida | Codificador sencillo, posible salida por buffer pequeño sin imagen comprimida completa | Candidato principal de rendimiento |
| QOI RGBA | Sí | Sin pérdida | Como RGB, pero incluye alfa | Si el alfa no es siempre opaco |
| JPEG STB q95/q92/q90 | No | Con pérdida | Fácil de integrar con STB ya disponible; tamaño menor, CPU y artefactos por medir | Modo compacto opcional |
| TGA RGBA RLE y sin RLE | Sí | Sin pérdida | STB usa buffer de escritura pequeño; RLE puede ayudar o empeorar según la escena | Comparador de baja memoria |
| BMP RGBA | Sí | Sin pérdida | Escritura sencilla, pero archivo 32-bit grande | Comparador de baja CPU/memoria |
| BMP RGB 24-bit | Sí en captura opaca | Sin pérdida | Requiere RGB compacto; convertir RGBA a RGB añade otra pasada y una copia | No priorizar para la primera prueba |
| RAW RGBA | Sí | Sin pérdida | Sin códec; escritura de 4 bytes por píxel | Límite inferior de CPU de codificación |
| WebP sin pérdida | Sí | Sin pérdida | Dependencias/códec y CPU adicional por verificar | Segunda ronda |
| WebP con pérdida | No | Con pérdida | Compresión alta, coste y dependencia por verificar | Segunda ronda |

### QOI

El sitio oficial de QOI describe el formato como una compresión rápida y sin pérdida, de tamaño normalmente parecido a PNG. Su benchmark publicado informa de 20–50 veces más velocidad de codificación que `stb_image_write`, decodificación 3–4 veces más rápida y compresión aproximadamente 20 % mejor. Son resultados del benchmark de referencia, no un resultado de este mod, de una JVM ni de un Lenovo N100; por eso QOI es el primer candidato que debemos medir, no un ganador declarado.

El repositorio `qoi-java` ofrece una implementación Java pura sin AWT, pero su API de codificación usa `QOIImage` respaldado por un `byte[]` completo en RGB/RGBA. Para una captura 4K serían otros 31,64 MiB de heap si se copia RGBA. Eso contradice el objetivo de reducir la memoria y no se recomienda usar esa API directamente.

La vía que merece prototipo es un codificador QOI que:
- lea de `NativeImage.getPixelBytes()` o del puntero nativo, sin crear un `byte[]` completo;
- admita un stride y una orientación explícitos;
- recorra RGB ignorando alfa solo después de comprobar que es opaco;
- escriba a un `FileChannel` mediante un buffer de salida pequeño (por ejemplo 8–64 KiB), en vez de acumular todo el fichero comprimido;
- limite toda la operación al trabajador de fondo;
- valide el resultado decodificando QOI y comparando píxel a píxel contra la referencia.

El formato QOI codifica los píxeles de arriba a abajo y admite 3 canales RGB o 4 RGBA. Si se toma el búfer de lectura experimental antes de copiar/invertir filas, el codificador debe recorrer las filas en la orientación correcta. Si se parte de la `NativeImage` ya orientada, se respeta su orden de memoria.

### JPEG

LWJGL expone `STBImageWrite.stbi_write_jpg_to_func(...)` y variantes de archivo. El parámetro de calidad admite 1–100 y STB descarta el alfa. El proyecto puede probar q95, q92 y q90 sin añadir una biblioteca nativa nueva, siempre que la versión de LWJGL incluida con Minecraft 26.4 exponga la sobrecarga necesaria.

JPEG es con pérdida. Los bloques de Minecraft, el texto del HUD, las líneas delgadas y los bordes de alto contraste pueden mostrar ringing, bloques o pérdida de nitidez. No debe sustituir a PNG/QOI como opción por defecto si el criterio es conservar exactamente la imagen.

### BMP y TGA

LWJGL incluye callbacks STB para BMP y TGA. La implementación de referencia utiliza un contexto de escritura con un búfer de 64 bytes; su salida se entrega en fragmentos. Esto hace que sean comparadores útiles para averiguar cuánto puede ahorrar un códec sencillo en memoria temporal.

BMP en STB tiene dos rutas: comp=3 genera una imagen de 24 bits; comp=4 genera un BMP V4 de 32 bits con máscara alfa. No se debe pasar memoria RGBA con comp=3: el escritor interpretaría mal el desplazamiento entre píxeles. La conversión a RGB compacto puede costar más que lo que se ahorra, por eso la prueba inicial debe usar RGBA/32-bit.
TGA admite RGBA y RLE; el modo RLE depende de un ajuste global de STB y se medirá en procesos aislados.

### RAW

RAW RGBA sirve para medir el coste sin compresión. No es una imagen autocontenida para un visor normal: hacen falta dimensiones, canales, stride, orden de canales, orientación y un convenio de color. En modo bruto ocupa:
- 1920×1080: 7,91 MiB.
- 2560×1440: 14,06 MiB.
- 3840×2160: 31,64 MiB.

No es una recomendación de formato predeterminado; permite estimar el tiempo que se consume solo leyendo y escribiendo los bytes.

## 4. Evitar copias y memoria temporal

### Camino inmediato y de bajo riesgo

Usar la imagen `NativeImage` que ya entrega Minecraft y pasar su memoria nativa al codificador desde el trabajador. Las APIs 26.4 exponen puntero y `ByteBuffer`; LWJGL requiere buffers directos para pasar memoria a funciones nativas y no copia su contenido al cruzar la llamada. Esto permite explorar STB JPEG/BMP/TGA sin crear otra matriz de píxeles.

Para QOI, un codificador basado en `ByteBuffer`/puntero es preferible a la implementación Java que exige `byte[]`.

### Camino experimental de mayor impacto

Investigar si el motor 26.4.x puede conservar el `GpuBufferSlice.MappedView` después del mapeo y entregarle su `ByteBuffer` directo al trabajador, codificando desde allí sin crear `NativeImage` ni copiar las filas. El slot no se podría reutilizar hasta terminar la codificación y cerrar la vista mapeada.

La documentación de `MappedView` muestra `slice`, `data: ByteBuffer` y `onClose`, pero no documenta una garantía de acceso concurrente entre hilos ni el hilo en el que debe cerrarse. Por ello, **no se hará esta optimización en el motor normal hasta probarla por separado en Vulkan y OpenGL**. El protocolo más conservador sería mapear en el hilo de render, mantener la vista viva mientras el trabajador lee, notificar la finalización y cerrar/liberar el slot en el hilo de render. Si el backend no permite leer de forma segura desde el trabajador, se conserva la copia actual.

### Reducir capturas en vuelo

Comparar dos configuraciones:
- actual: dos slots y dos solicitudes pendientes;
- ahorro de memoria: un slot y una solicitud pendiente.

El segundo modo reduce la memoria máxima y evita acumular imágenes si el usuario pulsa F9 repetidamente, pero rechaza capturas consecutivas hasta terminar la anterior. El límite debe seguir siendo explícito y acotado.

## 5. Benchmark reproducible

No se deben realizar siete capturas distintas para probar siete códecs: eso mezclaría el coste de lectura GPU con el coste de codificación. Se debe capturar una sola imagen de referencia y alimentar todos los codificadores con los mismos píxeles inmutables.

### Fase A: códecs aislados

Para cada formato:
1. 10 calentamientos no medidos.
2. 30 o más repeticiones medidas, alternando el orden de los formatos.
3. Dos mediciones separadas: codificar a un destino descartable y codificar+escribir en SSD.
4. Medir tiempo de pared, tiempo de CPU del hilo codificador, tamaño de archivo y pico de memoria temporal.
5. Informar mediana, p95 y máximo; registrar resolución, versión Java, SO y códec/configuración.

Se debe evitar que el benchmark sea dominado por caché de disco: alternar formatos y separar claramente la fase de codificación de la fase de escritura.

### Fase B: exactitud y calidad

- PNG, QOI, BMP, TGA y RAW: decodificar/reconstruir y comparar todos los píxeles contra la captura de referencia.
- QOI RGB, BMP RGB y JPEG: validar que el alfa original es totalmente opaco o componer explícitamente contra el mismo fondo; no asumir que eliminar alfa es inocuo.
- JPEG: medir PSNR/SSIM y revisar a escala ampliada texto del HUD, bordes de bloques, partículas y detalles finos.
- Comprobar dimensiones, orientación vertical, orden RGB/RGBA y que el archivo se abre con más de un decodificador.

### Fase C: juego real

Comparar F2 y F9 en la misma escena, resolución, ajustes y distancia de render:
- p50/p95 y máximo del tiempo de fotograma durante la captura;
- tiempo desde la pulsación hasta que el archivo queda disponible;
- tiempo de lectura/mapeo, copia, codificación y escritura por separado;
- CPU del hilo principal y del trabajador;
- memoria heap, memoria nativa y memoria de las superficies GPU;
- capturas descartadas, errores, congelaciones y comportamiento en ráfagas.

Minecraft 26.4 usa Vulkan por defecto y recurre a OpenGL si Vulkan 1.2 no es compatible. Hay que registrar el backend y repetir las mediciones de Vulkan y OpenGL por separado cuando el motor experimental se pruebe.

## 6. Orden de implementación recomendado

1. Añadir instrumentación de fases al motor 26.4.x sin cambiar todavía el formato.
2. Crear una prueba aislada con la misma imagen para PNG STB, JPEG STB, BMP STB, TGA STB y RAW.
3. Implementar un prototipo QOI RGB/RGBA que lea memoria directa y emita a un pequeño buffer de salida; no integrar todavía el `qoi-java` basado en `byte[]`.
4. Comprobar exactitud de píxeles y orientación.
5. Comparar uno y dos trabajos pendientes.
6. Solo después, probar lectura directa de `MappedView` en el motor GPU experimental.
7. Decidir los perfiles:
   - **Sin pérdida y compatible:** PNG.
   - **Sin pérdida y rápido:** QOI, únicamente si gana en el equipo objetivo.
   - **Compacto:** JPEG, con calidad configurable y aviso de pérdida.
   - **Diagnóstico:** RAW.

No se seleccionará un nuevo formato por defecto hasta que una prueba real demuestre que reduce el coste de F9 sin degradación no aceptada.

## 7. Verificación automática de resultados

El benchmark escribe una muestra de cada variante y conserva una salida RAW RGBA de referencia. El repositorio incluye `scripts/analizar_benchmark.py`, un analizador independiente de Minecraft y sin dependencias obligatorias de terceros.

La herramienta:
- Lee el CSV y comprueba que las dimensiones y tamaños declarados coinciden.
- Decodifica PNG (incluidos sus filtros y CRC), QOI, BMP y TGA.
- Reconstruye RGBA y compara cada canal de cada píxel con RAW. Una variante sin pérdida solo se considera exacta cuando todos los bytes coinciden.
- Calcula SHA-256 de cada archivo de muestra.
- Cuando Pillow está disponible, decodifica JPEG y calcula MSE y PSNR frente a RAW. Sin Pillow, lo indica y no inventa una métrica.
- Genera `informe.md` y `informe.json` con los datos, estados de validación y clasificaciones separadas por mediana, p95 y tamaño.

Las pruebas unitarias generan imágenes sintéticas y cubren PNG RGBA/filtros/CRC, QOI RGB/RGBA, BMP con máscaras alfa, TGA y detección de diferencias de píxel. GitHub Actions ejecuta estas pruebas en cada cambio.

Esta verificación demuestra la coherencia de los archivos de muestra, no que la captura en vivo de Minecraft sea visualmente idéntica a F2. Tampoco convierte la clasificación de mediana en un ganador global: el benchmark actual sigue midiendo codificación y escritura juntas. La memoria nativa, VRAM y los tiempos de fotograma requieren una fase separada.

## Fuentes técnicas

- [Minecraft Java Edition 26.4: Vulkan por defecto; OpenGL como alternativa](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4)
- [NativeImage 26.4: writeToFile, getPointer y getPixelBytes](https://mappings.relativitymc.org/26.4/net/minecraft/client/texture/NativeImage.html)
- [LWJGL STBImageWrite: PNG/JPEG/BMP/TGA y parámetros globales](https://javadoc.lwjgl.org/org/lwjgl/stb/STBImageWrite.html)
- [STB Image Write: implementación y comportamiento de callbacks/formatos](https://github.com/nothings/stb/blob/master/stb_image_write.h)
- [QOI: formato rápido y sin pérdida, especificación y benchmarks oficiales](https://qoiformat.org/)
- [QOI referencia oficial: comparación publicada con stb_image_write](https://github.com/phoboslab/qoi/blob/master/qoi.h)
- [qoi-java: implementación Java pura y benchmark](https://github.com/saharNooby/qoi-java)
- [QOI Java encoder: API basada en byte[]](https://github.com/saharNooby/qoi-java/blob/main/src/main/java/me/saharnooby/qoi/QOIEncoder.java)
- [LWJGL BufferUtils: requisito de buffers directos y ausencia de copia al pasar a native](https://javadoc.lwjgl.org/org/lwjgl/BufferUtils.html)
- [MappedView 26.4: ByteBuffer y cierre de la vista](https://aldak0.ru/javadoc/26.4.x/com/mojang/renderpearl/api/buffers/GpuBufferSlice.MappedView.html)

## Estado actual del comparador

- Investigación de APIs y código: realizada.
- Comparador experimental implementado en `ComparadorFormatos.java`, exclusivo de la familia 26.4.x.
- Activación: argumento JVM `-Dcapturador.benchmarkFormatos=true`; la tecla F10 solicita una única captura de referencia.
- Variantes: PNG STB actual, QOI RGB y RGBA, JPEG q95 y q90 (solo si todos los píxeles tienen alfa 255), BMP RGBA, TGA RGBA con la configuración STB existente y RAW RGBA.
- Protocolo en el cliente: dos calentamientos y veinte escrituras medidas por variante, rotando el orden.
- Salida: carpeta `screenshots/CapturadorMinecraft/benchmarks/formatos_...`, con muestras, `resultados.csv` y `LEEME.txt`.
- Métricas: tiempo de pared de codificación+escritura, mediana, p95, máximo, tiempo CPU del hilo codificador si la JVM permite medirlo y tamaño final.
- Compilación: los jobs de Minecraft 26.4 y 26.4.1 de la ejecución CI 57 han pasado. El job de Minecraft 26.1 falló al descargar dependencias desde Maven Central por HTTP 429; no es una falla del código 26.4.x.
- Medición real en el equipo objetivo: pendiente.
- Comparación de píxeles decodificados y métricas de calidad JPEG: pendientes.
- Pico de memoria nativa/heap y VRAM: no se mide todavía.
- Comparación de la ruta completa F9/motor GPU frente a F2: pendiente. F10 usa una captura de referencia de Minecraft para aislar los codificadores.
- Formato ganador y cambio del formato predeterminado: no decididos.

El benchmark actual mide el coste de codificar y escribir los mismos píxeles. No permite concluir todavía qué formato reduce más los tirones de F9 ni cuál usa menos memoria máxima. Para eso hará falta combinar sus resultados con mediciones de fotogramas y memoria del motor completo.
