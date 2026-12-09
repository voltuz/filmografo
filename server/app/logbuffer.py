"""Keeps the last server log lines in memory for the control panel."""
from __future__ import annotations

import itertools
import logging
import threading
from collections import deque

LEVELS = {"DEBUG": 10, "INFO": 20, "WARNING": 30, "ERROR": 40, "CRITICAL": 50}


class BufferHandler(logging.Handler):
    def __init__(self, size: int = 2000):
        super().__init__(level=logging.INFO)
        self.records: deque[dict] = deque(maxlen=size)
        self._seq = itertools.count(1)
        self._lock = threading.Lock()

    def emit(self, record: logging.LogRecord) -> None:
        try:
            msg = record.getMessage()
            if record.exc_info:
                msg += "\n" + logging.Formatter().formatException(record.exc_info)
        except Exception:
            msg = str(record.msg)
        with self._lock:
            self.records.append({"seq": next(self._seq), "time": record.created, "level": record.levelname,
                                 "logger": record.name, "message": msg})

    def since(self, after: int = 0, min_level: str = "INFO", limit: int = 2000) -> list[dict]:
        floor = LEVELS.get(min_level.upper(), 20)
        with self._lock:
            out = [r for r in self.records if r["seq"] > after and LEVELS.get(r["level"], 20) >= floor]
        return out[-limit:]


handler = BufferHandler()


def install() -> None:
    root = logging.getLogger()
    if handler not in root.handlers:
        root.addHandler(handler)
    if root.level > logging.INFO or root.level == logging.NOTSET:
        root.setLevel(logging.INFO)
    # One line per TMDB/image request would drown the server's own messages.
    logging.getLogger("httpx").setLevel(logging.WARNING)
