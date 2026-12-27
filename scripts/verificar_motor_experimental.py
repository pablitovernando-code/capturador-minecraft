#!/usr/bin/env python3
"""Comprueba invariantes estructurales del motor GPU experimental 26.4.1.

Estas comprobaciones evitan regresiones conocidas en el código fuente, pero
no sustituyen las pruebas reales en Vulkan y OpenGL descritas en la guía.
"""
from __future__ import annotations

from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[1]
FUENTE = ROOT / "src/versions/26.4.1/client/java/es/roy/capturadorminecraft/MotorCapturaExperimental.java"


def exigir(condicion: bool, mensaje: str) -> None:
    if not condicion:
        raise RuntimeError(mensaje)


def extraer(texto: str, inicio: str, fin: str) -> str:
    a = texto.find(inicio)
    b = texto.find(fin, a + len(inicio))
    exigir(a >= 0 and b > a, f"No se encontró el bloque: {inicio}")
    return texto[a:b]


def main() -> int:
    try:
        fuente = FUENTE.read_text(encoding="utf-8")
        copia = extraer(
            fuente,
            "private static void copiarFilasComoCapturaVanilla",
            "private static void forzarAlfaOpaco",
        )
        alfa = extraer(
            fuente,
            "private static void forzarAlfaOpaco",
            "private static boolean reservarCaptura",
        )
        escritor = extraer(
            fuente,
            "private static void guardarImagen",
            "private static Path crearArchivoUnico",
        )
        asignador = extraer(
            fuente,
            "private static Ranura obtenerRanuraLibre",
            "private static void enviarAlEscritor",
        )
        liberador = extraer(
            fuente,
            "private static boolean liberarBuffer",
            "public static void cerrar",
        )
        cuarentena = extraer(
            fuente,
            "private static void limpiarCuarentenaSegura",
            "private static void deshabilitarPorFalloDeValla",
        )
        procesador = extraer(
            fuente,
            "public static void procesarCapturasPendientes",
            "private static void copiarFilasComoCapturaVanilla",
        )

        comprobaciones = [
            ("rechazo de valla nula", "if (vallaCreada == null)" in fuente),
            ("canal alfa en el trabajador PNG", "forzarAlfaOpaco(imagen);" in escritor),
            ("sin bucle de alfa en el hilo gráfico", "memPutByte" not in copia),
            ("escritura del alfa en memoria nativa", "MemoryUtil.memPutByte" in alfa),
            ("límite con capacidad GPU real", "ranura.capacidad > MAX_BYTES_POR_RANURA" in asignador),
            ("límite total con capacidad GPU real", "MAX_BYTES_TOTALES - ranura.capacidad" in asignador),
            ("contabilidad de asignaciones reales", "capacidadContabilizada" in asignador),
            ("no liberar buffers en vuelo", "if (ranura.enVuelo || ranura.valla != null)" in liberador),
            ("manejo de error de liberación", "catch (RuntimeException error)" in liberador
             and "ranura.invalidada = true;" in liberador and "return false;" in liberador),
            ("limpieza en cuarentena al desactivar", "limpiarCuarentenaSegura(cliente);" in procesador),
            ("reintento por la ruta estable", "ServicioCapturas.solicitarCaptura(cliente);" in cuarentena),
            ("consulta no bloqueante de valla", "awaitCompletion(0L)" in fuente),
        ]
        for nombre, correcto in comprobaciones:
            exigir(correcto, f"Falló la comprobación: {nombre}")

        print(f"Correcto: {len(comprobaciones)} invariantes del motor experimental.")
        print("Aviso: estas comprobaciones son estáticas; no simulan una GPU.")
        return 0
    except (OSError, RuntimeError) as error:
        print(f"ERROR: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
