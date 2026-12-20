"""The cooker's internet radio, and the hi-fi it controls over Bluetooth.

Unlike heat and blade, both obey at once; nothing waits for a confirmation at the cooker.
"""

from __future__ import annotations

from typing import Any

from homeassistant.components.media_player import (
    MediaPlayerDeviceClass,
    MediaPlayerEntity,
    MediaPlayerEntityFeature,
    MediaPlayerState,
    MediaType,
)
from homeassistant.core import HomeAssistant
from homeassistant.helpers.entity_platform import AddConfigEntryEntitiesCallback

from .const import HIFI_PATH, RADIO_PATH
from .coordinator import OpenCookConfigEntry, OpenCookCoordinator
from .entity import OpenCookEntity

Feature = MediaPlayerEntityFeature


async def async_setup_entry(
    hass: HomeAssistant,
    entry: OpenCookConfigEntry,
    async_add_entities: AddConfigEntryEntitiesCallback,
) -> None:
    # Only the cooker's own app has a radio; an OpenCook core in between does not.
    if entry.runtime_data.data.get("radio"):
        async_add_entities([OpenCookRadio(entry.runtime_data)])
    if entry.runtime_data.data.get("hifi"):
        async_add_entities([OpenCookHifi(entry.runtime_data)])


class OpenCookRadio(OpenCookEntity, MediaPlayerEntity):
    _attr_device_class = MediaPlayerDeviceClass.SPEAKER
    _attr_media_content_type = MediaType.MUSIC
    _attr_volume_step = 1 / 15  # the cooker's own steps
    _attr_supported_features = (
        Feature.TURN_ON
        | Feature.TURN_OFF
        | Feature.PLAY
        | Feature.STOP
        | Feature.VOLUME_SET
        | Feature.VOLUME_STEP
        | Feature.SELECT_SOURCE
        | Feature.SELECT_SOUND_MODE  # where it sounds: the cooker's own speaker or the paired one
        | Feature.NEXT_TRACK
        | Feature.PREVIOUS_TRACK
    )

    def __init__(self, coordinator: OpenCookCoordinator) -> None:
        super().__init__(coordinator, "radio")

    @property
    def _radio(self) -> dict[str, Any]:
        radio: dict[str, Any] = self.coordinator.data.get("radio") or {}
        return radio

    @property
    def available(self) -> bool:
        return super().available and bool(self._radio)

    @property
    def state(self) -> MediaPlayerState:
        if not self._radio.get("playing"):
            return MediaPlayerState.OFF
        return (
            MediaPlayerState.PLAYING if self._radio.get("sounding") else MediaPlayerState.BUFFERING
        )

    @property
    def volume_level(self) -> float | None:
        return self._radio.get("volume")

    @property
    def source(self) -> str | None:
        return self._radio.get("station")

    @property
    def source_list(self) -> list[str]:
        return list(self._radio.get("stations") or [])

    @property
    def media_title(self) -> str | None:
        return self._radio.get("title")

    @property
    def media_channel(self) -> str | None:
        return self._radio.get("station")

    async def _tune(self, **change: Any) -> None:
        await self.coordinator.call("", change, "PUT", RADIO_PATH)

    async def async_turn_on(self) -> None:
        await self._tune(playing=True)

    async def async_turn_off(self) -> None:
        await self._tune(playing=False)

    async def async_media_play(self) -> None:
        await self._tune(playing=True)

    async def async_media_stop(self) -> None:
        await self._tune(playing=False)

    async def async_media_next_track(self) -> None:
        await self._tune(skip=1)

    async def async_media_previous_track(self) -> None:
        await self._tune(skip=-1)

    async def async_set_volume_level(self, volume: float) -> None:
        await self._tune(volume=volume)

    async def async_select_source(self, source: str) -> None:
        await self._tune(station=source)

    @property
    def _outputs(self) -> dict[str, str]:
        """What the outputs are called here, by the names the cooker's API knows them by."""
        speaker = self._radio.get("speaker")
        return {"local": LOCAL_OUTPUT} | ({"bluetooth": speaker} if speaker else {})

    @property
    def sound_mode_list(self) -> list[str]:
        return list(self._outputs.values())

    @property
    def sound_mode(self) -> str | None:
        return self._outputs.get(self._radio.get("output", ""))

    async def async_select_sound_mode(self, sound_mode: str) -> None:
        await self._tune(output=next(k for k, v in self._outputs.items() if v == sound_mode))


LOCAL_OUTPUT = "Gerät"

INPUTS = {
    "bluetooth": "Radio",  # what the cooker plays
    "dab": "DAB",
    "fm": "FM",
    "cd": "CD",
    "usb": "USB",
    "aux": "AUX",
}
AUTO_SOUND = "ClearAudio+"  # the hi-fi picks the sound itself; its equalizer rests


class OpenCookHifi(OpenCookEntity, MediaPlayerEntity):
    """The hi-fi next to the cooker. Asleep it has hung up: then only "on" reaches it."""

    _attr_device_class = MediaPlayerDeviceClass.RECEIVER
    _attr_media_content_type = MediaType.MUSIC
    _attr_supported_features = (
        Feature.TURN_ON
        | Feature.TURN_OFF
        | Feature.VOLUME_SET
        | Feature.VOLUME_STEP
        | Feature.SELECT_SOURCE
        | Feature.SELECT_SOUND_MODE
        | Feature.NEXT_TRACK
        | Feature.PREVIOUS_TRACK
        | Feature.PLAY
        | Feature.PAUSE
        | Feature.STOP
    )

    def __init__(self, coordinator: OpenCookCoordinator) -> None:
        super().__init__(coordinator, "hifi")

    @property
    def _hifi(self) -> dict[str, Any]:
        hifi: dict[str, Any] = self.coordinator.data.get("hifi") or {}
        return hifi

    @property
    def available(self) -> bool:
        return super().available and bool(self._hifi)

    @property
    def state(self) -> MediaPlayerState:
        hifi = self._hifi
        if not hifi.get("linked") or hifi.get("source") == "off":
            return MediaPlayerState.OFF
        if hifi.get("source") in ("dab", "fm") or hifi.get("playing"):
            return MediaPlayerState.PLAYING
        if hifi.get("playing") is False:
            return MediaPlayerState.PAUSED
        return MediaPlayerState.ON

    @property
    def volume_level(self) -> float | None:
        volume = self._hifi.get("volume")
        return None if volume is None else volume / self._top

    @property
    def _top(self) -> int:
        return int(self._hifi.get("volume_max") or 31)

    @property
    def volume_step(self) -> float:
        return 1 / self._top  # the hi-fi's own steps

    def _stations(self) -> dict[str, int]:
        """The stored stations of the tuner that plays, as "DAB · name" → place."""
        tuner = INPUTS.get(self._hifi.get("source") or "", "")
        places = enumerate(self._hifi.get("presets") or [], start=1)
        return {f"{tuner} · {name}": place for place, name in places if name}

    @property
    def source_list(self) -> list[str]:
        inputs = [INPUTS[name] for name in self._hifi.get("sources") or [] if name in INPUTS]
        return inputs + list(self._stations())

    @property
    def source(self) -> str | None:
        place = self._hifi.get("preset")
        for label, at in self._stations().items():
            if at == place:
                return label
        return INPUTS.get(self._hifi.get("source") or "")

    @property
    def sound_mode_list(self) -> list[str]:
        return [AUTO_SOUND, *(self._hifi.get("eqs") or [])]

    @property
    def sound_mode(self) -> str | None:
        return AUTO_SOUND if self._hifi.get("clear_audio") else self._hifi.get("eq")

    @property
    def media_title(self) -> str | None:
        return self._hifi.get("text") or self._hifi.get("title")

    @property
    def media_channel(self) -> str | None:
        return self._hifi.get("title")

    @property
    def extra_state_attributes(self) -> dict[str, Any]:
        keys = ("wide", "sleep", "curve", "presets", "arranging")
        return {key: self._hifi[key] for key in keys if key in self._hifi}

    async def _tell(self, **change: Any) -> None:
        await self.coordinator.call("", change, "PUT", HIFI_PATH)

    async def async_turn_on(self) -> None:
        await self._tell(on=True)

    async def async_turn_off(self) -> None:
        await self._tell(on=False)

    async def async_set_volume_level(self, volume: float) -> None:
        await self._tell(volume=round(volume * self._top))

    async def async_select_source(self, source: str) -> None:
        if (place := self._stations().get(source)) is not None:
            await self._tell(preset=place)
        else:
            await self._tell(source=next(k for k, label in INPUTS.items() if label == source))

    async def async_select_sound_mode(self, sound_mode: str) -> None:
        if sound_mode == AUTO_SOUND:
            await self._tell(clear_audio=True)
        else:
            await self._tell(clear_audio=False, eq=self.sound_mode_list.index(sound_mode) - 1)

    async def async_media_next_track(self) -> None:
        await self._tell(key="next")

    async def async_media_previous_track(self) -> None:
        await self._tell(key="previous")

    async def async_media_play(self) -> None:
        await self._tell(key="play")

    async def async_media_pause(self) -> None:
        await self._tell(key="pause")

    async def async_media_stop(self) -> None:
        await self._tell(key="stop")
