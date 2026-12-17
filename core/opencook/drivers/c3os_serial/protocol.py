"""Frame-Codec, Status-Parser und CookProfile für das c3os-ttyS2-Protokoll (Clean-Room).

Format (siehe docs/protocol/c3os-serial-ttyS2.md):
    0x5A | index(1) | method(1) | length(u16 LE) | data[length] | CRC16(u16 BE)
CRC = CRC-16/CCITT (XMODEM), Polynom 0x1021, Init 0x0000, über alles außer den letzten 2 Bytes.
115200 8N1. Alles hier ist reiner Codec ohne I/O.
"""

from __future__ import annotations

from dataclasses import dataclass

from opencook.recipes.c3os import (
    HOT_TEMP_C,
    MAX_MANUAL_TEMP_C,
    MAX_SPEED_WHEN_HOT,
    MIN_TEMP_C,
    SPEED_LEVELS,
)

START = 0x5A
_PHASE_STRIDE = 12
_PHASE_COUNT = 15
_PHASE_BASE = 28  # Byte-Offset der ersten Phase im CookProfile

# Werks-Default-Profil (Format-Daten, kein Code), verbatim aus der APK, CRC-verifiziert (0x4e22).
# Vorlage für manuelle Läufe. 210 Bytes = 28 Header + 15 Phasen×12 + 2 CRC.
DEFAULT_PROFILE_HEX = (
    "070a0000000000810000630000000000000000000000000000000000000000"
    "dc0078141400000a0a000000b40078141400000a0a000000b40078141400000a0a000000"
    "b40078141400000a0a000000b40078141400000a0a000000b40078141400000a0a000000"
    "b40078141400000a0a000000b40078141400000a0a000000b40078141400000a0a000000"
    "b40078141400000a0a000000b40078141400000a0a000000b40078141400000a0a000000"
    "b40078141400000a0a000000b40078141400000a0a000000b40078141400000a0a4e22"
)


class MethodCode:
    """Opcode-Byte im Frame (`MethodCode` der App)."""

    STATUS_SET = 0x20
    STATUS_DATA = 0x21
    INFO_SET = 0x22
    INFO_DATA = 0x23
    IH_CONTROL_SET = 0x40
    POT_LID_SET = 0x42
    SCREEN_SET = 0x43
    SYNC_TIME_SET = 0x45
    PROXIMITY_SET = 0x4A
    START_COOK_SET = 0x80
    PAUSE_COOK_SET = 0x81
    STOP_COOK_SET = 0x82
    CLEAR_WEIGHT_SET = 0x83  # Waage tarieren
    NEXT_COOK_SET = 0x84
    PROCEED_COOK_SET = 0x85
    RUN_COOK_DURATION_SET = 0x86
    RUN_COOK_TEMP_SET = 0x87
    RUN_COOK_SPEED_SET = 0x88
    RUN_COOK_STRONG_SET = 0x89
    STOP_COOK_STRONG_SET = 0x8A
    SUCCESS = 0x00
    FAIL = 0x01


# Gerätestatus (DeviceStatus.STATUS_*), Byte 0 der STATUS_DATA-Payload.
STATUS_LABELS = {
    0: "standby",
    1: "cooking",
    2: "keep_warm",
    3: "pause",
    4: "factory",
    5: "life",
    6: "sleep",
    8: "error",
    9: "check_cover",
    10: "strong",
    11: "finish",
}


class CRCError(ValueError):
    """Frame-CRC stimmt nicht."""


class ClampError(ValueError):
    """Ein Rezeptwert verletzt eine Geräte-Sicherheitsgrenze (Hartregel, nicht überschreibbar)."""


def crc16_ccitt(data: bytes) -> int:
    """CRC-16/CCITT (XMODEM), Polynom 0x1021, Init 0x0000, MSB-first."""
    crc = 0
    for byte in data:
        crc ^= byte << 8
        for _ in range(8):
            crc = ((crc << 1) ^ 0x1021) & 0xFFFF if crc & 0x8000 else (crc << 1) & 0xFFFF
    return crc


def encode_frame(
    method: int, data: bytes = b"", index: int = 0, *, crc_little: bool = False
) -> bytes:
    """Ein Frame bauen. `index` wird von der I/O-Schicht rollend vergeben (1..254).

    CRC-Byteordnung ist asymmetrisch (per Live-Sniff am Gerät bestätigt, 2026-12-15):
    Host→MCU (Befehle) big-endian wie die App (`toPack`); MCU→Host (Antworten) little-endian.
    Default big = der Sendepfad; der Simulator setzt `crc_little=True` für seine Antworten.
    """
    body = bytes((START, index & 0xFF, method & 0xFF)) + len(data).to_bytes(2, "little") + data
    return body + crc16_ccitt(body).to_bytes(2, "little" if crc_little else "big")


def decode_frame(buf: bytes, *, crc_little: bool = True) -> tuple[int, int, bytes]:
    """Frame prüfen und (index, method, data) liefern.

    Default little = MCU-Antworten (am Gerät belegt). Der Simulator liest eingehende Befehle
    mit `crc_little=False`, weil der Host big-endian sendet.
    """
    if len(buf) < 7 or buf[0] != START:
        raise CRCError("kein gültiger Frame-Anfang")
    length = int.from_bytes(buf[3:5], "little")
    end = 5 + length
    if len(buf) < end + 2:
        raise CRCError("Frame zu kurz für angegebene Länge")
    tail = buf[end : end + 2]
    received = int.from_bytes(tail, "little") if crc_little else int.from_bytes(tail, "big")
    if received != crc16_ccitt(buf[:end]):
        raise CRCError("CRC16 verweht")
    return buf[1], buf[2], buf[5:end]


def status_poll_frame(index: int = 0) -> bytes:
    """Frame, das den MCU nach seinem Status fragt (Antwort kommt als STATUS_DATA 0x21)."""
    return encode_frame(MethodCode.STATUS_SET, index=index)


def _round_to_5(raw: int) -> int:
    rem = raw % 5
    return raw + (5 - rem) if rem >= 4 else raw - rem


@dataclass(frozen=True)
class DeviceStatus:
    """Dekodierte 24-Byte-STATUS_DATA-Payload (DeviceStatus der App)."""

    status: int
    status_label: str
    phase: int
    ih_status: int
    ih_gear: int
    temp_c: int  # auf 5er gerundet wie die App
    raw_temp_c: int
    motor_status: int
    motor_rpm: int
    weight_g: int
    top_open: bool
    pot_present: bool
    screen_angle: int
    power_mode: int
    error_code: int
    duration_s: int
    time_s: int


def parse_status(data: bytes) -> DeviceStatus:
    """Die 24-Byte STATUS_DATA-Payload dekodieren. Mehrbyte-Felder sind little-endian."""
    if len(data) != 24:
        raise ValueError(f"STATUS_DATA ist 24 Bytes, bekam {len(data)}")
    weight = int.from_bytes(data[14:16], "little", signed=True)
    return DeviceStatus(
        status=data[0],
        status_label=STATUS_LABELS.get(data[0], f"unknown({data[0]})"),
        phase=data[1],
        ih_status=data[2],
        ih_gear=data[3],
        temp_c=_round_to_5(data[4]),
        raw_temp_c=data[4],
        motor_status=data[6],
        motor_rpm=int.from_bytes(data[12:14], "little"),
        weight_g=weight,
        top_open=data[7] == 1,
        pot_present=data[8] == 1,
        screen_angle=data[9],
        power_mode=data[10],
        error_code=data[11],
        duration_s=int.from_bytes(data[16:20], "little"),
        time_s=int.from_bytes(data[20:24], "little"),
    )


def _encode_duration(seconds: int) -> tuple[int, int]:
    """h:m/m:s-Kodierung der App (Bit7 des ersten Bytes = Stundenflag)."""
    total_min = seconds // 60
    if total_min >= 0x80:  # nicht `& 0x80`: das verfehlt 256–383 min
        return ((total_min // 60) | 0x80, total_min - (total_min // 60) * 60)
    return (total_min, seconds % 60)


def _decode_duration(b0: int, b1: int) -> int:
    if b0 & 0x80:
        return (b0 & 0x7F) * 3600 + b1 * 60
    return b0 * 60 + b1


class CookProfile:
    """Veränderbarer Blob für START_COOK_SET: Header + 15 Phasen × 12 B + CRC16 (BE)."""

    def __init__(self, data: bytearray) -> None:
        self._data = data
        self._data[0] = 0x07  # Header-Version, von der App erzwungen

    @classmethod
    def default(cls) -> CookProfile:
        return cls(bytearray.fromhex(DEFAULT_PROFILE_HEX))

    @classmethod
    def from_bytes(cls, blob: bytes) -> CookProfile:
        return cls(bytearray(blob))

    def _phase(self, i: int, offset: int) -> int:
        return i * _PHASE_STRIDE + _PHASE_BASE + offset

    # -- Header ------------------------------------------------------------
    def set_total_duration(self, seconds: int) -> None:
        self._data[8], self._data[9] = _encode_duration(seconds)

    def get_total_duration(self) -> int:
        return _decode_duration(self._data[8], self._data[9])

    def set_recipe_type(self, value: int) -> None:
        self._data[18] = value & 0xFF

    def get_id(self) -> int:
        return int.from_bytes(self._data[3:7], "big")

    # -- Phasen ------------------------------------------------------------
    def set_phase_temp(self, i: int, temp_c: int) -> None:
        self._data[self._phase(i, 4)] = temp_c & 0xFF  # +32

    def get_phase_temp(self, i: int) -> int:
        return self._data[self._phase(i, 4)]

    def set_phase_speed(self, i: int, level: int) -> None:
        """`level` vorzeichenbehaftet: <0 = Rückwärtslauf (speed type 2)."""
        self._data[self._phase(i, 9)] = abs(level) & 0xFF  # +37 Betrag
        self._data[self._phase(i, 8)] = 0 if level == 0 else (1 if level > 0 else 2)  # +36 Typ

    def get_phase_speed(self, i: int) -> int:
        mag = self._data[self._phase(i, 9)]
        return -mag if self._data[self._phase(i, 8)] == 2 else mag

    def set_phase_duration(self, i: int, seconds: int) -> None:
        b0, b1 = _encode_duration(seconds)
        self._data[self._phase(i, 1)] = b0  # +29
        self._data[self._phase(i, 2)] = b1  # +30

    def get_phase_duration(self, i: int) -> int:
        return _decode_duration(self._data[self._phase(i, 1)], self._data[self._phase(i, 2)])

    def clear_phase_durations(self) -> None:
        for i in range(_PHASE_COUNT):
            self.set_phase_duration(i, 0)

    def phase_count(self) -> int:
        return sum(1 for i in range(_PHASE_COUNT) if self.get_phase_duration(i) > 0)

    def to_bytes(self) -> bytes:
        """Blob mit frisch berechnetem CRC16 (big-endian) in den letzten 2 Bytes."""
        crc = crc16_ccitt(bytes(self._data[:-2]))
        self._data[-2] = (crc >> 8) & 0xFF
        self._data[-1] = crc & 0xFF
        return bytes(self._data)


def _check_clamps(temp_c: int | None, speed_level: int | None) -> None:
    """Hartregel-Grenzen des manuellen Modus erzwingen (nicht durch Rezeptdaten überschreibbar)."""
    if temp_c is not None and not MIN_TEMP_C <= temp_c <= MAX_MANUAL_TEMP_C:
        raise ClampError(f"{temp_c} °C außerhalb {MIN_TEMP_C}–{MAX_MANUAL_TEMP_C} °C (manuell)")
    if speed_level is not None and not 0 <= speed_level <= SPEED_LEVELS:
        raise ClampError(f"Stufe {speed_level} außerhalb 0–{SPEED_LEVELS}")
    if (
        temp_c is not None
        and temp_c > HOT_TEMP_C
        and speed_level is not None
        and speed_level > MAX_SPEED_WHEN_HOT
    ):
        raise ClampError(  # in the levels the cooker shows: two of ours make one of its
            f"Stufe {speed_level / 2:g} über {HOT_TEMP_C} °C nicht erlaubt "
            f"(max. {MAX_SPEED_WHEN_HOT / 2:g})"
        )


# Speed-Byte = Geräte-Stufe × 10 (App: ±100 = Stufe ±10.0; live: roh 20 → 113 U/min).
# OpenCook rechnet in 20er-Stufen (recipes/c3os.py) → 1 OpenCook-Stufe = 0,5 Geräte-Stufe = 5 roh.
RAW_SPEED_PER_LEVEL = 5


@dataclass(frozen=True)
class Phase:
    """Eine Programm-Phase in OpenCook-Einheiten (20er-Stufen, °C, Sekunden)."""

    duration_s: int
    temp_c: int | None = None
    speed_level: int | None = None
    reverse: bool = False
    # Motor-Sondermodi der App: speed type 3 = Intervall (Reinigung), 5 = Kneten. cycle/ratio gehen
    # roh an den Motorcontroller (+38/+39, App-Default 10/10). None = normal.
    motor_mode: int | None = None
    motor_cycle: int = 10
    motor_ratio: int = 10


MOTOR_MODES = (3, 5)


def build_program(phases: list[Phase]) -> bytes:
    """Mehrphasiges Profil (max. 15 Phasen), jede Phase mit erzwungenen Sicherheits-Clamps.

    Achtung: START_COOK_SET/IH-Befehle müssen in der Steuerschicht zusätzlich durch eine
    Präsenzbestätigung freigegeben werden (Hartregel). Dieser Codec baut nur den Payload.
    """
    if not 1 <= len(phases) <= _PHASE_COUNT:
        raise ClampError(f"1–{_PHASE_COUNT} Phasen erlaubt, nicht {len(phases)}")
    for ph in phases:
        _check_clamps(ph.temp_c, ph.speed_level)
        if ph.duration_s <= 0:
            raise ClampError("Phasendauer muss > 0 s sein")
        if ph.motor_mode is not None and (ph.motor_mode not in MOTOR_MODES or ph.reverse):
            raise ClampError(f"Motormodus {ph.motor_mode} unbekannt oder mit Rückwärtslauf")
        if not (0 < ph.motor_cycle < 256 and 0 < ph.motor_ratio < 256):
            raise ClampError("motor cycle/ratio 1–255")
    profile = CookProfile.default()
    profile.clear_phase_durations()
    for i, ph in enumerate(phases):
        profile.set_phase_duration(i, ph.duration_s)
        profile.set_phase_temp(i, ph.temp_c or 0)
        level = ph.speed_level or 0
        profile.set_phase_speed(i, (-level if ph.reverse else level) * RAW_SPEED_PER_LEVEL)
        if ph.motor_mode is not None and level:
            profile._data[profile._phase(i, 8)] = ph.motor_mode  # +36 speed type
        profile._data[profile._phase(i, 10)] = ph.motor_cycle  # +38
        profile._data[profile._phase(i, 11)] = ph.motor_ratio  # +39
    profile.set_total_duration(sum(ph.duration_s for ph in phases))
    return profile.to_bytes()


def build_manual_profile(
    *,
    duration_s: int,
    temp_c: int | None = None,
    speed_level: int | None = None,
    reverse: bool = False,
) -> bytes:
    """Einphasiges Profil für einen manuellen Lauf (siehe `build_program`)."""
    return build_program([Phase(duration_s, temp_c, speed_level, reverse)])


# Warmhalten (App-Modus 17): eigenes Header-Flag statt 0x81, eine Phase ohne Motor.
KEEP_WARM_MIN_C = 60
KEEP_WARM_MAX_C = 80
KEEP_WARM_MAX_S = 12 * 3600
_KEEP_WARM_FLAG = 0x01  # Header-Byte 7 (Default-Profil: 0x81)


def build_keep_warm_profile(*, temp_c: int = 70, duration_s: int = 3600) -> bytes:
    """Warmhalte-Profil wie der App-Modus: 60–80 °C, max. 12 h, Motor aus."""
    if not KEEP_WARM_MIN_C <= temp_c <= KEEP_WARM_MAX_C:
        raise ClampError(f"Warmhalten nur {KEEP_WARM_MIN_C}–{KEEP_WARM_MAX_C} °C, nicht {temp_c}")
    if not 0 < duration_s <= KEEP_WARM_MAX_S:
        raise ClampError(f"Warmhalten 1–{KEEP_WARM_MAX_S} s, nicht {duration_s}")
    profile = CookProfile.from_bytes(build_program([Phase(duration_s, temp_c)]))
    profile._data[7] = _KEEP_WARM_FLAG
    profile._data[profile._phase(0, 6)] = 6  # +34 power cycle
    profile._data[profile._phase(0, 7)] = 6  # +35 power rate
    return profile.to_bytes()


# -- Payloads der Laufzeit-Befehle (Format aus dem Verhalten der App, clean-room) ----------
def _speed_bytes(speed_level: int, reverse: bool) -> bytes:
    raw = speed_level * RAW_SPEED_PER_LEVEL
    return bytes((0 if raw == 0 else (2 if reverse else 1), raw))  # [Typ, Betrag]


def run_temp_payload(temp_c: int, *, speed_level: int | None) -> bytes:
    """RUN_COOK_TEMP_SET: [°C], 0 = Heizung aus. Clamp gegen die aktuell laufende Stufe."""
    _check_clamps(temp_c or None, speed_level)
    return bytes((temp_c,))


def run_speed_payload(speed_level: int, *, reverse: bool = False, temp_c: int | None) -> bytes:
    """RUN_COOK_SPEED_SET: [Typ, Betrag]. Clamp gegen die aktuell laufende Temperatur."""
    _check_clamps(temp_c, speed_level)
    return _speed_bytes(speed_level, reverse)


def run_duration_payload(seconds: int) -> bytes:
    """RUN_COOK_DURATION_SET: 2 Byte, gleiche Kodierung wie die Phasendauer."""
    return bytes(_encode_duration(seconds))


def proceed_payload(
    *, duration_s: int, temp_c: int | None, speed_level: int | None, reverse: bool = False
) -> bytes:
    """PROCEED_COOK_SET: [Dauer b0, b1, °C, Speed-Typ, Betrag]."""
    _check_clamps(temp_c or None, speed_level)
    return (
        bytes(_encode_duration(duration_s))
        + bytes((temp_c or 0,))
        + _speed_bytes(speed_level or 0, reverse)
    )


TURBO_RAW_SPEED = 120  # App-Modus 7 „Turbo“: roh 120, fest 2 s, ohne Heizen
MAX_TURBO_S = 2


def build_turbo_profile(duration_s: int = MAX_TURBO_S) -> bytes:
    """Kurzer Turbo-Stoß ohne Heizen (nur nach RUN_COOK_STRONG_SET senden)."""
    if not 1 <= duration_s <= MAX_TURBO_S:
        raise ClampError(f"Turbo nur 1–{MAX_TURBO_S} s")
    profile = CookProfile.default()
    profile.clear_phase_durations()
    profile.set_phase_duration(0, duration_s)
    profile.set_total_duration(duration_s)
    profile.set_phase_speed(0, TURBO_RAW_SPEED)
    return profile.to_bytes()
