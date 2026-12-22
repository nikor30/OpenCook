"""Recipes come from Mealie: settings in the step text, Mealie's id kept, deletions followed."""

from __future__ import annotations

import asyncio
import copy
import json
from typing import Any
from uuid import UUID

import httpx
from fastapi.testclient import TestClient

from opencook.api.app import UnconfiguredReader, create_app
from opencook.history.store import HistoryStore
from opencook.recipes import mealie
from opencook.recipes.models import MachineStep, Recipe, Source, UserStep
from opencook.recipes.store import RecipeStore
from opencook.settings import DeviceSettings, SettingsStore

BASE = "http://mealie:9000"
SOUP: dict[str, Any] = {
    "id": "6f1c2a52-8a0e-4d2c-9a55-0c6f4a0d7e11",
    "slug": "suppe",
    "name": "Suppe",
    "groupSlug": "familie",
    "image": "abc",
    "dateUpdated": "2026-12-16T20:00:00",
    "recipeServings": 4.0,
    "recipeIngredient": [{"display": "500 g Kartoffeln"}, {"note": "1 Zwiebel"}],
    "recipeInstructions": [
        {"text": "Zwiebel in den Topf geben, 5 Sek./Stufe 5 zerkleinern."},
        {"text": "Kartoffeln zugeben und\n20 Min./100°C/Linkslauf/Stufe 1 garen."},
        {"text": "Abschmecken."},
    ],
    "tags": [{"name": "mittag"}],
    "recipeCategory": [{"name": "Suppen"}],
}


def serve(recipes: list[dict[str, Any]], seen: list[str]) -> httpx.MockTransport:
    def answer(request: httpx.Request) -> httpx.Response:
        seen.append(request.url.path)
        assert request.headers["authorization"] == "Bearer secret"
        if request.url.path == "/api/recipes":
            return httpx.Response(200, json={"items": recipes})
        if request.url.path == "/api/users/self":
            return httpx.Response(200, json={"groupSlug": "familie"})
        if request.url.path.startswith("/api/media/"):
            return httpx.Response(200, content=b"RIFF....WEBP")
        slug = request.url.path.rsplit("/", 1)[1]
        return httpx.Response(200, json=next(r for r in recipes if r["slug"] == slug))

    return httpx.MockTransport(answer)


def run(store: RecipeStore, recipes: list[dict[str, Any]]) -> tuple[mealie.SyncReport, list[str]]:
    seen: list[str] = []

    async def go() -> mealie.SyncReport:
        async with httpx.AsyncClient(transport=serve(recipes, seen)) as client:
            return await mealie.sync(store, BASE, "secret", client)

    return asyncio.run(go()), seen


def test_steps_become_machine_steps_and_the_id_stays() -> None:
    store = RecipeStore.in_memory()
    report, _ = run(store, [SOUP])
    assert report.added == ["Suppe"]
    recipe = store.get(UUID(SOUP["id"]))
    assert recipe is not None
    assert recipe.servings == 4
    assert recipe.tags == ["mittag"]
    assert [i.name for i in recipe.ingredients] == ["Kartoffeln", "Zwiebel"]
    machine = [s for s in recipe.steps if isinstance(s, MachineStep)]
    assert [m.machine.duration_s for m in machine] == [5, 1200]
    assert machine[1].machine.temp_c == 100
    assert machine[1].machine.speed is not None
    assert machine[1].machine.speed.direction == "reverse"
    assert isinstance(recipe.steps[-1], UserStep)
    assert store.image(recipe.id) == (b"RIFF....WEBP", "image/webp")
    assert recipe.source.origin == f"{BASE}/g/familie/r/suppe"


def test_unchanged_recipes_are_not_fetched_again_and_deleted_ones_go() -> None:
    store = RecipeStore.in_memory()
    own = Recipe(title="Eigenes", steps=[UserStep(id="s1", text="x")], source=Source(origin="hand"))
    store.put(own)
    run(store, [SOUP])
    _, seen = run(store, [SOUP])
    assert seen == ["/api/recipes", "/api/users/self"]  # nothing changed in Mealie
    newer = copy.deepcopy(SOUP) | {"dateUpdated": "2999-01-01T00:00:00"}
    _, seen = run(store, [newer])
    assert "/api/recipes/suppe" in seen
    report, _ = run(store, [])
    assert report.removed == ["Suppe"]
    assert [s.title for s in store.list()] == ["Eigenes"]  # written here, so it stays


def test_a_recipe_without_steps_is_skipped() -> None:
    store = RecipeStore.in_memory()
    empty: dict[str, Any] = copy.deepcopy(SOUP) | {"recipeInstructions": []}
    report, _ = run(store, [empty])
    assert report.failed == ["Suppe"]
    assert store.list() == []


# ---------------------------------------------------------------- profiles, favourites, cooked

USERS = [
    {"id": "u-niko", "username": "niko", "fullName": "Niko"},
    {"id": "u-silvie", "username": "silvie", "fullName": "Silvie"},
    {"id": "u-niki", "username": "niki", "fullName": "Niki"},
]


def household(calls: list[tuple[str, str, Any]]) -> httpx.MockTransport:
    def answer(request: httpx.Request) -> httpx.Response:
        token = request.headers["authorization"].removeprefix("Bearer ")
        body = request.content and json.loads(request.content)
        calls.append((request.method, request.url.path, body or token))
        if request.url.path == "/api/recipes/timeline/events":
            assert token == "silvie-key"  # noqa: S105 – Mealie takes the author from the token
        if request.url.path == "/api/households/mealplans/today":
            return httpx.Response(
                200,
                json=[
                    {"entryType": "dinner", "recipe": {"id": SOUP["id"], "name": "Suppe"}},
                    {"entryType": "lunch", "title": "Reste", "recipe": None},
                ],
            )
        if request.url.path == "/api/admin/users":
            return httpx.Response(200, json={"items": USERS})
        if request.url.path == "/api/users/self":
            return httpx.Response(200, json={"username": "niko"})
        if request.url.path == "/api/users/self/favorites":
            mine = {"secret": SOUP["id"], "silvie-key": "x"}[token]
            return httpx.Response(200, json={"ratings": [{"recipeId": mine, "isFavorite": True}]})
        return httpx.Response(200 if request.method != "POST" else 201, json={})

    return httpx.MockTransport(answer)


def kitchen(calls: list[tuple[str, str, Any]]) -> TestClient:
    store = RecipeStore.in_memory()
    store.put(mealie.convert(SOUP, f"{BASE}/g/familie/r/suppe"))
    settings = DeviceSettings(
        mealie_url=BASE,
        mealie_token="secret",  # noqa: S106
        mealie_tokens={"silvie": "silvie-key"},
    )
    app = create_app(
        reader_factory=lambda _: UnconfiguredReader(),
        store=HistoryStore.in_memory(),
        recipes=store,
        settings_store=SettingsStore(None, settings),
        mealie_transport=household(calls),
    )
    return TestClient(app)


def test_profiles_show_favourites_only_where_a_token_is_known() -> None:
    calls: list[tuple[str, str, Any]] = []
    people = kitchen(calls).get("/api/profiles").json()
    assert [(p["user"], p["favorites"]) for p in people] == [
        ("niko", [SOUP["id"]]),
        ("silvie", ["x"]),
        ("niki", None),  # no token: Mealie would refuse
    ]
    assert all("key" not in p for p in people)


def test_a_favourite_is_set_with_the_users_own_token() -> None:
    calls: list[tuple[str, str, Any]] = []
    client = kitchen(calls)
    assert (
        client.put(f"/api/profiles/silvie/favorites/{SOUP['id']}", json={"on": True}).status_code
        == 204
    )
    assert ("POST", "/api/users/u-silvie/favorites/suppe", "silvie-key") in calls
    assert (
        client.put(f"/api/profiles/niki/favorites/{SOUP['id']}", json={"on": True}).status_code
        == 403
    )


def test_cooked_goes_to_the_timeline_in_the_users_name() -> None:
    calls: list[tuple[str, str, Any]] = []
    assert kitchen(calls).post(f"/api/profiles/silvie/cooked/{SOUP['id']}").status_code == 204
    event = next(c[2] for c in calls if c[1] == "/api/recipes/timeline/events")
    assert event["userId"] == "u-silvie"
    assert event["recipeId"] == SOUP["id"]
    assert any(c[:2] == ("PATCH", "/api/recipes/suppe/last-made") for c in calls)


def test_today_comes_from_the_meal_plan() -> None:
    plan = kitchen([]).get("/api/today").json()
    assert plan == [
        {"recipe_id": SOUP["id"], "title": "Suppe", "meal": "dinner"},
        {"recipe_id": None, "title": "Reste", "meal": "lunch"},
    ]


def test_categories_come_along_and_a_new_category_fetches_again() -> None:
    store = RecipeStore.in_memory()
    run(store, [SOUP])
    assert [s.categories for s in store.list()] == [["Suppen"]]
    moved = copy.deepcopy(SOUP) | {"recipeCategory": [{"name": "Hauptgerichte"}]}
    _, seen = run(store, [moved])  # same dateUpdated: Mealie does not bump it for categories
    assert "/api/recipes/suppe" in seen
    assert [s.categories for s in store.list()] == [["Hauptgerichte"]]
