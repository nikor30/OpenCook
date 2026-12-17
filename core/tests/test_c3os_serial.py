"""Clean-room c3os-ttyS2-Codec gegen bekannte Werte (kein Gerät nötig)."""

from __future__ import annotations

import pytest

from opencook.drivers.c3os_serial import (
    CookProfile,
    CRCError,
    MethodCode,
    build_manual_profile,
    crc16_ccitt,
    decode_frame,
    encode_frame,
    parse_status,
    status_poll_frame,
)
from opencook.drivers.c3os_serial.protocol import DEFAULT_PROFILE_HEX, ClampError, _encode_duration


def test_default_profile_blob_is_valid() -> None:
    blob = bytes.fromhex(DEFAULT_PROFILE_HEX)
    assert len(blob) == 210  # 28 Header + 15*12 Phasen + 2 CRC
    assert crc16_ccitt(blob[:-2]) == int.from_bytes(blob[-2:], "big") == 0x4E22


def test_frame_roundtrip_command_path() -> None:
    # Host→MCU: CRC big-endian (crc_little=False both Seiten).
    data = bytes([0x12, 0x34, 0x56])
    frame = encode_frame(MethodCode.RUN_COOK_TEMP_SET, data, index=7)
    assert frame[0] == 0x5A
    assert decode_frame(frame, crc_little=False) == (7, MethodCode.RUN_COOK_TEMP_SET, data)


def test_frame_roundtrip_reply_path() -> None:
    # MCU→Host: CRC little-endian (Default beim Dekodieren).
    frame = encode_frame(MethodCode.STATUS_DATA, b"\x00" * 24, index=5, crc_little=True)
    assert decode_frame(frame) == (5, MethodCode.STATUS_DATA, b"\x00" * 24)


def test_decodes_real_device_status_frame() -> None:
    # Echte STATUS_DATA-Antwort vom Gerät (2026-12-15, Standby): CRC little-endian.
    real = bytes.fromhex("5a01211800000000001b000001010201000000000000000000ba41216bd183")
    index, method, data = decode_frame(real)
    assert (index, method) == (1, MethodCode.STATUS_DATA)
    status = parse_status(data)
    assert status.status_label == "standby"
    assert status.raw_temp_c == 27
    assert status.temp_c == 25
    assert status.weight_g == 0


def test_frame_length_is_little_endian_data_length() -> None:
    frame = encode_frame(MethodCode.START_COOK_SET, b"\x00" * 300, index=1)
    assert frame[3:5] == (300).to_bytes(2, "little")


def test_decode_rejects_bad_crc() -> None:
    frame = bytearray(encode_frame(MethodCode.STATUS_SET, index=1))
    frame[-1] ^= 0xFF
    with pytest.raises(CRCError):
        decode_frame(bytes(frame), crc_little=False)


def test_status_poll_frame() -> None:
    index, method, data = decode_frame(status_poll_frame(index=3), crc_little=False)
    assert (index, method, data) == (3, MethodCode.STATUS_SET, b"")


def test_parse_status_decodes_weight_temp_rpm() -> None:
    payload = bytearray(24)
    payload[0] = 1  # cooking
    payload[4] = 77  # raw temp -> rounded to 75
    payload[12:14] = (1000).to_bytes(2, "little")  # motor rpm
    payload[14:16] = (500).to_bytes(2, "little", signed=True)  # weight g
    payload[16:20] = (300).to_bytes(4, "little")  # duration s
    status = parse_status(bytes(payload))
    assert status.status_label == "cooking"
    assert status.raw_temp_c == 77
    assert status.temp_c == 75
    assert status.motor_rpm == 1000
    assert status.weight_g == 500
    assert status.duration_s == 300


def test_parse_status_weight_is_signed() -> None:
    payload = bytearray(24)
    payload[14:16] = (-3).to_bytes(2, "little", signed=True)  # Waage leicht negativ
    assert parse_status(bytes(payload)).weight_g == -3


def test_parse_status_wrong_length() -> None:
    with pytest.raises(ValueError, match="24"):
        parse_status(b"\x00" * 20)


def test_cookprofile_roundtrip_preserves_default() -> None:
    blob = bytes.fromhex(DEFAULT_PROFILE_HEX)
    assert CookProfile.from_bytes(blob).to_bytes() == blob


def test_cookprofile_phase_setters() -> None:
    profile = CookProfile.default()
    profile.set_phase_temp(0, 90)
    profile.set_phase_speed(0, 4)
    profile.set_phase_duration(0, 600)
    assert profile.get_phase_temp(0) == 90
    assert profile.get_phase_speed(0) == 4
    assert profile.get_phase_duration(0) == 600


def test_cookprofile_reverse_is_negative_speed() -> None:
    profile = CookProfile.default()
    profile.set_phase_speed(2, -5)
    assert profile.get_phase_speed(2) == -5  # speed type 2 = Rückwärtslauf


@pytest.mark.parametrize("seconds", [0, 30, 90, 300, 600, 3600, 7140])
def test_duration_codec_roundtrips_under_128_minutes(seconds: int) -> None:
    assert _encode_duration(seconds)[0] < 0x80  # unter 128 min kein Stundenflag
    profile = CookProfile.default()
    profile.set_phase_duration(0, seconds)
    assert profile.get_phase_duration(0) == seconds


@pytest.mark.parametrize("hours", [3, 4, 5, 6, 8, 12, 24])
def test_duration_codec_keeps_whole_hours(hours: int) -> None:
    b0, _ = _encode_duration(hours * 3600)  # 256–383 min verlor mit `& 0x80` das Stundenflag
    assert b0 == hours | 0x80
    profile = CookProfile.default()
    profile.set_phase_duration(0, hours * 3600)
    assert profile.get_phase_duration(0) == hours * 3600


def test_build_manual_profile_sets_phase0_and_total() -> None:
    blob = build_manual_profile(duration_s=300, temp_c=90, speed_level=3)
    assert len(blob) == 210
    assert crc16_ccitt(blob[:-2]) == int.from_bytes(blob[-2:], "big")
    profile = CookProfile.from_bytes(blob)
    assert profile.get_phase_temp(0) == 90
    assert profile.get_phase_speed(0) == 15  # Stufe 3 (20er) = 1,5 am Gerät = roh 15
    assert profile.get_phase_duration(0) == 300
    assert profile.get_total_duration() == 300
    assert profile.phase_count() == 1  # nur Phase 0 hat Dauer


def test_build_manual_profile_reverse() -> None:
    profile = CookProfile.from_bytes(
        build_manual_profile(duration_s=60, temp_c=None, speed_level=2, reverse=True)
    )
    assert profile.get_phase_speed(0) == -10


def test_clamp_rejects_overtemp() -> None:
    with pytest.raises(ClampError):
        build_manual_profile(duration_s=60, temp_c=200)


def test_clamp_rejects_fast_speed_when_hot() -> None:
    with pytest.raises(ClampError):
        build_manual_profile(duration_s=60, temp_c=100, speed_level=10)


def test_clamp_allows_fast_speed_when_cold() -> None:
    build_manual_profile(duration_s=60, temp_c=50, speed_level=10)  # darf nicht werfen


def test_max_level_maps_to_device_max() -> None:
    # App-Bereich ±100 roh = Geräte-Stufe ±10.0
    profile = CookProfile.from_bytes(build_manual_profile(duration_s=10, speed_level=20))
    assert profile.get_phase_speed(0) == 100


def test_program_sets_every_phase_and_the_total() -> None:
    from opencook.drivers.c3os_serial import Phase, build_program

    blob = build_program(
        [Phase(60, temp_c=100, speed_level=1, reverse=True), Phase(120, temp_c=70)]
    )
    profile = CookProfile.from_bytes(blob)
    assert profile.get_phase_temp(0) == 100
    assert profile.get_phase_speed(0) == -5  # Stufe 0,5 rückwärts
    assert profile.get_phase_duration(1) == 120
    assert profile.get_phase_temp(1) == 70
    assert profile.get_phase_speed(1) == 0
    assert profile.phase_count() == 2
    assert profile.get_total_duration() == 180


def test_program_clamps_every_phase() -> None:
    from opencook.drivers.c3os_serial import Phase, build_program

    with pytest.raises(ClampError):
        build_program([Phase(60, temp_c=50), Phase(60, temp_c=100, speed_level=10)])
    with pytest.raises(ClampError):
        build_program([Phase(10)] * 16)


def test_motor_modes_set_speed_type_cycle_and_ratio() -> None:
    from opencook.drivers.c3os_serial.protocol import _PHASE_BASE, Phase, build_program

    blob = build_program(
        [
            Phase(30, speed_level=12, motor_mode=3, motor_cycle=6, motor_ratio=4),
            Phase(30, speed_level=4),
        ]
    )
    assert blob[_PHASE_BASE + 8 : _PHASE_BASE + 12] == bytes((3, 60, 6, 4))
    assert blob[_PHASE_BASE + 12 + 8 : _PHASE_BASE + 12 + 12] == bytes((1, 20, 10, 10))
    for bad in (
        Phase(30, speed_level=4, motor_mode=4),
        Phase(30, speed_level=4, motor_mode=5, reverse=True),
        Phase(30, speed_level=4, motor_cycle=0),
        Phase(30, temp_c=100, speed_level=14, motor_mode=3),
    ):
        with pytest.raises(ClampError):
            build_program([bad])
