"""Lee JSON por el puerto serial y guarda cada muestra en MySQL local."""

from __future__ import annotations

import configparser
import json
import sys
import time
from datetime import datetime, timezone
from pathlib import Path

import mysql.connector
import serial
from serial.tools import list_ports


ARCHIVO_CONFIG = Path(__file__).with_name("config.ini")
INTERVALO_SINCRONIZACION_SEG = 20


def cargar_configuracion() -> configparser.ConfigParser:
    if not ARCHIVO_CONFIG.exists():
        raise FileNotFoundError(
            "No existe config.ini. Copia config.ini.example como config.ini "
            "y completa el puerto COM y la contraseña de MySQL."
        )

    config = configparser.ConfigParser()
    config.read(ARCHIVO_CONFIG, encoding="utf-8")
    return config


def mostrar_puertos_disponibles() -> None:
    puertos = list(list_ports.comports())
    if not puertos:
        print("Windows no reporta puertos seriales.")
        return

    print("Puertos seriales disponibles:")
    for puerto in puertos:
        print(f"  {puerto.device}: {puerto.description}")


def fecha_local_desde_iso(iso_utc: str) -> datetime:
    fecha_utc = datetime.fromisoformat(iso_utc.replace("Z", "+00:00"))
    return fecha_utc.astimezone(timezone.utc).astimezone().replace(tzinfo=None)


def guardar_lectura(cursor, conexion, lectura: dict) -> datetime | None:
    marca = lectura.get("ts")
    if not isinstance(marca, str):
        return None

    try:
        fecha_local = fecha_local_desde_iso(marca)
        movimiento = int(lectura["movimiento"])
        ldr_digital = int(lectura["ldr_digital"])
        oscuridad = int(lectura["oscuridad"])
        modo_nocturno = int(lectura["modo_nocturno"])
        estado = str(lectura["estado"])
    except (KeyError, TypeError, ValueError):
        return None

    if movimiento not in (0, 1) or ldr_digital not in (0, 1):
        return None
    if oscuridad not in (0, 1) or modo_nocturno not in (0, 1):
        return None

    cursor.execute(
        """
        INSERT INTO lecturas
          (fecha_hora, movimiento, ldr_digital, oscuridad, estado, modo_nocturno)
        VALUES (%s, %s, %s, %s, %s, %s)
        """,
        (
            fecha_local,
            movimiento,
            ldr_digital,
            oscuridad,
            estado[:32],
            modo_nocturno,
        ),
    )
    conexion.commit()
    return fecha_local


def main() -> int:
    try:
        config = cargar_configuracion()
    except (FileNotFoundError, configparser.Error) as error:
        print(f"Configuración: {error}")
        return 2

    puerto = config.get("serial", "port", fallback="").strip()
    if not puerto:
        mostrar_puertos_disponibles()
        print("Escribe el puerto del ESP32 en pc-python/config.ini.")
        return 2

    try:
        conexion = mysql.connector.connect(
            host=config.get("mysql", "host", fallback="127.0.0.1"),
            port=config.getint("mysql", "port", fallback=3306),
            database=config.get("mysql", "database", fallback="alarma_pir_ldr"),
            user=config.get("mysql", "user", fallback="root"),
            password=config.get("mysql", "password", fallback=""),
            autocommit=False,
        )
    except mysql.connector.Error as error:
        print(f"No se pudo conectar con MySQL: {error}")
        print("Primero ejecuta database/crear_bd.sql y revisa config.ini.")
        return 3

    velocidad = config.getint("serial", "baud", fallback=115200)
    cursor = conexion.cursor()
    print(f"Conectando al ESP32 por {puerto} a {velocidad} baudios.")
    print("Presiona Ctrl+C para detener el recolector.")

    try:
        with serial.Serial(puerto, velocidad, timeout=0.25, write_timeout=0.25) as puerto_serial:
            ultima_sincronizacion = 0.0
            filas_guardadas = 0
            reloj_confirmado = False

            while True:
                ahora_monotonic = time.monotonic()
                intervalo = INTERVALO_SINCRONIZACION_SEG if reloj_confirmado else 1
                if ahora_monotonic - ultima_sincronizacion >= intervalo:
                    epoch = int(time.time())
                    puerto_serial.write(f"TIME,{epoch}\n".encode("ascii"))
                    ultima_sincronizacion = ahora_monotonic

                linea = puerto_serial.readline().decode("utf-8", errors="replace").strip()
                if not linea:
                    continue
                if linea == "#TIME_OK":
                    reloj_confirmado = True
                    print("Hora de la PC sincronizada con el ESP32.")
                    continue
                if linea.startswith("#"):
                    continue

                try:
                    lectura = json.loads(linea)
                except json.JSONDecodeError:
                    print(f"Se ignoró una línea que no es JSON: {linea[:100]}")
                    continue

                if not isinstance(lectura, dict):
                    continue

                try:
                    fecha = guardar_lectura(cursor, conexion, lectura)
                except mysql.connector.Error as error:
                    print(f"Error al guardar en MySQL: {error}")
                    conexion.rollback()
                    continue

                if fecha is not None:
                    filas_guardadas += 1
                    print(
                        f"Lectura {filas_guardadas}: {fecha:%Y-%m-%d %H:%M:%S} "
                        f"movimiento={lectura['movimiento']} "
                        f"oscuridad={lectura['oscuridad']} "
                        f"estado={lectura['estado']}"
                    )

    except KeyboardInterrupt:
        print("\nRecolector detenido.")
    except serial.SerialException as error:
        print(f"No se pudo usar {puerto}: {error}")
        mostrar_puertos_disponibles()
        return 4
    finally:
        cursor.close()
        conexion.close()

    return 0


if __name__ == "__main__":
    sys.exit(main())
