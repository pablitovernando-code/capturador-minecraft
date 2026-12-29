# Pruebas manuales del Capturador de Minecraft

Estas pruebas se deben realizar antes de declarar una versión como compatible para jugadores. Una compilación correcta y la verificación del JAR no sustituyen una prueba dentro del juego.

## Matriz de JAR

| JAR que se instala | Versiones donde probarlo |
| --- | --- |
| `capturador-minecraft-26.1.x` | 26.1, 26.1.1 y 26.1.2 |
| `capturador-minecraft-26.2` | 26.2 |
| `capturador-minecraft-26.3` | 26.3 |
| `capturador-minecraft-26.4.x` | 26.4 y 26.4.1 |

No basta con probar el JAR 26.1.x solamente en 26.1.2 ni el 26.4.x solamente en 26.4.1: hay que arrancar ambos JAR en todos los parches enumerados para confirmar la compatibilidad de ejecución.

## Preparación

Para cada una de las siete versiones:

1. Instalar la versión exacta de Minecraft Java indicada.
2. Instalar Fabric Loader 0.20.1 o una versión compatible y la Fabric API indicada en el README.
3. Copiar el JAR de su familia en la carpeta `mods` de la instancia.
4. Iniciar el juego y comprobar que el mod aparece cargado en `logs/latest.log`.

## Captura básica

1. Entrar en un mundo.
2. Esperar a que termine de cargar la escena.
3. Pulsar F9.
4. Comprobar que aparece un PNG en `screenshots/CapturadorMinecraft`.
5. Abrir la imagen y comprobar que no está vacía ni corrupta.
6. Comparar sus dimensiones con la resolución del objetivo principal de Minecraft.
7. Repetir con F2 en la misma escena para comparar las imágenes.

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

## Pruebas gráficas de 26.4.x

1. Probar primero el motor estable con Vulkan.
2. Repetir con OpenGL.
3. Comparar la captura F9 con F2 en la misma escena.
4. Revisar orientación vertical, colores, alfa y dimensiones.
5. Cambiar la resolución y comprobar que el mod continúa capturando correctamente.
6. Repetir el arranque y cierre del mundo para comprobar el ciclo de vida de los recursos gráficos.

## Comparar formatos en 26.4.x (benchmark experimental)

Esta prueba solo está disponible en los JAR de la familia 26.4.x y permanece desactivada por defecto. No cambia F9 ni el formato PNG habitual.

1. Añadir `-Dcapturador.benchmarkFormatos=true` a los argumentos de la JVM.
2. Iniciar Minecraft 26.4 o 26.4.1 con el JAR `capturador-minecraft-26.4.x`.
3. Entrar en un mundo y esperar a que la escena esté estable.
4. Pulsar F10 una vez. Se toma una única captura de referencia y se procesan los formatos en un trabajador separado.
5. Esperar a que el registro indique que el benchmark terminó.
6. Abrir `screenshots/CapturadorMinecraft/benchmarks` y la carpeta `formatos_...` más reciente.
7. Revisar `resultados.csv`, `LEEME.txt` y los archivos de muestra.

La primera versión compara PNG STB actual, QOI RGB/RGBA cuando el alfa es opaco, JPEG q95/q90 cuando el alfa es opaco, BMP RGBA, TGA RGBA con la configuración STB existente y RAW RGBA. Se realizan dos calentamientos y veinte escrituras medidas por variante. El CSV incluye mediana, p95, máximo, CPU del hilo codificador si la JVM permite medirla y tamaño final.

El tiempo medido incluye codificación y escritura al SSD. Esta prueba aísla los codificadores usando los mismos píxeles, pero todavía no mide el coste de lectura GPU del motor experimental ni demuestra una mejora de FPS. JPEG tiene pérdida; QOI, PNG, BMP, TGA y RAW conservan los píxeles. RAW es un flujo RGBA sin cabecera y necesita las dimensiones registradas para interpretarse.

No se debe ejecutar repetidamente mientras una prueba está en curso. El benchmark es experimental y puede elevar temporalmente la carga de CPU/disco; F9 conserva su comportamiento habitual.

### Verificar automáticamente los archivos generados

El repositorio incluye `scripts/analizar_benchmark.py`. Desde la carpeta raíz del repositorio, ejecuta en Windows:

```powershell
py scripts\analizar_benchmark.py "C:\ruta\a\screenshots\CapturadorMinecraft\benchmarks\formatos_..."
```

En Linux/macOS:

```bash
python3 scripts/analizar_benchmark.py "/ruta/a/screenshots/CapturadorMinecraft/benchmarks/formatos_..."
```

El analizador usa el RAW RGBA como referencia y comprueba dimensiones, estructura e integridad de PNG, QOI, BMP y TGA; después compara cada canal RGBA píxel a píxel. También calcula SHA-256 de las muestras y crea `informe.md` e `informe.json`. JPEG se evalúa con MSE/PSNR solo cuando Pillow está instalado; no es necesario para los formatos sin pérdida.

Para que una muestra sin pérdida deba superar la comparación exacta, añade `--estricto`. El analizador no sustituye la comparación de F2/F9 ni mide FPS, VRAM o memoria nativa.

## Probar el motor experimental de 26.4.x

El motor experimental permanece desactivado por defecto. No lo actives hasta que el motor estable haya pasado las pruebas básicas de esa versión.

1. Arrancar con `-Dcapturador.motorExperimental=true`.
2. Comprobar en el registro que aparece "Motor experimental: activado".
3. Entrar en un mundo y hacer capturas con F9.
4. Repetir por separado en Minecraft 26.4 y 26.4.1, tanto con Vulkan como con OpenGL.
5. Comparar el PNG experimental con F2. Revisar orientación vertical, colores, alfa y dimensiones.
6. Confirmar que no hay errores de formato, memoria o búferes.
7. Cambiar la resolución mientras se juega; comprobar que el pool se reconstruye únicamente cuando no hay transferencias pendientes.
8. Cerrar y volver a abrir el mundo, cambiar el modo gráfico si es posible y comprobar que no se reutilizan búferes cerrados.
9. Probar capturas consecutivas y verificar que no se supera el límite de dos solicitudes pendientes ni el presupuesto real de 96 MiB de búferes GPU.
10. Comprobar que una valla fallida deshabilita el motor y hace que las solicitudes siguientes vuelvan a la ruta estable.

No se debe distribuir como motor predeterminado hasta completar estas pruebas.

## Medir rendimiento

Para una medición temporal del motor estable, añadir `-Dcapturador.debugCapturas=true` a los argumentos de la JVM.

Para ambos motores:

1. Usar la misma escena, resolución, distancia de renderizado, backend gráfico, ajustes y límite de FPS.
2. Hacer una tanda de capturas con F2 y otra con F9, alternando el orden entre tandas.
3. Repetir al menos 20 veces por método, dejando que el juego se estabilice entre tandas.
4. Comparar tiempos de fotograma antes, durante y después de cada captura; registrar también CPU, memoria y tiempo hasta que el archivo queda disponible.
5. Comparar las imágenes por sus píxeles, no por el hash del PNG, porque el archivo puede contener diferencias de codificación sin que cambie la imagen.
6. Repetir con una ráfaga corta para comparar cuántas capturas completas puede guardar cada método sin bloqueos ni pérdida de solicitudes.

No se debe afirmar que el mod supera a F2 por una única captura o por un único valor de FPS. Hay que comparar medianas, percentiles altos y picos repetidos. Una mejora solo cuenta si es reproducible y no degrada la imagen ni la estabilidad.

## Cierre y archivos incompletos

- Hacer una captura y cerrar inmediatamente el cliente; comprobar que el PNG queda completo o que se registra claramente que había trabajo pendiente.
- Comprobar que no aparecen PNG de tamaño cero ni archivos abandonados tras un error de escritura.
- Repetir con una carpeta de capturas sin permiso de escritura y comprobar que la imagen se libera y el contador vuelve a estar disponible.

## Datos que conviene registrar

| Dato | Qué comprobar |
| --- | --- |
| Versión | Parche exacto y JAR usado |
| Resolución | Ancho y alto del PNG |
| Calidad | Nitidez, colores y ausencia de artefactos |
| Tiempo de fotograma | Diferencia durante la captura |
| Latencia | Tiempo desde la solicitud hasta la imagen y el archivo |
| Memoria | Pico temporal y memoria tras guardar |
| CPU | Uso durante la codificación PNG |
| Estabilidad | Sin bloqueos ni errores repetidos |

No se debe afirmar que el impacto es prácticamente cero hasta medirlo en equipos reales y comparar varias capturas con la misma escena.
