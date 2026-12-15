"""Constants for the OpenCook integration."""

from datetime import timedelta

DOMAIN = "opencook"
DEFAULT_PORT = 8080
UPDATE_INTERVAL = timedelta(seconds=2)
STATE_PATH = "/api/state"
CONTROL_PATH = "/api/control"
SOURCE = "Home Assistant"  # shown on the cooker's screen when a request waits for confirmation

STATUS_OPTIONS = [
    "standby",
    "cooking",
    "paused",
    "sleep",
    "error",
    "locking",
    "turbo",
    "complete",
]
RUNNING_STATUSES = {"cooking", "paused"}
