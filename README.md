# Capturador de Minecraft

Mod de cliente para Minecraft Java con Fabric. Realiza capturas PNG de la imagen renderizada por Minecraft, sin escalado ni filtros, y traslada el guardado del archivo a un hilo de trabajo.

> **Estado:** primera implementación de captura en desarrollo. Las cuatro compilaciones de CI pasan; todavía faltan pruebas dentro del juego y con diferentes sistemas gráficos.

## Versiones objetivo

| Minecraft | Fabric API de compilación | Teclado |
| --- | --- | --- |
| 26.1 | 0.145.1+26.1 | `KEYSYM` |
| 26.2 | 0.161.2+26.2 | `KEYSYM` |
| 26.3 | 0.170.0+26.3 | `KEYBOARD` |
| 26.4.1 | 0.170.1+26.4.1 | `KEYBOARD` |

Las cuatro configuraciones usan Fabric Loader 0.20.1, Fabric Loom 1.20-SNAPSHOT y Java 25.

## Uso actual

1. Instala el JAR que corresponda a tu versión de Minecraft.
2. Inicia Minecraft con Fabric.
3. Pulsa **F9** para solicitar una captura.
4. Los archivos PNG se guardan en `screenshots/CapturadorMinecraft`, dentro de la carpeta del juego.

La tecla se puede cambiar desde **Opciones → Controles → Asignación de teclas**.

## Diseño de la captura

- Se utiliza la API de captura de Minecraft para leer el objetivo gráfico principal, en lugar de hacer llamadas directas a OpenGL.
- No se cambia la resolución ni se aplica reescalado o compresión con pérdida.
- La escritura del PNG se realiza fuera del hilo de renderizado.
- Hay un único trabajador de guardado y una cola limitada.
- Se limita a dos el número de capturas pendientes: una puede estar escribiéndose y otra esperando. Así se reduce la memoria ocupada por imágenes grandes.
- Cada imagen se libera después de guardarse o si se rechaza la solicitud.

## Arquitectura multiversión

El repositorio mantiene un motor compartido y adaptadores pequeños para las diferencias de Minecraft:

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

## Pruebas pendientes

Una compilación correcta no demuestra que la captura funcione correctamente en el juego. Hay que probar:

- Inicio del mod y registro de F9.
- Capturas en el menú, en un mundo y con interfaces abiertas.
- Resolución, orientación, color y nitidez del PNG.
- Impacto en los tiempos de fotograma y uso de memoria.
- Funcionamiento con OpenGL, Vulkan cuando corresponda, Sodium, Iris y otros cambios gráficos.

## Licencia

El proyecto aún no ha seleccionado una licencia de distribución.
