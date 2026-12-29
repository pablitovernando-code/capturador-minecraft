# Capturador de Minecraft

Mod de cliente para Minecraft Java con Fabric. Realiza capturas PNG de resolución completa y busca reducir el trabajo añadido al renderizado.

> **Estado:** se publican cuatro JAR para cubrir siete versiones de Minecraft. GitHub Actions compila cada parche exacto por separado y verifica el contenido de cada compilación. La compatibilidad en ejecución todavía requiere pruebas dentro del juego.

## Versiones y JAR

| JAR | Versiones cubiertas | Minecraft usado en CI para compilar el JAR | Fabric API incluida como dependencia |
| --- | --- | --- | --- |
| `capturador-minecraft-26.1.x` | 26.1, 26.1.1 y 26.1.2 | 26.1 | 0.155.5+26.1.2 |
| `capturador-minecraft-26.2` | 26.2 | 26.2 | 0.161.2+26.2 |
| `capturador-minecraft-26.3` | 26.3 | 26.3 | 0.170.0+26.3 |
| `capturador-minecraft-26.4.x` | 26.4 y 26.4.1 | 26.4 | 0.170.1+26.4.1 |

Las familias 26.1.x y 26.4.x reutilizan un solo adaptador porque las APIs necesarias para este mod compilan contra todos los parches de su familia. La CI vuelve a compilar el código contra **cada versión exacta**. Para reducir el riesgo de usar una API añadida en un parche posterior, los JAR distribuibles se generan desde el primer parche de cada familia (26.1 y 26.4); los parches posteriores se compilan también como pruebas de compatibilidad.

La dependencia de Minecraft usa el rango de la familia (`~26.1`, `~26.2`, `~26.3` o `~26.4`). Fabric API debe ser la versión indicada en la tabla.

Las cuatro configuraciones usan Fabric Loader 0.20.1, Fabric Loom 1.20-SNAPSHOT y Java 25.

## Instalación y uso

1. Descarga el JAR de la familia de tu versión de Minecraft.
2. Instala Fabric Loader y la Fabric API indicada en la tabla.
3. Copia el JAR del mod en la carpeta `mods` de la instancia.
4. Inicia Minecraft con Fabric.
5. Pulsa **F9** para solicitar una captura.
6. Los PNG se guardan en `screenshots/CapturadorMinecraft`, dentro de la carpeta del juego.

La tecla se puede cambiar desde **Opciones → Controles → Asignación de teclas**.

## Dos motores en la familia 26.4.x

El motor normal sigue siendo el predeterminado: usa la captura de Minecraft y guarda el PNG en un hilo de trabajo.

También se ha añadido un prototipo experimental opcional. Para activarlo, añade este argumento a la JVM:

```text
-Dcapturador.motorExperimental=true
```

Con F9, el prototipo intenta reutilizar hasta dos búferes de lectura GPU, comprobar su finalización mediante vallas no bloqueantes y guardar el PNG en segundo plano. Comprueba el formato, los permisos, el tamaño y el estado de los recursos antes de reutilizarlos.

El motor reproduce la inversión vertical y el alfa opaco de la captura vanilla. Si no puede verificar con seguridad una transferencia GPU, deshabilita el motor experimental, conserva los recursos potencialmente ocupados hasta cerrar el backend y recurre a la captura estable para las siguientes solicitudes.

**El prototipo no está demostrado como más rápido que F2.** Además, aunque compila contra 26.4 y 26.4.1, su funcionamiento gráfico debe probarse por separado en ambos parches y con Vulkan y OpenGL antes de recomendar su activación. Déjalo desactivado durante las primeras pruebas.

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

## Analizar los resultados del benchmark 26.4.x

El repositorio incluye `scripts/analizar_benchmark.py` para comprobar los archivos que genera F10. Desde la raíz del repositorio:

```powershell
py scripts\analizar_benchmark.py "C:\ruta\a\formatos_..."
```

Comprueba PNG, QOI, BMP y TGA contra la muestra RAW RGBA, compara los píxeles exactamente y genera `informe.md` y `informe.json`. Para medir JPEG en MSE/PSNR se puede instalar Pillow; no se necesita Pillow para los formatos sin pérdida. La herramienta es externa al juego y no afecta al uso normal de F9.

## Arquitectura multiversión

| Familia | Adaptador de entrada | Acceso al objetivo principal |
| --- | --- | --- |
| 26.1.x | `KEYSYM` | Adaptador 26.1: `Minecraft.getMainRenderTarget()` |
| 26.2 | `KEYSYM` | Adaptador 26.2: `Minecraft.gameRenderer.mainRenderTarget()` |
| 26.3 | `KEYBOARD` | Adaptador 26.3: `Minecraft.gameRenderer.mainRenderTarget()` |
| 26.4.x | `KEYBOARD` | Adaptador 26.4.1: `Minecraft.gameRenderer.mainRenderTarget()` |

La compilación exacta de cada parche se mantiene en CI para detectar cambios inesperados aunque el JAR se comparta dentro de una familia.

## Compilar localmente

Necesitas Java 25 y Gradle 9.9.4. Puedes compilar cualquier versión exacta de la matriz:

```bash
gradle clean build -PtargetMinecraft=26.1
gradle clean build -PtargetMinecraft=26.1.1
gradle clean build -PtargetMinecraft=26.1.2
gradle clean build -PtargetMinecraft=26.2
gradle clean build -PtargetMinecraft=26.3
gradle clean build -PtargetMinecraft=26.4
gradle clean build -PtargetMinecraft=26.4.1
```

El nombre del JAR identifica la familia compatible. Para generar el JAR distribuible de una familia se usa su parche base: 26.1, 26.2, 26.3 o 26.4.

## Validación

GitHub Actions ejecuta siete compilaciones independientes, una por cada versión exacta de Minecraft. Cada compilación comprueba:

- Que el proyecto compila contra las clases de esa versión.
- Que el JAR incluye el punto de entrada del cliente, los servicios y el adaptador.
- Que el manifiesto declara el rango de Minecraft y la versión de Fabric API correspondientes.
- Que se incluye la traducción española.
- Que el motor experimental solo aparece en el artefacto de la familia 26.4.x.

Solo cuatro de los siete trabajos publican un artefacto, uno por familia. **Una compilación correcta confirma compatibilidad de compilación, no compatibilidad completa en ejecución.**

## Pruebas pendientes dentro del juego

- Instalar y arrancar el JAR compartido en cada uno de los siete parches.
- Capturas en el menú, en un mundo y con interfaces abiertas.
- Igualdad de píxeles, orientación y alfa frente a F2.
- Funcionamiento con Vulkan y OpenGL en 26.4 y 26.4.1.
- Comparación directa del impacto frente a F2.
- Impacto en los tiempos de fotograma y uso de memoria.
- Interoperabilidad con Sodium, Iris, cambios de resolución y recreación de dispositivos gráficos.

## Licencia

Los metadatos de Fabric declaran `All-Rights-Reserved`. El repositorio no incluye una licencia de código abierto permisiva; no debe asumirse que el código puede redistribuirse o reutilizarse libremente.
