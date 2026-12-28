# Comparativa de formatos de captura (Minecraft 26.4.x)

## Objetivo

Encontrar la salida que reduzca el trabajo de CPU, memoria y almacenamiento sin perder más calidad de la aceptable. No se elegirá un formato solo por producir archivos pequeños: una compresión lenta puede ocupar poca unidad de disco y aun así perjudicar el juego porque compite por CPU con Minecraft.

El experimento se limita a Minecraft 26.4 y 26.4.1. No se cambiarán las familias 26.1.x, 26.2 o 26.3 en esta fase.

## Lo que hace actualmente el mod

La ruta estable solicita la captura a `Screenshot.takeScreenshot(...)` y entrega el `NativeImage` a un único trabajador, que llama a `NativeImage.writeToFile(...)` para guardar PNG.

El prototipo 26.4.x hace una copia GPU a un búfer reutilizable, consulta la valla sin bloquear, mapea el búfer una vez finalizada la transferencia, crea una `NativeImage` y copia las filas con `memCopy`. Después, el trabajador recorre los píxeles para forzar alfa opaco y escribe PNG.

Consecuencias:
- Cambiar PNG por otro formato afecta sobre todo al trabajo del trabajador y al tamaño/escritura del archivo.
- No elimina por sí solo la lectura GPU, el mapeo ni la copia de píxeles.
- Un formato RGB que no almacene alfa podría evitar el recorrido de alfa, siempre que las pruebas confirmen que la salida visible coincide con la captura vanilla.
- La asignación de una `NativeImage` por captura y la copia de filas también deben medirse; no se deben atribuir sus costes al codificador.

## Formatos que se deben comparar

| Variante | Pérdida de calidad | Coste esperado de codificación | Tamaño esperado | Prioridad |
|---|---|---|---|---|
| PNG actual (STB/Minecraft) | Ninguna | Referencia real actual | Medio/pequeño, según la escena | Obligatoria |
| PNG rápido (compresión baja) | Ninguna | Menor que una compresión más intensa, por comprobar con el codificador elegido | Mayor que PNG más comprimido | Alta |
| QOI RGB/RGBA | Ninguna | Candidato de codificación rápida | Normalmente intermedio; debe medirse con escenas de Minecraft | Muy alta |
| RAW RGBA | Ninguna | Prácticamente sin codificación; domina la escritura a disco | Muy grande y fijo: 4 bytes por píxel | Obligatoria como límite mínimo de CPU |
| BMP/TGA sin compresión | Ninguna | Bajo, aunque puede requerir reordenar canales/filas | Similar a RAW | Secundaria |
| JPEG calidad 95 y 90 | Sí, con pérdida | Depende del codificador; no se debe suponer que será más rápido | Habitualmente pequeño | Alta, como alternativa con pérdida |
| WebP sin pérdida | Ninguna | Dependiente de la configuración y del codificador | Puede ser menor que PNG | Segunda fase |
| WebP con pérdida | Sí, con pérdida | Dependiente del codificador | Habitualmente pequeño | Segunda fase |

### Interpretación

**RAW RGBA** sirve como referencia de mínima compresión. No es un formato de imagen universal con metadatos definidos por un estándar: hay que documentar dimensiones, orden de canales, orientación y stride, o añadir una cabecera propia. Con cuatro bytes por píxel, un fotograma ocupa aproximadamente:
- 1920×1080: 7,91 MiB.
- 2560×1440: 14,06 MiB.
- 3840×2160: 31,64 MiB.

Por eso RAW puede ganar en CPU y perder en tiempo total de guardado y espacio de almacenamiento.

**QOI** merece la primera prueba después de PNG. Es sin pérdida, admite RGB y RGBA y tiene un formato deliberadamente sencillo. El sitio oficial publica resultados muy rápidos frente a PNG, pero son resultados generales, no una garantía para capturas de Minecraft ni para el codificador PNG nativo de Minecraft. Existe también una implementación Java pura sin dependencia de AWT; su benchmark publicado usa Java ImageIO, por lo que tampoco se debe extrapolar directamente al código actual del mod.

**JPEG** se medirá a calidad 95 y 90. No es sin pérdida: se evaluará la degradación en texto de la interfaz, bordes, bloques, partículas y detalles finos. No se convertirá en el formato predeterminado solo porque ocupe menos.

**WebP** queda para una segunda ronda. Puede dar archivos menores, pero antes hay que comprobar el coste del codificador, el tamaño de las dependencias y si introduce bibliotecas nativas adicionales en el mod.

## Diseño de la prueba

La comparación se hará sobre **los mismos píxeles de una única captura**. No se volverá a capturar la escena para cada formato, porque eso mezclaría el coste de lectura GPU con el coste de codificación.

Cada formato deberá tener:
1. Una fase de calentamiento.
2. Al menos 30 repeticiones medidas, alternando el orden de los codificadores.
3. Medición de tiempo de pared y tiempo de CPU del hilo codificador.
4. Tamaño real del archivo resultante.
5. Medición de codificación hacia un destino descartable, para separar el coste del códec del coste de escritura.
6. Medición de codificación más escritura real a disco.
7. Validación de que el archivo puede decodificarse y de que las dimensiones/orientación son correctas.

Se registrarán mediana y p95, no solo el mejor resultado. Los resultados deben indicar resolución, backend gráfico, versión de Java, ajustes de Minecraft y formato.

### Calidad

- PNG, QOI, RAW y BMP/TGA deben reconstruir exactamente los mismos píxeles visibles. Se compararán los píxeles tras decodificar, no solo el tamaño.
- JPEG y WebP con pérdida se compararán contra la imagen original con PSNR/SSIM y revisión visual ampliada, prestando atención a la interfaz y a los bordes de alto contraste.
- Para los formatos RGB, se comprobará que eliminar el canal alfa no altera la imagen visible frente a la captura de referencia.

### Impacto en Minecraft

La prueba de códecs aislada no demuestra que aumenten los FPS. Después se comparará la captura completa con la misma escena, resolución y backend:
- p50/p95 y máximo del tiempo de fotograma durante la captura.
- Tiempo desde F9 hasta que el archivo está disponible.
- CPU del trabajador y tamaño del archivo.
- Memoria nativa y heap ocupados por capturas en vuelo.
- Capturas descartadas, errores y comportamiento en ráfagas.

Primero se probará 26.4.x en el equipo objetivo sin shaders y con la configuración habitual. Vulkan y OpenGL se comprobarán por separado cuando la primera ruta sea estable.

## Criterio para elegir

No habrá un ganador universal si los resultados muestran compromisos diferentes. Se puede conservar una elección por perfil:
- **Rápido:** menor coste total en CPU/FPS, aunque ocupe más disco.
- **Equilibrado:** sin pérdida y con buen tiempo/tamaño.
- **Compatible:** formato que se abra fácilmente en cualquier visor.
- **Compacto:** menor tamaño aceptando pérdida visual controlada.

El formato predeterminado solo cambiará cuando las pruebas del equipo objetivo demuestren una mejora real y la calidad sea aceptable. PNG seguirá disponible como opción sin pérdida y de máxima compatibilidad.

## Fuentes técnicas

- [QOI: especificación, objetivo de velocidad y resultados publicados](https://qoiformat.org/)
- [QOI Java: implementación pura Java y benchmark propio](https://github.com/saharNooby/qoi-java)
- [Java ImageWriteParam: relación entre compresión, tiempo y calidad](https://docs.oracle.com/en/java/javase/26/docs/api/java.desktop/javax/imageio/ImageWriteParam.html)
- [JPEGImageWriteParam: el codificador JPEG de ImageIO es con pérdida](https://docs.oracle.com/en/java/javase/26/docs/api/java.desktop/javax/imageio/plugins/jpeg/JPEGImageWriteParam.html)
- [Google WebP: modos con y sin pérdida](https://developers.google.com/speed/webp/)
