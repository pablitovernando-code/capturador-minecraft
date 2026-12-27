# Matriz de compatibilidad

Esta rama prepara cuatro variantes independientes del mismo mod.

| Minecraft | Fabric API | Tipo de tecla |
| --- | --- | --- |
| 26.1 | 0.145.1+26.1 | `KEYSYM` |
| 26.2 | 0.161.2+26.2 | `KEYSYM` |
| 26.3 | 0.170.0+26.3 | `KEYBOARD` |
| 26.4.1 | 0.170.1+26.4.1 | `KEYBOARD` |

## Decisiones

- Se conserva una sola raíz de proyecto.
- Gradle recibe `-PtargetMinecraft` para seleccionar versión, Fabric API y adaptador.
- Cada variante aporta únicamente las clases que usan API distinta.
- El motor de captura se desarrollará como código compartido y no se copiará cuatro veces.
- Cada variante genera un artefacto con su versión en el nombre.

## Límites de esta etapa

La matriz de compilación verifica la compilación contra las dependencias declaradas. No sustituye las pruebas dentro de Minecraft ni las pruebas de renderizado con OpenGL/Vulkan y mods gráficos.
