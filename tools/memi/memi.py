#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Memi debug CLI.

桌面端 Agent 的入口：通过 adb forward 连到 debug 包里的 loopback 调试桥，
执行 App 内部命令；`test begin/end` 负责整包快照与恢复。

只依赖 Python 标准库。日常用法：

    python tools/memi/memi.py doctor
    python tools/memi/memi.py test begin
    python tools/memi/memi.py chat send "今天好累" --json
    python tools/memi/memi.py test end
"""

from __future__ import annotations

import argparse
import base64
import datetime
import hashlib
import io
import json
import os
import re
import shlex
import shutil
import socket
import subprocess
import sys
import tarfile
import time
import urllib.error
import urllib.request
import uuid
import xml.etree.ElementTree as ET
from pathlib import Path

if hasattr(sys.stdout, "reconfigure"):
    sys.stdout.reconfigure(encoding="utf-8")
    sys.stderr.reconfigure(encoding="utf-8")

API_VERSION = 1
DEFAULT_PACKAGE = "com.memi.android"
DEFAULT_ACTIVITY = ".MainActivity"
STATE_DIR = Path(".memi")
SESSION_FILE = STATE_DIR / "sessions" / "current.json"
SNAPSHOT_DIR = STATE_DIR / "snapshots"
BRIDGE_TOKEN_PATH = "files/debug_bridge/token"
BRIDGE_PORT_PATH = "files/debug_bridge/port"
TEST_MODE_MARKER = "files/.debug_test_mode"
SNAPSHOT_PATHS = ["databases", "files", "shared_prefs"]

EXIT_CODES = {
    "BAD_REQUEST": 2,
    "UNAUTHORIZED": 6,
    "NOT_FOUND": 4,
    "CONFLICT": 5,
    "NOT_CONFIGURED": 4,
    "APP_STATE": 4,
    "TIMEOUT": 7,
    "INTERNAL": 8,
    "NO_ADB": 8,
    "NO_DEVICE": 8,
    "DEVICE": 8,
    "BRIDGE_DOWN": 8,
    "CLI_ERROR": 8,
}


class CliError(Exception):
    def __init__(self, message, code="CLI_ERROR", hint=None, details=None):
        super().__init__(message)
        self.message = message
        self.code = code
        self.hint = hint
        self.details = details
        self.exit_code = EXIT_CODES.get(code, 8)


def fail(message, code="CLI_ERROR", hint=None):
    raise CliError(message, code=code, hint=hint)


def log(message):
    print(message, file=sys.stderr)


def find_adb(explicit=None):
    candidates = [explicit, os.environ.get("ADB"), shutil.which("adb")]
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if sdk:
        name = "adb.exe" if os.name == "nt" else "adb"
        candidates.append(str(Path(sdk) / "platform-tools" / name))
    for candidate in candidates:
        if candidate and Path(candidate).exists():
            return str(candidate)
    fail(
        "找不到 adb",
        code="NO_ADB",
        hint="把 platform-tools 加进 PATH，或设置 ANDROID_HOME，或传 --adb",
    )


def adb_devices(adb):
    result = subprocess.run(
        [adb, "devices"],
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if result.returncode != 0:
        fail(f"adb devices 失败：{result.stderr.strip()}", code="DEVICE")
    devices = []
    for line in result.stdout.splitlines()[1:]:
        parts = line.split("\t")
        if len(parts) == 2 and parts[1].strip() == "device":
            devices.append(parts[0].strip())
    return devices


def free_local_port():
    sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    try:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]
    finally:
        sock.close()


def now_ms():
    return int(time.time() * 1000)


def sha256_bytes(data):
    return hashlib.sha256(data).hexdigest()


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def parse_bounds(value):
    match = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", value or "")
    if not match:
        return 0, 0, 0, 0
    return tuple(int(part) for part in match.groups())


def png_size(data):
    if len(data) >= 24 and data.startswith(b"\x89PNG"):
        width = int.from_bytes(data[16:20], "big")
        height = int.from_bytes(data[20:24], "big")
        return width, height
    return 0, 0


class Device:
    def __init__(self, adb, serial, package):
        self.adb = adb
        self.serial = serial
        self.package = package

    def run(self, args, input_bytes=None, timeout=120):
        command = [self.adb]
        if self.serial:
            command.extend(["-s", self.serial])
        command.extend(args)
        return subprocess.run(
            command,
            input=input_bytes,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=timeout,
        )

    def shell(self, command, timeout=120):
        return self.run(["shell", command], timeout=timeout)

    def run_as(self, command, timeout=120):
        script = (
            f"run-as {shlex.quote(self.package)} "
            f"sh -c {shlex.quote(command)}"
        )
        return self.shell(script, timeout=timeout)

    def run_as_checked(self, command, timeout=120):
        result = self.run_as(command, timeout=timeout)
        if result.returncode != 0:
            stderr = result.stderr.decode("utf-8", errors="replace").strip()
            fail(
                f"设备命令失败：{command}\n{stderr}",
                code="DEVICE",
                hint="确认 App 是 debuggable 的 debug 包，并且设备已解锁",
            )
        return result

    def exec_out(self, args, timeout=180):
        return self.run(["exec-out"] + args, timeout=timeout)

    def run_as_read(self, path, timeout=180):
        result = self.exec_out(["run-as", self.package, "cat", path], timeout=timeout)
        if result.returncode != 0:
            stderr = result.stderr.decode("utf-8", errors="replace").strip()
            fail(
                f"读不到 {path}：{stderr}",
                code="BRIDGE_DOWN",
                hint="先 memi start，确认 App 是 debug 包",
            )
        return result.stdout

    def run_as_write(self, path, data):
        """先 push 到 /data/local/tmp 再 cp；不可用时回退到二进制 stdin。"""
        name = f"memi_{uuid.uuid4().hex}.bin"
        remote = f"/data/local/tmp/{name}"
        local = STATE_DIR / "tmp" / name
        local.parent.mkdir(parents=True, exist_ok=True)
        local.write_bytes(data)
        try:
            pushed = self.run(["push", str(local), remote], timeout=180)
            if pushed.returncode == 0:
                copied = self.run_as(f"cp {remote} {shlex.quote(path)}", timeout=180)
                if copied.returncode == 0:
                    return
            fallback = self.run(
                ["shell", "-T", f"run-as {self.package} sh -c {shlex.quote('cat > ' + path)}"],
                input_bytes=data,
                timeout=180,
            )
            if fallback.returncode != 0:
                stderr = fallback.stderr.decode("utf-8", errors="replace").strip()
                fail(f"上传 {path} 失败：{stderr}", code="DEVICE")
        finally:
            self.run(["shell", f"rm -f {remote}"], timeout=30)
            try:
                local.unlink()
            except OSError:
                pass

    def force_stop(self):
        self.shell(f"am force-stop {shlex.quote(self.package)}")
        for _ in range(40):
            result = self.shell(f"pidof {shlex.quote(self.package)}")
            if result.returncode != 0 or not result.stdout.strip():
                return
            time.sleep(0.1)
        fail("App 进程没有退出", code="DEVICE")

    # ---- UI 驱动：adb 截图 / uiautomator 树 / 输入注入 ----

    def screencap(self):
        result = self.run(["exec-out", "screencap", "-p"], timeout=60)
        if result.returncode != 0 or not result.stdout.startswith(b"\x89PNG"):
            stderr = result.stderr.decode("utf-8", errors="replace").strip()
            fail(f"截图失败：{stderr}", code="DEVICE", hint="确认设备已解锁且屏幕亮着")
        return result.stdout

    def ui_xml(self):
        remote = "/sdcard/memi_ui.xml"
        self.shell(f"rm -f {remote}", timeout=10)
        last_error = ""
        for _ in range(2):
            result = self.shell(f"uiautomator dump --compressed {remote}", timeout=60)
            if result.returncode == 0:
                local = STATE_DIR / "tmp" / f"ui_{uuid.uuid4().hex}.xml"
                local.parent.mkdir(parents=True, exist_ok=True)
                try:
                    pulled = self.run(["pull", remote, str(local)], timeout=60)
                    if pulled.returncode == 0:
                        text = local.read_text(encoding="utf-8", errors="replace")
                        if "<hierarchy" in text:
                            return text
                    last_error = pulled.stderr.decode("utf-8", errors="replace").strip()
                finally:
                    try:
                        local.unlink()
                    except OSError:
                        pass
            else:
                last_error = result.stderr.decode("utf-8", errors="replace").strip()
            time.sleep(0.3)
        fail(f"读不到 UI 树：{last_error}", code="DEVICE", hint="确认设备已解锁；部分系统页面不允许 uiautomator")

    def ui_nodes(self):
        try:
            root = ET.fromstring(self.ui_xml())
        except ET.ParseError as error:
            fail(f"UI XML 解析失败：{error}", code="DEVICE")

        nodes = []

        def walk(element, parent, depth):
            attrs = element.attrib
            x1, y1, x2, y2 = parse_bounds(attrs.get("bounds", ""))
            index = len(nodes)
            nodes.append(
                {
                    "index": index,
                    "parent": parent,
                    "depth": depth,
                    "text": attrs.get("text", ""),
                    "desc": attrs.get("content-desc", ""),
                    "id": attrs.get("resource-id", ""),
                    "class": attrs.get("class", ""),
                    "package": attrs.get("package", ""),
                    "bounds": [x1, y1, x2, y2],
                    "center": [(x1 + x2) // 2, (y1 + y2) // 2],
                    "clickable": attrs.get("clickable") == "true",
                    "longClickable": attrs.get("long-clickable") == "true",
                    "scrollable": attrs.get("scrollable") == "true",
                    "enabled": attrs.get("enabled") != "false",
                    "selected": attrs.get("selected") == "true",
                    "password": attrs.get("password") == "true",
                }
            )
            for child in element.findall("node"):
                walk(child, index, depth + 1)

        for top in root.findall("node"):
            walk(top, None, 0)

        # 文本标签常常不可点击，但点它自己的中心仍会命中所在的可点击行；
        # 不要往上找「最近可点击祖先」——Compose 的整屏根节点也可能 clickable，
        # 那会把标题点成屏幕正中间。
        for node in nodes:
            node["tapCenter"] = node["center"]
            node["tapIndex"] = node["index"]
        return nodes

    def ui_screen(self):
        result = self.shell("wm size", timeout=30)
        text = result.stdout.decode("utf-8", errors="replace")
        match = re.search(r"Override size:\s*(\d+)x(\d+)", text) or re.search(
            r"Physical size:\s*(\d+)x(\d+)", text
        )
        width, height = (int(match.group(1)), int(match.group(2))) if match else (0, 0)
        density_result = self.shell("wm density", timeout=30)
        density_text = density_result.stdout.decode("utf-8", errors="replace")
        density_match = re.search(r"(?:Override|Physical) density:\s*(\d+)", density_text)
        return {
            "width": width,
            "height": height,
            "density": int(density_match.group(1)) if density_match else 0,
        }

    def ui_activity(self):
        for command in ("dumpsys activity activities", "dumpsys window windows"):
            result = self.shell(command, timeout=30)
            text = result.stdout.decode("utf-8", errors="replace")
            for line in text.splitlines():
                if "ResumedActivity" in line or "mCurrentFocus" in line:
                    match = re.search(r"([A-Za-z0-9_.]+)/([A-Za-z0-9_.$]+)", line)
                    if match:
                        return {"package": match.group(1), "activity": match.group(2), "raw": line.strip()}
        return {"package": "", "activity": "", "raw": ""}

    def ui_tap(self, x, y):
        if x < 0 or y < 0:
            fail("坐标不能为负", code="BAD_REQUEST")
        result = self.shell(f"input tap {int(x)} {int(y)}", timeout=30)
        if result.returncode != 0:
            fail("tap 失败", code="DEVICE")
        return {"x": int(x), "y": int(y)}

    def ui_swipe(self, x1, y1, x2, y2, duration_ms=300):
        result = self.shell(
            f"input swipe {int(x1)} {int(y1)} {int(x2)} {int(y2)} {int(duration_ms)}",
            timeout=30,
        )
        if result.returncode != 0:
            fail("swipe 失败", code="DEVICE")
        return {
            "from": [int(x1), int(y1)],
            "to": [int(x2), int(y2)],
            "durationMs": int(duration_ms),
        }

    def ui_key(self, key):
        key_map = {
            "back": "KEYCODE_BACK",
            "home": "KEYCODE_HOME",
            "enter": "KEYCODE_ENTER",
            "delete": "KEYCODE_DEL",
            "tab": "KEYCODE_TAB",
            "escape": "KEYCODE_ESCAPE",
        }
        code = key_map.get(key.lower(), key)
        result = self.shell(f"input keyevent {shlex.quote(str(code))}", timeout=30)
        if result.returncode != 0:
            fail(f"按键失败：{key}", code="DEVICE")
        return {"key": key}

    def ui_text(self, value):
        # `input text` 只稳定支持 ASCII；中文输入留给聊天/服务层命令。
        if any(ord(ch) > 127 for ch in value):
            log("提示：adb input text 对中文支持不稳定，建议用 chat send 或系统输入法")
        escaped = value.replace(" ", "%s")
        result = self.shell(f"input text {shlex.quote(escaped)}", timeout=30)
        if result.returncode != 0:
            fail("输入文本失败", code="DEVICE")
        return {"text": value}

    def ui_launch(self, activity=None):
        component = f"{self.package}/{activity or DEFAULT_ACTIVITY}"
        result = self.shell(f"am start -W -n {shlex.quote(component)}", timeout=60)
        output = (result.stdout + result.stderr).decode("utf-8", errors="replace").strip()
        if result.returncode != 0 or "Error" in output:
            fail(f"启动失败：{output}", code="DEVICE")
        return {"component": component, "output": output}

    def start(self):
        result = self.shell(
            f"am start -W -n {self.package}/{DEFAULT_ACTIVITY}",
            timeout=60,
        )
        output = (result.stdout + result.stderr).decode("utf-8", errors="replace")
        if result.returncode != 0 or "Error" in output:
            fail(f"启动 App 失败：{output.strip()}", code="DEVICE")

    def is_installed(self):
        result = self.shell(f"pm path {shlex.quote(self.package)}")
        return result.returncode == 0 and b"package:" in result.stdout

    def is_debuggable(self):
        return self.run_as("id").returncode == 0

    def token(self):
        return self.run_as_read(BRIDGE_TOKEN_PATH).decode("utf-8").strip()

    def bridge_port(self):
        raw = self.run_as_read(BRIDGE_PORT_PATH).decode("utf-8").strip()
        try:
            return int(raw)
        except ValueError:
            fail(f"bridge port 文件内容不合法：{raw!r}", code="BRIDGE_DOWN")

    def app_version(self):
        result = self.shell(f"dumpsys package {shlex.quote(self.package)}")
        text = result.stdout.decode("utf-8", errors="replace")
        version = re.search(r"versionName=([^\s]+)", text)
        code = re.search(r"versionCode=(\d+)", text)
        return (version.group(1) if version else "", code.group(1) if code else "")


class Bridge:
    def __init__(self, host_port, token):
        self.host_port = host_port
        self.token = token

    def request(self, method, path, body=None, timeout=30):
        data = None
        if body is not None:
            data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        request = urllib.request.Request(
            f"http://127.0.0.1:{self.host_port}{path}",
            data=data,
            method=method,
            headers={
                "Authorization": f"Bearer {self.token}",
                "Content-Type": "application/json; charset=utf-8",
            },
        )
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                raw = response.read()
        except urllib.error.HTTPError as error:
            raw = error.read()
        except (urllib.error.URLError, TimeoutError, ConnectionError) as error:
            fail(
                f"连不上调试桥：{error}",
                code="BRIDGE_DOWN",
                hint="先 memi start；确认 App 是 debug 包，且 adb forward 没被别的工具占用",
            )
        try:
            payload = json.loads(raw.decode("utf-8"))
        except (ValueError, UnicodeDecodeError):
            fail(f"调试桥返回了非 JSON 内容：{raw[:200]!r}", code="BRIDGE_DOWN")
        if not payload.get("ok"):
            error = payload.get("error") or {}
            raise CliError(
                error.get("message") or "命令失败",
                code=error.get("code") or "INTERNAL",
                hint=error.get("hint"),
                details=error.get("details"),
            )
        return payload

    def command(self, name, args=None, timeout=30):
        return self.request(
            "POST",
            "/v1/commands",
            {"name": name, "args": args or {}},
            timeout=timeout,
        )

    def health(self, timeout=10):
        return self.request("GET", "/v1/health", timeout=timeout)

    def capabilities(self, timeout=10):
        return self.request("GET", "/v1/capabilities", timeout=timeout)


class Session:
    def __init__(self, device):
        self.device = device
        self.host_port = None
        self.device_port = None
        self.token = None

    def connect(self, start=False, timeout=30):
        if start:
            self.device.start()
        if self.host_port is not None:
            self.device.run(["forward", "--remove", f"tcp:{self.host_port}"])
            self.host_port = None
        deadline = time.time() + timeout
        last_error = None
        while time.time() < deadline:
            host_port = None
            try:
                token = self.device.token()
                device_port = self.device.bridge_port()
                host_port = free_local_port()
                self.device.run(["forward", "--remove", f"tcp:{host_port}"])
                forwarded = self.device.run(
                    ["forward", f"tcp:{host_port}", f"tcp:{device_port}"]
                )
                if forwarded.returncode != 0:
                    stderr = forwarded.stderr.decode("utf-8", errors="replace")
                    fail(f"adb forward 失败：{stderr.strip()}", code="DEVICE")
                self.host_port = host_port
                self.device_port = device_port
                self.token = token
                bridge = Bridge(host_port, token)
                bridge.health()
                return bridge
            except CliError as error:
                last_error = error
                if host_port is not None:
                    self.device.run(["forward", "--remove", f"tcp:{host_port}"])
                time.sleep(0.5)
        raise last_error or CliError("调试桥没有就绪", code="BRIDGE_DOWN")

    def close(self):
        if self.host_port is not None:
            self.device.run(["forward", "--remove", f"tcp:{self.host_port}"])
            self.host_port = None


def resolve_serial(adb, explicit):
    devices = adb_devices(adb)
    if explicit:
        if explicit not in devices:
            fail(f"设备 {explicit} 不在线（在线：{devices}）", code="NO_DEVICE")
        return explicit
    env_serial = os.environ.get("ANDROID_SERIAL")
    if env_serial:
        if env_serial not in devices:
            fail(f"ANDROID_SERIAL={env_serial} 不在线（在线：{devices}）", code="NO_DEVICE")
        return env_serial
    if len(devices) == 1:
        return devices[0]
    if not devices:
        fail("没有在线设备", code="NO_DEVICE", hint="连 USB / 开 adb 调试后再试")
    fail(f"有多台设备，用 --serial 指定：{devices}", code="NO_DEVICE")


def read_session():
    if not SESSION_FILE.is_file():
        return None
    try:
        return json.loads(SESSION_FILE.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None


def write_session(session):
    SESSION_FILE.parent.mkdir(parents=True, exist_ok=True)
    SESSION_FILE.write_text(
        json.dumps(session, ensure_ascii=False, indent=2),
        encoding="utf-8",
    )


def clear_session():
    try:
        SESSION_FILE.unlink()
    except OSError:
        pass


def archive_members(data):
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:*") as archive:
        return [member.name.lstrip("./") for member in archive.getmembers()]


def key_file_hashes(data):
    wanted = {
        "databases/memi.db",
        "databases/memi_vec.db",
        "shared_prefs/memi_prefs.xml",
        "shared_prefs/memi_secure.xml",
    }
    hashes = {}
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:*") as archive:
        for member in archive.getmembers():
            name = member.name.lstrip("./")
            if name not in wanted or not member.isfile():
                continue
            extracted = archive.extractfile(member)
            if extracted is None:
                continue
            hashes[name] = sha256_bytes(extracted.read())
    return hashes


def print_json(payload):
    print(json.dumps(payload, ensure_ascii=False, indent=2))


def human_health(payload):
    data = payload.get("data", {})
    app = data.get("app", {})
    model = data.get("model", {})
    bridge = data.get("bridge", {})
    print(
        f"app      {app.get('packageName')} {app.get('versionName')} "
        f"({app.get('versionCode')}) {app.get('buildType')}"
    )
    print(f"device   {app.get('device')} sdk={app.get('sdkInt')} abi={app.get('abi')}")
    print(
        f"bridge   127.0.0.1:{bridge.get('port')} pid={data.get('pid')} "
        f"testMode={data.get('testMode')}"
    )
    print(
        f"model    {model.get('model')} host={model.get('baseUrlHost')} "
        f"configured={model.get('configured')} mode={model.get('mode')}"
    )
    print(f"tools    {data.get('tools', {}).get('mode')}  clock {data.get('clock', {}).get('mode')}")


def cmd_doctor(args, device, session):
    checks = []

    def add(name, ok, detail=""):
        checks.append({"name": name, "ok": bool(ok), "detail": detail})

    add("python>=3.9", sys.version_info >= (3, 9), sys.version.split()[0])
    add("adb", True, device.adb)
    add("device", True, device.serial)
    installed = device.is_installed()
    add("package", installed, device.package)
    debuggable = installed and device.is_debuggable()
    add("debuggable", debuggable, "run-as 可用" if debuggable else "需要 debug 包")
    if debuggable:
        tar = device.run_as("command -v tar")
        sha = device.run_as("command -v sha256sum")
        add("tar", tar.returncode == 0, tar.stdout.decode("utf-8", errors="replace").strip())
        add("sha256sum", sha.returncode == 0, sha.stdout.decode("utf-8", errors="replace").strip())
        add("test session", read_session() is None, "有未结束的 test begin" if read_session() else "无")
    health = None
    if installed and debuggable:
        try:
            bridge = session.connect(start=False, timeout=2.0)
            add("bridge", True, f"127.0.0.1:{session.host_port} -> {session.device_port}")
            data = bridge.health().get("data", {})
            add(
                "api version",
                data.get("apiVersion") == API_VERSION,
                f"app={data.get('apiVersion')} cli={API_VERSION}",
            )
        except CliError as error:
            add("bridge", False, error.message)
    ok = all(item["ok"] for item in checks)
    if args.json:
        print_json({"ok": ok, "checks": checks})
    else:
        for item in checks:
            mark = "OK  " if item["ok"] else "FAIL"
            print(f"[{mark}] {item['name']:<13} {item['detail']}")
    return 0 if ok else 1


def cmd_start(args, device, session):
    if not device.is_installed():
        fail(f"{device.package} 没安装", code="DEVICE", hint="./gradlew :androidApp:installDebug")
    if not device.is_debuggable():
        fail("当前包不是 debuggable", code="DEVICE", hint="安装 debug 包；release 包无法 run-as")
    device.start()
    bridge = session.connect(start=False)
    payload = bridge.health()
    if args.json:
        print_json(payload)
    else:
        human_health(payload)
    return 0


def cmd_stop(args, device, session):
    device.force_stop()
    if args.json:
        print_json({"ok": True, "data": {"stopped": True}})
    else:
        print("已停止")
    return 0


def cmd_status(args, device, session):
    installed = device.is_installed()
    debuggable = installed and device.is_debuggable()
    active = read_session()
    info = {
        "device": device.serial,
        "package": device.package,
        "installed": installed,
        "debuggable": debuggable,
        "testSession": active,
        "bridge": None,
    }
    if debuggable:
        try:
            bridge = session.connect(start=False, timeout=1.5)
            info["bridge"] = bridge.health().get("data")
        except CliError as error:
            info["bridge"] = {"error": error.message}
    if args.json:
        print_json({"ok": True, "data": info})
    else:
        print(f"device      {device.serial}")
        print(f"package     {device.package} installed={installed} debuggable={debuggable}")
        if active:
            print(f"test        ACTIVE {active.get('snapshot')} ({active.get('createdAt')})")
        else:
            print("test        idle")
        if info["bridge"] and "error" not in info["bridge"]:
            human_health({"data": info["bridge"]})
        else:
            print("bridge      not running (memi start)")
    return 0


def print_event(event):
    offset = event.get("offsetMs", 0) / 1000
    kind = event.get("type")
    if kind == "phase_changed":
        print(f"[{offset:5.1f}s] PHASE {event.get('phase')}")
    elif kind == "skill_activated":
        print(f"[{offset:5.1f}s] SKILL {event.get('skillName')}")
    elif kind == "memory_recalled":
        print(f"[{offset:5.1f}s] MEMORY recalled={event.get('count')}")
    elif kind == "turn_started":
        print(f"[{offset:5.1f}s] TURN planned={event.get('plannedBubbles')}")
    elif kind == "bubble_started":
        print(f"[{offset:5.1f}s] BUBBLE {event.get('index')}")
    elif kind == "bubble_committed":
        message = event.get("message") or {}
        print(f"[{offset:5.1f}s] BUBBLE {message.get('burstIndex')} {message.get('content')!r}")
    elif kind == "sticker_committed":
        print(f"[{offset:5.1f}s] STICKER")
    elif kind == "action_card_committed":
        print(f"[{offset:5.1f}s] CARD")
    elif kind == "confirmation_required":
        print(f"[{offset:5.1f}s] CONFIRM {event.get('prompt')}")
    elif kind == "turn_completed":
        print(
            f"[{offset:5.1f}s] DONE recalled={event.get('recalledCount')} "
            f"fallback={event.get('usedLocalFallback')}"
        )
    elif kind == "failed":
        print(f"[{offset:5.1f}s] FAILED {event.get('reason')}", file=sys.stderr)


def poll_job(bridge, job_id, timeout=180, on_event=None):
    deadline = time.time() + timeout
    after = 0
    events = []
    data = {}
    while True:
        if time.time() > deadline:
            fail(
                f"job {job_id} 超时",
                code="TIMEOUT",
                hint=f"memi jobs get {job_id}，或 memi chat cancel {job_id}",
            )
        payload = bridge.request(
            "GET",
            f"/v1/jobs/{job_id}?afterSeq={after}&waitMs=15000",
            timeout=25,
        )
        data = payload.get("data", {})
        batch = data.get("events", [])
        for event in batch:
            events.append(event)
            if on_event:
                on_event(event)
        after += len(batch)
        if data.get("status") != "RUNNING":
            return data, events


def cmd_chat_send(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    command_args = {"text": args.text}
    if args.session:
        command_args["sessionId"] = args.session
    payload = bridge.command("chat.send", command_args, timeout=30)
    data = payload.get("data", {})
    job_id = data.get("jobId")
    if not job_id:
        fail("chat.send 没有返回 jobId", code="INTERNAL")
    if args.no_wait:
        print_json({"ok": True, "data": data})
        return 0
    on_event = None if args.json else print_event
    job, events = poll_job(bridge, job_id, timeout=args.timeout, on_event=on_event)
    result = job.get("result") or {}
    if args.json:
        print_json(
            {
                "ok": True,
                "data": {
                    "jobId": job_id,
                    "sessionId": data.get("sessionId"),
                    "status": job.get("status"),
                    "events": events,
                    "result": result,
                },
            }
        )
    else:
        if result.get("failed"):
            print(f"失败：{result.get('reason')}", file=sys.stderr)
        else:
            print(f"完成 turn={result.get('turnId')} recalled={result.get('recalledCount')}")
    if job.get("status") == "CANCELLED":
        return 5
    if job.get("status") == "FAILED":
        return 8
    return 4 if result.get("failed") else 0


def cmd_state(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    payload = bridge.command("app.state", timeout=30)
    if args.json:
        print_json(payload)
        return 0
    data = payload.get("data", {})
    persona = data.get("persona", {})
    core = persona.get("core", {})
    state = persona.get("state", {})
    growth = persona.get("growth", {})
    counts = data.get("counts", {})
    settings = data.get("settings", {})
    print(f"persona   {core.get('name')} mood={state.get('mood')} intimacy={state.get('intimacy')}")
    print(f"growth    v{growth.get('version')} promotions={growth.get('promotions')}")
    print(
        f"counts    sessions={counts.get('sessions')} messages={counts.get('messages')} "
        f"memories={counts.get('memories')} goals={counts.get('goals')} "
        f"vectors={counts.get('vectors')}"
    )
    print(
        f"model     {settings.get('model')} host={settings.get('baseUrlHost')} "
        f"hasKey={settings.get('hasApiKey')}"
    )
    print(f"testMode  {data.get('testMode')}")
    return 0


def cmd_logs(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    command_args = {}
    if args.level:
        command_args["level"] = args.level
    if args.event:
        command_args["event"] = args.event
    if args.query:
        command_args["query"] = args.query
    if args.since:
        command_args["since"] = args.since
    if args.limit:
        command_args["limit"] = args.limit
    payload = bridge.command("diagnostics.logs", command_args, timeout=30)
    if args.json:
        print_json(payload)
        return 0
    for entry in (payload.get("data", {}) or {}).get("entries", []):
        stamp = time.strftime("%H:%M:%S", time.localtime(entry.get("timestamp", 0) / 1000))
        message = entry.get("message") or ""
        print(f"{stamp} {entry.get('level'):<5} {entry.get('event')} {message}")
    return 0


def cmd_traces(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.trace_id:
        payload = bridge.command("traces.get", {"id": args.trace_id}, timeout=30)
        if args.json:
            print_json(payload)
        else:
            print_json(payload)
        return 0
    command_args = {}
    if args.label:
        command_args["label"] = args.label
    if args.limit:
        command_args["limit"] = args.limit
    if args.full:
        command_args["includeContent"] = True
    payload = bridge.command("traces.list", command_args, timeout=30)
    if args.json:
        print_json(payload)
        return 0
    for trace in (payload.get("data", {}) or {}).get("traces", []):
        stamp = time.strftime("%H:%M:%S", time.localtime(trace.get("createdAt", 0) / 1000))
        print(
            f"{stamp} {trace.get('label'):<11} {trace.get('model')} "
            f"prompt={trace.get('promptChars')} out={trace.get('rawOutputChars')} "
            f"ttft={trace.get('ttftMs')} total={trace.get('totalMs')}ms "
            f"err={trace.get('errorType')}"
        )
        if args.full and trace.get("rawOutput"):
            print(f"  output: {trace.get('rawOutput')[:400]!r}")
    return 0


def cmd_data_dump(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    command_args = {}
    if args.only:
        command_args["collections"] = [item.strip() for item in args.only.split(",") if item.strip()]
    if args.limit:
        command_args["limit"] = args.limit
    if args.session:
        command_args["sessionId"] = args.session
    payload = bridge.command("data.dump", command_args, timeout=60)
    if args.out:
        path = Path(args.out)
        path.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
        print(f"已写入 {path}")
        return 0
    print_json(payload)
    return 0


def cmd_reset(args, device, session):
    if args.hard:
        if read_session():
            fail("测试会话内不要用 --hard；先 memi test end", code="CONFLICT")
        device.shell(f"pm clear {shlex.quote(device.package)}")
        device.start()
        bridge = session.connect(start=False, timeout=20)
        payload = bridge.health()
        if args.json:
            print_json({"ok": True, "data": payload.get("data")})
        else:
            human_health(payload)
        return 0
    bridge = session.connect(start=False, timeout=10)
    payload = bridge.command("test.reset", {"keepSettings": True}, timeout=60)
    if not args.no_restart:
        device.force_stop()
        device.start()
        time.sleep(0.5)
        session.connect(start=False, timeout=20)
    if args.json:
        print_json(payload)
    else:
        print("已软清空业务数据（设置/Key/技能保留）")
    return 0


def cmd_jobs(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.jobs_command == "list":
        payload = bridge.command("jobs.list", timeout=20)
        if args.json:
            print_json(payload)
        else:
            for job in (payload.get("data", {}) or {}).get("jobs", []):
                print(f"{job.get('jobId')} {job.get('status'):<9} {job.get('command')}")
        return 0
    if args.jobs_command == "get":
        payload = bridge.request("GET", f"/v1/jobs/{args.job_id}?afterSeq=0&waitMs=0", timeout=30)
        print_json(payload)
        return 0
    if args.jobs_command == "cancel":
        payload = bridge.request("POST", f"/v1/jobs/{args.job_id}/cancel", {}, timeout=30)
        print_json(payload)
        return 0
    fail("未知 jobs 子命令", code="BAD_REQUEST")


def parse_duration(text):
    match = re.fullmatch(r"(-?\d+(?:\.\d+)?)(ms|s|m|h|d)", text.strip())
    if not match:
        fail(f"时间长度格式不对：{text}（示例：500ms、30s、2h、3d）", code="BAD_REQUEST")
    value = float(match.group(1))
    unit = match.group(2)
    factor = {"ms": 1, "s": 1000, "m": 60_000, "h": 3_600_000, "d": 86_400_000}[unit]
    return int(value * factor)


def parse_time(text):
    normalized = text.strip().replace("Z", "+00:00")
    try:
        parsed = datetime.datetime.fromisoformat(normalized)
    except ValueError:
        fail(f"时间格式不对：{text}（ISO 8601，例如 2026-12-05T10:00:00+08:00）", code="BAD_REQUEST")
    if parsed.tzinfo is None:
        parsed = parsed.astimezone()
    return int(parsed.timestamp() * 1000)


def cmd_model_mock(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.off:
        config = {"enabled": False}
    else:
        if not args.file:
            fail("需要 --file，或用 --off 关闭", code="BAD_REQUEST")
        try:
            config = json.loads(Path(args.file).read_text(encoding="utf-8"))
        except (OSError, ValueError) as error:
            fail(f"读不了 Mock 脚本：{error}", code="BAD_REQUEST")
        config.setdefault("enabled", True)
        if args.strict:
            config["strict"] = True
    payload = bridge.command("model.mock", config, timeout=30)
    if args.json:
        print_json(payload)
    else:
        data = payload.get("data", {})
        print(f"mock enabled={data.get('enabled')} strict={data.get('strict')} queues={data.get('queues')}")
    return 0


def cmd_model_requests(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    payload = bridge.command("model.requests", {"limit": args.limit}, timeout=30)
    if args.json:
        print_json(payload)
        return 0
    data = payload.get("data", {})
    print(f"misses={data.get('misses')}")
    for request in data.get("requests", []):
        print(
            f"{request.get('label'):<18} matched={request.get('matched')} "
            f"prompt={request.get('promptChars')} temp={request.get('temperature')}"
        )
    return 0


def cmd_time(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.time_command == "set":
        if args.at and args.offset:
            fail("--at 与 --offset 只能选一个", code="BAD_REQUEST")
        if args.at:
            body = {"mode": "fixed", "atMs": parse_time(args.at)}
        elif args.offset:
            body = {"mode": "offset", "offsetMs": parse_duration(args.offset)}
        else:
            fail("time set 需要 --at 或 --offset", code="BAD_REQUEST")
        payload = bridge.command("time.set", body, timeout=20)
    elif args.time_command == "advance":
        payload = bridge.command("time.advance", {"byMs": parse_duration(args.by)}, timeout=20)
    elif args.time_command == "reset":
        payload = bridge.command("time.reset", timeout=20)
    else:
        fail("未知 time 子命令", code="BAD_REQUEST")
    if args.json:
        print_json(payload)
    else:
        data = payload.get("data", {})
        print(f"clock mode={data.get('mode')} now={data.get('now')} offsetMs={data.get('offsetMs')}")
    return 0


def load_json_file(path):
    try:
        value = json.loads(Path(path).read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        fail(f"读不了 JSON：{error}", code="BAD_REQUEST")
    if isinstance(value, list):
        return {"items": value}
    if isinstance(value, dict):
        return value
    fail("JSON 必须是对象或数组", code="BAD_REQUEST")


def run_group(args, bridge, name, body=None, timeout=60, follow_job=False):
    payload = bridge.command(name, body or {}, timeout=timeout)
    if follow_job:
        data = payload.get("data", {})
        job_id = data.get("jobId")
        if job_id:
            job, events = poll_job(bridge, job_id, timeout=args.timeout if hasattr(args, "timeout") else 180)
            payload = {
                "ok": True,
                "data": {
                    "jobId": job_id,
                    "status": job.get("status"),
                    "events": events,
                    "result": job.get("result"),
                },
            }
    if args.json:
        print_json(payload)
    else:
        print_json(payload.get("data", payload))
    return 0


def cmd_memory(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.memory_command == "list":
        body = {}
        if args.status:
            body["status"] = args.status
        if args.layer:
            body["layer"] = args.layer
        if args.limit:
            body["limit"] = args.limit
        return run_group(args, bridge, "memory.list", body)
    if args.memory_command == "seed":
        return run_group(args, bridge, "memory.seed", load_json_file(args.file), timeout=120)
    if args.memory_command == "recall":
        return run_group(
            args,
            bridge,
            "memory.recall",
            {"text": args.text, "limit": args.limit},
            timeout=60,
        )
    if args.memory_command == "delete":
        return run_group(args, bridge, "memory.delete", {"ids": args.ids}, timeout=60)
    if args.memory_command == "update":
        body = {"id": args.id}
        if args.content is not None:
            body["content"] = args.content
        if args.importance is not None:
            body["importance"] = args.importance
        if args.status is not None:
            body["status"] = args.status
        return run_group(args, bridge, "memory.update", body)
    if args.memory_command == "maintenance":
        body = {"force": not args.no_force}
        if args.session:
            body["sessionId"] = args.session
        return run_group(args, bridge, "memory.maintenance", body, follow_job=True)
    fail("未知 memory 子命令", code="BAD_REQUEST")


def cmd_vectors(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.vectors_command == "status":
        return run_group(args, bridge, "vectors.status")
    if args.vectors_command == "rebuild":
        return run_group(args, bridge, "vectors.rebuild", timeout=120)
    fail("未知 vectors 子命令", code="BAD_REQUEST")


def cmd_persona(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.persona_command == "get":
        return run_group(args, bridge, "persona.get", {"history": args.history})
    if args.persona_command == "set":
        body = {}
        for key, value in (
            ("name", args.name),
            ("avatarId", args.avatar),
            ("mood", args.mood),
            ("intimacy", args.intimacy),
            ("growthStage", args.stage),
        ):
            if value is not None:
                body[key] = value
        if not body:
            fail("至少给一个要改的字段", code="BAD_REQUEST")
        return run_group(args, bridge, "persona.set", body)
    fail("未知 persona 子命令", code="BAD_REQUEST")


def cmd_growth(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    return run_group(args, bridge, "growth.evaluate")


def cmd_goals(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.goals_command == "list":
        return run_group(args, bridge, "goals.list")
    if args.goals_command == "seed":
        return run_group(args, bridge, "goals.seed", load_json_file(args.file), timeout=120)
    if args.goals_command == "complete":
        return run_group(args, bridge, "goals.complete", {"id": args.id})
    if args.goals_command == "sanitize":
        return run_group(args, bridge, "goals.sanitize", timeout=60)
    if args.goals_command == "set-status":
        return run_group(
            args,
            bridge,
            "goals.setStatus",
            {"id": args.id, "status": args.set_status.upper()},
        )
    fail("未知 goals 子命令", code="BAD_REQUEST")


def cmd_intentions(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.intentions_command == "list":
        return run_group(args, bridge, "intentions.list")
    if args.intentions_command == "seed":
        return run_group(
            args,
            bridge,
            "intentions.seed",
            load_json_file(args.file),
            timeout=120,
        )
    if args.intentions_command == "set-status":
        return run_group(
            args,
            bridge,
            "intentions.setStatus",
            {"id": args.id, "status": args.intentions_status.upper()},
        )
    fail("未知 intentions 子命令", code="BAD_REQUEST")


def cmd_proactive(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.proactive_command == "scan":
        return run_group(args, bridge, "proactive.scan", timeout=60)
    if args.proactive_command == "list":
        body = {"status": args.status} if args.status else {}
        return run_group(args, bridge, "proactive.list", body)
    if args.proactive_command == "set-status":
        return run_group(
            args,
            bridge,
            "proactive.setStatus",
            {"id": args.id, "status": args.proactive_status.upper()},
        )
    fail("未知 proactive 子命令", code="BAD_REQUEST")


def cmd_recollections(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.recollections_command == "list":
        return run_group(args, bridge, "recollections.list")
    if args.recollections_command == "generate":
        return run_group(args, bridge, "recollections.generate", follow_job=True)
    fail("未知 recollections 子命令", code="BAD_REQUEST")


def cmd_audits(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.audits_command != "list":
        fail("未知 audits 子命令", code="BAD_REQUEST")
    return run_group(args, bridge, "audits.list", {"limit": args.limit})


def cmd_timers(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.timers_command == "list":
        return run_group(args, bridge, "timers.list")
    if args.timers_command == "cancel-all":
        return run_group(args, bridge, "timers.cancelAll", timeout=60)
    fail("未知 timers 子命令", code="BAD_REQUEST")


def cmd_cards(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.cards_command == "list":
        body = {"limit": args.limit}
        if args.state:
            body["state"] = args.state
        return run_group(args, bridge, "cards.list", body)
    if args.cards_command == "confirm":
        return run_group(args, bridge, "cards.confirm", {"messageId": args.message_id}, timeout=60)
    if args.cards_command == "cancel":
        return run_group(args, bridge, "cards.cancel", {"messageId": args.message_id}, timeout=60)
    fail("未知 cards 子命令", code="BAD_REQUEST")


def cmd_skills(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.skills_command == "list":
        return run_group(args, bridge, "skills.list")
    if args.skills_command == "set":
        return run_group(
            args,
            bridge,
            "skills.set",
            {"id": args.id, "enabled": args.enabled},
        )
    if args.skills_command == "route":
        return run_group(args, bridge, "skills.route", {"text": args.text}, timeout=60)
    fail("未知 skills 子命令", code="BAD_REQUEST")


def cmd_tools(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.tools_command == "mode":
        return run_group(args, bridge, "tools.mode", {"mode": args.mode})
    if args.tools_command == "mock-calendar":
        return run_group(
            args,
            bridge,
            "tools.mockCalendar",
            load_json_file(args.file),
            timeout=60,
        )
    if args.tools_command == "calls":
        return run_group(args, bridge, "tools.calls", {"limit": args.limit})
    if args.tools_command == "state":
        return run_group(args, bridge, "tools.state")
    fail("未知 tools 子命令", code="BAD_REQUEST")


def ui_match(node, text=None, desc=None, id_value=None, exact=False):
    def check(value, query):
        if not query:
            return True
        if exact:
            return value == query
        return query.lower() in value.lower()

    return (
        check(node.get("text", ""), text)
        and check(node.get("desc", ""), desc)
        and check(node.get("id", ""), id_value)
    )


def ui_find(nodes, text=None, desc=None, id_value=None, exact=False):
    for node in nodes:
        if ui_match(node, text=text, desc=desc, id_value=id_value, exact=exact):
            return node
    return None


def ui_node_label(node):
    return (
        node.get("text")
        or node.get("desc")
        or node.get("id")
        or node.get("class", "").rsplit(".", 1)[-1]
    )


def ui_resolve_target(device, args):
    if args.x is not None or args.y is not None:
        if args.x is None or args.y is None:
            fail("--x 和 --y 必须一起给", code="BAD_REQUEST")
        return None, (args.x, args.y)
    if not (
        getattr(args, "text", None)
        or getattr(args, "desc", None)
        or getattr(args, "id_value", None)
        or getattr(args, "index", None) is not None
    ):
        fail("给 --x/--y，或 --text/--desc/--id/--index", code="BAD_REQUEST")
    nodes = device.ui_nodes()
    if getattr(args, "index", None) is not None:
        index = args.index
        if index < 0 or index >= len(nodes):
            fail(f"节点下标越界：{index}（共 {len(nodes)} 个）", code="BAD_REQUEST")
        node = nodes[index]
    else:
        node = ui_find(
            nodes,
            text=getattr(args, "text", None),
            desc=getattr(args, "desc", None),
            id_value=getattr(args, "id_value", None),
            exact=getattr(args, "exact", False),
        )
        if node is None:
            fail(
                "UI 树里找不到目标",
                code="NOT_FOUND",
                hint="先跑 `memi ui tree --json` 看 text/desc/id，或改用 --x/--y",
            )
    return node, tuple(node["tapCenter"])


def cmd_ui(args, device, session):
    command = args.ui_command
    if command == "tree":
        nodes = device.ui_nodes()
        filtered = nodes
        if args.clickable:
            filtered = [node for node in filtered if node["clickable"]]
        if not args.all:
            filtered = [
                node
                for node in filtered
                if node["text"]
                or node["desc"]
                or node["id"]
                or node["clickable"]
                or node["scrollable"]
            ]
        if args.text or args.desc or args.id_value:
            filtered = [
                node
                for node in filtered
                if ui_match(
                    node,
                    text=args.text,
                    desc=args.desc,
                    id_value=args.id_value,
                    exact=args.exact,
                )
            ]
        filtered = filtered[: args.limit]
        payload = {
            "count": len(filtered),
            "total": len(nodes),
            "nodes": filtered,
        }
        if args.json:
            print_json(payload)
        else:
            for node in filtered:
                label = ui_node_label(node)
                flags = "".join(
                    [
                        "C" if node["clickable"] else "-",
                        "S" if node["scrollable"] else "-",
                        "P" if node["password"] else "-",
                    ]
                )
                print(
                    f"[{node['index']:>3}] {flags} {label!r}  "
                    f"center={tuple(node['center'])} bounds={tuple(node['bounds'])}"
                )
        return 0

    if command == "screenshot":
        data = device.screencap()
        output = Path(args.output) if args.output else (
            STATE_DIR / "screenshots" / f"ui-{int(time.time() * 1000)}.png"
        )
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_bytes(data)
        width, height = png_size(data)
        payload = {"path": str(output), "bytes": len(data), "width": width, "height": height}
        if args.json:
            print_json(payload)
        else:
            print(f"{output}  {width}x{height}  {len(data)} bytes")
        return 0

    if command == "dump":
        xml = device.ui_xml()
        output = Path(args.output) if args.output else (
            STATE_DIR / "ui" / f"ui-{int(time.time() * 1000)}.xml"
        )
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(xml, encoding="utf-8")
        payload = {"path": str(output), "bytes": len(xml.encode("utf-8"))}
        if args.json:
            print_json(payload)
        else:
            print(f"{output}  {payload['bytes']} bytes")
        return 0

    if command == "screen":
        payload = device.ui_screen()
        print_json(payload) if args.json else print(payload)
        return 0

    if command == "activity":
        payload = device.ui_activity()
        print_json(payload) if args.json else print(payload)
        return 0

    if command == "launch":
        payload = device.ui_launch(args.activity)
        print_json(payload) if args.json else print(payload)
        return 0

    if command in ("tap", "tap-text", "tap-desc"):
        if command == "tap-text":
            args.text = args.value
            args.desc = None
            args.id_value = None
            args.index = None
            args.x = None
            args.y = None
        elif command == "tap-desc":
            args.desc = args.value
            args.text = None
            args.id_value = None
            args.index = None
            args.x = None
            args.y = None
        node, (x, y) = ui_resolve_target(device, args)
        device.ui_tap(x, y)
        payload = {
            "x": x,
            "y": y,
            "node": ui_node_label(node) if node else None,
        }
        if args.json:
            print_json(payload)
        else:
            print(f"tap {x},{y}" + (f"  {payload['node']!r}" if payload["node"] else ""))
        return 0

    if command == "longpress":
        node, (x, y) = ui_resolve_target(device, args)
        duration = args.duration
        device.ui_swipe(x, y, x, y, duration)
        payload = {"x": x, "y": y, "durationMs": duration, "node": ui_node_label(node) if node else None}
        print_json(payload) if args.json else print(f"longpress {x},{y} {duration}ms")
        return 0

    if command == "swipe":
        payload = device.ui_swipe(args.x1, args.y1, args.x2, args.y2, args.duration)
        print_json(payload) if args.json else print(
            f"swipe {args.x1},{args.y1} -> {args.x2},{args.y2} {args.duration}ms"
        )
        return 0

    if command == "text":
        payload = device.ui_text(args.value)
        if args.enter:
            device.ui_key("enter")
            payload["enter"] = True
        print_json(payload) if args.json else print(payload)
        return 0

    if command == "key":
        payload = device.ui_key(args.key)
        print_json(payload) if args.json else print(payload)
        return 0

    if command == "back":
        payload = device.ui_key("back")
        print_json(payload) if args.json else print(payload)
        return 0

    if command == "home":
        payload = device.ui_key("home")
        print_json(payload) if args.json else print(payload)
        return 0

    if command == "scroll-to":
        if not (args.text or args.desc or args.id_value):
            fail("scroll-to 至少给 --text/--desc/--id", code="BAD_REQUEST")
        screen = device.ui_screen()
        width = screen["width"] or 1080
        height = screen["height"] or 1920
        start_y = int(height * 0.78)
        end_y = int(height * 0.28)
        started = time.time()
        matched = None
        for attempt in range(args.max_swipes + 1):
            matched = ui_find(
                device.ui_nodes(),
                text=args.text,
                desc=args.desc,
                id_value=args.id_value,
                exact=args.exact,
            )
            if matched is not None:
                payload = {
                    "found": True,
                    "swipes": attempt,
                    "elapsedMs": int((time.time() - started) * 1000),
                    "node": matched,
                }
                if args.json:
                    print_json(payload)
                else:
                    print(f"找到 {ui_node_label(matched)!r}（滑动 {attempt} 次）")
                return 0
            if attempt < args.max_swipes:
                device.ui_swipe(width // 2, start_y, width // 2, end_y, args.duration)
                time.sleep(0.3)
        fail(
            f"滑动 {args.max_swipes} 次仍没找到目标",
            code="NOT_FOUND",
            hint="用 `memi ui screenshot` 看一眼，或加大 --max-swipes",
        )

    if command == "wait":
        if not (args.text or args.desc or args.id_value):
            fail("wait 至少给 --text/--desc/--id", code="BAD_REQUEST")
        deadline = time.time() + args.timeout
        started = time.time()
        matched = None
        while True:
            try:
                nodes = device.ui_nodes()
            except CliError:
                nodes = []
            matched = ui_find(
                nodes,
                text=args.text,
                desc=args.desc,
                id_value=args.id_value,
                exact=args.exact,
            )
            ok = (matched is None) if args.absent else (matched is not None)
            if ok:
                payload = {
                    "found": matched is not None,
                    "absent": args.absent,
                    "elapsedMs": int((time.time() - started) * 1000),
                    "node": matched,
                }
                if args.json:
                    print_json(payload)
                else:
                    print("条件已满足" + (f"：{ui_node_label(matched)!r}" if matched else ""))
                return 0
            if time.time() >= deadline:
                fail(
                    f"等待 UI 超时（{args.timeout}s）",
                    code="TIMEOUT",
                    hint="先截图或 `memi ui tree --all` 确认页面已到",
                )
            time.sleep(args.interval)

    if command == "assert":
        if not (args.text or args.desc or args.id_value):
            fail("assert 至少给 --text/--desc/--id", code="BAD_REQUEST")
        nodes = device.ui_nodes()
        matched = ui_find(
            nodes,
            text=args.text,
            desc=args.desc,
            id_value=args.id_value,
            exact=args.exact,
        )
        ok = (matched is None) if args.absent else (matched is not None)
        if not ok:
            fail(
                "UI 断言失败",
                code="NOT_FOUND" if not args.absent else "APP_STATE",
                hint="先跑 `memi ui tree --json` 看当前页面",
            )
        payload = {
            "ok": True,
            "found": matched is not None,
            "absent": args.absent,
            "node": matched,
        }
        print_json(payload) if args.json else print("assert ok")
        return 0

    fail("未知 ui 子命令", code="BAD_REQUEST")


def cmd_sql(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    if args.sql_command == "query":
        body = {"sql": args.statement, "limit": args.limit}
        if args.params:
            try:
                parsed = json.loads(args.params)
            except ValueError as error:
                fail(f"--params 不是合法 JSON：{error}", code="BAD_REQUEST")
            if not isinstance(parsed, list):
                fail("--params 必须是数组", code="BAD_REQUEST")
            body["params"] = [str(item) for item in parsed]
        payload = bridge.command("sql.query", body, timeout=30)
    elif args.sql_command == "tables":
        payload = bridge.command("sql.tables", {}, timeout=30)
    elif args.sql_command == "schema":
        payload = bridge.command("sql.schema", {"table": args.table}, timeout=30)
    else:
        fail("未知 sql 子命令", code="BAD_REQUEST")
    if args.json:
        print_json(payload)
    else:
        print_sql_table(payload.get("data", {}))
    return 0


def print_sql_table(data):
    columns = data.get("columns", [])
    rows = data.get("rows", [])
    if not columns:
        print_json(data)
        return
    widths = [len(str(column)) for column in columns]
    for row in rows:
        for index, column in enumerate(columns):
            widths[index] = max(widths[index], len(scalar_text(row.get(column))))
    print("  ".join(str(column).ljust(widths[index]) for index, column in enumerate(columns)))
    print("  ".join("-" * width for width in widths))
    for row in rows:
        print("  ".join(scalar_text(row.get(column)).ljust(widths[index]) for index, column in enumerate(columns)))
    print(f"({data.get('rowCount', len(rows))} rows" + (", truncated" if data.get("truncated") else "") + ")")


def scalar_text(value):
    if value is None:
        return "NULL"
    if isinstance(value, (dict, list)):
        return json.dumps(value, ensure_ascii=False)
    return str(value)


# ---- 场景断言 ----

def json_path(value, path):
    if not path:
        return value
    current = value
    for part in str(path).split("."):
        if isinstance(current, list):
            try:
                current = current[int(part)]
            except (ValueError, IndexError):
                fail(f"场景路径越界：{path}", code="BAD_REQUEST")
        elif isinstance(current, dict):
            if part not in current:
                fail(f"场景路径不存在：{path}", code="BAD_REQUEST")
            current = current[part]
        else:
            fail(f"场景路径无法继续：{path}", code="BAD_REQUEST")
    return current


def payload_path(payload, path):
    if not path:
        return payload
    if path.startswith(("ok", "error", "data")):
        return json_path(payload, path)
    return json_path(payload.get("data", {}), path)


def json_contains(actual, expected):
    if isinstance(expected, dict):
        if not isinstance(actual, dict):
            return False
        return all(key in actual and json_contains(actual[key], value) for key, value in expected.items())
    if isinstance(expected, list):
        if not isinstance(actual, list):
            return False
        return all(any(json_contains(item, wanted) for item in actual) for wanted in expected)
    if isinstance(expected, str) and isinstance(actual, str):
        return expected in actual
    return actual == expected


def scenario_ui_step(device, step):
    action = step.get("action")
    if action in ("tap-text", "tap-desc", "tap"):
        text = step.get("value") if action == "tap-text" else step.get("text")
        desc = step.get("value") if action == "tap-desc" else step.get("desc")
        id_value = step.get("id")
        index = step.get("index")
        if action == "tap" and step.get("x") is not None and step.get("y") is not None:
            device.ui_tap(step["x"], step["y"])
            return {"action": action, "x": step["x"], "y": step["y"]}
        nodes = device.ui_nodes()
        if index is not None:
            if index < 0 or index >= len(nodes):
                fail(f"场景节点越界：{index}", code="BAD_REQUEST")
            node = nodes[index]
        else:
            node = ui_find(nodes, text=text, desc=desc, id_value=id_value, exact=step.get("exact", False))
        if node is None:
            fail(f"场景找不到 UI 目标：{step}", code="NOT_FOUND")
        x, y = node["center"]
        device.ui_tap(x, y)
        return {"action": action, "x": x, "y": y, "node": ui_node_label(node)}
    if action in ("wait", "assert"):
        deadline = time.time() + float(step.get("timeout", 10))
        while True:
            nodes = device.ui_nodes()
            node = ui_find(
                nodes,
                text=step.get("text"),
                desc=step.get("desc"),
                id_value=step.get("id"),
                exact=step.get("exact", False),
            )
            ok = (node is None) if step.get("absent") else (node is not None)
            if ok:
                return {"action": action, "found": node is not None, "node": node}
            if action == "assert" or time.time() >= deadline:
                fail(f"场景 UI {action} 失败：{step}", code="NOT_FOUND" if not step.get("absent") else "APP_STATE")
            time.sleep(float(step.get("interval", 0.3)))
    if action == "scroll-to":
        screen = device.ui_screen()
        width, height = screen["width"] or 1080, screen["height"] or 1920
        for attempt in range(int(step.get("maxSwipes", 6)) + 1):
            node = ui_find(
                device.ui_nodes(),
                text=step.get("text"),
                desc=step.get("desc"),
                id_value=step.get("id"),
                exact=step.get("exact", False),
            )
            if node is not None:
                return {"action": action, "found": True, "swipes": attempt, "node": node}
            device.ui_swipe(width // 2, int(height * 0.78), width // 2, int(height * 0.28), int(step.get("duration", 800)))
            time.sleep(0.3)
        fail("场景 scroll-to 没找到目标", code="NOT_FOUND")
    if action == "swipe":
        return device.ui_swipe(step["x1"], step["y1"], step["x2"], step["y2"], int(step.get("duration", 300)))
    if action == "text":
        payload = device.ui_text(step["value"])
        if step.get("enter"):
            device.ui_key("enter")
        return payload
    if action == "key":
        return device.ui_key(step["key"])
    if action in ("back", "home"):
        return device.ui_key(action)
    if action == "launch":
        return device.ui_launch(step.get("activity"))
    if action == "screenshot":
        data = device.screencap()
        output = Path(step.get("output") or STATE_DIR / "screenshots" / f"scenario-{int(time.time() * 1000)}.png")
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_bytes(data)
        return {"action": action, "path": str(output), "bytes": len(data)}
    fail(f"未知场景 UI action：{action}", code="BAD_REQUEST")


def scenario_assert(bridge, device, assertion):
    kind = assertion.get("type")
    detail = {"type": kind}
    if kind == "sql":
        body = {"sql": assertion["sql"], "limit": assertion.get("limit", 200)}
        if assertion.get("params"):
            body["params"] = [str(item) for item in assertion["params"]]
        payload = bridge.command("sql.query", body, timeout=30)
        actual = payload.get("data", {}).get("rows", [])
        detail["actual"] = actual
        if "rowCount" in assertion and len(actual) != assertion["rowCount"]:
            fail(f"SQL 行数断言失败：期望 {assertion['rowCount']}，实际 {len(actual)}", code="APP_STATE", hint=json.dumps(actual, ensure_ascii=False))
        if "equals" in assertion and actual != assertion["equals"]:
            fail("SQL equals 断言失败", code="APP_STATE", hint=json.dumps(actual, ensure_ascii=False))
        if "contains" in assertion and not json_contains(actual, assertion["contains"]):
            fail("SQL contains 断言失败", code="APP_STATE", hint=json.dumps(actual, ensure_ascii=False))
        detail["ok"] = True
        return detail
    if kind in ("state", "command"):
        if kind == "state":
            payload = bridge.command("app.state", {}, timeout=30)
        else:
            payload = bridge.command(assertion["command"], assertion.get("args", {}), timeout=assertion.get("timeout", 60))
        actual = payload_path(payload, assertion.get("path"))
        detail["actual"] = actual
        if "equals" in assertion and actual != assertion["equals"]:
            fail(f"{kind} equals 断言失败", code="APP_STATE", hint=json.dumps(actual, ensure_ascii=False))
        if "contains" in assertion and not json_contains(actual, assertion["contains"]):
            fail(f"{kind} contains 断言失败", code="APP_STATE", hint=json.dumps(actual, ensure_ascii=False))
        detail["ok"] = True
        return detail
    if kind == "ui":
        node = ui_find(
            device.ui_nodes(),
            text=assertion.get("text"),
            desc=assertion.get("desc"),
            id_value=assertion.get("id"),
            exact=assertion.get("exact", False),
        )
        ok = (node is None) if assertion.get("absent") else (node is not None)
        detail.update({"found": node is not None, "node": node, "ok": ok})
        if not ok:
            fail("UI 断言失败", code="NOT_FOUND" if not assertion.get("absent") else "APP_STATE")
        return detail
    fail(f"未知场景断言类型：{kind}", code="BAD_REQUEST")


def cmd_scenario(args, device, session):
    path = Path(args.file)
    try:
        scenario = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as error:
        fail(f"读不了场景文件：{error}", code="BAD_REQUEST")
    bridge = session.connect(start=False, timeout=10)
    health = bridge.health()
    if not health.get("data", {}).get("testMode") and not args.allow_real:
        fail(
            "场景会改数据；先在 test 会话里跑",
            code="APP_STATE",
            hint="memi test begin --fresh；只读场景可加 --allow-real",
        )
    steps = scenario.get("steps", [])
    assertions = scenario.get("assertions", [])
    step_results = []
    for index, step in enumerate(steps):
        try:
            kind = step.get("type")
            if kind == "command":
                command_args = dict(step.get("args", {}))
                if (
                    step["command"] == "time.set"
                    and command_args.get("at")
                    and "atMs" not in command_args
                ):
                    command_args["atMs"] = parse_time(command_args.pop("at"))
                payload = bridge.command(
                    step["command"],
                    command_args,
                    timeout=step.get("timeout", 60),
                )
                if step.get("followJob", True) and payload.get("data", {}).get("jobId"):
                    job_id = payload["data"]["jobId"]
                    job, events = poll_job(bridge, job_id, timeout=step.get("timeout", 180))
                    payload = {
                        "ok": True,
                        "data": {
                            "jobId": job_id,
                            "status": job.get("status"),
                            "events": events,
                            "result": job.get("result"),
                        },
                    }
                result = payload.get("data", payload)
            elif kind == "ui":
                result = scenario_ui_step(device, step)
            elif kind == "sleep":
                time.sleep(float(step.get("ms", 500)) / 1000.0)
                result = {"sleptMs": step.get("ms", 500)}
            else:
                fail(f"未知场景步骤类型：{kind}", code="BAD_REQUEST")
            step_results.append({"index": index, "ok": True, "type": kind, "result": result})
            if not args.json:
                log(f"✓ step {index + 1}/{len(steps)}: {step.get('command') or step.get('action')}")
        except CliError as error:
            step_results.append({"index": index, "ok": False, "type": step.get("type"), "error": error.message})
            if not args.json:
                print_json({"ok": False, "data": {"name": scenario.get("name"), "steps": step_results}})
            else:
                print_json({"ok": False, "data": {"name": scenario.get("name"), "steps": step_results}, "error": {"code": error.code, "message": error.message}})
            return 1

    assertion_results = []
    failed = False
    for index, assertion in enumerate(assertions):
        try:
            result = scenario_assert(bridge, device, assertion)
            assertion_results.append({"index": index, "ok": True, **result})
            if not args.json:
                log(f"✓ assertion {index + 1}/{len(assertions)}: {assertion.get('type')}")
        except CliError as error:
            failed = True
            assertion_results.append({"index": index, "ok": False, "type": assertion.get("type"), "error": error.message})
            if not args.json:
                log(f"✗ assertion {index + 1}: {error.message}")

    data = {
        "name": scenario.get("name", path.stem),
        "steps": step_results,
        "assertions": assertion_results,
        "passed": 0 if failed else len(assertion_results),
        "failed": 1 if failed else 0,
    }
    payload = {"ok": not failed, "data": data}
    if failed:
        payload["error"] = {"code": "APP_STATE", "message": "场景断言失败"}
    if args.json:
        print_json(payload)
    else:
        print(f"场景 {data['name']}：{'PASS' if not failed else 'FAIL'}")
    return 0 if not failed else 1


def cmd_health(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    payload = bridge.health()
    if args.json:
        print_json(payload)
    else:
        human_health(payload)
    return 0


def cmd_capabilities(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    payload = bridge.capabilities()
    if args.json:
        print_json(payload)
    else:
        data = payload.get("data", {})
        print(f"apiVersion {data.get('apiVersion')}")
        for command in data.get("commands", []):
            print(f"{command.get('name'):<24} {command.get('summary')}")
    return 0


def cmd_raw(args, device, session):
    bridge = session.connect(start=False, timeout=10)
    try:
        command_args = json.loads(args.args) if args.args else {}
    except ValueError as error:
        fail(f"--args 不是合法 JSON：{error}", code="BAD_REQUEST")
    payload = bridge.command(args.command_name, command_args, timeout=args.timeout)
    print_json(payload)
    return 0


def cmd_test_begin(args, device, session):
    active = read_session()
    if active:
        if not args.force:
            fail(
                "已有未结束的测试会话",
                code="CONFLICT",
                hint="先 memi test end；确认当前不是真实数据时才用 --force",
            )
        stale = SESSION_FILE.with_suffix(".stale.json")
        try:
            SESSION_FILE.replace(stale)
        except OSError:
            pass
    if not device.is_installed():
        fail(f"{device.package} 没安装", code="DEVICE", hint="./gradlew :androidApp:installDebug")
    if not device.is_debuggable():
        fail("当前包不是 debuggable", code="DEVICE", hint="安装 debug 包；release 包无法 run-as")
    SNAPSHOT_DIR.mkdir(parents=True, exist_ok=True)

    # 先让 App 跑起来，保证 databases/shared_prefs 已经落盘；随后 force-stop，
    # 让文件与 DB 处于一致状态再打 tar。
    try:
        session.connect(start=True, timeout=15)
    except CliError:
        pass
    time.sleep(0.5)
    device.force_stop()
    present = [path for path in SNAPSHOT_PATHS if device.run_as(f"test -e {path}").returncode == 0]
    if "databases" not in present:
        fail("没有 databases 目录，App 可能从未启动成功", code="DEVICE")
    device.run_as_checked("rm -f _debug_snapshot.tar", timeout=60)
    device.run_as_checked(
        "tar -cf _debug_snapshot.tar " + " ".join(present),
        timeout=300,
    )
    try:
        archive = device.run_as_read("_debug_snapshot.tar", timeout=600)
    finally:
        device.run_as("rm -f _debug_snapshot.tar")
    if not archive:
        fail("快照为空", code="DEVICE")
    members = archive_members(archive)
    if "databases/memi.db" not in members:
        fail("快照里没有 databases/memi.db", code="DEVICE")
    digest = sha256_bytes(archive)
    stamp = time.strftime("%Y%m%d-%H%M%S")
    snapshot_path = (SNAPSHOT_DIR / f"{stamp}-{device.serial}.tar").resolve()
    snapshot_path.write_bytes(archive)
    device.run_as_checked(f"touch {TEST_MODE_MARKER}")
    device.start()
    bridge = session.connect(start=False)
    payload = bridge.health().get("data", {})
    counts = None
    try:
        counts = bridge.command("app.state", timeout=30).get("data", {}).get("counts")
    except CliError:
        pass
    if getattr(args, "fresh", False):
        bridge.command("test.reset", {"keepSettings": True}, timeout=60)
        device.force_stop()
        device.start()
        time.sleep(0.5)
        session.connect(start=False)
    session_record = {
        "serial": device.serial,
        "package": device.package,
        "createdAt": now_ms(),
        "snapshot": str(snapshot_path),
        "sha256": digest,
        "keyHashes": key_file_hashes(archive),
        "counts": counts,
        "appVersion": payload.get("app", {}).get("versionName", ""),
        "appVersionCode": payload.get("app", {}).get("versionCode", ""),
    }
    write_session(session_record)
    if args.json:
        print_json({"ok": True, "data": session_record})
    else:
        print(f"test session started")
        print(f"  snapshot {snapshot_path} {len(archive) / 1024 / 1024:.1f} MB")
        print(f"  sha256   {digest}")
        print("  正常数据已归档；测试结束后运行 memi test end 恢复")
    return 0


def cmd_test_end(args, device, session):
    record = read_session()
    if not record:
        fail("没有进行中的测试会话", code="APP_STATE", hint="memi test begin")
    snapshot = Path(record.get("snapshot", ""))
    if not snapshot.is_file():
        fail(f"快照文件不存在：{snapshot}", code="DEVICE", hint="先别开始新会话，找回 .memi/snapshots")
    archive = snapshot.read_bytes()
    if sha256_bytes(archive) != record.get("sha256"):
        fail("快照文件哈希不匹配，拒绝恢复", code="DEVICE")
    try:
        session.connect(start=False, timeout=3).command("test.cleanup", timeout=10)
    except CliError:
        pass
    device.force_stop()
    device.run_as_write("_debug_restore.tar", archive)
    device.run_as_checked(
        "rm -rf _debug_restore_staging && mkdir -p _debug_restore_staging && "
        "cd _debug_restore_staging && tar -xf ../_debug_restore.tar",
        timeout=300,
    )
    device.run_as_checked("test -f _debug_restore_staging/databases/memi.db")
    # tar 里的目录可能带着 777；先收回 staging 的权限，再用 cp -R（不要 -a）
    # 复制内容，避免把 app 数据根目录本身改成 777，导致后续 run-as 拒绝进入。
    device.run_as_checked("chmod 700 _debug_restore_staging")
    device.run_as_checked("rm -rf databases files shared_prefs")
    device.run_as_checked(
        "cp -R _debug_restore_staging/. . && "
        "chmod 700 . && "
        "rm -rf _debug_restore_staging _debug_restore.tar",
        timeout=300,
    )
    device.run_as_checked("rm -f " + TEST_MODE_MARKER)
    device.start()
    bridge = session.connect(start=False)
    payload = bridge.health()
    current_counts = None
    try:
        current_counts = bridge.command("app.state", timeout=30).get("data", {}).get("counts")
    except CliError:
        pass
    clear_session()
    if args.json:
        print_json(
            {
                "ok": True,
                "data": {
                    "restored": str(snapshot),
                    "health": payload.get("data"),
                    "counts": current_counts,
                },
            }
        )
    else:
        print(f"已恢复 {snapshot}")
        human_health(payload)
        before = record.get("counts")
        if before and current_counts:
            keys = ["sessions", "messages", "memories", "intentions", "goals", "recollections"]
            diffs = {
                key: (before.get(key), current_counts.get(key))
                for key in keys
                if before.get(key) != current_counts.get(key)
            }
            if diffs:
                print(f"注意：稳定计数与测试前不一致：{diffs}", file=sys.stderr)
            else:
                print("稳定计数与测试前一致")
    return 0


def cmd_test_status(args, device, session):
    record = read_session()
    if args.json:
        print_json({"ok": True, "data": {"session": record}})
        return 0
    if not record:
        print("没有进行中的测试会话")
        return 0
    print(f"serial    {record.get('serial')}")
    print(f"package   {record.get('package')}")
    print(f"created   {time.strftime('%Y-%m-%d %H:%M:%S', time.localtime(record.get('createdAt', 0) / 1000))}")
    print(f"snapshot  {record.get('snapshot')}")
    print(f"sha256    {record.get('sha256')}")
    print("恢复：memi test end")
    return 0


def build_parser():
    parser = argparse.ArgumentParser(prog="memi", description="Memi debug CLI")
    parser.add_argument("--serial", help="adb 设备序列号；默认取 ANDROID_SERIAL 或唯一在线设备")
    parser.add_argument("--package", default=DEFAULT_PACKAGE, help="目标包名")
    parser.add_argument("--adb", help="adb 可执行文件路径")
    parser.add_argument("--json", action="store_true", help="输出 JSON")
    subparsers = parser.add_subparsers(dest="command", required=True)

    subparsers.add_parser("doctor", help="检查环境、设备、debug 包与调试桥")
    subparsers.add_parser("start", help="启动 App 并等调试桥就绪")
    subparsers.add_parser("stop", help="强制停止 App")
    subparsers.add_parser("status", help="显示设备、桥与测试会话状态")
    subparsers.add_parser("health", help="调试桥健康信息")
    subparsers.add_parser("capabilities", help="列出调试桥命令")
    subparsers.add_parser("state", help="人格/设置/计数摘要")

    logs = subparsers.add_parser("logs", help="查诊断日志")
    logs.add_argument("--level", choices=["DEBUG", "INFO", "WARN", "ERROR"])
    logs.add_argument("--event")
    logs.add_argument("--query")
    logs.add_argument("--since", type=int)
    logs.add_argument("--limit", type=int, default=100)

    traces = subparsers.add_parser("traces", help="查 LLM 调用现场")
    traces.add_argument("--id", dest="trace_id", help="取单条完整 trace")
    traces.add_argument("--label")
    traces.add_argument("--limit", type=int, default=20)
    traces.add_argument("--full", action="store_true", help="包含 system/messages/rawOutput")

    data = subparsers.add_parser("data", help="本地数据导出")
    data_sub = data.add_subparsers(dest="data_command", required=True)
    dump = data_sub.add_parser("dump", help="按集合导出")
    dump.add_argument("--only", help="逗号分隔：memories,persona,...")
    dump.add_argument("--limit", type=int, default=200)
    dump.add_argument("--session")
    dump.add_argument("--out", help="写入文件而不是打印")

    chat = subparsers.add_parser("chat", help="对话调试")
    chat_sub = chat.add_subparsers(dest="chat_command", required=True)
    send = chat_sub.add_parser("send", help="发一条消息并跟随事件")
    send.add_argument("text")
    send.add_argument("--session")
    send.add_argument("--no-wait", action="store_true", help="只返回 jobId")
    send.add_argument("--timeout", type=float, default=180)

    jobs = subparsers.add_parser("jobs", help="任务")
    jobs_sub = jobs.add_subparsers(dest="jobs_command", required=True)
    jobs_sub.add_parser("list", help="最近任务")
    get_job = jobs_sub.add_parser("get", help="查看 job")
    get_job.add_argument("job_id")
    cancel_job = jobs_sub.add_parser("cancel", help="取消 job")
    cancel_job.add_argument("job_id")

    reset = subparsers.add_parser("reset", help="软清空业务数据")
    reset.add_argument("--hard", action="store_true", help="pm clear（会清 Key/引导，慎用）")
    reset.add_argument("--no-restart", action="store_true")

    model = subparsers.add_parser("model", help="脚本化模型")
    model_sub = model.add_subparsers(dest="model_command", required=True)
    model_mock = model_sub.add_parser("mock", help="加载 Mock 脚本")
    model_mock.add_argument("--file")
    model_mock.add_argument("--off", action="store_true")
    model_mock.add_argument("--strict", action="store_true")
    model_requests = model_sub.add_parser("requests", help="查看捕获的调用")
    model_requests.add_argument("--limit", type=int, default=50)

    time_parser = subparsers.add_parser("time", help="假时钟")
    time_sub = time_parser.add_subparsers(dest="time_command", required=True)
    time_set = time_sub.add_parser("set", help="设置固定时间或偏移")
    time_set.add_argument("--at", help="ISO 8601")
    time_set.add_argument("--offset", help="3d / 2h / 30m")
    time_advance = time_sub.add_parser("advance", help="拨动时钟")
    time_advance.add_argument("--by", required=True)
    time_sub.add_parser("reset", help="恢复系统时间")

    memory = subparsers.add_parser("memory", help="记忆")
    memory_sub = memory.add_subparsers(dest="memory_command", required=True)
    memory_list = memory_sub.add_parser("list")
    memory_list.add_argument("--status")
    memory_list.add_argument("--layer")
    memory_list.add_argument("--limit", type=int, default=200)
    memory_seed = memory_sub.add_parser("seed")
    memory_seed.add_argument("--file", required=True)
    memory_recall = memory_sub.add_parser("recall")
    memory_recall.add_argument("text")
    memory_recall.add_argument("--limit", type=int, default=10)
    memory_delete = memory_sub.add_parser("delete")
    memory_delete.add_argument("ids", nargs="+")
    memory_update = memory_sub.add_parser("update")
    memory_update.add_argument("id")
    memory_update.add_argument("--content")
    memory_update.add_argument("--importance", type=float)
    memory_update.add_argument("--status")
    memory_maintenance = memory_sub.add_parser("maintenance")
    memory_maintenance.add_argument("--session")
    memory_maintenance.add_argument("--no-force", action="store_true")

    vectors = subparsers.add_parser("vectors", help="向量索引")
    vectors_sub = vectors.add_subparsers(dest="vectors_command", required=True)
    vectors_sub.add_parser("status")
    vectors_sub.add_parser("rebuild")

    persona = subparsers.add_parser("persona", help="人格")
    persona_sub = persona.add_subparsers(dest="persona_command", required=True)
    persona_get = persona_sub.add_parser("get")
    persona_get.add_argument("--history", type=int, default=20)
    persona_set = persona_sub.add_parser("set")
    persona_set.add_argument("--name")
    persona_set.add_argument("--avatar")
    persona_set.add_argument("--mood")
    persona_set.add_argument("--intimacy", type=int)
    persona_set.add_argument("--stage")

    growth = subparsers.add_parser("growth", help="成长")
    growth_sub = growth.add_subparsers(dest="growth_command", required=True)
    growth_sub.add_parser("evaluate")

    goals = subparsers.add_parser("goals", help="目标")
    goals_sub = goals.add_subparsers(dest="goals_command", required=True)
    goals_sub.add_parser("list")
    goals_seed = goals_sub.add_parser("seed")
    goals_seed.add_argument("--file", required=True)
    goals_complete = goals_sub.add_parser("complete")
    goals_complete.add_argument("id")
    goals_sub.add_parser("sanitize")
    goals_status = goals_sub.add_parser("set-status")
    goals_status.add_argument("id")
    goals_status.add_argument("set_status", metavar="status")

    intentions = subparsers.add_parser("intentions", help="偏好/惯例画像")
    intentions_sub = intentions.add_subparsers(dest="intentions_command", required=True)
    intentions_sub.add_parser("list")
    intentions_seed = intentions_sub.add_parser("seed")
    intentions_seed.add_argument("--file", required=True)
    intentions_status = intentions_sub.add_parser("set-status")
    intentions_status.add_argument("id")
    intentions_status.add_argument("intentions_status", metavar="status")

    proactive = subparsers.add_parser("proactive", help="主动建议")
    proactive_sub = proactive.add_subparsers(dest="proactive_command", required=True)
    proactive_sub.add_parser("scan")
    proactive_list = proactive_sub.add_parser("list")
    proactive_list.add_argument("--status")
    proactive_status = proactive_sub.add_parser("set-status")
    proactive_status.add_argument("id")
    proactive_status.add_argument("proactive_status", metavar="status")

    recollections = subparsers.add_parser("recollections", help="回忆")
    recollections_sub = recollections.add_subparsers(dest="recollections_command", required=True)
    recollections_sub.add_parser("list")
    recollections_sub.add_parser("generate")

    audits = subparsers.add_parser("audits", help="审计")
    audits_sub = audits.add_subparsers(dest="audits_command", required=True)
    audits_list = audits_sub.add_parser("list")
    audits_list.add_argument("--limit", type=int, default=100)

    timers = subparsers.add_parser("timers", help="倒计时")
    timers_sub = timers.add_subparsers(dest="timers_command", required=True)
    timers_sub.add_parser("list")
    timers_sub.add_parser("cancel-all")

    cards = subparsers.add_parser("cards", help="动作卡")
    cards_sub = cards.add_subparsers(dest="cards_command", required=True)
    cards_list = cards_sub.add_parser("list")
    cards_list.add_argument("--state")
    cards_list.add_argument("--limit", type=int, default=100)
    cards_confirm = cards_sub.add_parser("confirm")
    cards_confirm.add_argument("message_id")
    cards_cancel = cards_sub.add_parser("cancel")
    cards_cancel.add_argument("message_id")

    skills = subparsers.add_parser("skills", help="技能")
    skills_sub = skills.add_subparsers(dest="skills_command", required=True)
    skills_sub.add_parser("list")
    skills_set = skills_sub.add_parser("set")
    skills_set.add_argument("id")
    skills_set.add_argument("enabled", type=lambda value: value.lower() in ("1", "true", "yes", "on"))
    skills_route = skills_sub.add_parser("route")
    skills_route.add_argument("text")

    tools = subparsers.add_parser("tools", help="工具执行器")
    tools_sub = tools.add_subparsers(dest="tools_command", required=True)
    tools_mode = tools_sub.add_parser("mode")
    tools_mode.add_argument("mode", choices=["real", "scripted"])
    tools_calendar = tools_sub.add_parser("mock-calendar")
    tools_calendar.add_argument("--file", required=True)
    tools_calls = tools_sub.add_parser("calls")
    tools_calls.add_argument("--limit", type=int, default=50)
    tools_sub.add_parser("state")

    ui = subparsers.add_parser("ui", help="UI 驱动（截图/树/点击/输入）")
    ui_sub = ui.add_subparsers(dest="ui_command", required=True)

    ui_tree = ui_sub.add_parser("tree")
    ui_tree.add_argument("--limit", type=int, default=200)
    ui_tree.add_argument("--all", action="store_true")
    ui_tree.add_argument("--clickable", action="store_true")
    ui_tree.add_argument("--text")
    ui_tree.add_argument("--desc")
    ui_tree.add_argument("--id", dest="id_value")
    ui_tree.add_argument("--exact", action="store_true")

    ui_screenshot = ui_sub.add_parser("screenshot")
    ui_screenshot.add_argument("--output")
    ui_dump = ui_sub.add_parser("dump")
    ui_dump.add_argument("--output")

    ui_sub.add_parser("screen")
    ui_sub.add_parser("activity")
    ui_launch = ui_sub.add_parser("launch")
    ui_launch.add_argument("--activity")

    ui_tap = ui_sub.add_parser("tap")
    ui_tap.add_argument("--x", type=int)
    ui_tap.add_argument("--y", type=int)
    ui_tap.add_argument("--text")
    ui_tap.add_argument("--desc")
    ui_tap.add_argument("--id", dest="id_value")
    ui_tap.add_argument("--index", type=int)
    ui_tap.add_argument("--exact", action="store_true")

    ui_tap_text = ui_sub.add_parser("tap-text")
    ui_tap_text.add_argument("value")
    ui_tap_text.add_argument("--exact", action="store_true")
    ui_tap_desc = ui_sub.add_parser("tap-desc")
    ui_tap_desc.add_argument("value")
    ui_tap_desc.add_argument("--exact", action="store_true")

    ui_long = ui_sub.add_parser("longpress")
    ui_long.add_argument("--x", type=int)
    ui_long.add_argument("--y", type=int)
    ui_long.add_argument("--text")
    ui_long.add_argument("--desc")
    ui_long.add_argument("--id", dest="id_value")
    ui_long.add_argument("--index", type=int)
    ui_long.add_argument("--duration", type=int, default=800)
    ui_long.add_argument("--exact", action="store_true")

    ui_swipe = ui_sub.add_parser("swipe")
    ui_swipe.add_argument("x1", type=int)
    ui_swipe.add_argument("y1", type=int)
    ui_swipe.add_argument("x2", type=int)
    ui_swipe.add_argument("y2", type=int)
    ui_swipe.add_argument("--duration", type=int, default=300)

    ui_text = ui_sub.add_parser("text")
    ui_text.add_argument("value")
    ui_text.add_argument("--enter", action="store_true")
    ui_key = ui_sub.add_parser("key")
    ui_key.add_argument("key")
    ui_sub.add_parser("back")
    ui_sub.add_parser("home")

    ui_wait = ui_sub.add_parser("wait")
    ui_wait.add_argument("--text")
    ui_wait.add_argument("--desc")
    ui_wait.add_argument("--id", dest="id_value")
    ui_wait.add_argument("--absent", action="store_true")
    ui_wait.add_argument("--exact", action="store_true")
    ui_wait.add_argument("--timeout", type=float, default=10)
    ui_wait.add_argument("--interval", type=float, default=0.3)

    ui_scroll = ui_sub.add_parser("scroll-to")
    ui_scroll.add_argument("--text")
    ui_scroll.add_argument("--desc")
    ui_scroll.add_argument("--id", dest="id_value")
    ui_scroll.add_argument("--exact", action="store_true")
    ui_scroll.add_argument("--max-swipes", type=int, default=6)
    ui_scroll.add_argument("--duration", type=int, default=800)

    ui_assert = ui_sub.add_parser("assert")
    ui_assert.add_argument("--text")
    ui_assert.add_argument("--desc")
    ui_assert.add_argument("--id", dest="id_value")
    ui_assert.add_argument("--absent", action="store_true")
    ui_assert.add_argument("--exact", action="store_true")

    sql = subparsers.add_parser("sql", help="只读 SQL")
    sql_sub = sql.add_subparsers(dest="sql_command", required=True)
    sql_query = sql_sub.add_parser("query")
    sql_query.add_argument("statement")
    sql_query.add_argument("--params", help="JSON 数组，按 ? 顺序绑定")
    sql_query.add_argument("--limit", type=int, default=200)
    sql_sub.add_parser("tables")
    sql_schema = sql_sub.add_parser("schema")
    sql_schema.add_argument("table")

    scenario = subparsers.add_parser("scenario", help="场景断言")
    scenario_sub = scenario.add_subparsers(dest="scenario_command", required=True)
    scenario_run = scenario_sub.add_parser("run")
    scenario_run.add_argument("--file", required=True)
    scenario_run.add_argument("--allow-real", action="store_true", help="明确允许在真实数据上跑")

    raw = subparsers.add_parser("raw", help="直接调用调试桥命令")
    raw.add_argument("command_name")
    raw.add_argument("--args", default="{}", help="JSON 参数")
    raw.add_argument("--timeout", type=float, default=30)

    test = subparsers.add_parser("test", help="测试会话与快照")
    test_sub = test.add_subparsers(dest="test_command", required=True)
    begin = test_sub.add_parser("begin", help="归档当前数据并开始测试")
    begin.add_argument("--force", action="store_true", help="覆盖未结束会话（确认当前不是真实数据）")
    begin.add_argument("--fresh", action="store_true", help="开始后软清空业务数据并重启")
    test_sub.add_parser("end", help="恢复测试前的数据")
    test_sub.add_parser("status", help="查看测试会话")
    return parser


def main(argv=None):
    parser = build_parser()
    raw_argv = list(sys.argv[1:] if argv is None else argv)
    # 允许 --json 出现在子命令后面：argparse 的全局选项默认只能放前面，
    # 但 Agent/人更习惯 `memi chat send ... --json`。
    if "--json" in raw_argv:
        raw_argv = ["--json"] + [item for item in raw_argv if item != "--json"]
    args = parser.parse_args(raw_argv)
    session = None
    try:
        adb = find_adb(args.adb)
        serial = resolve_serial(adb, args.serial)
        device = Device(adb, serial, args.package)
        session = Session(device)
        if args.command == "doctor":
            return cmd_doctor(args, device, session)
        if args.command == "start":
            return cmd_start(args, device, session)
        if args.command == "stop":
            return cmd_stop(args, device, session)
        if args.command == "status":
            return cmd_status(args, device, session)
        if args.command == "health":
            return cmd_health(args, device, session)
        if args.command == "capabilities":
            return cmd_capabilities(args, device, session)
        if args.command == "state":
            return cmd_state(args, device, session)
        if args.command == "logs":
            return cmd_logs(args, device, session)
        if args.command == "traces":
            return cmd_traces(args, device, session)
        if args.command == "data" and args.data_command == "dump":
            return cmd_data_dump(args, device, session)
        if args.command == "chat" and args.chat_command == "send":
            return cmd_chat_send(args, device, session)
        if args.command == "jobs":
            return cmd_jobs(args, device, session)
        if args.command == "reset":
            return cmd_reset(args, device, session)
        if args.command == "model":
            if args.model_command == "mock":
                return cmd_model_mock(args, device, session)
            if args.model_command == "requests":
                return cmd_model_requests(args, device, session)
        if args.command == "time":
            return cmd_time(args, device, session)
        if args.command == "memory":
            return cmd_memory(args, device, session)
        if args.command == "vectors":
            return cmd_vectors(args, device, session)
        if args.command == "persona":
            return cmd_persona(args, device, session)
        if args.command == "growth":
            return cmd_growth(args, device, session)
        if args.command == "goals":
            return cmd_goals(args, device, session)
        if args.command == "intentions":
            return cmd_intentions(args, device, session)
        if args.command == "proactive":
            return cmd_proactive(args, device, session)
        if args.command == "recollections":
            return cmd_recollections(args, device, session)
        if args.command == "audits":
            return cmd_audits(args, device, session)
        if args.command == "timers":
            return cmd_timers(args, device, session)
        if args.command == "cards":
            return cmd_cards(args, device, session)
        if args.command == "skills":
            return cmd_skills(args, device, session)
        if args.command == "tools":
            return cmd_tools(args, device, session)
        if args.command == "ui":
            return cmd_ui(args, device, session)
        if args.command == "sql":
            return cmd_sql(args, device, session)
        if args.command == "scenario":
            return cmd_scenario(args, device, session)
        if args.command == "raw":
            return cmd_raw(args, device, session)
        if args.command == "test":
            if args.test_command == "begin":
                return cmd_test_begin(args, device, session)
            if args.test_command == "end":
                return cmd_test_end(args, device, session)
            if args.test_command == "status":
                return cmd_test_status(args, device, session)
        fail(f"未知命令：{args.command}", code="BAD_REQUEST")
    except CliError as error:
        if args.json:
            print_json(
                {
                    "ok": False,
                    "error": {
                        "code": error.code,
                        "message": error.message,
                        "hint": error.hint,
                        "details": error.details,
                    },
                }
            )
        else:
            print(f"错误：{error.message}", file=sys.stderr)
            if error.hint:
                print(f"提示：{error.hint}", file=sys.stderr)
        return error.exit_code
    except subprocess.TimeoutExpired as error:
        if args.json:
            print_json({"ok": False, "error": {"code": "TIMEOUT", "message": str(error)}})
        else:
            print(f"错误：命令超时：{error}", file=sys.stderr)
        return 7
    except KeyboardInterrupt:
        print("已中断", file=sys.stderr)
        return 130
    except Exception as error:
        if args.json:
            print_json({"ok": False, "error": {"code": "CLI_ERROR", "message": str(error)}})
        else:
            print(f"错误：{error}", file=sys.stderr)
        return 8
    finally:
        if session is not None:
            try:
                session.close()
            except Exception:
                pass


if __name__ == "__main__":
    sys.exit(main())
