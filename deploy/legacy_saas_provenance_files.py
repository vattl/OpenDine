"""Bounded local input reader for redacted SaaS evidence."""
import ctypes
import hashlib
import os
from pathlib import Path
import re
import stat

MAX_BYTES = 4 * 1024 * 1024


class ReviewError(Exception):
    """Generic refusal; values must never reach diagnostics."""


def sha(raw):
    return hashlib.sha256(raw).hexdigest()


def local_path(value, missing=False):
    # Reject namespaces before touching the filesystem, including remote Windows paths.
    value = os.fspath(value)
    if not isinstance(value, str) or not value or len(value) > 2048:
        raise ReviewError()
    if value.replace('/', '\\').startswith('\\\\') or '\x00' in value:
        raise ReviewError()
    path = Path(value)
    if not path.is_absolute() or '..' in path.parts:
        raise ReviewError()
    if os.name == 'nt':
        if not re.fullmatch('[A-Za-z]:', path.drive):
            raise ReviewError()
        for part in path.parts[1:]:
            stem = part.partition('.')[0].rstrip(' ').upper()
            if (part in {'.', '..'} or part[-1] in '. ' or re.search(r'[\x00-\x1f:*?"<>|]', part)
                    or stem in {'CON','PRN','AUX','NUL','CONIN$','CONOUT$'}
                    or re.fullmatch(r'(?:COM|LPT)[0-9\u00b9\u00b2\u00b3]', stem)):
                raise ReviewError()
        # Refuse drive aliases/redirectors without probing their destinations.
        kernel = ctypes.windll.kernel32
        query = kernel.QueryDosDeviceW
        query.argtypes = [ctypes.c_wchar_p, ctypes.POINTER(ctypes.c_wchar), ctypes.c_ulong]
        query.restype = ctypes.c_ulong
        buffer = ctypes.create_unicode_buffer(4096)
        if not query(path.drive, buffer, len(buffer)) or not re.fullmatch(r'\\Device\\HarddiskVolume[0-9]+', buffer.value, re.I):
            raise ReviewError()
    # Do not resolve: that would silently follow links before checking them.
    for node in [*reversed(path.parents), path]:
        try:
            info = node.lstat()
        except FileNotFoundError:
            if node == path and missing:
                return path
            raise ReviewError() from None
        if stat.S_ISLNK(info.st_mode) or getattr(info, 'st_file_attributes', 0) & 0x400:
            raise ReviewError()
        if node != path and not stat.S_ISDIR(info.st_mode):
            raise ReviewError()
    return path


def read_export(path):
    before = path.lstat()
    if not stat.S_ISREG(before.st_mode) or before.st_nlink != 1 or before.st_size > MAX_BYTES:
        raise ReviewError()
    fd = os.open(path, os.O_RDONLY | getattr(os, 'O_NOFOLLOW', 0) | getattr(os, 'O_BINARY', 0))
    with os.fdopen(fd, 'rb') as stream:
        opened = os.fstat(stream.fileno())
        raw = stream.read(MAX_BYTES + 1)
        after = os.fstat(stream.fileno())
    final = local_path(path).lstat()
    fields = lambda s: (s.st_dev, s.st_ino, s.st_size, s.st_mtime_ns, s.st_mode, s.st_nlink)
    # Windows path stat creation-time and handle stat change-time differ; compare like sources.
    if (len(raw) > MAX_BYTES or any(fields(s) != fields(before) for s in [opened, after, final])
            or before.st_ctime_ns != final.st_ctime_ns or opened.st_ctime_ns != after.st_ctime_ns):
        raise ReviewError()
    return raw


def pairs(items):
    result = {}
    for key, value in items:
        if key in result:
            raise ReviewError()
        result[key] = value
    return result
