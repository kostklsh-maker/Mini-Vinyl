#!/usr/bin/env python3
"""ClaudeClock companion: лимиты Claude и расход токенов -> часы GeekMagic с прошивкой ClaudeClock.

Работает на компьютере, где установлен Claude Code и выполнен вход (`claude auth login`).
Раз в пару минут:
  1. берёт ключ входа Claude Code из ~/.claude/.credentials.json (только читает, никуда не отправляет);
  2. спрашивает у Anthropic проценты лимитов (тот же адрес, что у команды /usage в Claude Code
     и у проекта TokenTV; он недокументированный и может измениться);
  3. считает токены по журналам Claude Code (~/.claude/projects/**/*.jsonl);
  4. отправляет часам по локальной сети только цифры: POST http://<часы>/api/claude.

Только стандартная библиотека Python 3.9+. Запуск:
  python claude_clock.py --print        показать, что уйдёт на часы, и выйти
  python claude_clock.py --find         найти часы в сети
  pythonw claude_clock.py               работать в фоне (так запускает автозагрузка)

Чтение лимитов основано на TokenTV (MIT, https://github.com/click6067-ship-it/token-tv).
"""

from __future__ import annotations

import argparse
import concurrent.futures
import datetime as dt
import ipaddress
import json
import logging
import os
import shutil
import socket
import subprocess
import sys
import time
from pathlib import Path
from urllib.error import HTTPError, URLError
from urllib.request import ProxyHandler, Request, build_opener, urlopen

__version__ = "1.0.0"
USAGE_URL = "https://api.anthropic.com/api/oauth/usage"
HEADERS = {"Accept": "application/json", "User-Agent": "claude-code/2.1.287", "anthropic-beta": "oauth-2025-04-20"}
HERE = Path(__file__).resolve().parent
DEFAULTS = {
    "clock": "",                    # IP часов, например "192.168.1.196"; пусто — искать в сети
    "token": "",                    # пароль, если задан на странице часов
    "interval_sec": 120,            # как часто обновлять
    "claude_home": "~/.claude",     # папка Claude Code
    "model_bars": ["fable", "opus", "sonnet"],   # какие лимиты по моделям показывать (по порядку, до двух)
    "count_cache_reads": True,      # считать ли чтение из кэша в «токены» (так считает ccusage)
    "refresh_with_cli": True,       # если ключ истёк — один раз запустить claude, чтобы он сам его обновил
}
LOCAL = build_opener(ProxyHandler({}))   # часы в локальной сети: мимо прокси
log = logging.getLogger("claude_clock")


# --------------------------------------------------------------------- настройки
def load_config(path: Path) -> dict:
    cfg = dict(DEFAULTS)
    if path.is_file():
        cfg.update(json.loads(path.read_text(encoding="utf-8")))
    return cfg


def save_config(path: Path, cfg: dict) -> None:
    path.write_text(json.dumps(cfg, ensure_ascii=False, indent=2), encoding="utf-8")


# --------------------------------------------------------------------- лимиты
class ClaudeError(Exception):
    """Текст для часов: коротко, по-русски (на экран влезает ~30 знаков)."""


def read_credentials(home: Path) -> dict:
    path = home / ".credentials.json"
    if not path.is_file():
        raise ClaudeError("нет входа в Claude Code")
    try:
        return json.loads(path.read_text(encoding="utf-8"))["claudeAiOauth"]
    except (ValueError, KeyError) as err:
        raise ClaudeError("не прочитать вход Claude Code") from err


def plan_label(creds: dict) -> str:
    sub = str(creds.get("subscriptionType") or "").lower()
    tier = str(creds.get("rateLimitTier") or "").lower()
    name = {"max": "Max", "pro": "Pro", "team": "Team", "enterprise": "Enterprise"}.get(sub, sub.title())
    for mult in ("20x", "5x"):
        if mult in tier:
            name += " " + mult
    return name[:15]


def refresh_with_cli(home: Path) -> None:
    """Ключ живёт несколько часов; обновляет его сам Claude Code. Запускаем его на секунду."""
    exe = shutil.which("claude") or shutil.which("claude.cmd")
    if not exe:
        raise ClaudeError("ключ истёк, нет команды claude")
    env = dict(os.environ)
    if home != Path("~/.claude").expanduser():
        env["CLAUDE_CONFIG_DIR"] = str(home)
    log.info("ключ истёк: запускаю claude, чтобы он обновил вход")
    subprocess.run([exe, "-p", "Reply only OK.", "--max-turns", "1"], env=env, timeout=90,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                   creationflags=getattr(subprocess, "CREATE_NO_WINDOW", 0))


def fetch_usage(token: str, url: str = USAGE_URL) -> dict:
    req = Request(url, headers={**HEADERS, "Authorization": "Bearer " + token})
    with urlopen(req, timeout=20) as resp:
        return json.load(resp)


def to_epoch(value) -> int:
    if value in (None, ""):
        return 0
    if isinstance(value, (int, float)):
        return int(value / 1000 if value > 1e12 else value)
    try:
        return int(dt.datetime.fromisoformat(str(value).replace("Z", "+00:00")).timestamp())
    except ValueError:
        return 0


def bar(label: str, window: dict | None) -> dict | None:
    if not isinstance(window, dict) or window.get("utilization") is None:
        return None
    return {"label": label, "pct": round(float(window["utilization"]), 1), "reset": to_epoch(window.get("resets_at"))}


def model_label(key: str) -> str:
    name = key.removeprefix("seven_day_")
    return {"opus": "Opus", "sonnet": "Sonnet", "fable": "Fable", "haiku": "Haiku"}.get(name, name.replace("_", " ").title())


def normalize_usage(usage: dict, wanted: list[str]) -> tuple[dict | None, list[dict]]:
    """five_hour -> сессия; seven_day -> неделя; seven_day_<модель> -> полоски моделей."""
    session = bar("сессия", usage.get("five_hour"))
    bars = [b for b in [bar("неделя", usage.get("seven_day"))] if b]
    models = {k: v for k, v in usage.items()
              if k.startswith("seven_day_") and "oauth" not in k and bar("x", v)}
    order = [f"seven_day_{w.lower()}" for w in wanted] + sorted(models)
    for key in dict.fromkeys(order):           # без повторов, в порядке предпочтения
        if key in models and len(bars) < 3:
            bars.append(bar(model_label(key), models[key]))
    return session, bars


# --------------------------------------------------------------------- токены из журналов Claude Code
class TokenCounter:
    """Читает журналы по мере дописывания: каждый файл — с места, где остановились в прошлый раз."""

    def __init__(self, home: Path, count_cache_reads: bool = True):
        self.root = home / "projects"
        self.cache_reads = count_cache_reads
        self.offsets: dict[Path, int] = {}
        self.entries: dict[str, tuple[float, int]] = {}   # id ответа -> (время, токены)

    def scan(self) -> None:
        if not self.root.is_dir():
            return
        horizon = time.time() - 36 * 3600
        for path in self.root.rglob("*.jsonl"):
            try:
                st = path.stat()
            except OSError:
                continue
            if st.st_mtime < horizon:
                continue
            start = self.offsets.get(path, 0)
            if st.st_size < start:
                start = 0                               # файл переписан
            if st.st_size == start:
                continue
            with path.open("rb") as f:
                f.seek(start)
                data = f.read()
            end = data.rfind(b"\n") + 1                 # недописанную строку дочитаем в следующий раз
            for line in data[:end].splitlines():
                self._line(line)
            self.offsets[path] = start + end
        cutoff = time.time() - 36 * 3600
        self.entries = {k: v for k, v in self.entries.items() if v[0] >= cutoff}

    def _line(self, raw: bytes) -> None:
        try:
            rec = json.loads(raw)
        except ValueError:
            return
        msg = rec.get("message") if isinstance(rec, dict) else None
        usage = msg.get("usage") if isinstance(msg, dict) else None
        if not isinstance(usage, dict):
            return
        ts = to_epoch(rec.get("timestamp"))
        if not ts:
            return
        n = sum(int(usage.get(k) or 0) for k in ("input_tokens", "output_tokens", "cache_creation_input_tokens"))
        if self.cache_reads:
            n += int(usage.get("cache_read_input_tokens") or 0)
        key = f"{msg.get('id')}:{rec.get('requestId')}" if msg.get("id") else f"{ts}:{len(self.entries)}"
        self.entries[key] = (ts, n)                     # один ответ пишется несколько раз — берём последний

    def since(self, t0: float) -> int:
        return sum(n for ts, n in self.entries.values() if ts >= t0)


def start_of_today() -> float:
    now = dt.datetime.now()
    return dt.datetime(now.year, now.month, now.day).timestamp()


# --------------------------------------------------------------------- часы
def post_to_clock(clock: str, payload: dict, token: str = "") -> None:
    body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
    headers = {"Content-Type": "application/json"}
    if token:
        headers["X-Token"] = token
    with LOCAL.open(Request(f"http://{clock}/api/claude", data=body, headers=headers), timeout=10) as r:
        r.read()


def probe(ip: str) -> str | None:
    try:
        with LOCAL.open(f"http://{ip}/api/info", timeout=0.8) as r:
            return ip if json.load(r).get("m") == "ClaudeClock" else None
    except (OSError, ValueError):
        return None


def find_clock() -> str | None:
    try:
        return socket.gethostbyname("claudeclock.local")   # mDNS (на Windows работает не всегда)
    except OSError:
        pass
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("10.255.255.255", 1))
        me = s.getsockname()[0]
    except OSError:
        return None
    finally:
        s.close()
    hosts = [str(h) for h in ipaddress.ip_network(me + "/24", strict=False).hosts()]
    with concurrent.futures.ThreadPoolExecutor(64) as pool:
        for found in pool.map(probe, hosts):
            if found:
                return found
    return None


# --------------------------------------------------------------------- цикл
class Companion:
    def __init__(self, cfg: dict, usage_url: str = USAGE_URL):
        self.cfg = cfg
        self.home = Path(cfg["claude_home"]).expanduser()
        self.tokens = TokenCounter(self.home, cfg["count_cache_reads"])
        self.usage_url = usage_url
        self.last_refresh = 0.0
        self.backoff_until = 0.0
        self.last_usage: tuple[dict | None, list[dict], str] | None = None

    def usage(self) -> tuple[dict | None, list[dict], str]:
        if time.time() < self.backoff_until and self.last_usage:
            return self.last_usage
        creds = read_credentials(self.home)
        expires = to_epoch(creds.get("expiresAt"))
        if expires and expires < time.time() + 60 and self._may_refresh():
            refresh_with_cli(self.home)
            creds = read_credentials(self.home)
        try:
            data = fetch_usage(creds["accessToken"], self.usage_url)
        except HTTPError as err:
            if err.code == 401 and self._may_refresh():
                refresh_with_cli(self.home)
                creds = read_credentials(self.home)
                data = fetch_usage(creds["accessToken"], self.usage_url)
            elif err.code == 401:
                raise ClaudeError("войдите в Claude Code заново") from err
            elif err.code == 429:
                wait = int(err.headers.get("Retry-After") or 300) if err.headers else 300
                self.backoff_until = time.time() + min(max(wait, 60), 1800)
                if self.last_usage:
                    return self.last_usage
                raise ClaudeError("Anthropic просит подождать") from err
            else:
                raise ClaudeError(f"Anthropic: ошибка {err.code}") from err
        except (URLError, socket.timeout) as err:
            raise ClaudeError("нет интернета") from err
        session, bars = normalize_usage(data, self.cfg["model_bars"])
        self.last_usage = (session, bars, plan_label(creds))
        return self.last_usage

    def _may_refresh(self) -> bool:
        if not self.cfg["refresh_with_cli"] or time.time() - self.last_refresh < 3600:
            return False
        self.last_refresh = time.time()
        return True

    def payload(self) -> dict:
        out: dict = {"v": 1, "error": ""}
        session = None
        try:
            session, bars, plan = self.usage()
            out.update(plan=plan, session=session or {"pct": None}, bars=bars)
        except ClaudeError as err:
            out.update(error=str(err), session={"pct": None}, bars=[])
        except Exception as err:  # noqa: BLE001 — сервис не должен падать
            log.exception("лимиты")
            out.update(error="ошибка, см. журнал", session={"pct": None}, bars=[])
            del err
        try:
            self.tokens.scan()
            out["tokens_today"] = self.tokens.since(start_of_today())
            start = (session["reset"] - 5 * 3600) if session and session.get("reset") else time.time() - 5 * 3600
            out["tokens_session"] = self.tokens.since(start)
        except OSError:
            log.exception("журналы Claude Code")
        return out


def main(argv: list[str] | None = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--config", default=str(HERE / "config.json"))
    ap.add_argument("--clock", help="IP часов (запомнится в config.json)")
    ap.add_argument("--print", action="store_true", help="показать данные и выйти, ничего не отправляя")
    ap.add_argument("--once", action="store_true", help="отправить один раз и выйти")
    ap.add_argument("--find", action="store_true", help="найти часы в сети")
    a = ap.parse_args(argv)

    logdir = Path(os.environ.get("LOCALAPPDATA") or Path.home() / ".cache") / "ClaudeClock"
    logdir.mkdir(parents=True, exist_ok=True)
    handlers = [logging.FileHandler(logdir / "log.txt", encoding="utf-8")]
    if sys.stderr and not sys.executable.lower().endswith("pythonw.exe"):
        handlers.append(logging.StreamHandler())
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(message)s", handlers=handlers)

    cfg_path = Path(a.config)
    cfg = load_config(cfg_path)
    if a.clock:
        cfg["clock"] = a.clock
        save_config(cfg_path, cfg)
    comp = Companion(cfg)

    if a.print:
        print(json.dumps(comp.payload(), ensure_ascii=False, indent=2))
        return 0
    if a.find or not cfg["clock"]:
        log.info("ищу часы в сети…")
        found = find_clock()
        if not found:
            log.error("часы не найдены: укажите адрес, например  --clock 192.168.1.196")
            return 1
        log.info("часы: %s", found)
        cfg["clock"] = found
        save_config(cfg_path, cfg)
        if a.find:
            return 0

    log.info("ClaudeClock companion %s → часы %s, каждые %s с", __version__, cfg["clock"], cfg["interval_sec"])
    fails = 0
    while True:
        data = comp.payload()
        try:
            post_to_clock(cfg["clock"], data, cfg.get("token", ""))
            fails = 0
            s = data.get("session") or {}
            log.info("отправлено: сессия %s%%, сегодня %s токенов%s", s.get("pct"), data.get("tokens_today"),
                     f", ошибка: {data['error']}" if data["error"] else "")
        except (OSError, HTTPError) as err:
            fails += 1
            log.warning("часы %s не отвечают: %s", cfg["clock"], err)
            if fails >= 5:                       # адрес мог смениться (DHCP)
                found = find_clock()
                if found and found != cfg["clock"]:
                    log.info("часы нашлись по новому адресу %s", found)
                    cfg["clock"] = found
                    save_config(cfg_path, cfg)
                fails = 0
        if a.once:
            return 0
        time.sleep(max(30, int(cfg["interval_sec"])))


if __name__ == "__main__":
    sys.exit(main())
