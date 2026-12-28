import base64
import ctypes
import hashlib
import hmac
import io
import os
import socket
import struct
import time
import uuid

from PIL import Image, ImageDraw


def b64url(data):
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


token_path = os.path.join(os.environ["APPDATA"], "MaestroTap", "stagecast_token")
token = open(token_path, "r", encoding="ascii").read().strip()
key = base64.urlsafe_b64decode(token + "=" * (-len(token) % 4))
timestamp = int(time.time() * 1000)
nonce = str(uuid.uuid4())
body = f"{timestamp}|{nonce}|STREAM"
auth = f"SC1|{body}|{b64url(hmac.new(key, body.encode(), hashlib.sha256).digest())}".encode()

image = Image.new("RGB", (640, 360), "#5b2ca0")
ImageDraw.Draw(image).text((40, 150), "MaestroTap framed-stream test", fill="white")
encoded = io.BytesIO()
image.save(encoded, "JPEG", quality=80)
jpg = encoded.getvalue()
packet = struct.pack(">I", len(jpg)) + jpg

sock = socket.create_connection(("127.0.0.1", 8888), timeout=5)
sock.sendall(struct.pack(">H", len(auth)) + auth)

for _ in range(120):
    # Deliberately split packets to verify TCP boundary reconstruction.
    for offset in range(0, len(packet), 997):
        sock.sendall(packet[offset:offset + 997])
    time.sleep(0.05)

visible = []


@ctypes.WINFUNCTYPE(ctypes.c_bool, ctypes.c_void_p, ctypes.c_void_p)
def enum_window(hwnd, _):
    pid = ctypes.c_ulong()
    ctypes.windll.user32.GetWindowThreadProcessId(hwnd, ctypes.byref(pid))
    handle = ctypes.windll.kernel32.OpenProcess(0x1000, False, pid.value)
    path = ctypes.create_unicode_buffer(1024)
    size = ctypes.c_ulong(len(path))
    if handle:
        ctypes.windll.kernel32.QueryFullProcessImageNameW(handle, 0, path, ctypes.byref(size))
        ctypes.windll.kernel32.CloseHandle(handle)
    if path.value.lower().endswith("\\ffplay.exe") and ctypes.windll.user32.IsWindowVisible(hwnd):
        title = ctypes.create_unicode_buffer(512)
        ctypes.windll.user32.GetWindowTextW(hwnd, title, 512)
        visible.append(title.value)
    return True


ctypes.windll.user32.EnumWindows(enum_window, 0)
print("VISIBLE_FFPLAY_WINDOWS", visible)
sock.close()
if not visible:
    raise SystemExit(1)
