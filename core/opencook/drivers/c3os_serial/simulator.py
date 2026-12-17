"""In-Memory-c3os-Simulator: ein TCP-Server, der das ttyS2-Frame-Protokoll beantwortet.

Pflicht laut Hartregel: Funktionen werden zuerst hiergegen grün, bevor das echte Gerät drankommt.
Der Simulator hält einen veränderbaren 24-Byte-Statuspuffer und reagiert auf die Opcodes, die der
`SerialTransport` schickt. Er ist bewusst nachgiebig (prüft CRC der Anfrage, spiegelt den Index).
"""

from __future__ import annotations

import socket
import threading
import time

from opencook.drivers.c3os_serial.protocol import (
    CookProfile,
    CRCError,
    MethodCode,
    _decode_duration,
    decode_frame,
    encode_frame,
)

_HEADER_LEN = 5


class C3osSimulator:
    """Startet auf einem freien Port (``port`` nach ``start()``). Als Context-Manager nutzbar."""

    def __init__(self, *, live: bool = False) -> None:
        # live: Läufe schreiten in Echtzeit fort (Dauer, Temperatur, Drehzahl, „finish“) – für
        # Demo und E2E. Ohne live bleibt der Status statisch, wie ihn die Tests setzen.
        self._live = live
        self._run: dict[str, float] = {}
        self._temp = 22.0
        self.status = bytearray(24)
        self.status[0] = 0  # standby
        self._srv: socket.socket | None = None
        self._thread: threading.Thread | None = None
        self._stop = threading.Event()
        self.commands: list[tuple[int, bytes]] = []  # alles außer STATUS, für Testprüfungen
        self._mute_until = 0.0

    # -- Status aus Testsicht setzen --------------------------------------
    def set_status_code(self, code: int) -> None:
        self.status[0] = code & 0xFF

    def set_weight(self, grams: int) -> None:
        self.status[14:16] = int(grams).to_bytes(2, "little", signed=True)

    def set_raw_temp(self, celsius: int) -> None:
        self.status[4] = celsius & 0xFF

    def set_motor_rpm(self, rpm: int) -> None:
        self.status[12:14] = int(rpm).to_bytes(2, "little")

    def restart(self, silent_s: float = 1.0) -> None:
        """Wie ein MCU-Neustart: eine Weile keine Antwort, danach Standby und Waage auf 0."""
        self._mute_until = time.monotonic() + silent_s
        self._run = {}
        self.status = bytearray(24)

    # -- Lebenszyklus ------------------------------------------------------
    @property
    def port(self) -> int:
        if self._srv is None:
            raise RuntimeError("Simulator nicht gestartet")
        port: int = self._srv.getsockname()[1]
        return port

    def start(self) -> None:
        self._srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self._srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        self._srv.bind(("127.0.0.1", 0))
        self._srv.listen(1)
        self._srv.settimeout(0.2)
        self._thread = threading.Thread(target=self._accept_loop, daemon=True)
        self._thread.start()
        if self._live:
            threading.Thread(target=self._tick_loop, daemon=True).start()

    def stop(self) -> None:
        self._stop.set()
        if self._thread is not None:
            self._thread.join(timeout=2.0)
        if self._srv is not None:
            self._srv.close()
            self._srv = None

    def __enter__(self) -> C3osSimulator:
        self.start()
        return self

    def __exit__(self, *exc: object) -> None:
        self.stop()

    # -- Live-Modus --------------------------------------------------------
    def _begin(self, data: bytes) -> None:
        profile = CookProfile.from_bytes(data)
        self._run = {
            "duration": profile.get_phase_duration(0),
            "temp": profile.get_phase_temp(0),
            "speed": profile.get_phase_speed(0),
            "elapsed": 0.0,
        }

    def _tick_loop(self) -> None:
        while not self._stop.wait(0.25):
            self._tick(0.25)

    def _tick(self, dt: float) -> None:
        run, code = self._run, self.status[0]
        target = run.get("temp", 0) if code == 1 else 0
        if code == 1:
            run["elapsed"] += dt
            self.status[16:20] = int(run["elapsed"]).to_bytes(4, "little")
            speed = run["speed"]
            self.status[6] = 0 if not speed else (2 if speed < 0 else 1)
            self.set_motor_rpm(round(abs(speed) ** 2 * 1.05) if speed else 0)  # ~10 000 bei roh 100
            if run["elapsed"] >= run["duration"]:
                self.set_status_code(11)
        if code != 1:
            self.status[6] = 0
            self.set_motor_rpm(0)
        heating = target > self._temp
        self.status[3] = 120 if heating else 0
        self._temp += 1.2 * dt if heating else (-0.05 * dt if self._temp > 22 else 0)
        self.set_raw_temp(int(self._temp))

    # -- Server-Innenleben -------------------------------------------------
    def _accept_loop(self) -> None:
        if self._srv is None:
            return
        while not self._stop.is_set():
            try:
                conn, _ = self._srv.accept()
            except TimeoutError:
                continue
            except OSError:
                break
            with conn:
                conn.settimeout(0.2)
                self._serve(conn)

    def _serve(self, conn: socket.socket) -> None:
        while not self._stop.is_set():
            frame = self._read_frame(conn)
            if frame is None:
                return
            try:
                index, method, data = decode_frame(
                    frame, crc_little=False
                )  # Befehle sind big-endian
            except CRCError:
                continue  # fehlerhafter Frame: ignorieren (die App retryt)
            if time.monotonic() < self._mute_until:
                continue  # startet gerade neu
            conn.sendall(self._reply(index, method, data))

    def _read_frame(self, conn: socket.socket) -> bytes | None:
        header = self._recv_exact(conn, _HEADER_LEN)
        if header is None:
            return None
        length = int.from_bytes(header[3:5], "little")
        rest = self._recv_exact(conn, length + 2)
        return None if rest is None else header + rest

    def _recv_exact(self, conn: socket.socket, n: int) -> bytes | None:
        buf = b""
        while len(buf) < n and not self._stop.is_set():
            try:
                chunk = conn.recv(n - len(buf))
            except TimeoutError:
                continue
            except OSError:
                return None
            if not chunk:
                return None
            buf += chunk
        return buf if len(buf) == n else None

    def _reply(self, index: int, method: int, data: bytes) -> bytes:
        if method == MethodCode.STATUS_SET:
            return encode_frame(MethodCode.STATUS_DATA, bytes(self.status), index, crc_little=True)
        self.commands.append((method, data))
        if method == MethodCode.CLEAR_WEIGHT_SET:
            self.set_weight(0)
            return self._ack(index)
        if method == MethodCode.START_COOK_SET:
            self.set_status_code(1)  # cooking
            if self._live:
                self._begin(data)
            return self._ack(index)
        if method in (MethodCode.PROCEED_COOK_SET, MethodCode.STOP_COOK_STRONG_SET):
            self.set_status_code(1)
            return self._ack(index)
        if method == MethodCode.RUN_COOK_STRONG_SET:
            self.set_status_code(10)  # strong/turbo
            return self._ack(index)
        if method in (
            MethodCode.RUN_COOK_TEMP_SET,
            MethodCode.RUN_COOK_SPEED_SET,
            MethodCode.RUN_COOK_DURATION_SET,
        ):
            if self._run and method == MethodCode.RUN_COOK_TEMP_SET:
                self._run["temp"] = data[0]
            elif self._run and method == MethodCode.RUN_COOK_SPEED_SET:
                self._run["speed"] = -data[1] if data[0] == 2 else data[1]
            elif self._run:
                self._run.update(duration=_decode_duration(data[0], data[1]), elapsed=0.0)
            return self._ack(index)
        if method in (MethodCode.PAUSE_COOK_SET, MethodCode.STOP_COOK_SET):
            self.set_status_code(3 if method == MethodCode.PAUSE_COOK_SET else 0)
            if method == MethodCode.STOP_COOK_SET:
                self._run = {}
                self.status[16:20] = bytes(4)
            return self._ack(index)
        return encode_frame(MethodCode.FAIL, b"", index, crc_little=True)

    def _ack(self, index: int) -> bytes:
        return encode_frame(MethodCode.SUCCESS, b"", index, crc_little=True)
