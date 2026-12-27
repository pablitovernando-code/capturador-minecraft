# Pruebas manuales del Capturador de Minecraft

Estas pruebas se deben realizar antes de declarar una versión como compatible para jugadores. Una compilación correcta y la verificación del JAR no sustituyen una prueba dentro del juego.

## Preparación

Para cada versión (26.1, 26.2, 26.3 y 26.4.1):

1. Instalar la versión correspondiente de Minecraft Java.
2. Instalar Fabric Loader y la Fabric API de esa misma versión.
3. Copiar el JAR que tenga el sufijo correcto de Minecraft.
4. Iniciar el juego y comprobar que el mod aparece cargado en el registro.

## Captura básica

1. Entrar en un mundo.
2. Esperar a que termine de cargar la escena.
3. Pulsar F9.
4. Comprobar que aparece un PNG en `screenshots/CapturadorMinecraft`.
5. Abrir la imagen y comprobar que no está vacía ni corrupta.
6. Comparar sus dimensiones con la resolución del objetivo principal de Minecraft.

## Escenarios

- Menú principal.
- Mundo normal, con HUD visible.
- HUD oculto.
- Inventario y otras pantallas de interfaz.
- Pantalla en ventana.
- Pantalla completa.
- Distintas resoluciones y escalas de GUI.
- Varias capturas consecutivas.
- Una ráfaga de pulsaciones: las solicitudes que superen el límite deben rechazarse sin acumular memoria indefinidamente.
- Directorio de capturas sin permisos de escritura: debe registrarse un error y liberarse la imagen.
- Nombre de archivo repetido o ya existente: no debe sobrescribirse una captura previa.

## Medir rendimiento

Para una medición temporal, añadir `-Dcapturador.debugCapturas=true` a los argumentos de la JVM.

El registro separa:

| Medición | Qué representa |
| --- | --- |
| Solicitud → imagen | Tiempo hasta que Minecraft entrega el NativeImage |
| Espera de cola | Tiempo que la imagen espera al trabajador |
| Escritura PNG | Tiempo de codificación y escritura del archivo |
| Total | Tiempo desde F9 hasta finalizar el guardado |

La primera medición no es exclusivamente tiempo de GPU; contiene también la planificación y la devolución de llamada del juego.

## Comparación directa con la captura vanilla (F2)

Esta es la prueba que permitirá decidir si una optimización merece quedarse:

1. Usar la misma escena, resolución, distancia de renderizado, backend gráfico, ajustes y límite de FPS.
2. Hacer una tanda de capturas con F2 y otra con F9, alternando el orden entre tandas.
3. Repetir al menos 20 veces por método, dejando que el juego se estabilice entre tandas.
4. Comparar los tiempos de fotograma antes, durante y después de cada captura; registrar también CPU, memoria y tiempo hasta que el archivo queda disponible.
5. Comparar las imágenes por sus píxeles, no por el hash del PNG, porque el archivo puede contener diferencias de codificación sin que cambie la imagen.
6. Repetir la prueba con una ráfaga corta para comparar cuántas capturas completas puede guardar cada método sin bloqueos ni pérdida de solicitudes.

No se debe afirmar que el mod supera a F2 por una única captura o por un único valor de FPS. Hay que comparar medianas, percentiles altos y picos repetidos. Una mejora solo cuenta si es reproducible y no degrada la imagen ni la estabilidad.

## Compatibilidad gráfica

Repetir las pruebas con las configuraciones gráficas disponibles para cada versión. En particular, probar las combinaciones compatibles con Sodium, Iris y cualquier backend gráfico alternativo que ofrezca la versión de Minecraft.

## Datos que conviene registrar

| Dato | Qué comprobar |
| --- | --- |
| Resolución | Ancho y alto del PNG |
| Calidad | Nitidez, colores y ausencia de artefactos |
| Tiempo de fotograma | Diferencia durante la captura |
| Latencia | Tiempo desde la solicitud hasta la imagen y el archivo |
| Memoria | Pico temporal y memoria tras guardar |
| CPU | Uso durante la codificación PNG |
| Estabilidad | Sin bloqueos ni errores repetidos |

No se debe afirmar que el impacto es prácticamente cero hasta medirlo en equipos reales y comparar varias capturas con la misma escena.
