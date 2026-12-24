"""خزنتي للابتوب — the laptop side of the Private Vault app.

One program that keeps videos and documents in a hidden folder on the
laptop, shows them in a window where files are dragged in and arranged
into folders, and serves the same vault to the phone app over the home
network so videos play on the phone without being stored there.

Everything is behind one password. The phone logs in with it once and
keeps a device token; tokens can be revoked from the laptop.

Run:  khazanti.exe            (window + tray icon)
      khazanti.py --headless  (server only, used by the tests)
"""

import argparse
import hashlib
import hmac
import json
import mimetypes
import os
import secrets
import socket
import sys
import threading
import time
import urllib.parse
import uuid
from http import HTTPStatus
from http.cookies import SimpleCookie
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

APP_NAME = "Khazanti"
VERSION = "1.0"
DEFAULT_PORT = 47801
DISCOVERY_PORT = 47802
DISCOVER_MSG = b"KHAZNATI_DISCOVER"
PBKDF2_ROUNDS = 200_000
MAX_TRIES = 5
LOCKOUT_SECONDS = 30
CHUNK = 1024 * 1024

# Builds published for the one-click update: the vault-builds-windows branch
# holds latest.json and Khazanti.exe, read through GitHub or its jsDelivr mirror.
UPDATE_SOURCES = [
    "https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/vault-builds-windows/",
    "https://cdn.jsdelivr.net/gh/Saudi23723/Unified-MENA-EPG@vault-builds-windows/",
]

mimetypes.add_type("video/x-matroska", ".mkv")
mimetypes.add_type("video/webm", ".webm")
mimetypes.add_type("video/mp4", ".m4v")
mimetypes.add_type("text/plain", ".srt")
mimetypes.add_type("audio/mp4", ".m4a")


def data_home() -> str:
    """The hidden folder holding the vault: %LOCALAPPDATA%\\Khazanti on Windows."""
    override = os.environ.get("KHAZANTI_HOME")
    if override:
        return override
    if os.name == "nt":
        base = os.environ.get("LOCALAPPDATA") or os.path.expanduser("~")
        return os.path.join(base, APP_NAME)
    return os.path.join(os.path.expanduser("~"), "." + APP_NAME.lower())


def resource(name: str) -> str:
    """A file shipped next to this script, or inside the PyInstaller bundle."""
    base = getattr(sys, "_MEIPASS", os.path.dirname(os.path.abspath(__file__)))
    return os.path.join(base, name)


def write_json(path: str, obj) -> None:
    # Write beside the file and swap it in, so a crash never leaves half a file.
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=1)
    os.replace(tmp, path)


def clean_name(name: str) -> str:
    name = (name or "").replace("\\", "/").split("/")[-1].strip()
    return "".join(c for c in name if c >= " ")[:200] or "file"


class Vault:
    """Folders and items, kept in index.json in the same shape the phone uses."""

    def __init__(self, home: str):
        self.home = home
        self.files_dir = os.path.join(home, "files")
        os.makedirs(self.files_dir, exist_ok=True)
        self.index_path = os.path.join(home, "index.json")
        self.lock = threading.RLock()
        # Videos the vault is making 720p right now; a send to the cloud waits for these.
        self.shrinking = set()
        self.folders: list = []
        self.items: list = []
        # What was deleted here (its source and name), so the devices that synced it delete it too
        # and do not send it up again.
        self.deleted: list = []
        # Bumped on every change, so open windows and phones know to reload.
        self.rev = 0
        self._load()

    def _load(self):
        if not os.path.exists(self.index_path):
            return
        with open(self.index_path, encoding="utf-8") as f:
            data = json.load(f)
        self.folders = data.get("folders", [])
        self.items = data.get("items", [])
        self.deleted = data.get("deleted", [])

    def save(self):
        with self.lock:
            self.rev += 1
            write_json(self.index_path, {"version": 1, "folders": self.folders, "items": self.items, "deleted": self.deleted[-5000:]})

    def snapshot(self) -> dict:
        with self.lock:
            return {"rev": self.rev, "folders": list(self.folders), "items": list(self.items), "deleted": list(self.deleted[-5000:])}

    def folder(self, fid):
        return next((d for d in self.folders if d["id"] == fid), None)

    def item(self, iid):
        return next((i for i in self.items if i["id"] == iid), None)

    def path_of(self, item) -> str:
        return os.path.join(self.files_dir, item["file"])

    def subtree(self, fid) -> set:
        out = {fid}
        grew = True
        while grew:
            grew = False
            for d in self.folders:
                if d.get("parent") in out and d["id"] not in out:
                    out.add(d["id"])
                    grew = True
        return out

    def add_folder(self, name, parent):
        with self.lock:
            if parent is not None and self.folder(parent) is None:
                raise ValueError("no such folder")
            d = {"id": str(uuid.uuid4()), "name": clean_name(name), "parent": parent,
                 "created": int(time.time() * 1000)}
            self.folders.append(d)
            self.save()
            return d

    def folder_by_path(self, parent, parts):
        """Find or make the chain of folders a dropped directory needs."""
        with self.lock:
            for part in parts:
                part = clean_name(part)
                found = next((d for d in self.folders if d.get("parent") == parent and d["name"] == part), None)
                if found is None:
                    found = {"id": str(uuid.uuid4()), "name": part, "parent": parent,
                             "created": int(time.time() * 1000)}
                    self.folders.append(found)
                parent = found["id"]
            self.save()
            return parent

    def rename(self, kind, oid, name):
        with self.lock:
            obj = self.folder(oid) if kind == "folder" else self.item(oid)
            if obj is None:
                raise KeyError(oid)
            obj["name"] = clean_name(name)
            self.save()

    def move(self, kind, oid, parent):
        with self.lock:
            if parent is not None and self.folder(parent) is None:
                raise ValueError("no such folder")
            if kind == "folder":
                d = self.folder(oid)
                if d is None:
                    raise KeyError(oid)
                if parent in self.subtree(oid):
                    raise ValueError("cannot move a folder into itself")
                d["parent"] = parent
            else:
                it = self.item(oid)
                if it is None:
                    raise KeyError(oid)
                it["folder"] = parent
            self.save()

    def delete(self, kind, oid):
        with self.lock:
            if kind == "folder":
                ids = self.subtree(oid)
                gone = [i for i in self.items if i.get("folder") in ids]
                self.items = [i for i in self.items if i.get("folder") not in ids]
                self.folders = [d for d in self.folders if d["id"] not in ids]
            else:
                gone = [i for i in self.items if i["id"] == oid]
                self.items = [i for i in self.items if i["id"] != oid]
            for it in gone:
                self.deleted.append({"src": it.get("src") or "", "name": it.get("name", ""), "size": it.get("size"), "at": int(time.time())})
            self.save()
        for it in gone:
            try:
                os.remove(self.path_of(it))
            except OSError:
                pass

    def by_source(self, src):
        with self.lock:
            return next((i for i in self.items if src and i.get("src") == src), None)

    def add_upload(self, name, folder, stream, length, src=None):
        name = clean_name(name)
        ext = os.path.splitext(name)[1].lower()
        iid = str(uuid.uuid4())
        stored = iid + (ext if 0 < len(ext) <= 7 else "")
        target = os.path.join(self.files_dir, stored)
        tmp = target + ".part"
        left = length
        try:
            with open(tmp, "wb") as out:
                while left > 0:
                    chunk = stream.read(min(CHUNK, left))
                    if not chunk:
                        raise ConnectionError("upload cut short")
                    out.write(chunk)
                    left -= len(chunk)
            os.replace(tmp, target)
        except BaseException:
            try:
                os.remove(tmp)
            except OSError:
                pass
            raise
        mime = mimetypes.guess_type(name)[0] or "application/octet-stream"
        item = {"id": iid, "name": name, "file": stored, "mime": mime, "size": length,
                "added": int(time.time() * 1000), "folder": folder}
        if src:
            # Where it came from, e.g. "phone:<id>", so sending again skips it.
            item["src"] = src[:120]
        with self.lock:
            if folder is not None and self.folder(folder) is None:
                item["folder"] = None
            self.items.append(item)
            self.save()
        # Any video that reaches the vault is kept at 720p (H.264): the same picture on a phone or a TV,
        # a fraction of the room. Done in the background; the original stays until the copy is ready.
        try:
            if is_video(item):
                with self.lock:
                    self.shrinking.add(iid)
                threading.Thread(target=self._shrink_later, args=(iid,), daemon=True).start()
        except Exception:
            pass
        return item

    def _shrink_later(self, iid):
        try:
            self._shrink_now(iid)
        finally:
            with self.lock:
                self.shrinking.discard(iid)

    def _shrink_now(self, iid):
        import shutil as _sh, subprocess as _sp
        ff = os.environ.get("KHAZANTI_FFMPEG") or _sh.which("ffmpeg")
        if not ff:
            return
        with self.lock:
            item = next((i for i in self.items if i.get("id") == iid), None)
        if not item or item.get("shrunk"):
            return
        src = os.path.join(self.files_dir, item["file"])
        base = os.path.splitext(item["file"])[0]
        dst = os.path.join(self.files_dir, base + ".720.mp4.part")
        try:
            probe = _sp.run([ff, "-hide_banner", "-i", src], capture_output=True, text=True, timeout=60).stderr
            m = re.search(r"Video:.*?(\d{2,5})x(\d{2,5})", probe)
            if m and int(m.group(2)) <= 720 and item.get("size", 0) < 400 * 1024 * 1024:
                with self.lock:
                    item["shrunk"] = True
                    self.save()
                return
            def make(subs):
                return ([ff, "-y", "-hide_banner", "-loglevel", "error", "-i", src, "-map", "0:v:0", "-map", "0:a:0?"]
                        + (["-map", "0:s?", "-c:s", "mov_text"] if subs else [])
                        + ["-vf", "scale=-2:'min(720,ih)'", "-c:v", "libx264", "-preset", "veryfast", "-crf", "26",
                           "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart", "-f", "mp4", dst])
            # With its captions when the mp4 can carry them, else without.
            ok = _sp.run(make(True), capture_output=True, timeout=6 * 3600, creationflags=NO_WINDOW).returncode == 0
            if not ok:
                ok = _sp.run(make(False), capture_output=True, timeout=6 * 3600, creationflags=NO_WINDOW).returncode == 0
            if not ok or not os.path.exists(dst) or os.path.getsize(dst) <= 0 or os.path.getsize(dst) >= os.path.getsize(src):
                with self.lock:
                    item["shrunk"] = True
                    self.save()
                return
            final = os.path.join(self.files_dir, base + ".mp4")
            os.replace(dst, final)
            if os.path.abspath(final) != os.path.abspath(src):
                try:
                    os.remove(src)
                except OSError:
                    pass
            with self.lock:
                item["file"] = base + ".mp4"
                item.setdefault("orig_size", item.get("size", 0))
                item["size"] = os.path.getsize(final)
                item["mime"] = "video/mp4"
                n = item["name"]
                if not n.lower().endswith(".mp4"):
                    item["name"] = os.path.splitext(n)[0] + ".mp4"
                item["shrunk"] = True
                self.save()
        except Exception:
            try:
                os.remove(dst)
            except OSError:
                pass

    def total_bytes(self) -> int:
        with self.lock:
            return sum(int(i.get("size", 0)) for i in self.items)


class Auth:
    """The vault password and the tokens handed to the window and to phones."""

    def __init__(self, home: str):
        self.path = os.path.join(home, "config.json")
        self.lock = threading.Lock()
        self.cfg = {}
        if os.path.exists(self.path):
            with open(self.path, encoding="utf-8") as f:
                self.cfg = json.load(f)
        self.cfg.setdefault("tokens", {})
        self.tries = 0
        self.locked_until = 0.0

    def _save(self):
        write_json(self.path, self.cfg)

    @property
    def has_password(self) -> bool:
        return "pw_hash" in self.cfg

    @staticmethod
    def _hash(pw: str, salt: bytes) -> str:
        return hashlib.pbkdf2_hmac("sha256", pw.encode("utf-8"), salt, PBKDF2_ROUNDS).hex()

    def set_password(self, pw: str, *, only_if_unset: bool = False) -> bool:
        with self.lock:
            if only_if_unset and self.has_password:
                return False
            salt = secrets.token_bytes(16)
            self.cfg["pw_salt"] = salt.hex()
            self.cfg["pw_hash"] = self._hash(pw, salt)
            self._save()
            self.tries = 0
            self.locked_until = 0.0
            return True

    def check_password(self, pw: str) -> bool:
        # Enforce lockout within the same lock as verification and attempt counting.
        with self.lock:
            if not self.has_password or time.monotonic() < self.locked_until:
                return False
            ok = hmac.compare_digest(self._hash(pw, bytes.fromhex(self.cfg["pw_salt"])), self.cfg["pw_hash"])
            if ok:
                self.tries = 0
                self.locked_until = 0.0
            else:
                self.tries += 1
                if self.tries >= MAX_TRIES:
                    self.tries = 0
                    self.locked_until = time.monotonic() + LOCKOUT_SECONDS
            return ok

    def wait_seconds(self) -> int:
        with self.lock:
            return max(0, int(self.locked_until - time.monotonic() + 0.999))

    @staticmethod
    def _key(token: str) -> str:
        # Only a hash of each token is written to disk.
        return hashlib.sha256(token.encode()).hexdigest()

    def new_token(self, device: str) -> str:
        token = secrets.token_urlsafe(32)
        with self.lock:
            self.cfg["tokens"][self._key(token)] = {
                "name": clean_name(device or "device")[:60],
                "created": int(time.time() * 1000),
            }
            self._save()
        return token

    def valid(self, token) -> bool:
        return bool(token) and self._key(token) in self.cfg["tokens"]

    def device_id(self, token) -> str:
        return self._key(token)[:12] if token else ""

    def devices(self):
        return [{"id": k[:12], **v} for k, v in self.cfg["tokens"].items()]

    def revoke(self, device_id: str):
        with self.lock:
            for k in [k for k in self.cfg["tokens"] if k[:12] == device_id]:
                del self.cfg["tokens"][k]
            self._save()

    def revoke_all(self):
        with self.lock:
            self.cfg["tokens"] = {}
            self._save()


def lan_addresses() -> list:
    """The laptop's addresses on the home network, for typing into the phone."""
    found = []
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("10.255.255.255", 1))
        found.append(s.getsockname()[0])
        s.close()
    except OSError:
        pass
    try:
        for info in socket.getaddrinfo(socket.gethostname(), None, socket.AF_INET):
            found.append(info[4][0])
    except OSError:
        pass
    out = []
    for a in found:
        if a not in out and not a.startswith("127."):
            out.append(a)
    return out


def current_build() -> int:
    """The CI build number baked into the .exe; 0 when run from source."""
    try:
        with open(resource("build_info.json"), encoding="utf-8") as f:
            return int(json.load(f).get("build", 0))
    except (OSError, ValueError):
        return 0


def fetch(url: str, timeout=15):
    import urllib.request
    req = urllib.request.Request(url, headers={"User-Agent": "Khazanti/" + VERSION})
    return urllib.request.urlopen(req, timeout=timeout)


def latest_release():
    """{"build": n, "exe": url} from the first source that answers, or None."""
    for base in UPDATE_SOURCES:
        try:
            with fetch(base + "latest.json?t=" + str(int(time.time()))) as r:
                info = json.loads(r.read().decode("utf-8"))
            return {"build": int(info["build"]), "exe": base + info.get("exe", "Khazanti.exe")}
        except Exception:
            continue
    return None


def apply_update(latest, port=DEFAULT_PORT) -> None:
    """Download the new .exe beside this one, then swap it in once this process exits and start it."""
    if not getattr(sys, "frozen", False) or os.name != "nt":
        raise RuntimeError("updates apply to the installed Khazanti.exe only")
    exe = sys.executable
    new = exe + ".new"
    urls = [latest["exe"]] + [b + "Khazanti.exe" for b in UPDATE_SOURCES if b + "Khazanti.exe" != latest["exe"]]
    for url in urls:
        try:
            with fetch(url, timeout=60) as r, open(new, "wb") as out:
                while True:
                    chunk = r.read(CHUNK)
                    if not chunk:
                        break
                    out.write(chunk)
            if os.path.getsize(new) > 1_000_000:
                break
        except Exception:
            pass
    else:
        raise RuntimeError("download failed")
    bat = exe + ".update.bat"
    with open(bat, "w", encoding="utf-8") as f:
        # The running .exe is locked until it exits; keep trying the swap until then.
        f.write(
            "@echo off\r\n"
            ":wait\r\n"
            "ping -n 2 127.0.0.1 >nul\r\n"
            f'move /y "{new}" "{exe}" >nul 2>&1 || goto wait\r\n'
            f'start "" "{exe}" --no-window --port {port}\r\n'
            'del "%~f0"\r\n'
        )
    import subprocess
    # The one-file .exe tells its own child processes where it unpacked
    # itself. The new .exe must not inherit that: the old one's folder is
    # deleted when it exits ("Failed to load Python DLL").
    env = {k: v for k, v in os.environ.items() if not k.upper().startswith(("_MEI", "_PYI"))}
    env["PYINSTALLER_RESET_ENVIRONMENT"] = "1"
    subprocess.Popen(["cmd", "/c", bat], env=env, creationflags=0x08000000 | 0x00000008)  # no window, detached
    # Let the browser receive the reply before this process goes away.
    threading.Timer(1.5, lambda: os._exit(0)).start()


# ---- printed contents of PDF books ----
#
# Many books print a contents page ("Lift ........ 5-3") without making its
# lines links, so nothing happens when they are clicked. The book's own page
# footers say which printed number each page carries, so the two can be
# joined: "5-3" in the contents is the page whose footer reads 5-3.

import re

LABEL = r"(?:\d{1,2}-\d{1,3}|[ivxlcdm]{1,7})"
LABEL_LINE = re.compile(r"^\s*(" + LABEL + r")\s*$", re.I | re.M)
TOC_LINE = re.compile(
    r"([^\n.][^\n]*?)[ \t]*\n?[ \t]*\.{3,}[ \t]*\n?[ \t]*(" + LABEL + r")(?=\s|$)", re.I)


def page_label(text: str):
    """The printed page number of a page: a line holding only that number, the last such (the footer)."""
    found = LABEL_LINE.findall(text or "")
    return found[-1].lower() if found else None


def toc_entries(text: str):
    out = []
    for m in TOC_LINE.finditer(text or ""):
        title = m.group(1).strip(" .\t")
        if len(title) >= 2:
            out.append((title, m.group(2).lower()))
    return out


def build_pdf_index(path: str) -> dict:
    """{"pages": n, "labels": [...], "toc": [{"title", "label", "page"}]} for one PDF."""
    from pypdf import PdfReader
    reader = PdfReader(path)
    n = len(reader.pages)
    labels = []
    toc = []
    for i, page in enumerate(reader.pages):
        try:
            text = page.extract_text() or ""
        except Exception:
            text = ""
        labels.append(page_label(text))
        # Contents pages sit near the front of a book.
        if i < 40:
            toc.extend(toc_entries(text))
    first = {}
    for i, lab in enumerate(labels):
        if lab and lab not in first:
            first[lab] = i
    entries = []
    seen = set()
    for title, lab in toc:
        if lab in first and (title, first[lab]) not in seen:
            seen.add((title, first[lab]))
            entries.append({"title": title, "label": lab, "page": first[lab]})
    # Two-column contents come out interleaved; book order is page order.
    entries.sort(key=lambda e: e["page"])
    return {"pages": n, "labels": labels, "toc": entries}


class PdfIndexes:
    """Builds each book's index once, in the background, and keeps it on disk."""

    def __init__(self, home):
        self.dir = os.path.join(home, "pdfindex")
        os.makedirs(self.dir, exist_ok=True)
        self.lock = threading.Lock()
        self.working = set()

    def get(self, vault, item):
        path = os.path.join(self.dir, item["id"] + ".json")
        if os.path.exists(path):
            with open(path, encoding="utf-8") as f:
                return json.load(f)
        with self.lock:
            if item["id"] not in self.working:
                self.working.add(item["id"])
                threading.Thread(target=self._build, args=(vault.path_of(item), item["id"], path), daemon=True).start()
        return None

    def _build(self, src, iid, path):
        try:
            write_json(path, build_pdf_index(src))
        except Exception:
            write_json(path, {"pages": 0, "labels": [], "toc": []})
        finally:
            with self.lock:
                self.working.discard(iid)


# ---- sending the vault to the cloud ----
#
# The originals stay on the laptop. Each file not yet in the cloud copy of
# the vault is sent there with its folders; videos are first shrunk to
# 720p H.264 in a temporary file, which is deleted after the upload, so the
# laptop needs no extra room and the cloud holds the small copies.

import subprocess
import shutil

FFMPEG_SOURCES = [
    "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip",
    "https://github.com/GyanD/codexffmpeg/releases/download/7.1.1/ffmpeg-7.1.1-essentials_build.zip",
    "https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip",
]
BROWSER_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"
NO_WINDOW = 0x08000000 if os.name == "nt" else 0
VIDEO_EXT = {".mp4", ".mkv", ".webm", ".3gp", ".mov", ".avi", ".m4v", ".ts", ".wmv", ".flv", ".mpg", ".mpeg"}


def is_video(item) -> bool:
    return (item.get("mime") or "").startswith("video/") or os.path.splitext(item["name"])[1].lower() in VIDEO_EXT


class CloudSync:
    def __init__(self, app):
        self.app = app
        self.tools = os.path.join(app.vault.home, "tools")
        self.work = os.path.join(app.vault.home, "cloud-tmp")
        self.lock = threading.Lock()
        self.thread = None
        self.stop_flag = False
        self.proc = None
        self.state = {"running": False}

    # -- link --

    @property
    def link(self):
        return self.app.auth.cfg.get("cloud") or {}

    def connect(self, url: str, password: str) -> None:
        url = url.strip().rstrip("/")
        if not url.startswith(("http://", "https://")):
            url = "https://" + url
        token = self._login(url, password)
        with self.app.auth.lock:
            self.app.auth.cfg["cloud"] = {"url": url, "token": token}
            self.app.auth._save()

    def disconnect(self):
        with self.app.auth.lock:
            self.app.auth.cfg.pop("cloud", None)
            self.app.auth._save()

    @staticmethod
    def _login(url, password):
        import urllib.request
        import urllib.error
        body = json.dumps({"password": password, "device": "لابتوب " + socket.gethostname()}).encode()
        req = urllib.request.Request(url + "/api/login", data=body, method="POST",
                                     headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                return json.loads(r.read().decode())["token"]
        except urllib.error.HTTPError as e:
            raise ValueError("wrong password" if e.code in (403, 429) else f"cloud answered {e.code}")
        except Exception:
            raise ValueError("cloud unreachable")

    def _get(self, path):
        import urllib.request
        req = urllib.request.Request(self.link["url"] + path, headers={"Authorization": "Bearer " + self.link["token"]})
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.loads(r.read().decode())

    # -- ffmpeg --

    def ffmpeg(self):
        for name in ("ffmpeg.exe", "ffmpeg"):
            p = os.path.join(self.tools, name)
            if os.path.exists(p):
                return p
        winget = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Microsoft", "WinGet", "Links", "ffmpeg.exe")
        return os.environ.get("KHAZANTI_FFMPEG") or shutil.which("ffmpeg") or (winget if os.path.exists(winget) else None)

    def _works(self, path) -> bool:
        try:
            return subprocess.run([path, "-version"], capture_output=True, timeout=30, creationflags=NO_WINDOW).returncode == 0
        except Exception:
            return False

    def _fetch_ffmpeg(self):
        """One download of ffmpeg on first use (Windows), kept in the vault's tools folder.
        Several sources are tried with a browser's user agent, then Windows' own winget;
        the reason of each failure is kept to tell the user."""
        import urllib.request
        import zipfile
        os.makedirs(self.tools, exist_ok=True)
        zpath = os.path.join(self.tools, "ffmpeg.zip")
        reasons = []
        for url in FFMPEG_SOURCES:
            try:
                req = urllib.request.Request(url, headers={"User-Agent": BROWSER_UA})
                with urllib.request.urlopen(req, timeout=120) as r, open(zpath, "wb") as out:
                    total = int(r.headers.get("Content-Length") or 0)
                    done = 0
                    while True:
                        chunk = r.read(CHUNK)
                        if not chunk:
                            break
                        out.write(chunk)
                        done += len(chunk)
                        self._set(phase="ffmpeg", pct=int(done * 100 / total) if total else 0)
                with zipfile.ZipFile(zpath) as z:
                    for member in z.namelist():
                        base = member.rsplit("/", 1)[-1].lower()
                        if base in ("ffmpeg.exe", "ffprobe.exe"):
                            with z.open(member) as src, open(os.path.join(self.tools, base), "wb") as dst:
                                shutil.copyfileobj(src, dst)
                os.remove(zpath)
                ff = self.ffmpeg()
                if ff and self._works(ff):
                    return
                reasons.append(urllib.parse.urlsplit(url).hostname + ": extracted but blocked (antivirus?)")
            except Exception as e:
                reasons.append(f"{urllib.parse.urlsplit(url).hostname}: {type(e).__name__} {e}"[:160])
                continue
        # Windows' own package manager, where the download sites are blocked but winget is not.
        if os.name == "nt":
            try:
                self._set(phase="ffmpeg", pct=0)
                subprocess.run(["winget", "install", "--id", "Gyan.FFmpeg", "-e", "--silent",
                                "--accept-source-agreements", "--accept-package-agreements"],
                               capture_output=True, timeout=900, creationflags=NO_WINDOW)
                links = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Microsoft", "WinGet", "Links", "ffmpeg.exe")
                for cand in (links, shutil.which("ffmpeg")):
                    if cand and os.path.exists(cand) and self._works(cand):
                        os.environ["KHAZANTI_FFMPEG"] = cand
                        return
                reasons.append("winget: no ffmpeg after install")
            except Exception as e:
                reasons.append(f"winget: {type(e).__name__}")
        self.ffmpeg_reasons = reasons
        raise RuntimeError("could not download ffmpeg: " + " | ".join(reasons))

    def _duration(self, path) -> float:
        ff = self.ffmpeg()
        probe = os.path.join(os.path.dirname(ff), "ffprobe" + (".exe" if ff.endswith(".exe") else ""))
        if not os.path.exists(probe):
            probe = shutil.which("ffprobe") or probe
        try:
            out = subprocess.run([probe, "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path],
                                 capture_output=True, text=True, timeout=60, creationflags=NO_WINDOW).stdout
            return float(out.strip() or 0)
        except Exception:
            return 0.0

    def shrink(self, src, dst) -> bool:
        """720p H.264 copy of a video for the phone; False if it fails or is not smaller."""
        duration = self._duration(src)
        cmd = [self.ffmpeg(), "-y", "-hide_banner", "-loglevel", "error", "-i", src,
               "-map", "0:v:0", "-map", "0:a:0?",
               "-vf", "scale=-2:'min(720,ih)'", "-c:v", "libx264", "-preset", "veryfast", "-crf", "26",
               "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart",
               "-progress", "pipe:1", "-nostats", dst]
        self.proc = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True,
                                     creationflags=NO_WINDOW)
        for line in self.proc.stdout:
            if line.startswith("out_time_us=") and duration > 0:
                try:
                    self._set(pct=min(99, int(int(line.split("=")[1]) / 1e6 * 100 / duration)))
                except ValueError:
                    pass
            if self.stop_flag:
                self.proc.kill()
        ok = self.proc.wait() == 0 and not self.stop_flag
        self.proc = None
        return ok and os.path.exists(dst) and 0 < os.path.getsize(dst) < os.path.getsize(src) * 0.95

    # -- upload --

    def upload(self, path, rel, src):
        import http.client
        u = urllib.parse.urlsplit(self.link["url"])
        conn_cls = http.client.HTTPSConnection if u.scheme == "https" else http.client.HTTPConnection
        conn = conn_cls(u.hostname, u.port, timeout=300)
        size = os.path.getsize(path)
        q = urllib.parse.urlencode({"path": rel, "src": src})
        try:
            conn.putrequest("PUT", (u.path or "") + "/api/upload?" + q)
            conn.putheader("Authorization", "Bearer " + self.link["token"])
            conn.putheader("Content-Type", "application/octet-stream")
            conn.putheader("Content-Length", str(size))
            conn.endheaders()
            done = 0
            with open(path, "rb") as f:
                while True:
                    chunk = f.read(CHUNK)
                    if not chunk:
                        break
                    conn.send(chunk)
                    done += len(chunk)
                    self._set(pct=int(done * 100 / size) if size else 100)
                    if self.stop_flag:
                        raise RuntimeError("stopped")
            r = conn.getresponse()
            r.read()
            if r.status == 401:
                raise PermissionError("cloud login expired")
            if r.status != 200:
                raise RuntimeError(f"cloud answered {r.status}")
        finally:
            conn.close()

    # -- the run --

    def _set(self, **kw):
        with self.lock:
            self.state.update(kw)

    def status(self):
        with self.lock:
            s = dict(self.state)
        s["linked"] = bool(self.link)
        s["url"] = self.link.get("url")
        return s

    def start(self, compress=True, folder=None):
        if not self.link:
            raise ValueError("not linked")
        if self.thread and self.thread.is_alive():
            return
        self.stop_flag = False
        self.state = {"running": True, "phase": "start", "done": 0, "total": 0, "sent": 0, "failed": 0,
                      "saved": 0, "name": "", "pct": 0, "error": None}
        self.thread = threading.Thread(target=self._run, args=(compress, folder), daemon=True)
        self.thread.start()

    def stop(self):
        self.stop_flag = True
        p = self.proc
        if p:
            try:
                p.kill()
            except Exception:
                pass

    def _rel_path(self, item):
        vault = self.app.vault
        names = [item["name"]]
        d = vault.folder(item.get("folder"))
        while d:
            names.insert(0, d["name"])
            d = vault.folder(d.get("parent"))
        return "/".join(n.replace("/", "-") for n in names)

    def _run(self, compress, folder):
        try:
            self._set(phase="index")
            remote = self._get("/api/index")
            have = {i.get("src") for i in remote.get("items", []) if i.get("src")}
            # Deleted on the cloud (from the phone or the tablet): deleted here too, never sent up again.
            gone_src = {d.get("src") for d in remote.get("deleted", []) if d.get("src", "").startswith("laptop:")}
            for src in gone_src:
                lid = src[len("laptop:"):]
                if self.app.vault.item(lid) is not None:
                    try:
                        self.app.vault.delete("item", lid)
                    except Exception:
                        pass
            # Files already on the cloud that came another way (the phone, the web page):
            # the same file in the same folder, or the same name and size anywhere.
            rfolders = {d["id"]: d for d in remote.get("folders", [])}

            def rpath(it):
                names = [it.get("name", "")]
                d = rfolders.get(it.get("folder"))
                seen = 0
                while d and seen < 50:
                    names.insert(0, d.get("name", ""))
                    d = rfolders.get(d.get("parent"))
                    seen += 1
                return "/".join(n.replace("/", "-") for n in names).lower()

            def stem(name):
                return os.path.splitext(name)[0].lower()

            there_paths = set()
            there_names = set()
            there_sized = set()
            for it in remote.get("items", []):
                p = rpath(it)
                there_paths.add(p)
                there_paths.add(os.path.splitext(p)[0])
                there_names.add(stem(it.get("name", "")))
                there_sized.add((it.get("name", "").lower(), it.get("size")))

            def on_cloud(i):
                if "laptop:" + i["id"] in have:
                    return True
                rel = self._rel_path(i).lower()
                if rel in there_paths or (is_video(i) and os.path.splitext(rel)[0] in there_paths):
                    return True
                if (i["name"].lower(), i.get("size")) in there_sized:
                    return True
                # A video was made smaller on the way up, so only its name can match.
                return is_video(i) and stem(i["name"]) in there_names

            snap = self.app.vault.snapshot()
            scope = self.app.vault.subtree(folder) if folder else None
            items = [i for i in snap["items"] if (scope is None or i.get("folder") in scope) and not on_cloud(i)]
            no_tool = None
            if compress and any(is_video(i) for i in items) and not self.ffmpeg():
                try:
                    self._fetch_ffmpeg()
                except Exception as e:
                    # Everything else still goes up; the videos wait for the tool.
                    no_tool = str(e)
            self._set(total=len(items), phase="send")
            os.makedirs(self.work, exist_ok=True)
            for n, item in enumerate(items, 1):
                if self.stop_flag:
                    break
                self._set(done=n - 1, name=item["name"], pct=0)
                # A video the vault is still making 720p is sent once that is done, from the new file,
                # instead of being made smaller twice (and losing its file halfway).
                vault = self.app.vault
                if is_video(item):
                    while not self.stop_flag and item["id"] in vault.shrinking:
                        self._set(phase="shrink")
                        time.sleep(1)
                    item = next((x for x in vault.snapshot()["items"] if x["id"] == item["id"]), item)
                orig_size = int(item.get("size", 0))
                original = self.app.vault.path_of(item)
                if not os.path.exists(original):
                    self._set(failed=self.state["failed"] + 1)
                    continue
                if no_tool and is_video(item):
                    self._set(skipped=self.state.get("skipped", 0) + 1)
                    continue
                send, rel = original, self._rel_path(item)
                tmp = os.path.join(self.work, item["id"] + ".mp4")
                try:
                    if compress and is_video(item) and item.get("shrunk") and item.get("file", "").endswith(".mp4"):
                        # Already 720p from the vault: sent as it is, counted against what was put in.
                        if item.get("orig_size"):
                            self._set(saved=self.state["saved"] + max(0, int(item["orig_size"]) - orig_size))
                    elif compress and is_video(item):
                        self._set(phase="shrink")
                        if self.shrink(original, tmp):
                            send = tmp
                            rel = os.path.splitext(rel)[0] + ".mp4"
                            self._set(saved=self.state["saved"] + os.path.getsize(original) - os.path.getsize(tmp))
                    if self.stop_flag:
                        break
                    self._set(phase="upload", pct=0)
                    self.upload(send, rel, "laptop:" + item["id"])
                    self._set(sent=self.state["sent"] + 1)
                except PermissionError as e:
                    self._set(error=str(e))
                    break
                except Exception:
                    self._set(failed=self.state["failed"] + 1)
                finally:
                    if os.path.exists(tmp):
                        os.remove(tmp)
            self._set(done=self.state.get("total", 0) if not self.stop_flag else self.state.get("done", 0))
            if no_tool:
                self._set(error=no_tool)
        except Exception as e:
            self._set(error=str(e))
        finally:
            self._set(running=False, phase="stopped" if self.stop_flag else "finished", pct=0)


# ---- Word, PowerPoint and Excel as PDF ----
#
# The phone reads documents in its PDF reader (pen, highlighter, contents),
# so office files are turned into a PDF once, with LibreOffice where it is
# installed (the cloud server installs it), and the PDF is kept.

OFFICE_EXT = {".doc", ".docx", ".odt", ".rtf", ".ppt", ".pptx", ".odp", ".xls", ".xlsx", ".ods", ".pages"}


def find_soffice():
    found = shutil.which("soffice") or shutil.which("libreoffice")
    if found:
        return found
    for base in (os.environ.get("ProgramFiles"), os.environ.get("ProgramFiles(x86)")):
        if base:
            p = os.path.join(base, "LibreOffice", "program", "soffice.exe")
            if os.path.exists(p):
                return p
    return None


class Converter:
    def __init__(self, home):
        self.dir = os.path.join(home, "converted")
        self.profile = os.path.join(home, "lo-profile")
        self.lock = threading.Lock()

    @staticmethod
    def wants(item) -> bool:
        return os.path.splitext(item["name"])[1].lower() in OFFICE_EXT

    def pdf_for(self, vault, item):
        """The PDF of an office file, made on first use; None when it cannot be made here."""
        out = os.path.join(self.dir, item["id"] + ".pdf")
        if os.path.exists(out):
            return out
        soffice = find_soffice()
        if not soffice:
            return None
        os.makedirs(self.dir, exist_ok=True)
        src = vault.path_of(item)
        work = os.path.join(self.dir, item["id"] + ".work")
        os.makedirs(work, exist_ok=True)
        # LibreOffice reads the type from the name, so give the copy its real extension.
        named = os.path.join(work, "document" + os.path.splitext(item["name"])[1].lower())
        try:
            shutil.copyfile(src, named)
            with self.lock:  # one LibreOffice at a time
                profile = "file:///" + self.profile.replace("\\", "/").lstrip("/")
                subprocess.run([soffice, "-env:UserInstallation=" + profile, "--headless", "--norestore",
                                "--convert-to", "pdf", "--outdir", work, named],
                               capture_output=True, timeout=300, creationflags=NO_WINDOW)
            made = os.path.join(work, "document.pdf")
            if not os.path.exists(made) or os.path.getsize(made) == 0:
                return None
            os.replace(made, out)
            return out
        except Exception:
            return None
        finally:
            shutil.rmtree(work, ignore_errors=True)


# ---- notes, highlights and bookmarks, shared between devices ----


def merge_notes(old: dict, new: dict) -> dict:
    """Page by page (and the bookmark list as a whole), the copy changed last wins."""
    out = {"v": 2, "pages": dict(old.get("pages", {})), "t": dict(old.get("t", {})), "bm": old.get("bm") or {"t": 0, "list": []}}
    for page, marks in (new.get("pages") or {}).items():
        t = int((new.get("t") or {}).get(page, 0))
        if t > int(out["t"].get(page, 0)):
            out["pages"][page] = marks
            out["t"][page] = t
    nb = new.get("bm") or {}
    if int(nb.get("t", 0)) > int(out["bm"].get("t", 0)):
        out["bm"] = nb
    return out


# ---- the study assistant ----
#
# Summaries and questions about a page go to Google's Gemini when a key is
# set (fast, free up to a daily limit), and otherwise, or when Gemini says no,
# to a small model running on this server through Ollama (slower, private,
# no limit). The key stays on the server; devices only send the text.

GEMINI_URL = os.environ.get("KHAZANTI_GEMINI_URL", "https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent")
# Tried in turn: models are renamed and retired over time, and a key may not reach every one.
GEMINI_MODELS = ["gemini-flash-latest", "gemini-2.5-flash", "gemini-flash-lite-latest", "gemini-2.0-flash"]
OLLAMA_URL = os.environ.get("KHAZANTI_OLLAMA_URL", "http://127.0.0.1:11434")
LOCAL_MODEL = os.environ.get("KHAZANTI_LOCAL_MODEL", "qwen2.5:3b")

ASSISTANT = (
    "You are a patient study assistant for a student pilot reading aviation books. "
    "Answer in Arabic (Levantine-friendly Modern Standard Arabic), keeping technical terms in English "
    "in brackets, e.g. قوة الرفع (Lift). Be accurate and concise, use short bullet points, and if the text "
    "does not contain the answer, say so and answer from general aviation knowledge, clearly marked."
)

PROMPTS = {
    "summary": "لخّص النص التالي بنقاط قصيرة وواضحة، مع أهم الأفكار والأرقام والتعريفات:\n\n{text}",
    "explain": "اشرح النص التالي بطريقة بسيطة كأنك تشرح لطالب، مع مثال إن أمكن:\n\n{text}",
    "ask": "النص من الكتاب:\n\n{text}\n\nسؤال الطالب: {question}",
}


def _post_json(url, body, headers=None, timeout=120):
    import urllib.request
    req = urllib.request.Request(url, data=json.dumps(body).encode("utf-8"), method="POST",
                                 headers={"Content-Type": "application/json", **(headers or {})})
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8"))


class Assistant:
    def __init__(self, auth, cloud=None):
        self.auth = auth
        # The linked cloud vault: it has its own model, and keeps the key for the phone too.
        self.cloud = cloud

    def _cloud(self, path, body=None, timeout=600):
        link = self.cloud.link if self.cloud else {}
        if not link.get("url") or not link.get("token"):
            return None
        import urllib.request
        headers = {"Authorization": "Bearer " + link["token"]}
        if body is None:
            req = urllib.request.Request(link["url"] + path, headers=headers)
            with urllib.request.urlopen(req, timeout=timeout) as r:
                return json.loads(r.read().decode("utf-8"))
        return _post_json(link["url"] + path, body, headers=headers, timeout=timeout)

    @property
    def key(self):
        return self.auth.cfg.get("gemini_key") or ""

    def set_key(self, key):
        with self.auth.lock:
            if key:
                self.auth.cfg["gemini_key"] = key.strip()
            else:
                self.auth.cfg.pop("gemini_key", None)
            self.auth._save()
        # The same key on the cloud, so the phone's reader uses it too.
        try:
            self._cloud("/api/ai/key", {"key": key.strip()}, timeout=20)
        except Exception:
            pass

    def local_ready(self) -> bool:
        import urllib.request
        try:
            with urllib.request.urlopen(OLLAMA_URL + "/api/tags", timeout=3) as r:
                tags = json.loads(r.read().decode("utf-8"))
            return any(m.get("name", "").split(":")[0] == LOCAL_MODEL.split(":")[0] for m in tags.get("models", []))
        except Exception:
            return False

    def status(self):
        st = {"gemini": bool(self.key), "local": self.local_ready(), "local_model": LOCAL_MODEL}
        try:
            c = self._cloud("/api/ai/status", timeout=8)
            if c is not None:
                st["cloud"] = {"gemini": bool(c.get("gemini")), "local": bool(c.get("local"))}
        except Exception:
            st["cloud"] = {"error": True}
        return st

    def _gemini(self, prompt):
        import urllib.error
        errors = []
        for model in GEMINI_MODELS:
            # No long "thinking" first where the model allows it, so an answer comes in seconds.
            for fast in (True, False):
                cfg = {"temperature": 0.3}
                if fast:
                    cfg["thinkingConfig"] = {"thinkingBudget": 0}
                try:
                    out = _post_json(GEMINI_URL.format(model=model), {
                        "systemInstruction": {"parts": [{"text": ASSISTANT}]},
                        "contents": [{"role": "user", "parts": [{"text": prompt}]}],
                        "generationConfig": cfg,
                    }, headers={"x-goog-api-key": self.key}, timeout=90)
                    parts = out["candidates"][0]["content"]["parts"]
                    text = "".join(p.get("text", "") for p in parts).strip()
                    if text:
                        return text
                    errors.append(f"{model}: empty answer")
                except urllib.error.HTTPError as e:
                    try:
                        msg = json.loads(e.read().decode("utf-8")).get("error", {}).get("message", "")
                    except Exception:
                        msg = ""
                    errors.append(f"{model}: HTTP {e.code} {msg[:160]}")
                    # A bad or blocked key, or no quota left, is the same for every model.
                    if e.code in (401, 403, 429):
                        raise RuntimeError("; ".join(errors))
                    if e.code == 404:
                        break
                except Exception as e:
                    errors.append(f"{model}: {str(e)[:120]}")
        raise RuntimeError("; ".join(errors[-4:]))

    def _local(self, prompt):
        out = _post_json(OLLAMA_URL + "/api/chat", {
            "model": LOCAL_MODEL, "stream": False,
            "options": {"num_ctx": 8192, "temperature": 0.3, "num_predict": 900, "repeat_penalty": 1.18, "repeat_last_n": 256},
            "messages": [{"role": "system", "content": ASSISTANT}, {"role": "user", "content": prompt}],
        }, timeout=600)
        return out["message"]["content"].strip()

    def answer(self, mode, text, question=""):
        """(answer, engine); Gemini first when a key is set, this server's model otherwise or after."""
        text = (text or "").strip()
        prompt = PROMPTS.get(mode, PROMPTS["ask"]).format(text=text[:30000], question=(question or "").strip())
        problems = []
        if self.key:
            try:
                return self._gemini(prompt), "gemini"
            except Exception as e:
                problems.append("Gemini: " + str(e))
        # No key here, or Gemini failed: the cloud vault answers, with its key or its own model.
        try:
            out = self._cloud("/api/ai", {"mode": mode, "text": text, "question": question})
            if out and out.get("answer"):
                return out["answer"], "cloud-" + str(out.get("engine", ""))
        except Exception as e:
            body = ""
            try:
                body = json.loads(e.read().decode("utf-8")).get("detail", "")
            except Exception:
                pass
            problems.append("cloud: " + (body or str(e))[:300])
        # The small model reads less at once.
        local_prompt = PROMPTS.get(mode, PROMPTS["ask"]).format(text=text[:7000], question=(question or "").strip())
        try:
            return self._local(local_prompt), "local"
        except Exception as e:
            problems.append("server model: " + ("not installed or not ready" if "11434" in str(e) or "refused" in str(e).lower() else str(e)[:120]))
            raise RuntimeError(" | ".join(problems))


class Notes:
    def __init__(self, home):
        self.dir = os.path.join(home, "notes")
        self.lock = threading.Lock()

    def _path(self, item_id):
        return os.path.join(self.dir, "".join(c for c in item_id if c.isalnum() or c in "-_") + ".json")

    def get(self, item_id) -> dict:
        try:
            with open(self._path(item_id), encoding="utf-8") as f:
                return json.load(f)
        except (OSError, ValueError):
            return {}

    def put(self, item_id, doc: dict) -> dict:
        with self.lock:
            merged = merge_notes(self.get(item_id), doc)
            os.makedirs(self.dir, exist_ok=True)
            write_json(self._path(item_id), merged)
            return merged


# ---- official FAA charts, kept for the phones ----
#
# The vfr-charts release on GitHub holds the FAA's GeoTIFF charts as WebP
# MBTiles for the edition in force. A vault keeps a copy (checked twice a
# day), so a phone that cannot reach GitHub takes them from its own vault.

CHARTS_RELEASE = "https://github.com/Saudi23723/Unified-MENA-EPG/releases/download/vfr-charts/"


class ChartMirror:
    def __init__(self, home):
        self.dir = os.path.join(home, "charts")
        os.makedirs(self.dir, exist_ok=True)
        threading.Thread(target=self._loop, daemon=True).start()

    def path(self, name):
        name = os.path.basename(name)
        p = os.path.join(self.dir, name)
        return p if (name.endswith(".mbtiles") or name == "manifest.json") and os.path.exists(p) else None

    def _get(self, url, dest):
        import urllib.request
        req = urllib.request.Request(url, headers={"User-Agent": "Khazanti/" + VERSION})
        with urllib.request.urlopen(req, timeout=300) as r, open(dest + ".part", "wb") as f:
            shutil.copyfileobj(r, f, 1 << 20)
        os.replace(dest + ".part", dest)

    def refresh(self):
        import urllib.request
        with urllib.request.urlopen(urllib.request.Request(CHARTS_RELEASE + "manifest.json", headers={"User-Agent": "Khazanti"}), timeout=60) as r:
            m = json.loads(r.read().decode("utf-8"))
        mine = os.path.join(self.dir, "manifest.json")
        try:
            held = json.load(open(mine, encoding="utf-8")).get("edition")
        except Exception:
            held = None
        names = set()
        for c in m.get("charts", []):
            name = os.path.basename(c["file"])
            names.add(name)
            p = os.path.join(self.dir, name)
            if held != m.get("edition") or not os.path.exists(p) or os.path.getsize(p) != c.get("size"):
                self._get(CHARTS_RELEASE + name, p)
        with open(mine, "w", encoding="utf-8") as f:
            json.dump(m, f)
        for n in os.listdir(self.dir):
            if n not in names and n != "manifest.json":
                try:
                    os.remove(os.path.join(self.dir, n))
                except OSError:
                    pass

    def _loop(self):
        time.sleep(60)
        while True:
            try:
                self.refresh()
            except Exception:
                pass
            time.sleep(12 * 3600)


class SignRequests:
    """A flight sent to the instructor to sign from their own phone: a private link, a page to sign, the signature kept."""

    def __init__(self, home):
        self.path = os.path.join(home, "sign_requests.json")
        self.lock = threading.Lock()
        try:
            with open(self.path, encoding="utf-8") as f:
                self.all = json.load(f)
        except (OSError, ValueError):
            self.all = {}

    def _save(self):
        tmp = self.path + ".tmp"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(self.all, f)
        os.replace(tmp, self.path)

    def new(self, entry: dict) -> str:
        token = secrets.token_urlsafe(18)
        with self.lock:
            now = time.time()
            # Old requests (30 days) go.
            self.all = {k: v for k, v in self.all.items() if now - v.get("created", now) < 30 * 86400}
            self.all[token] = {"entry": entry, "created": now, "done": False}
            self._save()
        return token

    def get(self, token):
        with self.lock:
            return self.all.get(token)

    def sign(self, token, name, cert, exp, png_b64) -> bool:
        with self.lock:
            r = self.all.get(token)
            if not r or r.get("done"):
                return False
            r.update({"done": True, "name": name[:80], "cert": cert[:40], "exp": exp[:20], "png": png_b64[:600_000], "signed": time.time()})
            self._save()
            return True


class LiveTracks:
    """A flight followed live from the ground: a private link, the aircraft's last positions, kept 48 hours."""

    def __init__(self):
        self.lock = threading.Lock()
        self.all = {}

    def post(self, body: dict) -> str:
        token = str(body.get("token") or "")
        p = body.get("p") or []
        now = time.time()
        with self.lock:
            self.all = {k: v for k, v in self.all.items() if now - v.get("t", now) < 48 * 3600}
            if token not in self.all:
                token = secrets.token_urlsafe(12)
                self.all[token] = {"name": str(body.get("name") or "Flight")[:40], "pts": [], "t": now, "ended": False}
            tr = self.all[token]
            if len(p) >= 2:
                tr["pts"].append([float(x) for x in p[:5]] + [now])
                tr["pts"] = tr["pts"][-3000:]
            tr["t"] = now
            tr["ended"] = bool(body.get("ended"))
        return token

    def get(self, token):
        with self.lock:
            tr = self.all.get(token)
            return None if tr is None else {"name": tr["name"], "pts": tr["pts"], "ended": tr["ended"], "now": time.time()}


TRACK_PAGE = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Live flight</title>
<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css">
<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
<style>html,body{margin:0;height:100%;background:#0f1012;font-family:-apple-system,Segoe UI,Roboto,sans-serif}#map{position:absolute;inset:0}
.box{position:absolute;z-index:999;left:10px;right:10px;top:10px;background:rgba(27,29,34,.94);color:#fff;border-radius:14px;padding:10px 14px;box-shadow:0 4px 18px rgba(0,0,0,.4)}
.box h1{font-size:17px;margin:0 0 6px}.row{display:flex;gap:16px}.row div{font-size:11px;color:#9a9ca3;font-weight:600}.row b{display:block;font-size:17px;color:#fff}
.age{font-size:11px;color:#9a9ca3;margin-top:4px}.btn{position:absolute;z-index:999;right:10px;bottom:24px;background:#2d8cff;color:#fff;border:0;border-radius:22px;padding:10px 16px;font-size:14px}</style>
</head><body><div id="map"></div>
<div class="box"><h1 id="name">✈ Live flight</h1><div class="row"><div>ALT<b id="alt">—</b></div><div>GS<b id="gs">—</b></div><div>TRACK<b id="trk">—</b></div></div><div class="age" id="age">waiting for the aircraft…</div></div>
<button class="btn" id="follow">📍 Follow</button>
<script>
const tok=location.pathname.split('/').pop();
const map=L.map('map',{zoomControl:false}).setView([36.0,-115.0],10);
const sec=L.tileLayer('https://tiles.arcgis.com/tiles/ssFJjBXIUyZDrSYZ/arcgis/rest/services/VFR_Sectional/MapServer/tile/{z}/{y}/{x}',{maxNativeZoom:12,maxZoom:16,attribution:'FAA'});
const osm=L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:18,attribution:'© OpenStreetMap'});
sec.addTo(map);L.control.layers({'Sectional':sec,'Map':osm}).addTo(map);
const path=L.polyline([],{color:'#ff2d9b',weight:4}).addTo(map);
const icon=r=>L.divIcon({className:'',iconSize:[34,34],iconAnchor:[17,17],html:'<div style="transform:rotate('+r+'deg);font-size:30px;line-height:34px;text-align:center;filter:drop-shadow(0 0 2px #000)">✈️</div>'});
let mark=null,follow=true;document.getElementById('follow').onclick=()=>{follow=true};map.on('dragstart',()=>{follow=false});
async function tick(){try{const r=await fetch('/track/'+tok+'.json',{cache:'no-store'});if(!r.ok){document.getElementById('age').textContent='This link has ended.';return}
const d=await r.json();document.getElementById('name').textContent='✈ '+d.name;
if(d.pts.length){const ll=d.pts.map(p=>[p[0],p[1]]);path.setLatLngs(ll);const p=d.pts[d.pts.length-1];
if(!mark)mark=L.marker([p[0],p[1]],{icon:icon(p[4]-45)}).addTo(map);else{mark.setLatLng([p[0],p[1]]);mark.setIcon(icon(p[4]-45))}
document.getElementById('alt').textContent=Math.round(p[2]).toLocaleString()+' ft';document.getElementById('gs').textContent=Math.round(p[3])+' kt';
document.getElementById('trk').textContent=String(Math.round(p[4])).padStart(3,'0')+'°';
const s=Math.round(d.now-p[5]);document.getElementById('age').textContent=(d.ended?'Flight ended · ':'')+'updated '+(s<60?s+' s':Math.round(s/60)+' min')+' ago';
if(follow)map.setView([p[0],p[1]],Math.max(map.getZoom(),11))}}catch(e){}}
tick();setInterval(tick,5000);
</script></body></html>"""


SIGN_PAGE = """<!doctype html><html><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Logbook signature</title><style>
body{font-family:system-ui,sans-serif;background:#0d1117;color:#e6edf3;margin:0;padding:16px;max-width:640px;margin:auto}
h1{font-size:20px}.card{background:#161b22;border:1px solid #30363d;border-radius:14px;padding:14px;margin:12px 0}
td{padding:3px 8px 3px 0;vertical-align:top}td:first-child{color:#8b949e}input{width:100%;box-sizing:border-box;padding:10px;margin:4px 0 10px;
border-radius:10px;border:1px solid #30363d;background:#0d1117;color:#e6edf3;font-size:16px}canvas{width:100%;height:180px;background:#fff;border-radius:10px;touch-action:none}
button{font-size:17px;padding:12px 18px;border-radius:12px;border:0;margin-top:10px}#go{background:#2f81f7;color:#fff;width:100%}#clr{background:#30363d;color:#e6edf3}
</style></head><body><h1>✈ Logbook entry to sign</h1><div class="card"><table id="t"></table></div>
<div class="card" id="f"><label>Instructor name</label><input id="n"><label>CFI certificate #</label><input id="c"><label>Expiration</label><input id="e" placeholder="MM/YYYY">
<label>Signature</label><canvas id="s"></canvas><button id="clr">Clear</button><button id="go">I certify this entry — sign</button></div>
<p id="done" style="display:none;font-size:18px">✓ Signed. Thank you — it is now in the student's logbook.</p>
<script>
const R=__REQ__;const T=document.getElementById('t');
const rows=[["Date",R.date],["Aircraft",(R.ac||"")+" "+(R.tail||"")],["Route",(R.from||"")+" → "+(R.to||"")+(R.route?" ("+R.route+")":"")],["Total",R.total],
["Dual received",R.dual],["PIC",R.pic],["Solo",R.solo],["Cross-country",R.xc],["Night",R.night],["Sim. instrument",R.inst],["Day / night landings",(R.dl||0)+" / "+(R.nl||0)],["Remarks",R.rem]];
for(const [k,v] of rows){if(v===undefined||v===""||v===0||v==="0")continue;const tr=document.createElement('tr');tr.innerHTML="<td>"+k+"</td><td></td>";tr.lastChild.textContent=v;T.appendChild(tr)}
document.getElementById('n').value=R.cfi||"";document.getElementById('c').value=R.cfin||"";document.getElementById('e').value=R.cfie||"";
if(R.done){document.getElementById('f').style.display='none';document.getElementById('done').style.display='block'}
const cv=document.getElementById('s');const x=cv.getContext('2d');function fit(){const r=cv.getBoundingClientRect();cv.width=r.width*2;cv.height=r.height*2;x.scale(2,2);x.lineWidth=2.4;x.lineCap='round';x.strokeStyle='#0b2a6b'}fit();
let d=false,any=false;function p(e){const r=cv.getBoundingClientRect();return[e.clientX-r.left,e.clientY-r.top]}
cv.onpointerdown=e=>{d=true;any=true;x.beginPath();const q=p(e);x.moveTo(...q);x.lineTo(q[0]+.1,q[1]);x.stroke()};cv.onpointermove=e=>{if(!d)return;x.lineTo(...p(e));x.stroke()};onpointerup=()=>d=false;
document.getElementById('clr').onclick=()=>{x.clearRect(0,0,cv.width,cv.height);any=false};
document.getElementById('go').onclick=async()=>{if(!any){alert('Please sign');return}
const b={name:document.getElementById('n').value,cert:document.getElementById('c').value,exp:document.getElementById('e').value,png:cv.toDataURL('image/png').split(',')[1]};
const r=await fetch(location.pathname,{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(b)});
if(r.ok){document.getElementById('f').style.display='none';document.getElementById('done').style.display='block'}else alert('Could not sign: '+r.status)};
</script></body></html>"""


class App:
    def __init__(self, home: str, port: int):
        os.makedirs(home, exist_ok=True)
        self.vault = Vault(home)
        self.auth = Auth(home)
        self.pdf_indexes = PdfIndexes(home)
        self.port = port
        self.cloud = CloudSync(self)
        self.converter = Converter(home)
        self.notes = Notes(home)
        self.signs = SignRequests(home)
        self.tracks = LiveTracks()
        self.assistant = Assistant(self.auth, self.cloud)
        self.charts = ChartMirror(home)


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "Khazanti/" + VERSION
    app: App = None  # set by make_server

    def log_message(self, fmt, *args):
        pass

    # ---- plumbing ----

    def _send(self, status, body: bytes = b"", ctype="application/json; charset=utf-8", headers=None):
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        for k, v in (headers or {}).items():
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def _json(self, obj, status=200, headers=None):
        self._send(status, json.dumps(obj, ensure_ascii=False).encode("utf-8"), headers=headers)

    def _error(self, status, msg):
        self._json({"error": msg}, status)

    def _notes_item(self, query):
        """The document notes belong to: by its id here, or by where it came from (a phone file sent here)."""
        q = urllib.parse.parse_qs(query or "")
        if "item" in q:
            return self.app.vault.item(q["item"][0])
        if "src" in q:
            return self.app.vault.by_source(q["src"][0])
        return None

    def _body(self, limit=1_000_000) -> dict:
        n = int(self.headers.get("Content-Length") or 0)
        if n <= 0:
            return {}
        if n > limit:
            raise ValueError("body too large")
        return json.loads(self.rfile.read(n).decode("utf-8") or "{}")

    def _token(self):
        h = self.headers.get("Authorization", "")
        if h.startswith("Bearer "):
            return h[7:].strip()
        q = urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query)
        if "t" in q:
            return q["t"][0]
        c = SimpleCookie(self.headers.get("Cookie", ""))
        if "kt" in c:
            return c["kt"].value
        return None

    def _authed(self) -> bool:
        return self.app.auth.valid(self._token())

    def _cookie(self, token):
        return {"Set-Cookie": f"kt={token}; Path=/; HttpOnly; SameSite=Strict; Max-Age=31536000"}

    # ---- routing ----

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        try:
            self._get()
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass

    def do_POST(self):
        try:
            self._post()
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            pass
        except (ValueError, KeyError) as e:
            self._error(400, str(e))

    def do_PUT(self):
        try:
            self._put()
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError, ConnectionError):
            pass
        except (ValueError, KeyError) as e:
            self._error(400, str(e))

    def _get(self):
        url = urllib.parse.urlsplit(self.path)
        path = url.path
        if path in ("/", "/index.html"):
            with open(resource("index.html"), "rb") as f:
                return self._send(200, f.read(), "text/html; charset=utf-8")
        if path.startswith("/track/"):
            # A live flight, public by its private link (no login: family and the instructor follow it).
            tok = path[7:]
            if tok.endswith(".json"):
                tr = self.app.tracks.get(tok[:-5])
                return self._json(tr) if tr is not None else self._error(404, "not found")
            if self.app.tracks.get(tok) is None:
                return self._send(404, b"This link is not valid or has ended.", "text/plain; charset=utf-8")
            return self._send(200, TRACK_PAGE.encode("utf-8"), "text/html; charset=utf-8")
        if path.startswith("/sign/"):
            r = self.app.signs.get(path[6:])
            if not r:
                return self._send(404, b"This link is not valid or has expired.", "text/plain; charset=utf-8")
            req = dict(r["entry"]); req["done"] = bool(r.get("done"))
            page = SIGN_PAGE.replace("__REQ__", json.dumps(req).replace("</", "<\\/"))
            return self._send(200, page.encode("utf-8"), "text/html; charset=utf-8")
        if path == "/api/status":
            return self._json({
                "app": "khazanti", "version": VERSION, "build": current_build(), "name": socket.gethostname(),
                "setup": self.app.auth.has_password, "authed": self._authed(),
            })
        if not self._authed():
            return self._error(401, "login required")
        if path == "/api/signreq":
            tok = (urllib.parse.parse_qs(url.query or "").get("token") or [""])[0]
            r = self.app.signs.get(tok)
            return self._json(r if r else {"error": "not found"}, 200 if r else 404)
        if path == "/api/update":
            latest = latest_release()
            mine = current_build()
            return self._json({
                "current": mine, "latest": latest["build"] if latest else None,
                # Only the Windows program replaces itself; a cloud server updates by its own timer.
                "available": bool(latest and mine and latest["build"] > mine and getattr(sys, "frozen", False)),
            })
        if path == "/api/cloud":
            return self._json(self.app.cloud.status())
        if path == "/api/rev":
            return self._json({"rev": self.app.vault.rev})
        if path == "/api/index":
            return self._json(self.app.vault.snapshot())
        if path == "/api/info":
            return self._json({
                "addresses": lan_addresses(), "port": self.app.port, "name": socket.gethostname(),
                "devices": self.app.auth.devices(), "me": self.app.auth.device_id(self._token()),
                "bytes": self.app.vault.total_bytes(), "count": len(self.app.vault.items),
                "home": self.app.vault.home,
            })
        if path.startswith("/api/pdfindex/"):
            item = self.app.vault.item(path[len("/api/pdfindex/"):])
            if item is None:
                return self._error(404, "not found")
            index = self.app.pdf_indexes.get(self.app.vault, item)
            return self._json(index if index is not None else {"working": True})
        if path.startswith("/api/charts/"):
            p = self.app.charts.path(path[len("/api/charts/"):])
            if p is None:
                return self._error(404, "not here")
            name = os.path.basename(p)
            return self._send_file({"name": name, "mime": "application/json" if name.endswith(".json") else "application/octet-stream"}, True, p)
        if path == "/api/ai/status":
            return self._json(self.app.assistant.status())
        if path == "/api/kv":
            name = (urllib.parse.parse_qs(url.query or "").get("name") or [""])[0]
            if not name:
                return self._error(400, "no name")
            return self._json(self.app.notes.get("kv-" + name))
        if path == "/api/notes":
            item = self._notes_item(url.query)
            if item is None:
                return self._error(404, "not found")
            return self._json(self.app.notes.get(item["id"]))
        if path.startswith("/api/pdf/"):
            item = self.app.vault.item(path[len("/api/pdf/"):])
            if item is None:
                return self._error(404, "not found")
            if not Converter.wants(item):
                return self._error(415, "not an office document")
            pdf = self.app.converter.pdf_for(self.app.vault, item)
            if pdf is None:
                return self._error(501, "no converter on this computer")
            name = os.path.splitext(item["name"])[0] + ".pdf"
            return self._send_file(dict(item, mime="application/pdf", name=name), False, pdf)
        if path.startswith("/api/file/"):
            item = self.app.vault.item(path[len("/api/file/"):])
            if item is None:
                return self._error(404, "not found")
            download = "download=1" in (url.query or "")
            return self._send_file(item, download)
        self._error(404, "not found")

    def _post(self):
        path = urllib.parse.urlsplit(self.path).path
        auth = self.app.auth
        vault = self.app.vault
        if path.startswith("/sign/"):
            b = self._body(limit=2_000_000)
            ok = self.app.signs.sign(path[6:], str(b.get("name", "")), str(b.get("cert", "")), str(b.get("exp", "")), str(b.get("png", "")))
            return self._json({"ok": ok}, 200 if ok else 409)
        if path in ("/api/setup", "/api/login"):
            body = self._body()
            pw = str(body.get("password", ""))
            if path == "/api/setup":
                if auth.has_password:
                    return self._error(409, "already set up")
                if len(pw) < 4:
                    return self._error(400, "password too short")
                if not auth.set_password(pw, only_if_unset=True):
                    return self._error(409, "already set up")
            else:
                wait = auth.wait_seconds()
                if wait:
                    return self._json({"error": "wait", "wait": wait}, 429)
                if not auth.check_password(pw):
                    wait = auth.wait_seconds()
                    return self._json({"error": "wrong password", "wait": wait}, 403)
            token = auth.new_token(str(body.get("device", "")) or "laptop")
            return self._json({"token": token}, headers=self._cookie(token))
        if not self._authed():
            return self._error(401, "login required")
        if path == "/api/kv":
            # Shared state that belongs to no file, such as the drawings on the
            # flight map; merged the same way as a document's notes.
            name = (urllib.parse.parse_qs(urllib.parse.urlsplit(self.path).query or "").get("name") or [""])[0]
            if not name:
                return self._error(400, "no name")
            return self._json(self.app.notes.put("kv-" + name, self._body(limit=20_000_000)))
        if path == "/api/notes":
            item = self._notes_item(urllib.parse.urlsplit(self.path).query)
            if item is None:
                return self._error(404, "not found")
            return self._json(self.app.notes.put(item["id"], self._body(limit=20_000_000)))
        body = self._body()
        if path == "/api/signreq":
            return self._json({"token": self.app.signs.new(body.get("entry") or {})})
        if path == "/api/track":
            return self._json({"token": self.app.tracks.post(body)})
        if path == "/api/cloud/selfupdate":
            # A cloud server fetches its newest program now (the same script its nightly timer runs).
            script = "/usr/local/bin/khazanti-update"
            if getattr(sys, "frozen", False) or not os.path.exists(script):
                return self._error(404, "not a cloud server")
            import subprocess as _sp
            _sp.Popen([script], stdout=_sp.DEVNULL, stderr=_sp.DEVNULL, start_new_session=True)
            return self._json({"ok": True})
        if path == "/api/logout":
            auth.revoke(auth.device_id(self._token()))
            return self._json({"ok": True}, headers={"Set-Cookie": "kt=; Path=/; Max-Age=0"})
        if path == "/api/folders":
            return self._json(vault.add_folder(body.get("name", ""), body.get("parent")))
        if path == "/api/rename":
            vault.rename(body.get("kind"), body["id"], body.get("name", ""))
            return self._json({"ok": True})
        if path == "/api/move":
            vault.move(body.get("kind"), body["id"], body.get("parent"))
            return self._json({"ok": True})
        if path == "/api/delete":
            vault.delete(body.get("kind"), body["id"])
            return self._json({"ok": True})
        if path == "/api/update/apply":
            latest = latest_release()
            if not latest:
                return self._error(502, "no update source reachable")
            try:
                apply_update(latest, self.app.port)
            except RuntimeError as e:
                return self._error(500, str(e))
            return self._json({"ok": True, "build": latest["build"]})
        if path == "/api/password":
            if not auth.check_password(str(body.get("old", ""))):
                return self._error(403, "wrong password")
            new = str(body.get("new", ""))
            if len(new) < 4:
                return self._error(400, "password too short")
            auth.set_password(new)
            return self._json({"ok": True})
        if path == "/api/ai":
            text = str(body.get("text", ""))
            if not text.strip() and not str(body.get("question", "")).strip():
                return self._error(400, "nothing to read")
            try:
                answer, engine = self.app.assistant.answer(str(body.get("mode", "ask")), text, str(body.get("question", "")))
            except Exception as e:
                return self._json({"error": "no assistant available", "detail": str(e)[:900]}, 503)
            return self._json({"answer": answer, "engine": engine})
        if path == "/api/ai/key":
            self.app.assistant.set_key(str(body.get("key", "")))
            return self._json(self.app.assistant.status())
        if path == "/api/cloud/link":
            try:
                self.app.cloud.connect(str(body.get("url", "")), str(body.get("password", "")))
            except ValueError as e:
                return self._error(400, str(e))
            return self._json(self.app.cloud.status())
        if path == "/api/cloud/unlink":
            self.app.cloud.stop()
            self.app.cloud.disconnect()
            return self._json({"ok": True})
        if path == "/api/cloud/start":
            self.app.cloud.start(bool(body.get("compress", True)), body.get("folder"))
            return self._json(self.app.cloud.status())
        if path == "/api/cloud/stop":
            self.app.cloud.stop()
            return self._json({"ok": True})
        if path == "/api/devices/revoke":
            if body.get("all"):
                auth.revoke_all()
            else:
                auth.revoke(str(body.get("id", "")))
            return self._json({"ok": True})
        self._error(404, "not found")

    def _put(self):
        url = urllib.parse.urlsplit(self.path)
        if url.path != "/api/upload":
            return self._error(404, "not found")
        if not self._authed():
            return self._error(401, "login required")
        q = urllib.parse.parse_qs(url.query)
        folder = (q.get("folder") or [None])[0] or None
        rel = (q.get("path") or q.get("name") or ["file"])[0].replace("\\", "/")
        parts = [p for p in rel.split("/") if p not in ("", ".", "..")]
        if not parts:
            return self._error(400, "no name")
        if len(parts) > 1:
            # A dropped directory: its folders are made inside the current one.
            folder = self.app.vault.folder_by_path(folder, parts[:-1])
        length = int(self.headers.get("Content-Length") or -1)
        if length < 0:
            return self._error(411, "length required")
        src = (q.get("src") or [None])[0]
        existing = self.app.vault.by_source(src)
        if existing is not None:
            # Already here from an earlier send: drain the body and keep the one we have.
            left = length
            while left > 0:
                chunk = self.rfile.read(min(CHUNK, left))
                if not chunk:
                    break
                left -= len(chunk)
            return self._json(existing)
        item = self.app.vault.add_upload(parts[-1], folder, self.rfile, length, src)
        self._json(item)

    def _send_file(self, item, download, path=None):
        path = path or self.app.vault.path_of(item)
        try:
            size = os.path.getsize(path)
        except OSError:
            return self._error(404, "file missing")
        start, end, status = 0, size - 1, 200
        rng = self.headers.get("Range", "")
        if rng.startswith("bytes="):
            spec = rng[6:].split(",")[0].strip()
            a, _, b = spec.partition("-")
            try:
                if a == "":
                    start, end = max(0, size - int(b)), size - 1
                else:
                    start = int(a)
                    end = min(int(b), size - 1) if b else size - 1
            except ValueError:
                start, end = 0, size - 1
            if start >= size or start > end:
                return self._send(416, b"", headers={"Content-Range": f"bytes */{size}"})
            status = 206
        quoted = urllib.parse.quote(item["name"])
        disp = "attachment" if download else "inline"
        self.send_response(status)
        self.send_header("Content-Type", item.get("mime") or "application/octet-stream")
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Disposition", f"{disp}; filename*=UTF-8''{quoted}")
        if status == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        if self.command == "HEAD":
            return
        with open(path, "rb") as f:
            f.seek(start)
            left = end - start + 1
            while left > 0:
                chunk = f.read(min(256 * 1024, left))
                if not chunk:
                    break
                self.wfile.write(chunk)
                left -= len(chunk)


def make_server(app: App) -> ThreadingHTTPServer:
    handler = type("BoundHandler", (Handler,), {"app": app})
    # On a cloud server the vault sits behind an HTTPS proxy and listens on
    # 127.0.0.1 only (KHAZANTI_BIND); on the laptop the phone reaches it directly.
    server = ThreadingHTTPServer((os.environ.get("KHAZANTI_BIND", "0.0.0.0"), app.port), handler)
    server.daemon_threads = True
    return server


def discovery_loop(port: int):
    """Answer the phone's "where is the laptop?" broadcast on the home network."""
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(("", DISCOVERY_PORT))
    except OSError:
        return
    reply = f"KHAZNATI {port} {socket.gethostname()}".encode("utf-8")
    while True:
        try:
            data, addr = s.recvfrom(256)
            if data.strip() == DISCOVER_MSG:
                s.sendto(reply, addr)
        except OSError:
            time.sleep(1)


def open_window(port: int):
    """Open the vault in an Edge app window (no browser bars), or the default browser."""
    url = f"http://127.0.0.1:{port}/"
    if os.name == "nt":
        import subprocess
        for base in (os.environ.get("ProgramFiles(x86)"), os.environ.get("ProgramFiles"), os.environ.get("LOCALAPPDATA")):
            if not base:
                continue
            edge = os.path.join(base, "Microsoft", "Edge", "Application", "msedge.exe")
            if os.path.exists(edge):
                subprocess.Popen([edge, f"--app={url}", "--window-size=1200,800"])
                return
    import webbrowser
    webbrowser.open(url)


def already_running(port: int) -> bool:
    try:
        with socket.create_connection(("127.0.0.1", port), timeout=0.5):
            return True
    except OSError:
        return False


def tray_icon_image():
    from PIL import Image, ImageDraw
    img = Image.new("RGBA", (64, 64), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle((4, 4, 60, 60), radius=14, fill=(26, 35, 126, 255))
    d.arc((20, 12, 44, 38), 180, 360, fill="white", width=5)
    d.line((22, 25, 22, 32), fill="white", width=5)
    d.line((42, 25, 42, 32), fill="white", width=5)
    d.rounded_rectangle((15, 30, 49, 52), radius=5, fill="white")
    d.ellipse((29, 36, 35, 42), fill=(26, 35, 126, 255))
    return img


def run_tray(server, port):
    """Keep running in the notification area so the phone can reach the vault."""
    import pystray
    menu = pystray.Menu(
        pystray.MenuItem("فتح خزنتي", lambda icon, item: open_window(port), default=True),
        pystray.MenuItem("إيقاف خزنتي", lambda icon, item: (server.shutdown(), icon.stop())),
    )
    pystray.Icon(APP_NAME, tray_icon_image(), "خزنتي", menu).run()


def running_build(port: int):
    """The build of the copy already serving on this port; None for builds too old to say."""
    import urllib.request
    try:
        with urllib.request.urlopen(f"http://127.0.0.1:{port}/api/status", timeout=3) as r:
            return json.loads(r.read().decode("utf-8")).get("build")
    except Exception:
        return None


def stop_older_copy(port: int) -> bool:
    """Ends the process listening on the port (an older copy of this program) and waits for the port."""
    import subprocess
    no_window = 0x08000000
    try:
        out = subprocess.run(["netstat", "-ano", "-p", "TCP"], capture_output=True, text=True,
                             creationflags=no_window, timeout=15).stdout
    except Exception:
        return False
    pids = set()
    for line in out.splitlines():
        parts = line.split()
        if len(parts) >= 5 and parts[1].endswith(f":{port}") and parts[3].upper() == "LISTENING":
            pids.add(parts[4])
    mine = {str(os.getpid()), str(os.getppid())}
    for pid in pids - mine:
        subprocess.run(["taskkill", "/F", "/T", "/PID", pid], capture_output=True, creationflags=no_window)
    for _ in range(40):
        if not already_running(port):
            return True
        time.sleep(0.25)
    return False


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("--headless", action="store_true", help="serve only: no window, no tray icon")
    ap.add_argument("--no-window", action="store_true", help="start in the tray without opening the window")
    ap.add_argument("--set-password", action="store_true", help="set the vault password from standard input, then exit")
    ap.add_argument("--port", type=int, default=int(os.environ.get("KHAZANTI_PORT", DEFAULT_PORT)))
    args = ap.parse_args(argv)

    if args.set_password:
        # For a server install: the password is set before anyone can reach the page.
        pw = sys.stdin.readline().strip()
        if len(pw) < 4:
            raise SystemExit("password too short")
        os.makedirs(data_home(), exist_ok=True)
        Auth(data_home()).set_password(pw)
        print("password set")
        return

    if already_running(args.port):
        other = running_build(args.port)
        mine = current_build()
        newer = os.name == "nt" and mine > 0 and (other is None or int(other) < mine)
        # A newer copy takes over from an older one still running, so opening
        # the downloaded program is enough; otherwise this just shows the window.
        if not (newer and stop_older_copy(args.port)):
            if not args.headless:
                open_window(args.port)
            return

    app = App(data_home(), args.port)
    server = make_server(app)
    threading.Thread(target=discovery_loop, args=(args.port,), daemon=True).start()
    if args.headless:
        if sys.stdout:  # absent in the windowed .exe
            print(f"Khazanti serving on port {args.port}, data in {app.vault.home}", flush=True)
        server.serve_forever()
        return
    threading.Thread(target=server.serve_forever, daemon=True).start()
    if not args.no_window:
        open_window(args.port)
    try:
        run_tray(server, args.port)
    except Exception:
        # No tray available: keep serving until the program is closed.
        while True:
            time.sleep(3600)


if __name__ == "__main__":
    main()
