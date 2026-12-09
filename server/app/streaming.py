"""Serve a file's original bytes with HTTP Range support, and stop the moment the client goes away.

Starlette's FileResponse keeps reading the rest of the file after the client disconnects. Video players
drop the connection on every seek and on stop, so with 50-100 GB remuxes that left reader tasks
streaming tens of GB into dead sockets, pinning the NAS CPU and disks. This response watches for
`http.disconnect` and cancels the transfer immediately.
"""
from __future__ import annotations

import re
from pathlib import Path
from typing import Callable
from urllib.parse import quote

import anyio
from starlette.requests import Request
from starlette.responses import Response
from starlette.types import Receive, Scope, Send

CHUNK = 1024 * 1024
_RANGE = re.compile(r"^bytes=(\d*)-(\d*)$")


class RangeNotSatisfiable(Exception):
    pass


def parse_range(header: str | None, size: int) -> tuple[int, int] | None:
    """(start, end) inclusive for a single 'bytes=' range, None for no/unsupported range header."""
    if not header:
        return None
    m = _RANGE.match(header.strip().replace(" ", ""))
    if not m:
        return None  # multi-range or junk: serve the whole file
    first, last = m.groups()
    if first == "" and last == "":
        return None
    if first == "":  # suffix: last N bytes
        n = int(last)
        if n == 0:
            raise RangeNotSatisfiable
        return max(0, size - n), size - 1
    start = int(first)
    end = min(int(last), size - 1) if last else size - 1
    if start >= size or start > end:
        raise RangeNotSatisfiable
    return start, end


class RangeFileResponse(Response):
    def __init__(self, path: Path, start: int, end: int, status_code: int, headers: dict[str, str],
                 send_body: bool, on_read: Callable[[int], None] | None = None):
        super().__init__(status_code=status_code, headers=headers)
        self.path, self.start, self.end, self.send_body, self.on_read = path, start, end, send_body, on_read

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        await send({"type": "http.response.start", "status": self.status_code, "headers": self.raw_headers})
        if not self.send_body or self.end < self.start:
            await send({"type": "http.response.body", "body": b"", "more_body": False})
            return

        async def watch_disconnect(scope_to_cancel: anyio.CancelScope) -> None:
            while True:
                message = await receive()
                if message["type"] == "http.disconnect":
                    scope_to_cancel.cancel()
                    return

        try:
            async with anyio.create_task_group() as tg:
                tg.start_soon(watch_disconnect, tg.cancel_scope)
                with open(self.path, "rb") as f:
                    await anyio.to_thread.run_sync(f.seek, self.start)
                    remaining = self.end - self.start + 1
                    while remaining > 0:
                        data = await anyio.to_thread.run_sync(f.read, min(CHUNK, remaining))
                        if not data:
                            break
                        remaining -= len(data)
                        if self.on_read:
                            self.on_read(len(data))
                        await send({"type": "http.response.body", "body": data, "more_body": remaining > 0})
                tg.cancel_scope.cancel()
        except OSError:
            pass  # client went away mid-send


def range_response(request: Request, path: str | Path, media_type: str,
                   on_read: Callable[[int], None] | None = None) -> Response:
    path = Path(path)
    size = path.stat().st_size
    headers = {
        "accept-ranges": "bytes",
        "content-type": media_type,
        "content-disposition": f"inline; filename*=utf-8''{quote(path.name)}",
    }
    try:
        rng = parse_range(request.headers.get("range"), size)
    except RangeNotSatisfiable:
        return Response(status_code=416, headers={"content-range": f"bytes */{size}", "accept-ranges": "bytes"})
    if rng is None:
        start, end, status = 0, size - 1, 200
    else:
        (start, end), status = rng, 206
        headers["content-range"] = f"bytes {start}-{end}/{size}"
    headers["content-length"] = str(end - start + 1)
    return RangeFileResponse(path, start, end, status, headers, send_body=request.method != "HEAD", on_read=on_read)
