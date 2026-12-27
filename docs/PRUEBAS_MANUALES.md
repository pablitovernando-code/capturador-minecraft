# Pruebas manuales del Capturador de Minecraft

Estas pruebas se deben realizar antes de declarar una versión como compatible para jugadores. Una compilación correcta no sustituye una prueba dentro del juego.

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
