# Capturador de Minecraft

Mod de cliente para Minecraft Java con Fabric. El objetivo es realizar capturas PNG sin pérdida de calidad y con el menor impacto posible en el rendimiento.

> **Estado:** base multiversión en desarrollo. La captura real todavía no está implementada.

## Versiones objetivo

| Minecraft | Fabric API de compilación | Adaptador de entrada |
| --- | --- | --- |
| 26.1 | 0.145.1+26.1 | `KEYSYM` |
| 26.2 | 0.161.2+26.2 | `KEYSYM` |
| 26.3 | 0.170.0+26.3 | `KEYBOARD` |
| 26.4.1 | 0.170.1+26.4.1 | `KEYBOARD` |

Las cuatro configuraciones usan Fabric Loader 0.20.1, Fabric Loom 1.20-SNAPSHOT y Java 25, siguiendo las plantillas oficiales de Fabric consultadas para cada rama.

## Cómo funciona la compatibilidad

No intentamos forzar un único JAR para cuatro versiones distintas. El repositorio mantiene:

- Un único proyecto y una sola base de código común.
- Un adaptador pequeño para las API que cambian entre versiones.
- Una compilación independiente por versión de Minecraft.
- Un JAR con el número de versión en su nombre.
- Una matriz de GitHub Actions que comprueba las cuatro compilaciones.

El código común del motor de captura se añadirá en los siguientes pasos. Los adaptadores deben limitarse a conectar las diferencias de la versión; no deben duplicar el motor.

## Compilar localmente

Necesitas Java 25 y Gradle 9.9.4.

Desde la raíz del proyecto, ejecuta uno de estos comandos:

```bash
gradle build -PtargetMinecraft=26.1
gradle build -PtargetMinecraft=26.2
gradle build -PtargetMinecraft=26.3
gradle build -PtargetMinecraft=26.4.1
```

El JAR de cada versión aparece en `build/libs/`.

La versión predeterminada es 26.4.1:

```bash
gradle build
```

## Objetivos del motor de capturas

- Guardar PNG sin pérdida.
- Conservar los píxeles y la resolución del fotograma capturado.
- Evitar trabajo pesado en el hilo de renderizado.
- Trasladar la codificación y escritura a un trabajador cuando sea seguro.
- Limitar las copias de memoria y el uso de RAM.
- Evitar depender directamente de OpenGL para que el diseño pueda convivir con distintos backends gráficos.
- Probar la interoperabilidad con Sodium, Iris y otras modificaciones gráficas.

## Validación

Una compilación correcta demuestra que el código compila contra las dependencias de esa versión. No demuestra por sí sola que el mod funcione en el juego. Cada JAR deberá probarse en su versión correspondiente antes de marcarse como compatible.

## Desarrollo

1. Mantener la matriz multiversión compilable.
2. Implementar una interfaz común de captura.
3. Crear adaptadores gráficos según las APIs reales de cada Minecraft.
4. Implementar la codificación PNG y la escritura asíncrona.
5. Medir tiempos de fotograma, memoria y compatibilidad en juego.
