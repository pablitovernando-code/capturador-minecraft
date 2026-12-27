# Capturador de Minecraft

Mod de cliente para Minecraft Java con Fabric. Realiza capturas PNG de resolución completa y busca reducir el trabajo añadido al renderizado.

> **Estado:** los cuatro JAR se compilan y verifican automáticamente. El motor alternativo de 26.4.1 es experimental; todavía faltan pruebas dentro del juego y mediciones comparativas frente a F2.

## Versiones objetivo

| Minecraft | Fabric API de compilación | Teclado |
| --- | --- | --- |
| 26.1 | 0.145.1+26.1 | `KEYSYM` |
| 26.2 | 0.161.2+26.2 | `KEYSYM` |
| 26.3 | 0.170.0+26.3 | `KEYBOARD` |
| 26.4.1 | 0.170.1+26.4.1 | `KEYBOARD` |

Las cuatro configuraciones usan Fabric Loader 0.20.1, Fabric Loom 1.20-SNAPSHOT y Java 25.

## Instalación y uso

1. Descarga el JAR que corresponde exactamente a tu versión de Minecraft.
2. Instala Fabric Loader y la Fabric API de esa misma versión.
3. Copia el JAR del mod en la carpeta `mods` de la instancia.
4. Inicia Minecraft con Fabric.
5. Pulsa **F9** para solicitar una captura.
6. Los PNG se guardan en `screenshots/CapturadorMinecraft`, dentro de la carpeta del juego.

La tecla se puede cambiar desde **Opciones → Controles → Asignación de teclas**.

## Dos motores para 26.4.1

El motor normal sigue siendo el predeterminado: usa la captura de Minecraft y guarda el PNG en un hilo de trabajo.

También se ha añadido un **prototipo experimental opcional**, solo para Minecraft 26.4.1. Para activarlo, añade este argumento a la JVM:

```text
-Dcapturador.motorExperimental=true
```

Con F9, el prototipo intenta:

- Reutilizar hasta dos búferes de lectura de GPU.
- Usar una valla de GPU consultada sin espera antes de leer el búfer.
- Comprobar el formato, los permisos, el tamaño y el estado de los recursos antes de reutilizarlos.
- Evitar crear un `int[]` temporal al copiar los píxeles a `NativeImage`.
- Codificar y escribir el PNG en un hilo de trabajo.
- Mantener un máximo de dos capturas pendientes y un presupuesto de hasta 96 MiB para los búferes de lectura.

Si el backend, formato, tamaño o hilo no son compatibles, se recurre al capturador estable. Las solicitudes que excedan el límite se rechazan de forma controlada.

**Este prototipo no está demostrado como más rápido que F2.** Reutilizar búferes puede reducir asignaciones, pero la transferencia de píxeles desde la GPU sigue siendo necesaria. Hay que medir la captura, los tiempos de fotograma, la memoria y la calidad en Vulkan y OpenGL antes de promoverlo a motor predeterminado.

Las versiones 26.1, 26.2 y 26.3 continúan usando el motor estable.

## Diseño de la captura estable

- Se utiliza la API de captura de Minecraft para leer el objetivo gráfico principal.
- No se cambia la resolución ni se aplica reescalado o compresión con pérdida.
- La escritura y codificación PNG se realizan en un hilo de trabajo independiente.
- Hay un único trabajador de guardado y una cola limitada.
- Cada imagen se libera después de guardarse o si se rechaza la solicitud.
- Al cerrar el cliente, el trabajador deja de aceptar nuevas solicitudes y espera de forma limitada a que termine el guardado pendiente.

## Medición opcional

Para medir las fases del motor estable, añade este argumento a la JVM:

```text
-Dcapturador.debugCapturas=true
```

El registro separa el tiempo desde la solicitud hasta que Minecraft entrega la imagen, la espera de cola, la escritura PNG y el tiempo total. La primera medición no es exclusivamente tiempo de GPU: también incluye planificación y callback.

## Arquitectura multiversión

| Versión | Acceso al objetivo principal |
| --- | --- |
| 26.1 | `Minecraft.getMainRenderTarget()` |
| 26.2 | `Minecraft.gameRenderer.mainRenderTarget()` |
| 26.3 | `Minecraft.gameRenderer.mainRenderTarget()` |
| 26.4.1 | `Minecraft.gameRenderer.mainRenderTarget()` |

También se aíslan las diferencias de entrada de teclado. Cada versión se compila por separado y genera su propio JAR.

## Compilar localmente

Necesitas Java 25 y Gradle 9.9.4.

```bash
gradle build -PtargetMinecraft=26.1
gradle build -PtargetMinecraft=26.2
gradle build -PtargetMinecraft=26.3
gradle build -PtargetMinecraft=26.4.1
```

El JAR de cada versión aparece en `build/libs/`.

## Validación

GitHub Actions compila cada variante y después inspecciona el JAR para comprobar metadatos de Fabric, el punto de entrada, las clases del motor y la traducción española. En 26.4.1 también comprueba que el prototipo experimental se incluye. Los artefactos descargables excluyen los JAR de fuentes.

Esta validación confirma la estructura del artefacto, pero no sustituye las pruebas dentro del juego.

## Pruebas pendientes

- Capturas en el menú, en un mundo y con interfaces abiertas.
- Resolución, orientación, color y nitidez del PNG.
- Comparación directa del impacto frente a F2.
- Impacto en los tiempos de fotograma y uso de memoria.
- Funcionamiento con Vulkan y OpenGL.
- Interoperabilidad con Sodium, Iris, cambios de resolución y recreación de dispositivos gráficos.

## Licencia

Los metadatos de Fabric declaran `All-Rights-Reserved`. El repositorio no incluye una licencia de código abierto permisiva; no debe asumirse que el código puede redistribuirse o reutilizarse libremente.
