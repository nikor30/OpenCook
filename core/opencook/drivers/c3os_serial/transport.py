"""Synchroner I/O-Layer: Frames über einen Stream-Socket an den MCU.

Zielbild: auf dem Gerät wird `/dev/ttyS2` per Brücke (socat o. Ä.) als TCP-Port exportiert, hier
verbinden wir uns dagegen. Derselbe Code läuft gegen den `C3osSimulator`. Die rollende Index-
Vergabe (1..254) bildet `SerialPortClient` der App nach.

Sicherheit (Hartregel): heiz-/messerauslösende Aktionen brauchen eine Präsenzbestätigung.
`start_manual(..., confirmed=True)` erzwingt das; ohne Bestätigung wirft es.
"""

from __future__ import annotations

import socket

from opencook.drivers.c3os_serial.protocol import (
    DeviceStatus,
    MethodCode,
    build_manual_profile,
    decode_frame,
    encode_frame,
    parse_status,
)

_HEADER_LEN = 5  # start + index + method + length(2)


class TransportError(Exception):
    """Verbindung oder Lese-Timeout am seriellen Transport."""


class ProtocolError(Exception):
    """Antwort des MCU passt nicht zur Anfrage (falscher Opcode / FAIL)."""


class PresenceRequired(Exception):
    """Heiz-/Messerschritt ohne Präsenzbestätigung (Hartregel)."""


class SerialTransport:
    def __init__(self, host: str = "127.0.0.1", port: int = 5200, timeout: float = 2.0) -> None:
        self._host = host
        self._port = port
        self._timeout = timeout
        self._sock: socket.socket | None = None
        self._index = 0

    def __enter__(self) -> SerialTransport:
        self.connect()
        return self

    def __exit__(self, *exc: object) -> None:
        self.close()

    def connect(self) -> None:
        if self._sock is not None:
            return
        try:
            self._sock = socket.create_connection((self._host, self._port), timeout=self._timeout)
        except OSError as err:
            raise TransportError(f"Verbindung zu {self._host}:{self._port} fehlgeschlagen: {err}")

    def close(self) -> None:
        if self._sock is not None:
            self._sock.close()
            self._sock = None

    def _next_index(self) -> int:
        self._index = self._index % 254 + 1  # 1..254, wie die App
        return self._index

    def _recv_exact(self, n: int) -> bytes:
        assert self._sock is not None
        chunks: list[bytes] = []
        remaining = n
        while remaining > 0:
            try:
                chunk = self._sock.recv(remaining)
            except (TimeoutError, socket.timeout) as err:
                raise TransportError(f"Lese-Timeout nach {n - remaining}/{n} Bytes") from err
            if not chunk:
                raise TransportError("Verbindung vom Gegenüber geschlossen")
            chunks.append(chunk)
            remaining -= len(chunk)
        return b"".join(chunks)

    def _read_frame(self) -> bytes:
        header = self._recv_exact(_HEADER_LEN)
        length = int.from_bytes(header[3:5], "little")
        return header + self._recv_exact(length + 2)

    def request(self, method: int, data: bytes = b"") -> tuple[int, bytes]:
        """Frame senden, Antwort-Frame lesen und (method, data) der Antwort liefern."""
        self.connect()
        assert self._sock is not None
        self._sock.sendall(encode_frame(method, data, self._next_index()))
        _, reply_method, reply_data = decode_frame(self._read_frame())
        return reply_method, reply_data

    # -- Lesepfad (ungefährlich, keine Aktoren) ---------------------------
    def poll_status(self) -> DeviceStatus:
        method, data = self.request(MethodCode.STATUS_SET)
        if method != MethodCode.STATUS_DATA:
            raise ProtocolError(f"STATUS_SET → unerwarteter Opcode 0x{method:02x}")
        return parse_status(data)

    # -- Schreibpfad -------------------------------------------------------
    def _expect_success(self, method: int, data: bytes = b"") -> None:
        reply_method, _ = self.request(method, data)
        if reply_method == MethodCode.FAIL:
            raise ProtocolError(f"MCU meldet FAIL auf 0x{method:02x}")

    def clear_weight(self) -> None:
        """Waage tarieren/nullen (kein Heizen/Messer → keine Bestätigung nötig)."""
        self._expect_success(MethodCode.CLEAR_WEIGHT_SET)

    def pause(self) -> None:
        self._expect_success(MethodCode.PAUSE_COOK_SET)

    def stop(self) -> None:
        self._expect_success(MethodCode.STOP_COOK_SET)

    def start_manual(
        self,
        *,
        duration_s: int,
        temp_c: int | None = None,
        speed_level: int | None = None,
        reverse: bool = False,
        confirmed: bool = False,
    ) -> None:
        """Manuellen Lauf starten. Clamps stecken im Profil-Builder; Präsenz hier erzwungen."""
        if not confirmed:
            raise PresenceRequired("START_COOK braucht eine Präsenzbestätigung (Hartregel)")
        profile = build_manual_profile(
            duration_s=duration_s, temp_c=temp_c, speed_level=speed_level, reverse=reverse
        )
        self._expect_success(MethodCode.START_COOK_SET, profile)
