# Tercera revisión profunda: fallos de concurrencia, memoria y rendimiento

Fecha: 27 de diciembre de 2026.

## Cambios realizados

### 1. Vallas GPU nulas y estados atascados

Se detectó que una valla nula podía dejar una ranura marcada como ocupada sin posibilidad de consultarla. Ahora se valida inmediatamente el resultado de `createFence()`. Si el backend no proporciona una valla, el motor se desactiva y esa solicitud se deriva a la ruta estable; el búfer potencialmente utilizado no se libera a ciegas.

### 2. Capturas perdidas al desactivar el motor

Antes, un fallo en una valla liberaba el contador de las demás solicitudes, pero no garantizaba que esas capturas volvieran a realizarse. Ahora, al desactivar el motor, cada solicitud pendiente se reintenta por la ruta estable. Las transferencias restantes solo se liberan cuando una valla confirma que han terminado.

### 3. Menos trabajo en el hilo de renderizado

Se retiró del hilo del juego el bucle que forzaba el alfa píxel a píxel. El hilo gráfico solo copia las filas nativas e invierte su orden; el trabajador PNG fija el alfa a 255 antes de codificar el archivo. No se cambia el formato PNG ni se reduce la resolución o calidad.

### 4. Presupuesto de memoria basado en la asignación real

El límite anterior comparaba el presupuesto con los bytes solicitados. El dispositivo puede devolver un búfer con una capacidad distinta. Ahora se valida y contabiliza `buffer.size()` antes de aceptar la ranura, con el límite de 48 MiB por ranura y 96 MiB combinados.

### 5. No perder referencias a recursos que fallan al cerrarse

Si `GpuBuffer.close()` falla, el mod ya no descarta la referencia ni resta ficticiamente su memoria del contador. Conserva el recurso en cuarentena, desactiva el motor y vuelve a intentar la limpieza cuando es seguro.

### 6. Comprobaciones automáticas en CI

Se incorpora `scripts/verificar_motor_experimental.py`, que comprueba invariantes estructurales: valla no nula, límite de memoria real, liberación segura, reintento estable y que el bucle de alfa no vuelva al hilo gráfico. El flujo de GitHub Actions lo ejecuta para 26.4.1.

## Lo que esta revisión no puede demostrar

- Que Vulkan y OpenGL devuelvan exactamente la misma disposición de píxeles en todas las GPU.
- Que el PNG sea idéntico píxel por píxel a F2 en instalaciones reales.
- Que el motor experimental reduzca los tiempos de fotograma o la latencia.
- Que todos los mods de renderizado que sustituyen el objetivo principal sean compatibles.
- Que no existan errores específicos de controladores que solo aparezcan durante una sesión real.

Por prudencia, el motor experimental sigue desactivado por defecto. La compilación de CI verifica compatibilidad de código y estructura del JAR, pero no reemplaza las pruebas dentro del juego.

## Pruebas necesarias antes de considerarlo terminado

1. Ejecutar Minecraft 26.4.1 con Vulkan y después OpenGL.
2. Comparar varias capturas F2/F9 de una escena fija, comprobando orientación, colores, dimensiones y alfa.
3. Repetir capturas individuales y ráfagas; observar que no hay bloqueos ni solicitudes perdidas.
4. Cambiar resolución y cerrar el cliente mientras hay trabajo pendiente.
5. Medir tiempos de fotograma, uso de CPU, memoria y tiempo hasta el PNG durante al menos 20 repeticiones por método.
6. Repetir el ciclo con el motor experimental desactivado para comprobar la ruta estable.

## Estado

Los cambios de código y las nuevas comprobaciones deben pasar la siguiente ejecución de CI. Los resultados de rendimiento y la igualdad visual siguen pendientes de pruebas reales en Minecraft.
