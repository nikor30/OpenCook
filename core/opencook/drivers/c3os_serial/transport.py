"""Synchroner I/O-Layer: Frames über einen Stream-Socket an den MCU.

Zielbild: auf dem Gerät wird `/dev/ttyS2` per Brücke (socat o. Ä.) als TCP-Port exportiert, hier
verbinden wir uns dagegen. Derselbe Code läuft gegen den `C3osSimulator`. Die rollende Index-
Vergabe (1..254) bildet `SerialPortClient` der App nach.

Sicherheit (Hartregel): heiz-/messerauslösende Aktionen brauchen eine Präsenzbestätigung.
`start_manual(..., confirmed=True)` erzwingt das; ohne Bestätigung wirft es.
"""

from __future__ import annotations

import socket
import time
from typing import Any

from opencook.drivers.c3os_serial.protocol import (
    ClampError,
    DeviceStatus,
    MethodCode,
    Phase,
    build_keep_warm_profile,
    build_manual_profile,
    build_program,
    build_turbo_profile,
    decode_frame,
    encode_frame,
    parse_status,
    proceed_payload,
    run_duration_payload,
    run_speed_payload,
    run_temp_payload,
)
from opencook.recipes.c3os import HOT_TEMP_C

_HEADER_LEN = 5  # start + index + method + length(2)
STATUS_STRONG = 10


class TransportError(Exception):
    """Verbindung oder Lese-Timeout am seriellen Transport."""


class ProtocolError(Exception):
    """Antwort des MCU passt nicht zur Anfrage (falscher Opcode / FAIL)."""


class PresenceRequired(Exception):  # noqa: N818 – öffentlicher Name, von Tests/Doku genutzt
    """Heiz-/Messerschritt ohne Präsenzbestätigung (Hartregel)."""


class SerialTransport:
    def __init__(self, host: str = "127.0.0.1", port: int = 5200, timeout: float = 2.0) -> None:
        # Werte des laufenden, von uns gestarteten Laufs: Änderungen werden gegen sie geklemmt.
        self._run: dict[str, Any] = {}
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
            raise TransportError(
                f"Verbindung zu {self._host}:{self._port} fehlgeschlagen: {err}"
            ) from err

    def close(self) -> None:
        if self._sock is not None:
            self._sock.close()
            self._sock = None

    def _next_index(self) -> int:
        self._index = self._index % 254 + 1  # 1..254, wie die App
        return self._index

    def _recv_exact(self, n: int) -> bytes:
        if self._sock is None:
            raise TransportError("nicht verbunden")
        chunks: list[bytes] = []
        remaining = n
        while remaining > 0:
            try:
                chunk = self._sock.recv(remaining)
            except TimeoutError as err:
                raise TransportError(f"Lese-Timeout nach {n - remaining}/{n} Bytes") from err
            if not chunk:
                raise TransportError("Verbindung vom Gegenüber geschlossen")
            chunks.append(chunk)
            remaining -= len(chunk)
        return b"".join(chunks)

    def _drain(self) -> None:
        """Verspätete Antworten verwerfen (der MCU schweigt z. B. während der Deckelverriegelung),
        sonst würde die nächste Anfrage die alte Antwort lesen."""
        if self._sock is None:
            return
        self._sock.setblocking(False)
        try:
            while self._sock.recv(256):
                pass
        except (BlockingIOError, OSError):
            pass
        finally:
            self._sock.settimeout(self._timeout)

    def _read_frame(self) -> bytes:
        header = self._recv_exact(_HEADER_LEN)
        length = int.from_bytes(header[3:5], "little")
        return header + self._recv_exact(length + 2)

    def request(self, method: int, data: bytes = b"") -> tuple[int, bytes]:
        """Frame senden, Antwort-Frame lesen und (method, data) der Antwort liefern."""
        self.connect()
        if self._sock is None:
            raise TransportError("nicht verbunden")
        self._drain()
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
        self._run = {}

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
        self._run = {
            "duration_s": duration_s,
            "temp_c": temp_c,
            "speed_level": speed_level,
            "reverse": reverse,
        }

    def _require(self, confirmed: bool, what: str) -> None:
        if not confirmed:
            raise PresenceRequired(f"{what} braucht eine Präsenzbestätigung (Hartregel)")
        if not self._run:
            raise ProtocolError(f"{what}: kein von OpenCook gestarteter Lauf")

    def start_keep_warm(
        self, *, temp_c: int = 70, duration_s: int = 3600, confirmed: bool = False
    ) -> None:
        """Warmhalten starten (Heizen → Präsenzbestätigung Pflicht)."""
        if not confirmed:
            raise PresenceRequired("START_COOK braucht eine Präsenzbestätigung (Hartregel)")
        profile = build_keep_warm_profile(temp_c=temp_c, duration_s=duration_s)
        self._expect_success(MethodCode.START_COOK_SET, profile)
        self._run = {"duration_s": duration_s, "temp_c": temp_c, "speed_level": 0, "reverse": False}

    def start_program(self, phases: list[Phase], *, confirmed: bool = False) -> None:
        """Mehrphasiges Programm starten. Live-Änderungen klemmen gegen die heißeste Phase."""
        if not confirmed:
            raise PresenceRequired("START_COOK braucht eine Präsenzbestätigung (Hartregel)")
        self._expect_success(MethodCode.START_COOK_SET, build_program(phases))
        hottest = max(phases, key=lambda ph: ph.temp_c or 0)
        self._run = {
            "duration_s": phases[0].duration_s,
            "temp_c": hottest.temp_c,
            "speed_level": max(ph.speed_level or 0 for ph in phases),
            "reverse": phases[0].reverse,
        }

    def set_run_temp(self, temp_c: int, *, confirmed: bool = False) -> None:
        self._require(confirmed, "Temperatur ändern")
        payload = run_temp_payload(temp_c, speed_level=self._run["speed_level"])
        self._expect_success(MethodCode.RUN_COOK_TEMP_SET, payload)
        self._run["temp_c"] = temp_c or None

    def set_run_speed(
        self, speed_level: int, *, reverse: bool = False, confirmed: bool = False
    ) -> None:
        self._require(confirmed, "Stufe ändern")
        payload = run_speed_payload(speed_level, reverse=reverse, temp_c=self._run["temp_c"])
        self._expect_success(MethodCode.RUN_COOK_SPEED_SET, payload)
        self._run.update(speed_level=speed_level, reverse=reverse)

    def set_run_duration(self, duration_s: int, *, confirmed: bool = False) -> None:
        self._require(confirmed, "Dauer ändern")  # verlängert Heizen/Messer
        self._expect_success(MethodCode.RUN_COOK_DURATION_SET, run_duration_payload(duration_s))
        self._run["duration_s"] = duration_s

    def proceed(self, *, confirmed: bool = False) -> None:
        """Nach pause() mit den gemerkten Werten fortsetzen."""
        self._require(confirmed, "Fortsetzen")
        self._expect_success(MethodCode.PROCEED_COOK_SET, proceed_payload(**self._run))

    def turbo(
        self, duration_s: int = 2, *, confirmed: bool = False, strong_timeout_s: float = 15.0
    ) -> None:
        """Turbo-Stoß wie App-Modus 7: STRONG aktivieren, dann Profil mit roh 120 starten.

        Nie bei heißem Topf oder heißem Sollwert. Danach `stop_turbo()` (beendet den Turbo-Modus).
        """
        if not confirmed:
            raise PresenceRequired("Turbo braucht eine Präsenzbestätigung (Hartregel)")
        profile = build_turbo_profile(duration_s)
        hot_target = (self._run.get("temp_c") or 0) > HOT_TEMP_C
        if hot_target or self.poll_status().temp_c > HOT_TEMP_C:
            raise ClampError(f"Turbo über {HOT_TEMP_C} °C nicht erlaubt")
        self._expect_success(MethodCode.RUN_COOK_STRONG_SET)
        # Live belegt: ein START während der Deckelverriegelung (check_cover) wird verworfen.
        deadline = time.monotonic() + strong_timeout_s
        while self._poll_quietly() != STATUS_STRONG:
            if time.monotonic() > deadline:
                self.stop_turbo()
                raise ProtocolError("Turbo-Modus (strong) nicht erreicht – Deckel?")
            time.sleep(0.25)
        self._expect_success(MethodCode.START_COOK_SET, profile)

    def _poll_quietly(self) -> int | None:
        """Status-Code oder None, wenn der MCU gerade schweigt (Verriegelung/Turbo)."""
        try:
            return self.poll_status().status
        except TransportError:
            return None

    def stop_turbo(self) -> None:
        self._expect_success(MethodCode.STOP_COOK_STRONG_SET)
