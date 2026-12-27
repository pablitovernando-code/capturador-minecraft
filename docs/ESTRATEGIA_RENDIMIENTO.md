# Estrategia para superar la captura de pantalla vanilla

## Conclusión

El motor actual es una primera base funcional: solicita la captura a Minecraft y mueve la escritura PNG a un trabajador limitado. **Todavía no se ha demostrado que sea más rápido que F2.**

La investigación técnica cambia el enfoque: no basta con sustituir la llamada de Minecraft por una llamada propia que haga la misma transferencia.

## Qué hace ya Minecraft

Minecraft expone `Screenshot.takeScreenshot(RenderTarget, Consumer<NativeImage>)` en la rama 26.4.1. La implementación de esta clase tiene un método auxiliar interno cuyos parámetros incluyen `CommandEncoder`, `GpuBuffer`, `GpuTexture` y el callback que recibe la imagen. La API gráfica, por su parte, ofrece `copyTextureToBuffer(..., Runnable callback, ...)` y lectura de un `GpuBuffer` mediante `map(true, false)`.

La integración interna de Tracy de Minecraft demuestra ese patrón de trabajo: mantiene un búfer de GPU, programa una copia de textura con callback y mapea el búfer cuando la copia ya está disponible. Esa captura de Tracy se reduce a 320 × 180, por lo que sirve para estudiar el mecanismo asíncrono, pero no para afirmar cómo rendiría una captura completa.

**Implicación:** una segunda implementación que solo haga otra copia asíncrona de la misma textura probablemente no ofrecerá por sí sola una ventaja grande. La diferencia debe venir de reducir asignaciones, reutilizar recursos, evitar copias de memoria y mejorar el procesamiento del archivo.

## Restricciones del backend gráfico

Minecraft 26.4 usa Vulkan como backend predeterminado y mantiene OpenGL como alternativa para equipos compatibles. Por ello, no se debe basar el motor principal en llamadas directas de OpenGL.

Además, en el desarrollo de 26.3 se documentaron diferencias de distribución de filas de `copyTextureToBuffer` entre OpenGL y Vulkan. Cualquier implementación propia tendrá que verificar el formato, el tamaño de fila y el relleno de cada backend; no puede asumir que todos entregan un bloque RGBA idéntico y compacto.

## Diseño que merece un prototipo

### 1. Recursos reutilizables

Probar un pequeño conjunto limitado de búferes de lectura de GPU, dimensionados según la resolución del objetivo principal y reutilizados cuando cada captura haya terminado. Así se puede evitar crear y destruir un búfer completo en cada solicitud.

El número de ranuras debe ser pequeño y configurable. Más búferes pueden mejorar la capacidad de ráfaga, pero también elevan la memoria ocupada, especialmente con resoluciones grandes y GPU integrada.

### 2. Lectura asíncrona del backend de Minecraft

Usar la abstracción gráfica de Minecraft y el callback de finalización. No bloquear el hilo de renderizado esperando a que la GPU termine. La ranura solo vuelve a estar disponible después de que se haya terminado de consumir su contenido.

No se debe leer el mismo búfer mientras una transferencia anterior siga pendiente.

### 3. Menos copias en memoria

Después de que el callback confirme que la lectura está lista, estudiar cómo trasladar los datos a un búfer de CPU reutilizable y cómo pasarlos al codificador sin crear arrays temporales grandes. La validez y duración de cualquier vista mapeada deben respetarse: no se puede conservar una vista del búfer después de cerrarla.

### 4. PNG rápido sin pérdida

Comparar el codificador actual con una ruta PNG configurable que use compresión más rápida. Reducir el nivel de compresión puede acelerar el guardado sin alterar los píxeles, pero normalmente produce archivos más grandes. Debe medirse el equilibrio entre tiempo de CPU, tamaño del archivo y memoria.

No se debe cambiar a JPEG ni introducir pérdida para mejorar una cifra de rendimiento sin una opción explícita del usuario.

### 5. Cola limitada y comportamiento predecible

Mantener una cantidad máxima de capturas en vuelo. Cuando se alcance el límite, el mod debe aplicar una política clara: rechazar la nueva solicitud con un aviso o permitir una espera limitada. Nunca acumular imágenes sin límite en RAM.

### 6. Compatibilidad y alternativa segura

El primer prototipo debe probarse en Minecraft 26.4.1 con Vulkan y OpenGL. Después se evaluará la adaptación a 26.3, 26.2 y 26.1. Si una versión no permite mantener el mismo comportamiento de forma segura, debe conservarse el método nativo como alternativa.

## Cómo se decidirá si la nueva ruta gana

Comparar F2 y F9 con la misma escena, resolución, ajustes y backend. Hacer al menos 20 repeticiones por método y recoger:

- Mediana, p95 y máximo de los tiempos de fotograma durante la captura.
- Tiempo desde la pulsación hasta que la imagen está disponible.
- Tiempo de codificación/escritura y tiempo hasta que el archivo queda disponible.
- CPU, pico de memoria y cantidad de capturas guardadas en una ráfaga.
- Igualdad de píxeles entre las imágenes resultantes.

El resultado debe ser reproducible. Una sola mejora puntual no basta. Si la nueva ruta no reduce el impacto en el juego o la latencia de las ráfagas de forma clara, se conserva la ruta nativa en lugar de añadir complejidad e incompatibilidades.

## Fuentes técnicas consultadas

- [Minecraft Java Edition 26.4: Vulkan predeterminado y OpenGL como alternativa](https://www.minecraft.net/en-us/article/minecraft-java-edition-26-4)
- [Código de TracyFrameCapture de Minecraft 26.x](https://mc-packet-reference.netlify.app/26.x/source/com/mojang/blaze3d/tracyframecapture/)
- [API CommandEncoder de Minecraft 26.3](https://mappings.relativitymc.org/26.3/com/mojang/blaze3d/systems/CommandEncoder.html)
- [API GpuBuffer de Minecraft 26.4](https://mappings.relativitymc.org/26.4/com/mojang/blaze3d/buffers/GpuBuffer.html)
- [API Screenshot de Minecraft 26.4](https://aldak0.ru/javadoc/26.4.x/net/minecraft/client/Screenshot.html)
- [Nota oficial de Minecraft 26.3 Snapshot 6 sobre diferencias de filas en copyTextureToBuffer](https://www.minecraft.net/en-us/article/minecraft-26-3-snapshot-6)
