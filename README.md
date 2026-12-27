# Capturador de Minecraft

Mod de cliente para **Minecraft Java 26.4.1 + Fabric**. Su objetivo es realizar capturas de pantalla con la menor interferencia posible en el juego y conservar la calidad visual original.

> **Estado:** estructura inicial del proyecto. La captura optimizada todavía está en desarrollo; esta primera base prepara el entorno, la tecla configurable y la compilación automática.

## Objetivos del proyecto

- Capturas PNG sin pérdida de calidad.
- Mantener la resolución original del fotograma.
- Reducir al mínimo el trabajo en el hilo de renderizado.
- Evitar pausas perceptibles durante la captura.
- Escribir los archivos de forma asíncrona cuando sea seguro.
- Controlar el uso de memoria y evitar copias innecesarias.
- Mantener compatibilidad con otros mods y configuraciones gráficas.

## Versiones objetivo

| Componente | Versión |
| --- | --- |
| Minecraft | 26.4.1 |
| Mod Loader | Fabric |
| Fabric Loader | 0.20.1 |
| Fabric API | 0.170.1+26.4.1 |
| Java | 25 |
| Gradle | 9.9.4 |
| Fabric Loom | 1.20-SNAPSHOT |

Las versiones de Minecraft y Fabric se han tomado de la página oficial de desarrollo de Fabric. Se actualizarán cuando cambien las versiones recomendadas.

## Compilar

Necesitas un JDK 25 y Gradle 9.9.4 o una instalación de Gradle compatible.

En Windows:

```powershell
gradle build
```

En Linux/macOS:

```bash
gradle build
```

El archivo JAR se generará en `build/libs/`.

## Tecla

La estructura inicial registra una tecla configurable en **Opciones → Controles → Asignación de teclas**, dentro de la categoría del mod. La acción de captura se implementará en las siguientes etapas.

## Desarrollo

1. Confirmar que el proyecto compila en GitHub Actions.
2. Implementar la captura desde el fotograma renderizado.
3. Separar la lectura del fotograma y la escritura del PNG.
4. Medir el impacto en FPS, tiempo de fotograma y memoria.
5. Probar compatibilidad con Sodium, Iris y distintos tamaños de pantalla.

## Licencia

Todavía no se ha seleccionado una licencia. No se debe redistribuir este proyecto como si tuviera una licencia permisiva hasta que se elija una.
