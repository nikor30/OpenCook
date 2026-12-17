#!/usr/bin/env python3
"""Write the test vectors that keep the Android app's driver in step with the Python one.

    python tools/android_vectors.py   # rewrites android/app/src/test/resources/vectors.json

The Kotlin driver (android/…/driver/Protocol.kt) is a second implementation of the same frames
and the same safety limits. Both are checked against this file: a Python test fails when it is
out of date, the Kotlin test fails when the app builds something else.
"""

from __future__ import annotations

import json
from pathlib import Path
from typing import Any

from pydantic import ValidationError

from opencook.drivers.base import ControlError, Job
from opencook.drivers.c3os_serial.cooker import SerialCooker, _phases
from opencook.drivers.c3os_serial.protocol import (
    ClampError,
    build_keep_warm_profile,
    build_program,
    decode_frame,
    encode_frame,
    parse_status,
    proceed_payload,
    run_duration_payload,
    run_speed_payload,
    run_temp_payload,
)

OUT = Path(__file__).parents[1] / "android/app/src/test/resources/vectors.json"
# A status frame captured from the real device (same one as in core/tests/test_c3os_serial.py).
REAL_STATUS = "5a01211800000000001b000001010201000000000000000000ba41216bd183"

JOBS: list[dict[str, Any]] = [
    {"duration_s": 300, "temp_c": 100, "speed_level": 2},
    {"duration_s": 5, "speed_level": 20},
    {"duration_s": 90, "speed_level": 7, "reverse": True},
    {"duration_s": 5400, "temp_c": 35},
    {"duration_s": 7620, "temp_c": 80, "speed_level": 20},  # 127 min: last value without hour flag
    {"duration_s": 7680, "temp_c": 85, "speed_level": 6},  # 128 min: hour flag
    {"duration_s": 14400, "temp_c": 150},
    {"duration_s": 18000, "temp_c": 90, "speed_level": 2},  # 300 min: `& 0x80` lost the hour flag
    {"duration_s": 86400, "temp_c": 70},
    {"duration_s": 60, "temp_c": 0, "speed_level": 0},  # nothing chosen
    {"duration_s": 60, "temp_c": 30},  # too cold to be a target
    {"duration_s": 60, "temp_c": 151},
    {"duration_s": 60, "temp_c": 85, "speed_level": 7},  # too fast when hot
    {"duration_s": 60, "speed_level": 21},
    {"duration_s": 0, "speed_level": 2},
    {"duration_s": 86401, "speed_level": 2},
    {"duration_s": 60, "temp_c": 100, "reverse": True},
    {"mode": "keep_warm", "duration_s": 1800, "temp_c": 70},
    {"mode": "keep_warm", "duration_s": 1800},
    {"mode": "keep_warm", "duration_s": 1800, "temp_c": 90},
    {"mode": "knead", "duration_s": 180},
    {"mode": "knead", "duration_s": 180, "temp_c": 100, "speed_level": 20},  # both ignored
    {"mode": "turbo", "duration_s": 2},
]


def attempt(build: Any) -> dict[str, Any]:
    try:
        return {"hex": build().hex()}
    except (ClampError, ControlError, ValidationError, ValueError) as err:
        return {"error": type(err).__name__}


def profile(fields: dict[str, Any]) -> bytes:
    job = Job.model_validate(fields)
    SerialCooker(transport=object()).check(job)  # type: ignore[arg-type]
    if job.mode == "keep_warm":
        return build_keep_warm_profile(temp_c=job.temp_c or 70, duration_s=job.duration_s)
    return build_program(_phases(job))


# Cooking in reverse at 97 °C (shown as 95), 1 234 rpm, -12 g, heater on, error 5, 4 000 s elapsed.
SYNTHETIC = (
    bytes([1, 2, 1, 120, 97, 0, 2, 0, 1, 0, 0, 5])
    + (1234).to_bytes(2, "little")
    + ((-12).to_bytes(2, "little", signed=True) + (4000).to_bytes(4, "little") + bytes(4))
)


def status(frame_hex: str) -> dict[str, Any]:
    s = parse_status(decode_frame(bytes.fromhex(frame_hex))[2])
    return {
        "hex": frame_hex,
        "status": s.status,
        "temp_c": s.temp_c,
        "weight_g": s.weight_g,
        "motor_rpm": s.motor_rpm,
        "motor_dir": s.motor_status,
        "error_code": s.error_code,
        "elapsed_s": s.duration_s,
        "heating": s.ih_gear > 0,
    }


def vectors() -> dict[str, Any]:
    frames = [
        {"method": m, "data": d, "index": i, "hex": encode_frame(m, bytes.fromhex(d), i).hex()}
        for m, d, i in [(0x20, "", 1), (0x82, "", 254), (0x87, "64", 17), (0x88, "0214", 3)]
    ]
    temps = [(100, 2), (0, 20), (85, 6), (85, 7), (30, 0), (150, None)]
    speeds = [(4, False, None), (4, True, 60), (6, False, 100), (7, False, 100), (0, True, 100)]
    proceeds: list[dict[str, Any]] = [
        {"duration_s": 300, "temp_c": 100, "speed_level": 2, "reverse": False},
        {"duration_s": 7680, "temp_c": None, "speed_level": 9, "reverse": True},
        {"duration_s": 1800, "temp_c": 70, "speed_level": 0, "reverse": False},
    ]
    return {
        "status": [
            status(REAL_STATUS),
            status(encode_frame(0x21, SYNTHETIC, 9, crc_little=True).hex()),
        ],
        "frames": frames,
        "profiles": [{"job": j, **attempt(lambda j=j: profile(j))} for j in JOBS],
        "run_temp": [
            {
                "temp_c": t,
                "speed_level": s,
                **attempt(lambda t=t, s=s: run_temp_payload(t, speed_level=s)),
            }
            for t, s in temps
        ],
        "run_speed": [
            {
                "speed_level": s,
                "reverse": r,
                "temp_c": t,
                **attempt(lambda s=s, r=r, t=t: run_speed_payload(s, reverse=r, temp_c=t)),
            }
            for s, r, t in speeds
        ],
        "run_duration": [
            {"duration_s": s, "hex": run_duration_payload(s).hex()} for s in (5, 59, 60, 7620, 7680)
        ],
        "proceed": [{**p, "hex": proceed_payload(**p).hex()} for p in proceeds],
    }


def render() -> str:
    return json.dumps(vectors(), indent=1) + "\n"


if __name__ == "__main__":
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(render())
    print("wrote", OUT)
