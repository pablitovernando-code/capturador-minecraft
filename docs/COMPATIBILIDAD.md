# Matriz de compatibilidad

Esta rama prepara cuatro variantes independientes del mismo mod. Cada JAR se compila contra la versión de Minecraft y Fabric API correspondiente.

| Minecraft | Fabric API | Tipo de tecla | Motor |
| --- | --- | --- | --- |
| 26.1 | 0.145.1+26.1 | `KEYSYM` | Estable de Minecraft |
| 26.2 | 0.161.2+26.2 | `KEYSYM` | Estable de Minecraft |
| 26.3 | 0.170.0+26.3 | `KEYBOARD` | Estable de Minecraft |
| 26.4.1 | 0.170.1+26.4.1 | `KEYBOARD` | Estable por defecto; prototipo alternativo opcional |

Todas las variantes se compilan con Fabric Loader 0.20.1, Loom 1.20-SNAPSHOT y Java 25. El metadato `fabric-api` de cada JAR fija la misma versión de API usada para compilarlo.

## Arquitectura

- Una sola raíz de proyecto.
- Gradle recibe `-PtargetMinecraft` para seleccionar versión, Fabric API y adaptador.
- Cada variante aporta únicamente las clases que usan API distinta.
- El motor estable es compartido.
- El motor experimental RenderPearl está limitado a 26.4.1 y solo se activa con `-Dcapturador.motorExperimental=true`.
- Cada variante genera un artefacto con su versión en el nombre.

## Diferencias de entrada y renderizado

- 26.1 usa `InputConstants.Type.KEYSYM` y `Minecraft.getMainRenderTarget()`.
- 26.2 usa `InputConstants.Type.KEYSYM` y `Minecraft.gameRenderer.mainRenderTarget()`.
- 26.3 y 26.4.1 usan `InputConstants.Type.KEYBOARD` y `Minecraft.gameRenderer.mainRenderTarget()`.

## Límites de validación

La matriz de compilación verifica la compilación contra las dependencias declaradas y que los JAR contengan las clases esperadas. No sustituye las pruebas dentro de Minecraft ni las pruebas de renderizado con Vulkan/OpenGL, igualdad de píxeles, dispositivos recreados y mods gráficos.

El motor experimental no se marca como compatible con jugadores hasta completar estas pruebas.
