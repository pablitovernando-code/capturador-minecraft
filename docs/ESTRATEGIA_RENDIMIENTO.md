# Estrategia para superar la captura de pantalla vanilla

## Conclusión

El motor estable es una primera base funcional: solicita la captura a Minecraft y mueve la escritura PNG a un trabajador limitado. **Todavía no se ha demostrado que sea más rápido que F2.**

La investigación técnica cambia el enfoque: no basta con sustituir la llamada de Minecraft por una llamada propia que haga la misma transferencia.

## Qué hace ya Minecraft

Minecraft expone `Screenshot.takeScreenshot(RenderTarget, Consumer<NativeImage>)` en la rama 26.4.1. La implementación de esta clase pasa por la abstracción gráfica del juego. En 26.3, `CommandEncoder.copyTextureToBuffer` tenía una sobrecarga con callback; en 26.4 la interfaz pública emplea una copia sin callback y una `GpuFence` puede consultarse sin espera para detectar su finalización.

La integración interna de Tracy de Minecraft demuestra el patrón de lectura asíncrona: mantiene un búfer de GPU, programa una copia de textura y mapea el búfer cuando la copia ya está disponible. Esa captura de Tracy se reduce a 320 × 180, por lo que sirve para estudiar el mecanismo asíncrono, pero no para afirmar cómo rendiría una captura completa.

**Implicación:** una segunda implementación que solo haga otra copia asíncrona de la misma textura probablemente no ofrecerá por sí sola una ventaja grande. La diferencia debe venir de reducir asignaciones, reutilizar recursos, evitar copias de memoria y mejorar el procesamiento del archivo.

## Restricciones del backend gráfico

Minecraft 26.4 usa Vulkan como backend predeterminado y mantiene OpenGL como alternativa para equipos compatibles. Por ello, no se debe basar el motor principal en llamadas directas de OpenGL.

Además, en el desarrollo de 26.3 se documentaron diferencias de distribución de filas de `copyTextureToBuffer` entre OpenGL y Vulkan. Cualquier implementación propia tendrá que verificar el formato, el tamaño de fila y el relleno de cada backend; no puede asumir que todos entregan un bloque RGBA idéntico y compacto.

## Prototipo implementado en 26.4.1

La rama incorpora `MotorCapturaExperimental`, aislado en el adaptador de 26.4.1 y desactivado por defecto.

- Crea búferes de lectura de forma perezosa y los reutiliza en futuras capturas.
- Permite hasta dos transferencias/capturas pendientes.
- Mantiene un límite de 96 MiB para los búferes de lectura y deriva a la captura estable si el tamaño lo supera.
- Usa `GpuFence.awaitCompletion(0L)` para consultar la finalización sin esperar en el hilo del juego.
- Mapea el búfer cuando la copia ha terminado y realiza una sola copia nativa a `NativeImage`, sin construir un `int[]`.
- Codifica y guarda los PNG en un trabajador independiente.
- Mantiene la captura estable como alternativa ante formatos, resoluciones, hilos o backend no compatibles.

Este cambio es **un prototipo para medir, no una optimización demostrada**. La copia de GPU sigue siendo necesaria y el coste real solo se conoce después de probarlo en Minecraft 26.4.1 con Vulkan y OpenGL. Tampoco se ha confirmado todavía que la orientación y el orden de píxeles coincidan en cada backend.

## Siguientes mejoras posibles

### 1. Evitar la asignación de NativeImage por captura

Medir cuánto cuesta la asignación y copia a memoria nativa. Después estudiar si un conjunto pequeño de imágenes o destinos nativos reutilizables puede reducir la presión del recolector y el coste de memoria, respetando la vida útil del codificador PNG.

### 2. PNG rápido sin pérdida

Comparar el codificador actual con una ruta PNG configurable que use compresión más rápida. Reducir el nivel de compresión puede acelerar el guardado sin alterar los píxeles, pero normalmente produce archivos más grandes. Debe medirse el equilibrio entre tiempo de CPU, tamaño del archivo y memoria.

No se debe cambiar a JPEG ni introducir pérdida para mejorar una cifra de rendimiento sin una opción explícita del usuario.

### 3. Cola limitada y comportamiento predecible

Mantener una cantidad máxima de capturas en vuelo. Cuando se alcance el límite, el mod debe aplicar una política clara: rechazar la nueva solicitud con un aviso o permitir una espera limitada. Nunca acumular imágenes sin límite en RAM.

### 4. Compatibilidad y alternativa segura

Probar el prototipo en Minecraft 26.4.1 con Vulkan y OpenGL. Después evaluar la adaptación a 26.3, 26.2 y 26.1. Si una versión no permite mantener el mismo comportamiento de forma segura, debe conservarse el método nativo como alternativa.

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
- [API CommandEncoder de Minecraft 26.4](https://mappings.relativitymc.org/26.4/com/mojang/blaze3d/systems/CommandEncoder.html)
- [API GpuFence de Minecraft 26.4](https://mappings.relativitymc.org/26.4/com/mojang/blaze3d/buffers/GpuFence.html)
- [API GpuBuffer de Minecraft 26.4](https://mappings.relativitymc.org/26.4/com/mojang/blaze3d/buffers/GpuBuffer.html)
- [API GpuDevice de Minecraft 26.4](https://mappings.relativitymc.org/26.4/com/mojang/blaze3d/systems/GpuDevice.html)
- [API NativeImage de Minecraft 26.4](https://mappings.relativitymc.org/26.4/com/mojang/blaze3d/platform/NativeImage.html)


## Tercera pasada: mover trabajo fuera del hilo del juego

La conversión de filas sigue siendo una copia nativa compacta, pero el recorrido píxel a píxel que fuerza el alfa opaco se ha trasladado al trabajador PNG. Así se conserva la misma semántica visual que la captura vanilla sin ejecutar millones de escrituras de un byte en el hilo de renderizado.

El pool comprueba ahora la capacidad real que devuelve el dispositivo, no solo el tamaño solicitado. Una liberación GPU fallida conserva la referencia al recurso, deshabilita el motor y permite reintentar la limpieza; las capturas todavía pendientes se vuelven a solicitar por la ruta estable. Estas defensas no convierten el motor experimental en una optimización demostrada: siguen pendientes las comparaciones de píxeles y tiempos dentro del juego.
