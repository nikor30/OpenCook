"""Home Assistant on the standby screen. Only entities chosen in the settings are reachable."""

from __future__ import annotations

from collections.abc import Callable
from typing import Literal

import httpx
from fastapi import APIRouter, HTTPException, Request, Response
from pydantic import BaseModel, Field

from opencook.ha.client import (
    DISHWASHER_OPTIONS,
    PRESS,
    EntityOption,
    HomeAssistant,
    HomeView,
    dishwasher_entities,
)
from opencook.ha.fridge import CLEAN_MONTHS, SWITCHES, Fridge, fridge_entities
from opencook.settings import ENTITY_PATTERN, DeviceSettings


class Press(BaseModel):
    entity_id: str


class Wash(BaseModel):
    action: Literal["start", "abort", "power", "program", "option", "delay", "tabs"]
    # The program, which option to switch, seconds until the start, or the tabs in a new pack.
    value: str = Field(default="", max_length=200)


class Chill(BaseModel):
    action: Literal["fridge", "freezer", "switch", "air", "diagnose", "cleaned", "months"]
    # Degrees, which switch, the filter's mode, or the months between two cleanings.
    value: str = Field(default="", max_length=40)


class Notify(BaseModel):
    user: str = Field(default="", max_length=60)  # empty: the first phone set up
    title: str = Field(default="Bimbi", max_length=60)
    message: str = Field(min_length=1, max_length=300)


class Shopping(BaseModel):
    items: list[str] = Field(min_length=1, max_length=50)


class Media(BaseModel):
    entity_id: str
    action: Literal["play_pause", "next", "previous", "volume"]
    volume: float | None = Field(None, ge=0, le=1)


def make_router(
    ha: HomeAssistant,
    settings: Callable[[], DeviceSettings],
    is_panel: Callable[[Request], bool],
) -> APIRouter:
    router = APIRouter(prefix="/api/home")

    @router.get("")
    async def get_home() -> HomeView:
        return await ha.view(settings())

    @router.post("/press", status_code=204)
    async def press(body: Press) -> Response:
        current = settings()
        if not ENTITY_PATTERN.fullmatch(body.entity_id) or body.entity_id not in (
            current.ha_entities
        ):
            raise HTTPException(404, "Diese Entität ist nicht für die Anzeige ausgewählt.")
        if body.entity_id.split(".", 1)[0] not in PRESS:
            raise HTTPException(409, "Diese Entität wird nur angezeigt.")
        try:
            await ha.press(current, body.entity_id)
        except httpx.HTTPError as err:
            raise HTTPException(502, "Home Assistant hat nicht geantwortet.") from err
        return Response(status_code=204)

    @router.post("/dishwasher", status_code=204)
    async def wash(body: Wash) -> Response:
        current = settings()
        parts = dishwasher_entities(current.ha_dishwasher)
        if not parts:
            raise HTTPException(409, "Es ist kein Geschirrspüler eingerichtet.")
        if body.action == "option" and body.value not in DISHWASHER_OPTIONS:
            raise HTTPException(422, "Diese Option gibt es nicht.")
        amount = int(body.value) if body.value.isdecimal() else -1
        if body.action in ("delay", "tabs") and not (
            0 <= amount <= 86400 if body.action == "delay" else 1 <= amount <= 500
        ):
            raise HTTPException(422, "Diese Zahl passt nicht.")
        try:
            if body.action == "program":
                await ha.select(current, parts["selected"], body.value)
            elif body.action == "delay":
                await ha.number(current, parts["delay"], amount)
            elif body.action == "tabs":
                await ha.refill(current, amount)
            else:  # a button to press or a switch to flip
                await ha.press(
                    current, parts[body.value if body.action == "option" else body.action]
                )
        except (httpx.HTTPError, LookupError, ValueError) as err:
            raise HTTPException(502, "Der Geschirrspüler hat das nicht angenommen.") from err
        return Response(status_code=204)

    @router.post("/fridge", status_code=204)
    async def chill(body: Chill) -> Response:
        current = settings()
        parts = fridge_entities(current.ha_fridge)
        if not parts:
            raise HTTPException(409, "Es ist kein Kühlschrank eingerichtet.")
        amount = int(body.value) if body.value.lstrip("-").isdecimal() else None
        low, high = {
            "fridge": Fridge().fridge_range,
            "freezer": Fridge().freezer_range,
            "months": (min(CLEAN_MONTHS), max(CLEAN_MONTHS)),
        }.get(body.action, (0, 0))
        if low != high and (amount is None or not low <= amount <= high):
            raise HTTPException(422, "Diese Zahl passt nicht.")
        if body.action == "switch" and body.value not in SWITCHES:
            raise HTTPException(422, "Diesen Schalter gibt es nicht.")
        try:
            if body.action in ("fridge", "freezer") and amount is not None:
                await ha.number(current, parts[body.action], amount)
            elif body.action in ("cleaned", "months"):
                ha.clean_coils(amount if body.action == "months" else None)
            elif body.action == "air":
                await ha.select(current, parts["air"], body.value)
            else:  # a button to press or a switch to flip
                await ha.press(
                    current, parts[body.value if body.action == "switch" else "diagnose"]
                )
        except (httpx.HTTPError, LookupError) as err:
            raise HTTPException(502, "Der Kühlschrank hat das nicht angenommen.") from err
        return Response(status_code=204)

    @router.post("/media", status_code=204)
    async def media(body: Media) -> Response:
        current = settings()
        chosen = body.entity_id in current.ha_entities
        if not chosen or not body.entity_id.startswith("media_player."):
            raise HTTPException(404, "Dieser Lautsprecher ist nicht für die Anzeige ausgewählt.")
        if body.action == "volume" and body.volume is None:
            raise HTTPException(422, "Die Lautstärke fehlt.")
        try:
            await ha.media(current, body.entity_id, body.action, body.volume)
        except httpx.HTTPError as err:
            raise HTTPException(502, "Home Assistant hat nicht geantwortet.") from err
        return Response(status_code=204)

    @router.post("/shopping", status_code=204)
    async def shopping(body: Shopping) -> Response:
        current = settings()
        if not current.ha_shopping:
            raise HTTPException(409, "Es ist keine Einkaufsliste ausgewählt.")
        items = [i.strip() for i in body.items if i.strip()]
        if not items or any(len(i) > 200 for i in items):
            raise HTTPException(422, "Jeder Eintrag hat 1 bis 200 Zeichen.")
        try:
            await ha.add_items(current, items)
        except httpx.HTTPError as err:
            raise HTTPException(502, "Home Assistant hat nicht geantwortet.") from err
        return Response(status_code=204)

    @router.post("/notify", status_code=204)
    async def notify(body: Notify) -> Response:
        """Tells the cook on their phone; the screen sends this when nobody is in the kitchen."""
        current = settings()
        service = current.ha_notify.get(body.user) or next(iter(current.ha_notify.values()), None)
        if not service or not service.startswith("notify."):
            raise HTTPException(409, "Für Nachrichten ist kein Handy eingerichtet.")
        try:
            await ha.notify(service, body.title, body.message, current)
        except httpx.HTTPError as err:
            raise HTTPException(502, "Home Assistant hat nicht geantwortet.") from err
        return Response(status_code=204)

    @router.get("/door/image")
    async def door_image(request: Request) -> Response:
        """The picture of the chosen camera, for the cooker's own screen only.

        Who stands at the door is nobody else's business on the network, and the page never
        gets a Home Assistant address.
        """
        if not is_panel(request):
            raise HTTPException(403, "Das Bild der Tür gibt es nur am Bildschirm des Geräts.")
        current = settings()
        camera = next((e for e in current.ha_entities if e.startswith("camera.")), None)
        if camera is None:
            raise HTTPException(404, "Es ist keine Kamera ausgewählt.")
        try:
            content, kind = await ha.image(current, camera)
        except httpx.HTTPError as err:
            raise HTTPException(502, "Home Assistant hat kein Bild geliefert.") from err
        return Response(content, media_type=kind, headers={"Cache-Control": "no-store"})

    @router.get("/entities")
    async def list_entities() -> list[EntityOption]:
        current = settings()
        if not (current.ha_url and current.ha_token):
            raise HTTPException(409, "Home Assistant ist noch nicht eingerichtet.")
        try:
            return await ha.entities(current)
        except (httpx.HTTPError, ValueError, KeyError) as err:
            raise HTTPException(502, "Home Assistant hat nicht geantwortet.") from err

    return router
