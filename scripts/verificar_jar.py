#!/usr/bin/env python3
"""Comprueba que el JAR Fabric contiene los metadatos y clases de su versión."""

from __future__ import annotations

import argparse
import json
import sys
import zipfile
from pathlib import Path

VERSIONES = {
    "26.1": "0.145.1+26.1",
    "26.2": "0.161.2+26.2",
    "26.3": "0.170.0+26.3",
    "26.4.1": "0.170.1+26.4.1",
}

ID_MOD = "capturador_minecraft"
CLASES_REQUERIDAS = {
    "es/roy/capturadorminecraft/CapturadorMinecraftCliente.class",
    "es/roy/capturadorminecraft/ServicioCapturas.class",
    "es/roy/capturadorminecraft/AdaptadorRenderPrincipal.class",
}
CLASE_EXPERIMENTAL = (
    "es/roy/capturadorminecraft/MotorCapturaExperimental.class"
)
RECURSO_TRADUCCION = "assets/capturador_minecraft/lang/es_es.json"


def verificar(version: str, directorio: Path) -> Path:
    if version not in VERSIONES:
        raise ValueError(f"Versión no reconocida: {version}")

    candidatos = [
        archivo
        for archivo in directorio.glob("*.jar")
        if not archivo.name.endswith("-sources.jar")
        and not archivo.name.endswith("-dev.jar")
    ]

    if len(candidatos) != 1:
        raise RuntimeError(
            f"Se esperaba un único JAR ejecutable en {directorio}; "
            f"se encontraron {len(candidatos)}."
        )

    jar_path = candidatos[0]

    with zipfile.ZipFile(jar_path) as jar:
        nombres = set(jar.namelist())

        if "fabric.mod.json" not in nombres:
            raise RuntimeError("El JAR no contiene fabric.mod.json.")

        metadatos = json.loads(jar.read("fabric.mod.json").decode("utf-8"))

        if metadatos.get("id") != ID_MOD:
            raise RuntimeError(
                f"ID incorrecto: {metadatos.get('id')!r}."
            )

        if metadatos.get("version") != "0.1.0":
            raise RuntimeError(
                f"Versión del mod inesperada: {metadatos.get('version')!r}."
            )

        dependencias = metadatos.get("depends", {})
        minecraft_esperado = f"~{version}"
        if dependencias.get("minecraft") != minecraft_esperado:
            raise RuntimeError(
                "Dependencia de Minecraft incorrecta: "
                f"{dependencias.get('minecraft')!r}; "
                f"se esperaba {minecraft_esperado!r}."
            )

        if dependencias.get("fabricloader") != ">=0.20.1":
            raise RuntimeError("La dependencia de Fabric Loader no coincide.")

        if dependencias.get("java") != ">=25":
            raise RuntimeError("La dependencia de Java no coincide.")

        fabric_api_esperada = VERSIONES[version]
        if dependencias.get("fabric-api") != fabric_api_esperada:
            raise RuntimeError(
                "Dependencia de Fabric API incorrecta: "
                f"{dependencias.get('fabric-api')!r}; "
                f"se esperaba {fabric_api_esperada!r}."
            )

        entrypoints = metadatos.get("entrypoints", {}).get("client", [])
        if "es.roy.capturadorminecraft.CapturadorMinecraftCliente" not in entrypoints:
            raise RuntimeError("No se ha encontrado el punto de entrada del cliente.")

        faltantes = CLASES_REQUERIDAS - nombres
        if faltantes:
            raise RuntimeError(
                "Faltan clases obligatorias en el JAR: "
                + ", ".join(sorted(faltantes))
            )

        if version == "26.4.1" and CLASE_EXPERIMENTAL not in nombres:
            raise RuntimeError("Falta el motor experimental de Minecraft 26.4.1.")

        if version != "26.4.1" and CLASE_EXPERIMENTAL in nombres:
            raise RuntimeError(
                f"El motor experimental 26.4.1 no debe incluirse en Minecraft {version}."
            )

        if RECURSO_TRADUCCION not in nombres:
            raise RuntimeError("Falta la traducción española del mod.")

    return jar_path


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", required=True, choices=sorted(VERSIONES))
    parser.add_argument("--directorio", type=Path, default=Path("build/libs"))
    args = parser.parse_args()

    try:
        jar_path = verificar(args.version, args.directorio)
    except (
        OSError,
        ValueError,
        RuntimeError,
        zipfile.BadZipFile,
        json.JSONDecodeError,
    ) as error:
        print(f"ERROR: {error}", file=sys.stderr)
        return 1

    print(f"JAR verificado para Minecraft {args.version}: {jar_path.name}")
    print("Metadatos, punto de entrada, motores y traducción: correctos.")
    if args.version == "26.4.1":
        print("Motor experimental de 26.4.1: presente.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
