"""API and web UI. With a serial bridge configured the cooker can be controlled locally
(`opencook.api.control` holds the presence rule); over miIO alone it is only read. Start with:

uvicorn --factory opencook.api.app:create_app --host 0.0.0.0 --port 8080
"""

from __future__ import annotations

import asyncio
import contextlib
import logging
import os
from collections.abc import AsyncIterator, Callable, Coroutine
from contextlib import asynccontextmanager
from datetime import UTC, datetime, timedelta
from pathlib import Path
from zoneinfo import ZoneInfo

import httpx
from fastapi import FastAPI, Request
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

from opencook.api import control as control_api
from opencook.api import home as home_api
from opencook.api import profiles as profiles_api
from opencook.api.cooking import CookController, make_router
from opencook.db import make_engine
from opencook.drivers.base import CookerControl, CookerReader, CookerState
from opencook.ha.client import HomeAssistant
from opencook.ha.fridge import FridgeStore
from opencook.ha.washes import WashStore
from opencook.history import HistoryStore, SessionTracker, Stats
from opencook.recipes import mealie
from opencook.recipes.store import RecipeStore
from opencook.settings import DeviceSettings, SettingsStore, SettingsUpdate, SettingsView

STATIC_DIR = Path(__file__).parent / "static"
log = logging.getLogger(__name__)
# Cooking time of an open session is persisted at most this often (spares the SD card).
CHECKPOINT_INTERVAL = timedelta(seconds=60)

ReaderFactory = Callable[[DeviceSettings], CookerReader]


class UnconfiguredReader:
    """Used until a device address and token are set."""

    async def read_state(self) -> CookerState:
        return CookerState(reachable=False, updated_at=datetime.now(UTC))


def xiaomi_reader(settings: DeviceSettings) -> CookerReader:
    from opencook.drivers.xiaomi_c3os import XiaomiC3osReader

    return XiaomiC3osReader(settings.ip, settings.token)


def default_reader(settings: DeviceSettings) -> CookerReader:
    """The app on the cooker (state), else the serial bridge (state and control), else miIO."""
    if url := settings.app_url:
        from opencook.drivers.app import AppReader

        return AppReader(url)
    if address := settings.serial_address:
        from opencook.drivers.c3os_serial.cooker import SerialCooker

        return SerialCooker(*address)
    return xiaomi_reader(settings)


class StatePoller:
    def __init__(
        self,
        reader: CookerReader,
        store: HistoryStore,
        interval_s: float,
        offline_interval_s: float,
    ) -> None:
        self._reader = reader
        self._store = store
        self._tracker = SessionTracker(store.open_session())
        self._last_checkpoint = datetime.now(UTC)
        self._interval_s = interval_s
        self._offline_interval_s = offline_interval_s
        self._wake = asyncio.Event()
        self.latest = CookerState(reachable=False, updated_at=datetime.now(UTC))
        self.listeners: list[Callable[[CookerState], None]] = []
        self.history_view: Callable[[CookerState], CookerState] = lambda state: state

    @property
    def reader(self) -> CookerReader:
        return self._reader

    def set_reader(self, reader: CookerReader) -> None:
        self._reader = reader
        self._wake.set()

    def poke(self) -> None:
        """Poll right away, e.g. after a command changed the device."""
        self._wake.set()

    async def poll_once(self) -> CookerState:
        self.latest = await self._reader.read_state()
        for listener in self.listeners:
            listener(self.latest)
        self._record(self.history_view(self.latest))
        return self.latest

    def _record(self, state: CookerState) -> None:
        changed = self._tracker.update(state)
        current = self._tracker.current
        if current is not None and state.updated_at - self._last_checkpoint > CHECKPOINT_INTERVAL:
            changed.append(current)
        for session in {id(s): s for s in changed}.values():
            self._store.save(session)
            self._last_checkpoint = state.updated_at

    async def run(self) -> None:
        while True:
            try:
                state = await self.poll_once()
            except Exception:
                log.exception("polling the device failed")
                state = self.latest
            delay = self._interval_s if state.reachable else self._offline_interval_s
            # A new reader (changed settings) is polled right away instead of after the delay.
            with contextlib.suppress(TimeoutError):
                await asyncio.wait_for(self._wake.wait(), delay)
            self._wake.clear()


class SettingsResult(BaseModel):
    settings: SettingsView
    reachable: bool


def create_app(
    *,
    reader_factory: ReaderFactory = default_reader,
    store: HistoryStore | None = None,
    recipes: RecipeStore | None = None,
    settings_store: SettingsStore | None = None,
    ha_transport: httpx.AsyncBaseTransport | None = None,
    mealie_transport: httpx.AsyncBaseTransport | None = None,
    panel_hosts: set[str] | None = None,
) -> FastAPI:
    washes = fridges = None
    if store is None or recipes is None:
        db_path = os.environ.get("OC_DB_PATH")
        engine = make_engine(Path(db_path) if db_path else None)
        store = store or HistoryStore(engine)
        recipes = recipes or RecipeStore(engine)
        washes = WashStore(engine)
        fridges = FridgeStore(engine)
    settings_store = settings_store or SettingsStore.from_env()
    timezone = ZoneInfo(os.environ.get("OC_TIMEZONE", "Europe/Berlin"))

    def make_reader(settings: DeviceSettings) -> CookerReader:
        return reader_factory(settings) if settings.configured else UnconfiguredReader()

    poller = StatePoller(
        make_reader(settings_store.load()),
        store,
        interval_s=float(os.environ.get("OC_POLL_INTERVAL", "1")),
        offline_interval_s=float(os.environ.get("OC_OFFLINE_POLL_INTERVAL", "10")),
    )
    cook = CookController(recipes)
    poller.listeners.append(cook.on_state)
    poller.history_view = cook.history_name
    ha = HomeAssistant(
        ha_transport, lambda: datetime.now(timezone).date(), washes=washes, fridges=fridges
    )
    # Besides the cooker itself, hosts that count as its screen (e.g. 127.0.0.1 for development).
    env_panels = os.environ.get("OC_PANEL_HOSTS", "").split(",")
    extra_panels = (
        {h.strip() for h in env_panels if h.strip()} if panel_hosts is None else panel_hosts
    )

    def is_panel(request: Request) -> bool:
        host = request.client.host if request.client else ""
        return bool(host) and host in {settings_store.load().ip, *extra_panels}

    def control() -> CookerControl | None:
        return poller.reader if isinstance(poller.reader, CookerControl) else None

    async def follow_mealie() -> None:
        async with httpx.AsyncClient(timeout=30, transport=mealie_transport) as client:
            while True:
                settings = settings_store.load()
                if settings.mealie_url and settings.mealie_token:
                    try:
                        report = await mealie.sync(
                            recipes, settings.mealie_url, settings.mealie_token, client
                        )
                        if report.added or report.removed or report.failed:
                            log.info("Mealie: %s", report)
                    except (httpx.HTTPError, KeyError, ValueError) as e:
                        log.warning("Mealie not reachable: %s", e)
                await asyncio.sleep(mealie.SYNC_EVERY_S)

    @asynccontextmanager
    async def lifespan(_: FastAPI) -> AsyncIterator[None]:
        tasks = [asyncio.create_task(poller.run()), asyncio.create_task(follow_mealie())]
        try:
            yield
        finally:
            for task in tasks:
                task.cancel()
                with contextlib.suppress(asyncio.CancelledError):
                    await task
            await ha.close()

    app = FastAPI(title="OpenCook", lifespan=lifespan)
    app.mount("/static", StaticFiles(directory=STATIC_DIR), name="static")
    app.include_router(make_router(recipes, cook))
    app.include_router(control_api.make_router(control, is_panel, poller.poke))
    app.include_router(home_api.make_router(ha, settings_store.load, is_panel))
    app.include_router(profiles_api.make_router(recipes, settings_store.load, mealie_transport))

    @app.get("/api/state")
    async def get_state() -> CookerState:
        return poller.latest

    @app.get("/api/stats")
    async def get_stats() -> Stats:
        return store.stats(timezone)

    @app.get("/api/settings")
    async def get_settings() -> SettingsView:
        return SettingsView.of(settings_store.load())

    @app.put("/api/settings")
    async def put_settings(update: SettingsUpdate) -> SettingsResult:
        settings, connection_changed = settings_store.apply(update)
        if connection_changed:
            reader = make_reader(settings)
            poller.set_reader(reader)
            # Report right away whether the new address and token work.
            state = await reader.read_state()
            reachable = state.reachable
        else:
            reachable = poller.latest.reachable
        return SettingsResult(settings=SettingsView.of(settings), reachable=reachable)

    @app.get("/api/healthz")
    async def healthz() -> dict[str, str]:
        return {"status": "ok"}

    pages = {
        "/": "panel.html",
        "/live": "index.html",  # the plain status page with the debug values
        "/recipes": "recipes.html",
        "/recipes/edit": "recipe-edit.html",
        "/cook": "cook.html",
        "/stats": "stats.html",
        "/settings": "settings.html",
    }
    for path, filename in pages.items():
        app.add_api_route(path, _page(filename), include_in_schema=False, methods=["GET"])

    return app


def _page(filename: str) -> Callable[[], Coroutine[None, None, FileResponse]]:
    async def page() -> FileResponse:
        return FileResponse(STATIC_DIR / filename)

    return page
