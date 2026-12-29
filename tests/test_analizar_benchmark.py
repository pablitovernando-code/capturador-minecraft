from __future__ import annotations

import struct
import tempfile
import unittest
import zlib
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))

from analizar_benchmark import (
    BenchmarkError,
    Imagen,
    comparar,
    decodificar_bmp,
    decodificar_png,
    decodificar_qoi,
    decodificar_tga,
)

PIXELS = bytes((
    255, 0, 0, 255,
    0, 255, 0, 255,
    0, 0, 255, 255,
    40, 50, 60, 128,
))
REFERENCE = Imagen(2, 2, PIXELS)


def png_chunk(kind: bytes, payload: bytes) -> bytes:
    return (
        struct.pack(">I", len(payload))
        + kind
        + payload
        + struct.pack(">I", zlib.crc32(kind + payload) & 0xFFFFFFFF)
    )


def make_png(pixels: bytes, w: int, h: int, filter_type: int = 0) -> bytes:
    rows = bytearray()
    bpp = 4
    previous = bytes(w * bpp)
    for y in range(h):
        row = pixels[y * w * 4:(y + 1) * w * 4]
        if filter_type == 0:
            encoded = row
        elif filter_type == 1:
            encoded = bytes(
                (value - (row[x - bpp] if x >= bpp else 0)) & 255
                for x, value in enumerate(row)
            )
        elif filter_type == 2:
            encoded = bytes((value - previous[x]) & 255 for x, value in enumerate(row))
        else:
            raise ValueError(filter_type)
        rows.append(filter_type)
        rows.extend(encoded)
        previous = row
    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    return (
        b"\x89PNG\r\n\x1a\n"
        + png_chunk(b"IHDR", ihdr)
        + png_chunk(b"IDAT", zlib.compress(bytes(rows)))
        + png_chunk(b"IEND", b"")
    )


def make_qoi(pixels: bytes, w: int, h: int, channels: int = 4) -> bytes:
    output = bytearray(b"qoif")
    output.extend(struct.pack(">IIBB", w, h, channels, 0))
    for index in range(w * h):
        r, g, b, a = pixels[index * 4:index * 4 + 4]
        if channels == 4:
            output.append(0xFF)
            output.extend((r, g, b, a))
        else:
            output.append(0xFE)
            output.extend((r, g, b))
    output.extend(b"\0\0\0\0\0\0\0\1")
    return bytes(output)


def make_bmp(pixels: bytes, w: int, h: int) -> bytes:
    dib_size = 108
    pixel_offset = 14 + dib_size
    image = bytearray()
    for y in range(h - 1, -1, -1):
        for x in range(w):
            r, g, b, a = pixels[(y * w + x) * 4:(y * w + x + 1) * 4]
            image.extend((b, g, r, a))
    file_size = pixel_offset + len(image)
    file_header = struct.pack("<2sIHHI", b"BM", file_size, 0, 0, pixel_offset)
    dib = bytearray(dib_size)
    struct.pack_into(
        "<IiiHHIIiiII", dib, 0, dib_size, w, h, 1, 32, 3,
        len(image), 2835, 2835, 0, 0
    )
    struct.pack_into(
        "<IIII", dib, 40, 0x00FF0000, 0x0000FF00, 0x000000FF, 0xFF000000
    )
    return file_header + dib + image


def make_tga(pixels: bytes, w: int, h: int) -> bytes:
    header = bytearray(18)
    header[2] = 2
    struct.pack_into("<HH", header, 12, w, h)
    header[16] = 32
    header[17] = 0x28  # top-left, 8-bit alpha
    data = bytearray()
    for i in range(w * h):
        r, g, b, a = pixels[i * 4:i * 4 + 4]
        data.extend((b, g, r, a))
    return bytes(header + data)


class DecoderTests(unittest.TestCase):
    def setUp(self) -> None:
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)

    def tearDown(self) -> None:
        self.temp.cleanup()

    def put(self, name: str, payload: bytes) -> Path:
        path = self.root / name
        path.write_bytes(payload)
        return path

    def test_png_rgba_round_trip(self) -> None:
        path = self.put("image.png", make_png(PIXELS, 2, 2))
        self.assertEqual(decodificar_png(path), REFERENCE)

    def test_png_sub_filter(self) -> None:
        path = self.put("sub.png", make_png(PIXELS, 2, 2, 1))
        self.assertEqual(decodificar_png(path), REFERENCE)

    def test_png_up_filter(self) -> None:
        path = self.put("up.png", make_png(PIXELS, 2, 2, 2))
        self.assertEqual(decodificar_png(path), REFERENCE)

    def test_png_crc_damage_is_rejected(self) -> None:
        damaged = bytearray(make_png(PIXELS, 2, 2))
        damaged[-5] ^= 1
        path = self.put("damaged.png", bytes(damaged))
        with self.assertRaises(BenchmarkError):
            decodificar_png(path)

    def test_qoi_rgba_round_trip(self) -> None:
        path = self.put("image.qoi", make_qoi(PIXELS, 2, 2, 4))
        self.assertEqual(decodificar_qoi(path), REFERENCE)

    def test_qoi_rgb_supplies_opaque_alpha(self) -> None:
        pixels = bytes((1, 2, 3, 255, 4, 5, 6, 255))
        path = self.put("rgb.qoi", make_qoi(pixels, 2, 1, 3))
        self.assertEqual(decodificar_qoi(path).rgba, pixels)

    def test_qoi_run_updates_index_for_initial_previous_pixel(self) -> None:
        # El primer píxel es igual al valor inicial QOI (0, 0, 0, 255),
        # por lo que se codifica como RUN. El último vuelve a él mediante INDEX.
        data = bytearray(b"qoif")
        data.extend(struct.pack(">IIBB", 3, 1, 3, 0))
        data.append(0xC0)  # QOI_OP_RUN, un píxel inicial
        data.extend((0xFE, 1, 2, 3))  # QOI_OP_RGB
        hash_initial = (0 * 3 + 0 * 5 + 0 * 7 + 255 * 11) & 63
        data.append(hash_initial)  # QOI_OP_INDEX al píxel inicial
        data.extend(b"\\0\\0\\0\\0\\0\\0\\0\\1")
        path = self.put("run-index.qoi", bytes(data))
        expected = bytes((0, 0, 0, 255, 1, 2, 3, 255, 0, 0, 0, 255))
        self.assertEqual(decodificar_qoi(path).rgba, expected)

    def test_bmp_rgba_masks_and_bottom_up_rows(self) -> None:
        path = self.put("image.bmp", make_bmp(PIXELS, 2, 2))
        self.assertEqual(decodificar_bmp(path), REFERENCE)

    def test_tga_top_left_origin(self) -> None:
        path = self.put("image.tga", make_tga(PIXELS, 2, 2))
        self.assertEqual(decodificar_tga(path), REFERENCE)

    def test_compare_detects_one_channel_difference(self) -> None:
        changed = bytearray(PIXELS)
        changed[0] = 254
        result = comparar(REFERENCE, Imagen(2, 2, bytes(changed)))
        self.assertFalse(result["exacta"])
        self.assertEqual(result["canales_distintos"], 1)
        self.assertEqual(result["diferencia_maxima"], 1)


if __name__ == "__main__":
    unittest.main()
