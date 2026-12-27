# Auditoría técnica de eficiencia y errores

Fecha: 27 de diciembre de 2026.

## Alcance

Se revisaron las cuatro variantes de entrada y renderizado, el servicio de captura compartido, el prototipo gráfico 26.4.1, el flujo de compilación, el verificador de JAR y la documentación.

La compilación automática confirma las APIs de las versiones objetivo, pero no sustituye la ejecución real del cliente ni las pruebas de imagen y rendimiento.

## Hallazgos corregidos

### Comunes a 26.1, 26.2, 26.3 y 26.4.1

1. **Ciclo de vida del escritor PNG:** el servicio estable no apagaba ni esperaba a su trabajador al salir del cliente. Ahora registra el evento de cierre y espera de forma limitada hasta cinco segundos a que terminen las escrituras ya entregadas.
2. **Capturas después del cierre:** se bloquean nuevas solicitudes cuando comienza el cierre. Los callbacks tardíos que intenten enviar una imagen a un escritor cerrado son rechazados y la imagen se libera.
3. **Trabajo de disco fuera del hilo de juego:** se conserva un solo trabajador y una cola acotada; el guardado no mueve la codificación PNG al hilo de renderizado.
4. **Diferencias por versión:** se mantienen aisladas las diferencias KEY​SYM/KEYBOARD y el acceso al objetivo principal; no se duplicó lógica del motor estable.

### Minecraft 26.4.1 experimental

1. **Validación de la textura de origen:** ahora se exige RGBA8_UNORM, que la textura no esté cerrada y que tenga permiso COPY_SRC.
2. **Pool de búferes obsoleto:** ahora se comprueban cambios de resolución, identidad del dispositivo, recursos cerrados y ranuras invalidadas antes de reutilizar el pool.
3. **Reutilización segura:** cada búfer debe conservar los permisos MAP_READ y COPY_DST y capacidad suficiente antes de reutilizarlo.
4. **Memoria limitada:** se mantienen dos ranuras, 48 MiB por ranura y 96 MiB máximos para el pool.
5. **Fallback de error:** los errores de valla o conversión liberan la reserva e intentan la ruta estable en lugar de dejar la captura sin alternativa.
6. **Aislamiento del hilo de guardado:** la ruta de destino se resuelve en el hilo del cliente y se pasa como Path al trabajador; el hilo PNG ya no consulta Minecraft.
7. **Cierre de recursos:** se espera de forma limitada al trabajador, se liberan búferes sin transferencias pendientes y se avisa si queda una transferencia GPU en vuelo.

### Distribución y mantenimiento

1. **Artefactos de GitHub Actions:** se excluyen los JAR `-sources` del archivo descargable normal para evitar que se confundan con el mod instalable.
2. **Verificación multiversión:** el verificador exige la clase experimental solo para 26.4.1 y comprueba que no se cuele en 26.1, 26.2 o 26.3.
3. **Documentación:** se ha alineado la matriz con los dos motores, se ha aclarado la dependencia de Fabric API y se ha documentado el estado de licencia.

## Estado por versión

| Versión | Entrada F9 | Adaptador de render | Motor de captura | Comprobación pendiente |
| --- | --- | --- | --- | --- |
| 26.1 | KEYSYM | getMainRenderTarget | Estable compartido | Captura real y PNG |
| 26.2 | KEYSYM | gameRenderer.mainRenderTarget | Estable compartido | Captura real y PNG |
| 26.3 | KEYBOARD | gameRenderer.mainRenderTarget | Estable compartido | Captura real y PNG |
| 26.4.1 | KEYBOARD | gameRenderer.mainRenderTarget | Estable por defecto + experimental opcional | Vulkan/OpenGL, orientación, color y tiempos |

## Riesgos que no se pueden cerrar solo con compilación

- Orden de canales y orientación vertical del buffer mapeado en Vulkan y OpenGL.
- Comportamiento con Sodium, Iris, cambios de dispositivo y pérdida del contexto.
- Impacto en mediana, p95 y máximo de tiempos de fotograma comparado con F2.
- Consumo máximo de RAM/VRAM durante ráfagas.
- Que la API gráfica devuelva las notificaciones de finalización en el hilo esperado en cada backend.

Por estos motivos el prototipo continúa desactivado por defecto y no se afirma que supere a F2 hasta medirlo dentro del juego.

## Criterio de aceptación

Una mejora se conserva si las pruebas reproducibles muestran menor impacto o menor latencia en capturas repetidas, conserva la igualdad de píxeles y no aumenta de forma inaceptable memoria, errores o incompatibilidades.
