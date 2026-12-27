# Segunda revisión masiva: imagen, GPU, concurrencia y dependencias

Fecha: 27 de diciembre de 2026.

## Hallazgo crítico: fidelidad de imagen

La implementación experimental anterior copiaba el búfer de GPU directamente a la memoria de NativeImage. El código de captura de Minecraft invierte verticalmente las filas y fuerza el canal alfa a 255 al construir la imagen. Se ha corregido el prototipo para realizar ambas operaciones sin crear arrays temporales:

- Copia por filas usando memCopy e invierte el índice de fila de destino.
- Ajusta el alfa a 255 en el trabajador PNG, no en el hilo del juego.
- Usa explícitamente NativeImage.Format.RGBA.

La igualdad de píxeles todavía necesita una prueba en juego en Vulkan y OpenGL; la corrección del código reproduce las operaciones visibles de la captura vanilla.

## Hallazgo crítico: recursos GPU inciertos

La versión anterior cerraba la valla y marcaba libre una ranura cuando fallaba awaitCompletion. Ese fallo no demuestra que la GPU haya terminado. Reutilizar o destruir el búfer podría ser inseguro.

La nueva implementación:

- Conserva la valla y el búfer si no puede verificarse la finalización.
- Deshabilita el motor experimental tras un error de consulta de valla.
- Libera la reserva lógica de la captura sin liberar el recurso GPU.
- Deriva las solicitudes posteriores al motor estable.
- Solo destruye los búferes si no hay vallas o transferencias pendientes.
- También pone en cuarentena la ranura si falla el envío tras iniciar la copia.

Es preferible perder una ranura experimental hasta cerrar el backend que liberar memoria GPU potencialmente en uso.

## Concurrencia y vida útil

- Se añade un objeto Solicitud por captura con liberación idempotente para evitar doble decremento.
- La reserva ya no depende de la vida útil de una Ranura que puede reutilizarse mientras el PNG anterior sigue escribiéndose.
- El trabajador PNG recibe solo NativeImage, Path y el objeto de reserva; no accede al cliente ni a recursos gráficos.
- El límite de dos solicitudes pendientes y dos ranuras mantiene acotados los picos de trabajo y memoria.

## Integración y metadatos

- El JAR declara ahora la versión exacta de Fabric API contra la que se compiló.
- El verificador de artefactos compara esa dependencia con la versión objetivo.
- Las variantes siguen generando JAR separados; el motor experimental solo se incluye en 26.4.1.

## Estado

Los cambios de código necesitan una nueva compilación de las cuatro variantes. La compilación no valida orientación de píxeles, transparencia, ausencia de bloqueos ni rendimiento en el juego. Esas pruebas siguen pendientes.

## Fuentes de referencia

- Fuente de Minecraft 26.3 Screenshot: asignación de búfer, lectura y llamada a setPixelABGR con y invertida y alfa forzado.
- Fuente de Minecraft 26.3 NativeImage: constructor por defecto RGBA y representación de bytes.
- GpuBuffer y GpuBufferSlice.MappedView de RenderPearl 26.4.
- Issue MC-310455: diferencia de alineación de filas en OpenGL y Vulkan; para RGBA8, ancho × 4 satisface alineación de cuatro bytes.
