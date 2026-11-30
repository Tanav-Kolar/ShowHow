"""Showhow: one FastAPI app that serves the API and the static web app (spec 2.2).

Stateless by contract: no database, no files written, and no logging of transcripts, audio or lessons.
"""
import mimetypes
from pathlib import Path

from fastapi import FastAPI
from fastapi.staticfiles import StaticFiles

from .routes import router

WEB_DIR = Path(__file__).resolve().parent.parent / "web"   # absolute, so it never depends on the cwd

# Chrome needs the manifest type to treat the app as installable; make sure .js is served as JavaScript.
mimetypes.add_type("application/manifest+json", ".webmanifest")
mimetypes.add_type("text/javascript", ".js")

NO_CACHE = {"", ".", "index.html", "sw.js"}   # the browser must re-check these so updates are picked up


class WebFiles(StaticFiles):
    async def get_response(self, path, scope):
        response = await super().get_response(path, scope)
        if path in NO_CACHE:
            response.headers["Cache-Control"] = "no-cache"
        return response


app = FastAPI(title="Showhow", docs_url=None, redoc_url=None, openapi_url=None)
app.include_router(router)                                          # API routes first ...
app.mount("/", WebFiles(directory=WEB_DIR, html=True), name="web")  # ... static files last
