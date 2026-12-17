"""Who cooks: the household's Mealie users, their favourites, and what they cooked."""

from __future__ import annotations

from collections.abc import Callable
from datetime import UTC, datetime
from typing import Any
from uuid import UUID

import httpx
from fastapi import APIRouter, HTTPException, Response
from pydantic import BaseModel

from opencook.recipes import mealie
from opencook.recipes.store import RecipeStore
from opencook.settings import DeviceSettings


class Profile(BaseModel):
    id: str
    name: str
    user: str
    # Recipe ids; None when the cooker has no token of this user to read them.
    favorites: list[str] | None


class Favorite(BaseModel):
    on: bool


class Planned(BaseModel):
    recipe_id: str | None  # None: a note in the plan, not a recipe
    title: str
    meal: str  # breakfast, lunch, dinner, side


def make_router(
    recipes: RecipeStore,
    settings: Callable[[], DeviceSettings],
    transport: httpx.AsyncBaseTransport | None = None,
) -> APIRouter:
    router = APIRouter(prefix="/api", tags=["profiles"])

    def mealie_on() -> DeviceSettings:
        s = settings()
        if not (s.mealie_url and s.mealie_token):
            raise HTTPException(409, "Mealie ist nicht eingerichtet")
        return s

    def recipe(recipe_id: UUID) -> Any:
        found = recipes.get(recipe_id)
        if found is None or not (found.source.origin or "").startswith(settings().mealie_url):
            raise HTTPException(404, "Rezept nicht aus Mealie")
        return found

    async def everyone(s: DeviceSettings, client: httpx.AsyncClient) -> list[dict[str, Any]]:
        try:
            return await mealie.profiles(s.mealie_url, s.mealie_token, s.mealie_tokens, client)
        except (httpx.HTTPError, KeyError, ValueError) as e:
            raise HTTPException(502, f"Mealie nicht erreichbar: {e}") from e

    def one(people: list[dict[str, Any]], user: str) -> dict[str, Any]:
        found = next((p for p in people if p["user"] == user), None)
        if found is None:
            raise HTTPException(404, "unbekannte Person")
        return found

    @router.get("/profiles")
    async def list_profiles() -> list[Profile]:
        s = mealie_on()
        async with httpx.AsyncClient(timeout=15, transport=transport) as client:
            return [Profile(**p) for p in await everyone(s, client)]

    @router.put("/profiles/{user}/favorites/{recipe_id}", status_code=204)
    async def favorite(user: str, recipe_id: UUID, body: Favorite) -> Response:
        s = mealie_on()
        found = recipe(recipe_id)
        async with httpx.AsyncClient(timeout=15, transport=transport) as client:
            person = one(await everyone(s, client), user)
            key = person["key"]
            if not key:
                raise HTTPException(403, "Für diese Person fehlt das Mealie-Token")
            try:
                await mealie.set_favorite(s.mealie_url, key, person["id"], found, body.on, client)
            except httpx.HTTPError as e:
                raise HTTPException(502, f"Mealie: {e}") from e
        return Response(status_code=204)

    @router.post("/profiles/{user}/cooked/{recipe_id}", status_code=204)
    async def cooked(user: str, recipe_id: UUID) -> Response:
        s = mealie_on()
        found = recipe(recipe_id)
        async with httpx.AsyncClient(timeout=15, transport=transport) as client:
            person = one(await everyone(s, client), user)
            try:
                # Mealie writes the token's owner into the timeline, whatever userId says.
                key = person["key"] or s.mealie_token
                await mealie.cooked(
                    s.mealie_url, key, person["id"], found, datetime.now(UTC), client
                )
            except httpx.HTTPError as e:
                raise HTTPException(502, f"Mealie: {e}") from e
        return Response(status_code=204)

    @router.get("/today")
    async def today() -> list[Planned]:
        """What the household's meal plan in Mealie says for today."""
        s = mealie_on()
        async with httpx.AsyncClient(timeout=15, transport=transport) as client:
            try:
                return [
                    Planned(**e) for e in await mealie.today(s.mealie_url, s.mealie_token, client)
                ]
            except (httpx.HTTPError, KeyError, ValueError) as e:
                raise HTTPException(502, f"Mealie nicht erreichbar: {e}") from e

    return router
