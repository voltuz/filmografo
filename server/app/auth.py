"""Access to the API: the Shield sends the app token; the control panel, once logged in, its session cookie."""
from __future__ import annotations

import hmac

from fastapi import Depends, HTTPException, Query, Request

from . import store
from .store import SESSION_COOKIE
from .i18n import t as tr


def auth(request: Request, t: str | None = Query(default=None)) -> None:
    token = store.app_token()
    if not token:
        return
    header = request.headers.get("authorization", "")
    given = header[7:] if header.lower().startswith("bearer ") else (t or "")
    if given and hmac.compare_digest(given.encode(), token.encode()):
        return
    if store.valid_session(request.cookies.get(SESSION_COOKIE)):
        return
    raise HTTPException(401, tr("token non valido"))


api = Depends(auth)
