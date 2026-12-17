"""Mealie (https://mealie.io) keeps the household's recipes; the cooker reads them from there.

Steps carry the machine settings in Thermomix notation ("5 Min./100°C/Stufe 1"), so the text
import turns them into machine steps. Mealie's recipe id becomes the ORF id: a recipe keeps its id
across syncs, and one deleted in Mealie disappears here as well. Recipes written in OpenCook itself
are left alone.
"""

from __future__ import annotations

import logging
from dataclasses import dataclass, field
from datetime import UTC, datetime
from typing import Any
from uuid import UUID

import httpx

from opencook.converters import thermomix_text
from opencook.recipes.models import Recipe
from opencook.recipes.store import RecipeStore

log = logging.getLogger(__name__)

SYNC_EVERY_S = 300


def to_text(recipe: dict[str, Any]) -> str:
    """A Mealie recipe as the text the Thermomix text import reads."""
    lines = [str(recipe.get("name") or "Rezept")]
    servings = recipe.get("recipeServings")
    if servings:
        lines.append(f"{int(servings)} Portionen")
    ingredients = [
        str(i.get("display") or i.get("note") or i.get("originalText") or "").strip()
        for i in recipe.get("recipeIngredient") or []
    ]
    if any(ingredients):
        lines += ["Zutaten", *[i for i in ingredients if i]]
    steps = [
        " ".join(str(s.get("text") or "").split()) for s in recipe.get("recipeInstructions") or []
    ]
    lines += ["Zubereitung", *[f"{n}. {s}" for n, s in enumerate((s for s in steps if s), start=1)]]
    return "\n".join(lines)


def convert(recipe: dict[str, Any], origin: str) -> Recipe:
    result = thermomix_text.convert(to_text(recipe), origin)
    return result.recipe.model_copy(
        update={
            "id": UUID(recipe["id"]),
            "tags": _names(recipe, "tags"),
            "categories": _names(recipe, "recipeCategory"),
        }
    )


def _names(recipe: dict[str, Any], key: str) -> list[str]:
    return [str(t["name"]) for t in recipe.get(key) or [] if t.get("name")]


def _when(stamp: str | None) -> datetime | None:
    if not stamp:
        return None
    when = datetime.fromisoformat(stamp)
    return when if when.tzinfo else when.replace(tzinfo=UTC)


@dataclass
class SyncReport:
    added: list[str] = field(default_factory=list)
    removed: list[str] = field(default_factory=list)
    failed: list[str] = field(default_factory=list)


async def sync(store: RecipeStore, base: str, token: str, client: httpx.AsyncClient) -> SyncReport:
    """Brings the store in line with Mealie: new and changed recipes in, deleted ones out."""
    headers = {"Authorization": f"Bearer {token}"}
    response = await client.get(f"{base}/api/recipes", params={"perPage": -1}, headers=headers)
    response.raise_for_status()
    items: list[dict[str, Any]] = response.json()["items"]
    me = await client.get(f"{base}/api/users/self", headers=headers)
    group = me.json().get("groupSlug") if me.status_code == 200 else None
    known = {s.id: s for s in store.list()}
    report = SyncReport()
    seen: set[UUID] = set()
    for item in items:
        recipe_id = UUID(item["id"])
        seen.add(recipe_id)
        changed = _when(item.get("dateUpdated") or item.get("updatedAt"))
        same = recipe_id in known and known[recipe_id].categories == _names(item, "recipeCategory")
        if same and changed is not None and known[recipe_id].updated_at >= changed:
            continue
        try:
            detail = await client.get(f"{base}/api/recipes/{item['slug']}", headers=headers)
            detail.raise_for_status()
            store.put(convert(detail.json(), f"{base}/g/{group or 'home'}/r/{item['slug']}"))
            if item.get("image"):
                picture = await client.get(
                    f"{base}/api/media/recipes/{recipe_id}/images/min-original.webp",
                    headers=headers,
                )
                if picture.status_code == 200:
                    store.put_image(recipe_id, picture.content, "image/webp")
            report.added.append(str(item.get("name")))
        except (httpx.HTTPError, ValueError) as e:
            log.warning("Mealie recipe %s skipped: %s", item.get("slug"), e)
            report.failed.append(str(item.get("name")))
    for recipe_id in known:
        recipe = store.get(recipe_id)
        if recipe_id not in seen and recipe and (recipe.source.origin or "").startswith(base):
            store.delete(recipe_id)
            report.removed.append(recipe.title)
    return report


# ---------------------------------------------------------------- people in the kitchen
# Each Mealie user is a profile on the cooker. Mealie lets only the user themself read or change
# their favourites, so a profile needs that user's own token for them. "Cooked" also uses it: Mealie
# writes the token's owner into the timeline and ignores the userId sent along.


def _slug(recipe: Recipe) -> str:
    return (recipe.source.origin or "").rstrip("/").rsplit("/r/", 1)[-1]


async def profiles(
    base: str, token: str, tokens: dict[str, str], client: httpx.AsyncClient
) -> list[dict[str, Any]]:
    """The household's users, each with the ids of their favourite recipes (None: no token)."""
    users = await client.get(
        f"{base}/api/admin/users",
        params={"perPage": -1},
        headers={"Authorization": f"Bearer {token}"},
    )
    users.raise_for_status()
    me = await client.get(f"{base}/api/users/self", headers={"Authorization": f"Bearer {token}"})
    own = me.json().get("username") if me.status_code == 200 else None
    out = []
    for user in users.json()["items"]:
        name = user["username"]
        key = token if name == own else tokens.get(name)
        favourites: list[str] | None = None
        if key:
            found = await client.get(
                f"{base}/api/users/self/favorites", headers={"Authorization": f"Bearer {key}"}
            )
            if found.status_code == 200:
                favourites = [r["recipeId"] for r in found.json()["ratings"] if r.get("isFavorite")]
        out.append(
            {
                "id": user["id"],
                "name": user.get("fullName") or name,
                "user": name,
                "favorites": favourites,
                "key": key,  # stays in the core
            }
        )
    return out


async def set_favorite(
    base: str, key: str, user_id: str, recipe: Recipe, on: bool, client: httpx.AsyncClient
) -> None:
    url = f"{base}/api/users/{user_id}/favorites/{_slug(recipe)}"
    headers = {"Authorization": f"Bearer {key}"}
    response = await (
        client.post(url, headers=headers) if on else client.delete(url, headers=headers)
    )
    response.raise_for_status()


async def today(base: str, token: str, client: httpx.AsyncClient) -> list[dict[str, Any]]:
    """Today's meal plan: what is planned, with the recipe id when it is a recipe."""
    response = await client.get(
        f"{base}/api/households/mealplans/today", headers={"Authorization": f"Bearer {token}"}
    )
    response.raise_for_status()
    return [
        {
            "recipe_id": (e.get("recipe") or {}).get("id") or e.get("recipeId"),
            "title": (e.get("recipe") or {}).get("name") or e.get("title") or "",
            "meal": e.get("entryType") or "",
        }
        for e in response.json()
    ]


async def cooked(
    base: str,
    token: str,
    user_id: str | None,
    recipe: Recipe,
    when: datetime,
    client: httpx.AsyncClient,
) -> None:
    """Notes in Mealie that the recipe was cooked: a timeline entry and "last made"."""
    headers = {"Authorization": f"Bearer {token}"}
    event = await client.post(
        f"{base}/api/recipes/timeline/events",
        headers=headers,
        json={
            "recipeId": str(recipe.id),
            "userId": user_id,
            "subject": "Mit Bimbi gekocht",
            "eventType": "info",
            "timestamp": when.isoformat(),
        },
    )
    event.raise_for_status()
    made = await client.patch(
        f"{base}/api/recipes/{_slug(recipe)}/last-made",
        headers=headers,
        json={"timestamp": when.isoformat()},
    )
    made.raise_for_status()
