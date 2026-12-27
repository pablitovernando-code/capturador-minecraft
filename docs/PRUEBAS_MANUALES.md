# Pruebas manuales del Capturador de Minecraft

Estas pruebas se deben realizar antes de declarar una versión como compatible para jugadores. Una compilación correcta y la verificación del JAR no sustituyen una prueba dentro del juego.

## Preparación

Para cada versión (26.1, 26.2, 26.3 y 26.4.1):

1. Instalar la versión correspondiente de Minecraft Java.
2. Instalar Fabric Loader y la versión de Fabric API indicada en la matriz de compatibilidad.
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

## Probar el motor experimental 26.4.1

1. Arrancar Minecraft 26.4.1 con Fabric y añadir `-Dcapturador.motorExperimental=true` a los argumentos de la JVM.
2. Comprobar en el registro que aparece "Motor experimental: activado".
3. Entrar en un mundo con Vulkan y hacer capturas con F9. Después repetir con OpenGL.
4. Comparar el PNG experimental con F2 usando la misma escena. Revisar especialmente la orientación vertical, los colores y el alfa opaco.
5. Confirmar que no hay errores de formato, memoria o búferes.
6. Cambiar la resolución mientras se juega; comprobar que el pool se reconstruye únicamente cuando no hay transferencias pendientes.
7. Cerrar y volver a abrir el mundo, cambiar el modo gráfico si es posible y comprobar que no se reutilizan búferes cerrados.
8. Probar capturas consecutivas y verificar que no se supera el límite de dos solicitudes pendientes ni el presupuesto real de 96 MiB de búferes GPU.
9. En una compilación de prueba, simular una valla nula o fallida y comprobar que el motor se deshabilita, las solicitudes pendientes pasan a la ruta estable y ningún búfer inseguro se reutiliza.
10. Verificar que cambiar la resolución durante una transferencia no provoca una liberación prematura ni deja referencias GPU perdidas.
11. Repetir el mismo escenario con el argumento experimental desactivado para comparar el motor estable.

El motor experimental no se activa en 26.1, 26.2 ni 26.3. No se debe distribuir como predeterminado hasta completar estas pruebas.

## Medir rendimiento

Para una medición temporal del motor estable, añadir `-Dcapturador.debugCapturas=true` a los argumentos de la JVM.

Para ambos motores:

1. Usar la misma escena, resolución, distancia de renderizado, backend gráfico, ajustes y límite de FPS.
2. Hacer una tanda de capturas con F2 y otra con F9, alternando el orden entre tandas.
3. Repetir al menos 20 veces por método, dejando que el juego se estabilice entre tandas.
4. Comparar los tiempos de fotograma antes, durante y después de cada captura; registrar también CPU, memoria y tiempo hasta que el archivo queda disponible.
5. Comparar las imágenes por sus píxeles, no por el hash del PNG, porque el archivo puede contener diferencias de codificación sin que cambie la imagen.
6. Repetir la prueba con una ráfaga corta para comparar cuántas capturas completas puede guardar cada método sin bloqueos ni pérdida de solicitudes.

No se debe afirmar que el mod supera a F2 por una única captura o por un único valor de FPS. Hay que comparar medianas, percentiles altos y picos repetidos. Una mejora solo cuenta si es reproducible y no degrada la imagen ni la estabilidad.

## Cierre y archivos incompletos

- Hacer una captura y cerrar inmediatamente el cliente; comprobar que el PNG queda completo o que se registra claramente que había trabajo pendiente.
- Comprobar que no aparecen PNG de tamaño cero ni archivos abandonados tras un error de escritura.
- Repetir con una carpeta de capturas sin permiso de escritura y comprobar que la imagen se libera y el contador vuelve a estar disponible.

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
