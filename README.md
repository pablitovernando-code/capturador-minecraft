# Capturador de Minecraft

Mod de cliente para Minecraft Java con Fabric. Realiza capturas PNG sin pérdida y busca reducir al mínimo el trabajo que se añade al renderizado.

> **Estado:** primera implementación en desarrollo. Las cuatro variantes compilan y el JAR se verifica automáticamente. Todavía faltan pruebas dentro del juego y mediciones en equipos reales.

## Versiones objetivo

| Minecraft | Fabric API de compilación | Teclado |
| --- | --- | --- |
| 26.1 | 0.145.1+26.1 | `KEYSYM` |
| 26.2 | 0.161.2+26.2 | `KEYSYM` |
| 26.3 | 0.170.0+26.3 | `KEYBOARD` |
| 26.4.1 | 0.170.1+26.4.1 | `KEYBOARD` |

Las cuatro configuraciones usan Fabric Loader 0.20.1, Fabric Loom 1.20-SNAPSHOT y Java 25.

## Uso actual

1. Instala el JAR correspondiente a tu versión de Minecraft.
2. Inicia Minecraft con Fabric.
3. Pulsa **F9** para solicitar una captura.
4. Los archivos PNG se guardan en `screenshots/CapturadorMinecraft`, dentro de la carpeta del juego.

La tecla se puede cambiar desde **Opciones → Controles → Asignación de teclas**.

## Diseño de la captura actual

- Se utiliza la API de captura de Minecraft para leer el objetivo gráfico principal.
- No se cambia la resolución ni se aplica reescalado o compresión con pérdida.
- No se copia la imagen a un array Java para después volver a copiarla a otra imagen.
- La escritura y codificación PNG se realizan en un hilo de trabajo independiente.
- Hay un único trabajador de guardado y una cola limitada a dos capturas pendientes.
- Cada imagen se libera después de guardarse o si se rechaza la solicitud.
- Las mediciones detalladas están desactivadas por defecto.

Minecraft dispone de su propia ruta de lectura de pantalla a través de su backend gráfico. El mod la reutiliza en vez de implementar otro lector OpenGL/Vulkan que podría introducir incompatibilidades o sincronizaciones adicionales.

## Objetivo: superar la captura de Minecraft

La implementación actual es una base estable para comparar, **no una versión que ya haya demostrado ser más rápida que F2**. La lectura de GPU de Minecraft ya dispone de una ruta con búferes y callbacks; repetirla sin más no supondría una mejora demostrable.

La siguiente optimización debe centrarse en reutilizar recursos de captura, reducir asignaciones y mejorar el procesamiento PNG, especialmente durante ráfagas de capturas. No se aceptará un cambio que aumente los bloqueos, el uso de memoria o altere los píxeles de la imagen sin una razón explícita.

Consulta [la estrategia de rendimiento](docs/ESTRATEGIA_RENDIMIENTO.md) para ver el análisis técnico y los criterios de comparación.

## Medición opcional

Para medir las fases de cada captura, añade este argumento a la JVM:

```text
-Dcapturador.debugCapturas=true
```

El registro mostrará:

- Tiempo desde la solicitud hasta que Minecraft entrega la imagen.
- Tiempo que la imagen espera en la cola del trabajador.
- Tiempo de escritura PNG.
- Tiempo total desde F9 hasta el final del guardado.

Las mediciones se generan únicamente cuando se activa esta propiedad. No se debe interpretar el tiempo solicitud→imagen como una medición pura de GPU: también incluye la planificación y la devolución de llamada de Minecraft.

## Arquitectura multiversión

| Versión | Acceso al objetivo principal |
| --- | --- |
| 26.1 | `Minecraft.getMainRenderTarget()` |
| 26.2 | `Minecraft.gameRenderer.mainRenderTarget()` |
| 26.3 | `Minecraft.gameRenderer.mainRenderTarget()` |
| 26.4.1 | `Minecraft.gameRenderer.mainRenderTarget()` |

También se aíslan las diferencias de entrada de teclado. Cada versión se compila por separado y genera su propio JAR.

## Compilar localmente

Necesitas Java 25 y Gradle 9.9.4.

```bash
gradle build -PtargetMinecraft=26.1
gradle build -PtargetMinecraft=26.2
gradle build -PtargetMinecraft=26.3
gradle build -PtargetMinecraft=26.4.1
```

El JAR de cada versión aparece en `build/libs/`.

## Validación

GitHub Actions compila cada variante y después inspecciona el JAR para comprobar:

- Metadatos de Fabric y dependencia de Minecraft.
- Punto de entrada del cliente.
- Motor de capturas y adaptador gráfico.
- Traducción al español.

Esta validación confirma la estructura del artefacto, pero no sustituye las pruebas dentro del juego.

## Pruebas pendientes

- Capturas en el menú, en un mundo y con interfaces abiertas.
- Resolución, orientación, color y nitidez del PNG.
- Comparación directa del impacto frente a F2.
- Impacto en los tiempos de fotograma y uso de memoria.
- Funcionamiento con las distintas opciones gráficas de cada versión.
- Interoperabilidad con Sodium, Iris y otros cambios gráficos.

## Licencia

El proyecto aún no ha seleccionado una licencia de distribución.
