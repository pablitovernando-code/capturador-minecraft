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

Para comparar el impacto, usar la misma escena, resolución, backend gráfico, distancia de renderizado y límite de FPS. Registrar varios fotogramas antes y después de capturar. Repetir varias veces y comparar medianas y picos, no una sola lectura.

## Compatibilidad gráfica

Repetir las pruebas con las configuraciones gráficas disponibles para cada versión. En particular, probar las combinaciones compatibles con Sodium, Iris y cualquier backend gráfico alternativo que ofrezca la versión de Minecraft.

## Datos que conviene registrar

| Dato | Qué comprobar |
| --- | --- |
| Resolución | Ancho y alto del PNG |
| Calidad | Nitidez, colores y ausencia de artefactos |
| Tiempo de fotograma | Diferencia durante la captura |
| Memoria | Pico temporal y memoria tras guardar |
| CPU | Uso durante la codificación PNG |
| Estabilidad | Sin bloqueos ni errores repetidos |

No se debe afirmar que el impacto es prácticamente cero hasta medirlo en equipos reales y comparar varias capturas con la misma escena.
