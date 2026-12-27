#!/usr/bin/env python3
"""Comprueba los metadatos y clases del JAR para cada parche soportado."""

from __future__ import annotations

import argparse
import json
import sys
import zipfile
from pathlib import Path

FAMILIAS = {
    "26.1": {
        "minecraft": "~26.1",
        "fabric_api": "0.155.5+26.1.2",
        "motor_experimental": False,
    },
    "26.1.1": {
        "minecraft": "~26.1",
        "fabric_api": "0.155.5+26.1.2",
        "motor_experimental": False,
    },
    "26.1.2": {
        "minecraft": "~26.1",
        "fabric_api": "0.155.5+26.1.2",
        "motor_experimental": False,
    },
    "26.2": {
        "minecraft": "~26.2",
        "fabric_api": "0.161.2+26.2",
        "motor_experimental": False,
    },
    "26.3": {
        "minecraft": "~26.3",
        "fabric_api": "0.170.0+26.3",
        "motor_experimental": False,
    },
    "26.4": {
        "minecraft": "~26.4",
        "fabric_api": "0.170.1+26.4.1",
        "motor_experimental": True,
    },
    "26.4.1": {
        "minecraft": "~26.4",
        "fabric_api": "0.170.1+26.4.1",
        "motor_experimental": True,
    },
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
    if version not in FAMILIAS:
        raise ValueError(f"Versión no reconocida: {version}")

    configuracion = FAMILIAS[version]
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
            raise RuntimeError(f"ID incorrecto: {metadatos.get('id')!r}.")

        if metadatos.get("version") != "0.1.0":
            raise RuntimeError(
                f"Versión del mod inesperada: {metadatos.get('version')!r}."
            )

        dependencias = metadatos.get("depends", {})
        if dependencias.get("minecraft") != configuracion["minecraft"]:
            raise RuntimeError(
                "Dependencia de Minecraft incorrecta: "
                f"{dependencias.get('minecraft')!r}; "
                f"se esperaba {configuracion['minecraft']!r}."
            )

        if dependencias.get("fabricloader") != ">=0.20.1":
            raise RuntimeError("La dependencia de Fabric Loader no coincide.")

        if dependencias.get("java") != ">=25":
            raise RuntimeError("La dependencia de Java no coincide.")

        if dependencias.get("fabric-api") != configuracion["fabric_api"]:
            raise RuntimeError(
                "Dependencia de Fabric API incorrecta: "
                f"{dependencias.get('fabric-api')!r}; "
                f"se esperaba {configuracion['fabric_api']!r}."
            )

        entrypoints = metadatos.get("entrypoints", {}).get("client", [])
        if (
            "es.roy.capturadorminecraft.CapturadorMinecraftCliente"
            not in entrypoints
        ):
            raise RuntimeError(
                "No se ha encontrado el punto de entrada del cliente."
            )

        faltantes = CLASES_REQUERIDAS - nombres
        if faltantes:
            raise RuntimeError(
                "Faltan clases obligatorias en el JAR: "
                + ", ".join(sorted(faltantes))
            )

        motor_presente = CLASE_EXPERIMENTAL in nombres
        if motor_presente != configuracion["motor_experimental"]:
            raise RuntimeError(
                "La presencia del motor experimental no coincide con "
                f"el objetivo {version}."
            )

        if RECURSO_TRADUCCION not in nombres:
            raise RuntimeError("Falta la traducción española del mod.")

    return jar_path


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--version", required=True, choices=sorted(FAMILIAS))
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
    print("Metadatos, punto de entrada, clases y traducción: correctos.")
    if FAMILIAS[args.version]["motor_experimental"]:
        print("Motor experimental de la familia 26.4.x: presente.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
