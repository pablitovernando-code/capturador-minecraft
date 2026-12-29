#!/usr/bin/env python3
"""Verifica muestras del benchmark F10 contra el RAW RGBA de referencia.

La herramienta usa solo la biblioteca estándar. Pillow es opcional para medir
la calidad JPEG; nunca se usa para evaluar formatos sin pérdida.
"""
from __future__ import annotations

import argparse
import csv
import hashlib
import json
import math
import os
import platform
import struct
import zlib
from dataclasses import dataclass
from pathlib import Path
from typing import Any


class BenchmarkError(ValueError):
    pass


@dataclass(frozen=True)
class Imagen:
    ancho: int
    alto: int
    rgba: bytes


EXTENSIONES = {
    "PNG-STB-actual": "png",
    "QOI-RGBA": "qoi",
    "QOI-RGB": "qoi",
    "BMP-RGBA": "bmp",
    "TGA-RGBA-configuracion-STB": "tga",
    "RAW-RGBA": "rgba",
    "JPG-q95": "jpg",
    "JPG-q90": "jpg",
}
SIN_PERDIDA = set(EXTENSIONES) - {"JPG-q95", "JPG-q90"}


def exigir(ok: bool, mensaje: str) -> None:
    if not ok:
        raise BenchmarkError(mensaje)


def decodificar_png(ruta: Path) -> Imagen:
    data = ruta.read_bytes()
    exigir(data.startswith(b"\x89PNG\r\n\x1a\n"), "Firma PNG incorrecta.")
    pos = 8
    ancho = alto = profundidad = tipo_color = None
    ids: list[bytes] = []
    fin = False
    while pos < len(data):
        exigir(pos + 12 <= len(data), "Chunk PNG truncado.")
        n = struct.unpack_from(">I", data, pos)[0]
        tipo = data[pos + 4:pos + 8]
        inicio, final = pos + 8, pos + 8 + n
        exigir(final + 4 <= len(data), "Datos PNG truncados.")
        payload = data[inicio:final]
        crc = struct.unpack_from(">I", data, final)[0]
        exigir((zlib.crc32(tipo + payload) & 0xFFFFFFFF) == crc,
               "CRC PNG incorrecto en " + tipo.decode("ascii", "replace"))
        if tipo == b"IHDR":
            exigir(n == 13 and ancho is None, "IHDR PNG inválido.")
            ancho, alto, profundidad, tipo_color, comp, filt, inter = struct.unpack(
                ">IIBBBBB", payload
            )
            exigir(ancho > 0 and alto > 0, "Dimensiones PNG no válidas.")
            exigir(profundidad == 8 and tipo_color in (0, 2, 4, 6),
                   "PNG no admitido: se requiere 8 bits y escala de grises/RGB/RGBA.")
            exigir(comp == 0 and filt == 0 and inter == 0,
                   "PNG usa compresión, filtro o entrelazado no admitido.")
        elif tipo == b"IDAT":
            ids.append(payload)
        elif tipo == b"IEND":
            exigir(n == 0, "IEND PNG inválido.")
            fin = True
            pos = final + 4
            break
        pos = final + 4

    exigir(ancho is not None and fin and ids, "PNG incompleto.")
    canales = {0: 1, 2: 3, 4: 2, 6: 4}[tipo_color]
    stride = ancho * canales
    try:
        bruto = zlib.decompress(b"".join(ids))
    except zlib.error as exc:
        raise BenchmarkError("DEFLATE PNG corrupto: " + str(exc)) from exc
    exigir(len(bruto) == (stride + 1) * alto, "Tamaño descomprimido PNG incorrecto.")

    filas: list[bytearray] = []
    anterior = bytearray(stride)
    cursor = 0
    for _ in range(alto):
        filtro = bruto[cursor]
        cursor += 1
        origen = bruto[cursor:cursor + stride]
        cursor += stride
        fila = bytearray(stride)
        for x, valor in enumerate(origen):
            a = fila[x - canales] if x >= canales else 0
            b = anterior[x]
            c = anterior[x - canales] if x >= canales else 0
            if filtro == 0:
                predictor = 0
            elif filtro == 1:
                predictor = a
            elif filtro == 2:
                predictor = b
            elif filtro == 3:
                predictor = (a + b) // 2
            elif filtro == 4:
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                predictor = a if pa <= pb and pa <= pc else b if pb <= pc else c
            else:
                raise BenchmarkError("Filtro PNG desconocido: " + str(filtro))
            fila[x] = (valor + predictor) & 255
        filas.append(fila)
        anterior = fila

    rgba = bytearray(ancho * alto * 4)
    dst = 0
    for fila in filas:
        if tipo_color == 6:
            rgba[dst:dst + ancho * 4] = fila
            dst += ancho * 4
        elif tipo_color == 2:
            for x in range(ancho):
                r, g, b = fila[x * 3:x * 3 + 3]
                rgba[dst:dst + 4] = bytes((r, g, b, 255))
                dst += 4
        elif tipo_color == 0:
            for g in fila:
                rgba[dst:dst + 4] = bytes((g, g, g, 255))
                dst += 4
        else:
            for x in range(ancho):
                g, a = fila[x * 2:x * 2 + 2]
                rgba[dst:dst + 4] = bytes((g, g, g, a))
                dst += 4
    return Imagen(ancho, alto, bytes(rgba))


def decodificar_qoi(ruta: Path) -> Imagen:
    data = ruta.read_bytes()
    exigir(len(data) >= 22 and data[:4] == b"qoif", "Cabecera QOI inválida.")
    w, h, canales, espacio = struct.unpack_from(">IIBB", data, 4)
    exigir(w > 0 and h > 0 and canales in (3, 4) and espacio in (0, 1),
           "Cabecera/dimensiones QOI inválidas.")
    total = w * h
    exigir(total <= 100_000_000, "QOI supera el límite defensivo de píxeles.")
    tabla = [(0, 0, 0, 0)] * 64
    previo = (0, 0, 0, 255)
    salida = bytearray(total * 4)
    pos = 14
    escritos = 0
    while escritos < total:
        exigir(pos < len(data), "QOI truncado.")
        b1 = data[pos]
        pos += 1
        if b1 == 0xFE:
            exigir(pos + 3 <= len(data), "QOI RGB truncado.")
            previo = (data[pos], data[pos + 1], data[pos + 2], previo[3])
            pos += 3
        elif b1 == 0xFF:
            exigir(pos + 4 <= len(data), "QOI RGBA truncado.")
            previo = tuple(data[pos:pos + 4])
            pos += 4
        elif b1 & 0xC0 == 0x00:
            previo = tabla[b1 & 63]
        elif b1 & 0xC0 == 0x40:
            previo = (
                (previo[0] + ((b1 >> 4) & 3) - 2) & 255,
                (previo[1] + ((b1 >> 2) & 3) - 2) & 255,
                (previo[2] + (b1 & 3) - 2) & 255,
                previo[3],
            )
        elif b1 & 0xC0 == 0x80:
            exigir(pos < len(data), "QOI LUMA truncado.")
            b2 = data[pos]
            pos += 1
            dg = (b1 & 63) - 32
            previo = (
                (previo[0] + dg + ((b2 >> 4) & 15) - 8) & 255,
                (previo[1] + dg) & 255,
                (previo[2] + dg + (b2 & 15) - 8) & 255,
                previo[3],
            )
        else:
            run = (b1 & 63) + 1
            exigir(escritos + run <= total, "QOI run excede los píxeles declarados.")
            px = bytes(previo)
            slot = (previo[0] * 3 + previo[1] * 5 + previo[2] * 7 + previo[3] * 11) & 63
            for _ in range(run):
                salida[escritos * 4:escritos * 4 + 4] = px
                tabla[slot] = previo
                escritos += 1
            continue

        slot = (previo[0] * 3 + previo[1] * 5 + previo[2] * 7 + previo[3] * 11) & 63
        tabla[slot] = previo
        px = bytes(previo) if canales == 4 else bytes((previo[0], previo[1], previo[2], 255))
        salida[escritos * 4:escritos * 4 + 4] = px
        escritos += 1

    exigir(pos + 8 <= len(data) and data[pos:pos + 8] == b"\0\0\0\0\0\0\0\1",
           "Marcador final QOI ausente o incorrecto.")
    return Imagen(w, h, bytes(salida))


def canal_mascara(valor: int, mascara: int) -> int:
    if not mascara:
        return 255
    shift = (mascara & -mascara).bit_length() - 1
    maximo = mascara >> shift
    return (((valor & mascara) >> shift) * 255 + maximo // 2) // maximo


def decodificar_bmp(ruta: Path) -> Imagen:
    data = ruta.read_bytes()
    exigir(len(data) >= 54 and data[:2] == b"BM", "Cabecera BMP inválida.")
    offset = struct.unpack_from("<I", data, 10)[0]
    dib = struct.unpack_from("<I", data, 14)[0]
    exigir(dib >= 40 and 14 + dib <= len(data), "Cabecera DIB BMP no admitida.")
    w, h_signed, planes, bits, comp = struct.unpack_from("<iiHHI", data, 18)
    exigir(w > 0 and h_signed != 0 and planes == 1, "Dimensiones/cabecera BMP inválidas.")
    exigir(bits in (24, 32) and comp in (0, 3, 6), "BMP no admitido (se requiere RGB24/RGBA32).")
    h = abs(h_signed)
    masks = (0x00FF0000, 0x0000FF00, 0x000000FF, 0)
    if comp in (3, 6):
        if dib >= 56:
            masks = struct.unpack_from("<IIII", data, 54)
        elif dib >= 52:
            rgb = struct.unpack_from("<III", data, 54)
            masks = (*rgb, 0)
        else:
            n = 4 if offset >= 14 + dib + 16 else 3
            vals = struct.unpack_from("<" + "I" * n, data, 14 + dib)
            masks = (*vals[:3], vals[3] if n == 4 else 0)
    bpp = bits // 8
    stride = ((w * bits + 31) // 32) * 4
    exigir(offset + stride * h <= len(data), "Datos BMP truncados.")
    salida = bytearray(w * h * 4)
    top_down = h_signed < 0
    for fy in range(h):
        y = fy if top_down else h - 1 - fy
        base = offset + fy * stride
        for x in range(w):
            p = base + x * bpp
            if bits == 24:
                b, g, r = data[p:p + 3]
                a = 255
            else:
                v = int.from_bytes(data[p:p + 4], "little")
                r, g, b = (canal_mascara(v, masks[i]) for i in range(3))
                a = canal_mascara(v, masks[3]) if masks[3] else 255
            dst = (y * w + x) * 4
            salida[dst:dst + 4] = bytes((r, g, b, a))
    return Imagen(w, h, bytes(salida))


def decodificar_tga(ruta: Path) -> Imagen:
    data = ruta.read_bytes()
    exigir(len(data) >= 18, "Cabecera TGA truncada.")
    id_len, mapa, tipo = struct.unpack_from("<BBB", data, 0)
    w, h, bits = struct.unpack_from("<HHB", data, 12)
    descriptor = data[17]
    exigir(mapa == 0 and tipo in (2, 10), "TGA no admitido: se requiere true-color.")
    exigir(w > 0 and h > 0 and bits in (24, 32), "Dimensiones/profundidad TGA inválidas.")
    bpp = bits // 8
    pos = 18 + id_len
    cantidad = w * h
    exigir(cantidad <= 100_000_000, "TGA supera el límite defensivo de píxeles.")

    def pixel() -> bytes:
        nonlocal pos
        exigir(pos + bpp <= len(data), "Píxel TGA truncado.")
        raw = data[pos:pos + bpp]
        pos += bpp
        return bytes((raw[2], raw[1], raw[0], raw[3] if bpp == 4 else 255))

    pixeles: list[bytes] = []
    if tipo == 2:
        for _ in range(cantidad):
            pixeles.append(pixel())
    else:
        while len(pixeles) < cantidad:
            exigir(pos < len(data), "Paquete TGA RLE truncado.")
            cab = data[pos]
            pos += 1
            n = (cab & 127) + 1
            exigir(len(pixeles) + n <= cantidad, "Paquete RLE TGA fuera de límites.")
            if cab & 128:
                pixeles.extend([pixel()] * n)
            else:
                for _ in range(n):
                    pixeles.append(pixel())

    salida = bytearray(cantidad * 4)
    top = bool(descriptor & 32)
    right = bool(descriptor & 16)
    for i, px in enumerate(pixeles):
        fx, fy = i % w, i // w
        x = w - 1 - fx if right else fx
        y = fy if top else h - 1 - fy
        dst = (y * w + x) * 4
        salida[dst:dst + 4] = px
    return Imagen(w, h, bytes(salida))


def decodificar(ruta: Path, w: int, h: int) -> Imagen:
    ext = ruta.suffix.lower()
    if ext == ".png":
        return decodificar_png(ruta)
    if ext == ".qoi":
        return decodificar_qoi(ruta)
    if ext == ".bmp":
        return decodificar_bmp(ruta)
    if ext == ".tga":
        return decodificar_tga(ruta)
    if ext == ".rgba":
        raw = ruta.read_bytes()
        exigir(len(raw) == w * h * 4, "Longitud RAW RGBA no coincide con dimensiones.")
        return Imagen(w, h, raw)
    raise BenchmarkError("Extensión no admitida: " + ext)


def comparar(referencia: Imagen, muestra: Imagen) -> dict[str, Any]:
    exigir((referencia.ancho, referencia.alto) == (muestra.ancho, muestra.alto),
           "Las dimensiones no coinciden.")
    distintos = 0
    max_delta = 0
    suma = 0
    for a, b in zip(referencia.rgba, muestra.rgba):
        d = abs(a - b)
        distintos += d != 0
        max_delta = max(max_delta, d)
        suma += d
    return {
        "exacta": distintos == 0,
        "canales_distintos": distintos,
        "canales_totales": len(referencia.rgba),
        "error_absoluto_medio": suma / len(referencia.rgba),
        "diferencia_maxima": max_delta,
    }


def medir_jpeg(ruta: Path, referencia: Imagen) -> dict[str, Any]:
    try:
        from PIL import Image as PILImage  # type: ignore[import-not-found]
    except ImportError:
        return {"disponible": False, "nota": "Pillow no está instalado; JPEG no se ha decodificado."}
    with PILImage.open(ruta) as source:
        rgb = source.convert("RGB")
        exigir(rgb.size == (referencia.ancho, referencia.alto), "Dimensiones JPEG incorrectas.")
        actual = rgb.tobytes()
    esperado = bytearray(referencia.ancho * referencia.alto * 3)
    for i in range(referencia.ancho * referencia.alto):
        esperado[i * 3:i * 3 + 3] = referencia.rgba[i * 4:i * 4 + 3]
    suma = suma2 = 0
    for a, b in zip(esperado, actual):
        d = abs(a - b)
        suma += d
        suma2 += d * d
    mse = suma2 / len(actual)
    psnr = None if mse == 0 else 10 * math.log10(255 * 255 / mse)
    return {
        "disponible": True,
        "mse_rgb": mse,
        "psnr_db": psnr,
        "psnr_infinito": mse == 0,
        "error_absoluto_medio_rgb": suma / len(actual),
    }


def digest(ruta: Path) -> str:
    h = hashlib.sha256()
    with ruta.open("rb") as f:
        for bloque in iter(lambda: f.read(1024 * 1024), b""):
            h.update(bloque)
    return h.hexdigest()


def analizar(carpeta: Path) -> dict[str, Any]:
    csv_path = carpeta / "resultados.csv"
    exigir(csv_path.is_file(), "No se encuentra resultados.csv.")
    with csv_path.open(encoding="utf-8-sig", newline="") as f:
        filas = list(csv.DictReader(f))
    exigir(bool(filas), "El CSV no contiene filas.")
    exigir({"formato", "ancho", "alto", "mediana_ms", "p95_ms", "tamano_bytes"} <= set(filas[0]),
           "El CSV no contiene las columnas esperadas.")
    w, h = int(filas[0]["ancho"]), int(filas[0]["alto"])
    exigir(w > 0 and h > 0, "Dimensiones del CSV inválidas.")
    raw = carpeta / "captura_RAW-RGBA.rgba"
    referencia = decodificar(raw, w, h) if raw.is_file() else None

    resultados: list[dict[str, Any]] = []
    for fila in filas:
        nombre = fila["formato"]
        exigir(nombre in EXTENSIONES, "Formato no reconocido: " + nombre)
        muestra = carpeta / ("captura_" + nombre + "." + EXTENSIONES[nombre])
        item: dict[str, Any] = {
            "formato": nombre,
            "archivo": muestra.name,
            "existe": muestra.is_file(),
            "mediana_ms": float(fila["mediana_ms"]),
            "p95_ms": float(fila["p95_ms"]),
            "maximo_ms": float(fila.get("maximo_ms", "0") or "0"),
            "mediana_cpu_ms": float(fila.get("mediana_cpu_ms", "-1") or "-1"),
            "tamano_bytes_csv": int(fila["tamano_bytes"]),
            "repeticiones": int(fila.get("repeticiones", "0") or "0"),
        }
        if not muestra.is_file():
            item["verificacion"] = "FALTA_MUESTRA"
        else:
            item["tamano_bytes_real"] = muestra.stat().st_size
            item["sha256"] = digest(muestra)
            if item["tamano_bytes_real"] != item["tamano_bytes_csv"]:
                item["verificacion"] = "TAMANO_NO_COINCIDE"
            elif nombre in SIN_PERDIDA:
                try:
                    imagen = decodificar(muestra, w, h)
                    if referencia is None:
                        item["verificacion"] = "SIN_REFERENCIA_RAW"
                    else:
                        item["comparacion"] = comparar(referencia, imagen)
                        item["verificacion"] = (
                            "EXACTA" if item["comparacion"]["exacta"] else "PIXELES_DISTINTOS"
                        )
                except (OSError, BenchmarkError, struct.error, zlib.error) as exc:
                    item["verificacion"] = "ARCHIVO_INVALIDO"
                    item["error"] = str(exc)
            else:
                try:
                    item["calidad"] = medir_jpeg(muestra, referencia) if referencia else {
                        "disponible": False, "nota": "Falta la referencia RAW."
                    }
                    item["verificacion"] = (
                        "CALIDAD_MEDIDA" if item["calidad"]["disponible"] else "NO_DECODIFICADO"
                    )
                except Exception as exc:
                    item["verificacion"] = "JPEG_INVALIDO"
                    item["error"] = str(exc)
        resultados.append(item)

    validos = [r for r in resultados if r.get("verificacion") == "EXACTA"]
    return {
        "carpeta": str(carpeta.resolve()),
        "resolucion": {"ancho": w, "alto": h},
        "referencia_raw_disponible": referencia is not None,
        "entorno_analisis": {
            "sistema": platform.platform(),
            "arquitectura": platform.machine(),
            "python": platform.python_version(),
            "procesadores_logicos": os.cpu_count(),
        },
        "formatos": resultados,
        "resumen": {
            "muestras": len(resultados),
            "muestras_exactas": len(validos),
            "muestras_invalidas": sum(
                r.get("verificacion") in (
                    "FALTA_MUESTRA", "TAMANO_NO_COINCIDE", "PIXELES_DISTINTOS",
                    "ARCHIVO_INVALIDO", "JPEG_INVALIDO"
                ) for r in resultados
            ),
            "sin_perdida_por_mediana": [
                r["formato"] for r in sorted(validos, key=lambda x: x["mediana_ms"])
            ],
            "sin_perdida_por_p95": [
                r["formato"] for r in sorted(validos, key=lambda x: x["p95_ms"])
            ],
            "sin_perdida_por_tamano": [
                r["formato"] for r in sorted(validos, key=lambda x: x["tamano_bytes_real"])
            ],
        },
    }


def markdown(informe: dict[str, Any]) -> str:
    r = informe["resumen"]
    res = informe["resolucion"]
    lines = [
        "# Informe de benchmark — Capturador de Minecraft",
        "",
        f"Resolución: {res['ancho']} × {res['alto']}",
        f"Muestras: {r['muestras']}; verificadas sin pérdida píxel a píxel: {r['muestras_exactas']}",
        "",
        "| Formato | Estado | Mediana ms | p95 ms | CPU ms | Tamaño bytes |",
        "| --- | --- | ---: | ---: | ---: | ---: |",
    ]
    for x in informe["formatos"]:
        lines.append(
            f"| {x['formato']} | {x.get('verificacion', '—')} | {x['mediana_ms']:.3f} | "
            f"{x['p95_ms']:.3f} | {x['mediana_cpu_ms']:.3f} | "
            f"{x.get('tamano_bytes_real', x['tamano_bytes_csv'])} |"
        )
    exactos = r["sin_perdida_por_mediana"]
    lines.extend(["", "## Formatos sin pérdida"])
    lines.append(
        "Ordenados por mediana: " + (", ".join(exactos) if exactos else "ninguno validado") + "."
    )
    lines.extend([
        "",
        "No se declara un ganador global: tiempo, p95 y tamaño son métricas distintas. "
        "Este benchmark mide codificación y escritura juntas; no mide por sí solo FPS, "
        "pico de memoria nativa, VRAM ni el coste completo de la captura GPU.",
        "",
        "## Integridad y huellas SHA-256",
    ])
    for x in informe["formatos"]:
        if x.get("sha256"):
            lines.append(f"- {x['formato']}: {x['sha256']}")
        elif x.get("error"):
            lines.append(f"- {x['formato']}: {x['error']}")
    env = informe["entorno_analisis"]
    lines.extend([
        "",
        "## Entorno del analizador",
        f"- Sistema: {env['sistema']}",
        f"- Arquitectura: {env['arquitectura']}",
        f"- Python: {env['python']}",
        f"- Procesadores lógicos: {env['procesadores_logicos']}",
        "",
        "El entorno anterior describe dónde se ejecutó el analizador, no necesariamente "
        "el equipo en el que se generaron las mediciones.",
        "",
    ])
    return "\n".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser(description="Verifica las muestras y resume el benchmark F10.")
    parser.add_argument("carpeta", type=Path, help="Carpeta formatos_... con CSV y muestras.")
    parser.add_argument(
        "--estricto", action="store_true",
        help="Falla si falta RAW o si alguna muestra sin pérdida no es exacta."
    )
    args = parser.parse_args()
    try:
        informe = analizar(args.carpeta)
        (args.carpeta / "informe.json").write_text(
            json.dumps(informe, ensure_ascii=False, indent=2, allow_nan=False), encoding="utf-8"
        )
        texto = markdown(informe)
        (args.carpeta / "informe.md").write_text(texto, encoding="utf-8")
        print(texto)
        print("\nInformes guardados: informe.md e informe.json")
        if args.estricto and (
            not informe["referencia_raw_disponible"]
            or any(
                x.get("verificacion") != "EXACTA"
                for x in informe["formatos"] if x["formato"] in SIN_PERDIDA
            )
        ):
            return 2
        return 0
    except (OSError, BenchmarkError, ValueError, KeyError, csv.Error) as exc:
        print("ERROR: " + str(exc), file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
