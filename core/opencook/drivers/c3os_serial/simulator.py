"""In-Memory-c3os-Simulator: ein TCP-Server, der das ttyS2-Frame-Protokoll beantwortet.

Pflicht laut Hartregel: Funktionen werden zuerst hiergegen grün, bevor das echte Gerät drankommt.
Der Simulator hält einen veränderbaren 24-Byte-Statuspuffer und reagiert auf die Opcodes, die der
`SerialTransport` schickt. Er ist bewusst nachgiebig (prüft CRC der Anfrage, spiegelt den Index).
"""

from __future__ import annotations

import socket
import threading

from opencook.drivers.c3os_serial.protocol import (
    CRCError,
    MethodCode,
    decode_frame,
    encode_frame,
)

_HEADER_LEN = 5


class C3osSimulator:
    """Startet auf einem freien Port (``port`` nach ``start()``). Als Context-Manager nutzbar."""

    def __init__(self) -> None:
        self.status = bytearray(24)
        self.status[0] = 0  # standby
        self._srv: socket.socket | None = None
        self._thread: threading.Thread | None = None
        self._stop = threading.Event()
        self.commands: list[tuple[int, bytes]] = []  # alles außer STATUS, für Testprüfungen

    # -- Status aus Testsicht setzen --------------------------------------
    def set_status_code(self, code: int) -> None:
        self.status[0] = code & 0xFF

    def set_weight(self, grams: int) -> None:
        self.status[14:16] = int(grams).to_bytes(2, "little", signed=True)

    def set_raw_temp(self, celsius: int) -> None:
        self.status[4] = celsius & 0xFF

    def set_motor_rpm(self, rpm: int) -> None:
        self.status[12:14] = int(rpm).to_bytes(2, "little")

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
            return self._ack(index)
        if method in (MethodCode.PAUSE_COOK_SET, MethodCode.STOP_COOK_SET):
            self.set_status_code(3 if method == MethodCode.PAUSE_COOK_SET else 0)
            return self._ack(index)
        return encode_frame(MethodCode.FAIL, b"", index, crc_little=True)

    def _ack(self, index: int) -> bytes:
        return encode_frame(MethodCode.SUCCESS, b"", index, crc_little=True)
