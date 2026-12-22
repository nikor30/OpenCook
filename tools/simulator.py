#!/usr/bin/env python3
"""Run the c3os simulator on its own, for the Android app and its tests.

    python tools/simulator.py [--weight 253]

Prints `port <n>` and then one line `<method hex> <data hex>` per command it receives (status
polls excluded). Reads `weight <g>` and `restart` (the MCU reboots) lines from stdin.
Runs until killed.
"""

from __future__ import annotations

import argparse
import math
import sys
import threading
import time

from opencook.drivers.c3os_serial.simulator import C3osSimulator


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--weight", type=int, default=253)
    parser.add_argument("--pour", action="store_true", help="the weight rises and falls by itself")
    parser.add_argument(
        "--fast",
        type=float,
        default=1.0,
        help="runs pass this many times faster",
    )
    args = parser.parse_args()
    with C3osSimulator(live=True) as sim:
        if args.fast != 1.0:
            tick = sim._tick
            sim._tick = lambda dt: tick(dt * args.fast)  # type: ignore[method-assign]
        sim.set_weight(args.weight)
        print(f"port {sim.port}", flush=True)

        def commands_from_stdin() -> None:
            for line in sys.stdin:
                if line.startswith("weight "):
                    sim.set_weight(int(line.split()[1]))
                elif line.strip() == "restart":
                    sim.restart()

        threading.Thread(target=commands_from_stdin, daemon=True).start()
        seen = 0
        while True:
            for method, data in sim.commands[seen:]:
                print(f"{method:02x} {data.hex()}", flush=True)
            seen = len(sim.commands)
            if args.pour:  # someone fills the pot, to watch the scale move
                sim.set_weight(int(args.weight * (1 + math.sin(time.monotonic() / 2))))
            time.sleep(0.05)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        sys.exit(0)
