"""Constants for the OpenCook integration."""

from datetime import timedelta

DOMAIN = "opencook"
DEFAULT_PORT = 8080
UPDATE_INTERVAL = timedelta(seconds=2)
STATE_PATH = "/api/state"
CONTROL_PATH = "/api/control"
RADIO_PATH = "/api/radio"  # only on the cooker's own app
HIFI_PATH = "/api/sony"  # the hi-fi the cooker controls; only on the cooker's own app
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
