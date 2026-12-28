import socket
import subprocess
import sys
import os
import qrcode
import time
import threading
import json
import ctypes
import queue
import base64
import hashlib
import hmac
import secrets
import struct
import uuid
from urllib.parse import urlencode
import tkinter as tk
from tkinter import ttk, messagebox, filedialog
from PIL import Image, ImageTk
import cv2
import numpy as np

try:
    import pygame
    # Balanced buffer at 2048 to prevent blips while maintaining low latency
    pygame.mixer.pre_init(44100, -16, 2, 2048)
    PYGAME_AVAILABLE = True
except Exception as e:
    print(f"pygame load warning: {e}", flush=True)
    PYGAME_AVAILABLE = False

try:
    import pyvirtualcam
    VIRTUALCAM_AVAILABLE = True
except Exception as e:
    print(f"pyvirtualcam load warning: {e}", flush=True)
    VIRTUALCAM_AVAILABLE = False

try:
    from pyzbar.pyzbar import decode
    ZBAR_AVAILABLE = True
except Exception as e:
    print(f"zbar load warning: {e}", flush=True)
    ZBAR_AVAILABLE = False

# --- Terminal Logging ---
VERSION = "v3.3.15 Offline-Show"
print(f"--- MaestroTap Receiver {VERSION} ---", flush=True)


if sys.platform.startswith('win'):
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(1)
    except:
        try: ctypes.windll.user32.SetProcessDPIAware()
        except: pass

import logging

# --- Configuration ---
PORT_TCP = 8888
PORT_UDP = 9999
PORT_TCP_CMD = 10000
STAGECAST_VERSION = "SC1"
STAGECAST_MAX_CLOCK_SKEW_MS = 30_000

# --- Logging Setup ---
def get_user_data_dir():
    if sys.platform == 'darwin':
        path = os.path.expanduser("~/Library/Application Support/MaestroTap")
    elif sys.platform.startswith('win'):
        path = os.path.join(os.environ.get('APPDATA', os.path.expanduser('~')), "MaestroTap")
    else:
        path = os.path.expanduser("~/.maestrotap")
    os.makedirs(path, exist_ok=True)
    return path

def get_base_dir():
    if getattr(sys, 'frozen', False):
        base = os.path.dirname(sys.executable)
        if os.access(base, os.W_OK):
            return base
        return get_user_data_dir()
    return os.path.dirname(os.path.abspath(__file__))

try:
    log_dir = get_user_data_dir()
    log_path = os.path.join(log_dir, "receiver_log.txt")
    logging.basicConfig(
        filename=log_path,
        level=logging.DEBUG,
        format='%(asctime)s [%(levelname)s] %(message)s',
        filemode='w'
    )
except Exception as _log_e:
    try:
        logging.basicConfig(level=logging.DEBUG)
    except:
        pass

logging.info(f"--- MaestroTap Receiver {VERSION} Starting ---")

def log_debug(msg):
    logging.debug(msg)
    print(msg, flush=True)

def log_error(msg, e=None):
    if e:
        msg = f"{msg}: {e}"
    logging.error(msg)
    print(f"[ERROR] {msg}", flush=True)

def get_ffplay_path():
    exe = 'ffplay.exe' if sys.platform.startswith('win') else 'ffplay'
    if getattr(sys, 'frozen', False):
        # In PyInstaller, the bundled file is in sys._MEIPASS
        bundled_path = os.path.join(sys._MEIPASS, exe)
        if os.path.exists(bundled_path):
            return bundled_path
        # Fallback to local folder (where the EXE is)
        local_path = os.path.join(os.path.dirname(sys.executable), exe)
        if os.path.exists(local_path):
            return local_path
    
    # Check current directory
    cur_path = os.path.join(get_base_dir(), exe)
    if os.path.exists(cur_path):
        return cur_path
    return exe


def ffplay_process_options():
    """Keep ffplay's SDL window, but never create a Windows console window."""
    if not sys.platform.startswith('win'):
        return {}

    # ffplay is a console-subsystem executable even though its actual video is
    # displayed in an SDL window.  A windowed PyInstaller app must explicitly
    # suppress that console; otherwise Windows 11 can route the first launch
    # through Windows Terminal and break the stdin stream pipe (0x800700e8).
    # Do not use STARTF_USESHOWWINDOW/SW_HIDE here: ffplay's SDL video is its
    # first window, so that setting also hides the output the audience needs.
    return {"creationflags": subprocess.CREATE_NO_WINDOW}

def get_local_ip():
    if sys.platform.startswith('win'):
        try:
            # Ignore VPN/virtual adapters. They can own Windows' default route
            # while being unreachable from phones on the physical show LAN.
            command = (
                "Get-NetIPConfiguration | Where-Object { "
                "$_.NetAdapter.Status -eq 'Up' -and "
                "$_.NetAdapter.HardwareInterface -eq $true -and $_.IPv4Address } | "
                "ForEach-Object { $_.IPv4Address.IPAddress } | ConvertTo-Json -Compress"
            )
            flags = subprocess.CREATE_NO_WINDOW if hasattr(subprocess, 'CREATE_NO_WINDOW') else 0
            result = subprocess.run(
                ['powershell.exe', '-NoProfile', '-NonInteractive', '-Command', command],
                capture_output=True, text=True, timeout=5, creationflags=flags
            )
            if result.returncode == 0 and result.stdout.strip():
                addresses = json.loads(result.stdout)
                if isinstance(addresses, str): addresses = [addresses]
                for address in addresses:
                    if address and not address.startswith(('127.', '169.254.')):
                        return address
        except Exception as e:
            log_debug(f"[NETWORK] Physical adapter detection failed: {e}")

    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(('10.255.255.255', 1))
        IP = s.getsockname()[0]
    except: IP = '127.0.0.1'
    finally: s.close()
    return IP

def _b64url(data):
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")

def _decode_token(token):
    try:
        raw = base64.urlsafe_b64decode(token + "=" * (-len(token) % 4))
        return raw if len(raw) == 32 else None
    except Exception:
        return None

def get_or_create_stagecast_token():
    path = os.path.join(get_user_data_dir(), "stagecast_token")
    try:
        with open(path, "r", encoding="ascii") as token_file:
            token = token_file.read().strip()
            if _decode_token(token) is not None:
                return token
    except (OSError, UnicodeError):
        pass
    token = _b64url(secrets.token_bytes(32))
    with open(path, "w", encoding="ascii") as token_file:
        token_file.write(token)
    return token

def stagecast_sign(token, payload):
    timestamp = int(time.time() * 1000)
    nonce = str(uuid.uuid4())
    body = f"{timestamp}|{nonce}|{payload}"
    mac = hmac.new(_decode_token(token), body.encode("utf-8"), hashlib.sha256).digest()
    return f"{STAGECAST_VERSION}|{body}|{_b64url(mac)}"

def recv_exact(sock, size):
    chunks = bytearray()
    while len(chunks) < size:
        chunk = sock.recv(size - len(chunks))
        if not chunk:
            raise EOFError("Connection closed")
        chunks.extend(chunk)
    return bytes(chunks)

class ReceiverApp:
    def __init__(self, root):
        self.root = root
        self.root.title("MaestroTap Receiver")
        self.root.geometry("650x900")
        self.root.configure(bg="#17161D")
        self.root.protocol("WM_DELETE_WINDOW", self.on_closing)

        # UI Layout
        self.main_canvas = tk.Canvas(root, bg="#17161D", highlightthickness=0)
        self.v_scrollbar = ttk.Scrollbar(root, orient="vertical", command=self.main_canvas.yview)
        self.scrollable_frame = tk.Frame(self.main_canvas, bg="#17161D", padx=20, pady=20)
        self.scrollable_frame.bind("<Configure>", lambda e: self.main_canvas.configure(scrollregion=self.main_canvas.bbox("all")))
        self.main_canvas.create_window((0, 0), window=self.scrollable_frame, anchor="nw")
        self.main_canvas.configure(yscrollcommand=self.v_scrollbar.set)
        self.v_scrollbar.pack(side="right", fill="y")
        self.main_canvas.pack(side="left", fill="both", expand=True)
        self.main_canvas.bind_all("<MouseWheel>", lambda e: self.main_canvas.yview_scroll(int(-1*(e.delta/120)), "units"))

        self.ffplay_proc = None
        self.stream_proc = None
        self.ppt_proc = None
        self.is_listening = True 
        self.always_on_top = tk.BooleanVar(value=True)
        self.use_virtual_cam = tk.BooleanVar(value=False)
        
        self.last_audio_status = tk.StringVar(value="Audio Status: Idle")
        self.mixer_initialized = False
        self.master_volume = 1.0 
        self.track_volume = 1.0  
        self.is_fading = False
        self.current_track_label = ""
        self.current_track_duration = 0.0
        self.track_start_offset = 0.0
        self.cross_fade_ms = tk.IntVar(value=1500)
        self.cmd_history = {} 
        self.stagecast_token = get_or_create_stagecast_token()
        self.stagecast_nonces = {}
        self.sfx_cache = {} 
        self.audio_index = {} # Optimized O(1) lookup map

        self.image_slots = {i: "" for i in range(1, 9)}
        self.video_slots = {i: "" for i in range(1, 9)}
        self.load_config()
        
        self.style = ttk.Style()
        self.style.theme_use('clam')
        self.style.configure('TButton', font=('Helvetica', 10, 'bold'), background="#9C27B0", foreground="white")
        
        self.stage_window = None
        self.stage_canvas = None
        self.vcam_queue = queue.Queue(maxsize=2)
        self._build_ui()
        self._update_ui_loop()

        print("[INIT] Starting Network Services...", flush=True)
        threading.Thread(target=self._run_services, daemon=True).start()

    def _on_seek_scroll(self, val):
        if not PYGAME_AVAILABLE or not pygame.mixer.music.get_busy(): return
        try:
            pos = float(val)
            self.track_start_offset = pos
            pygame.mixer.music.play(0, pos)
            pygame.mixer.music.set_volume(self.track_volume * self.master_volume)
        except: pass

    def _update_ui_loop(self):
        try:
            if PYGAME_AVAILABLE and pygame.mixer.get_init() and pygame.mixer.music.get_busy() and not self.is_fading:
                curr = self.track_start_offset + (pygame.mixer.music.get_pos() / 1000.0)
                dur = self.current_track_duration
                if dur > 0:
                    self.progress_bar.config(to=dur)
                    self.progress_var.set(curr)
                    self.time_label.config(text=f"{self._format_time(curr)} / {self._format_time(dur)}")
        except: pass
        self.root.after(500, self._update_ui_loop)

    def _format_time(self, sec):
        m, s = divmod(int(sec), 60)
        return f"{m:02d}:{s:02d}"

    def on_closing(self):
        self.is_listening = False
        self.clear_stage()
        self.root.destroy()
        os._exit(0)

    def _build_ui(self):
        header = tk.Frame(self.scrollable_frame, bg="#17161D")
        header.pack(fill=tk.X, pady=(0, 20))
        tk.Label(header, text="MaestroTap Receiver", font=("Helvetica", 24, "bold"), bg="#17161D", fg="#BB86FC").pack()
        tk.Label(header, text=VERSION, font=("Helvetica", 10), bg="#17161D", fg="#AAAAAA").pack()

        conn_frame = tk.LabelFrame(self.scrollable_frame, text=" System Controls ", font=("Helvetica", 10, "bold"), bg="#17161D", fg="white", padx=10, pady=10)
        conn_frame.pack(fill=tk.X, pady=10)
        self.info_var = tk.StringVar(value="Ready...")
        tk.Label(conn_frame, textvariable=self.info_var, font=("Helvetica", 10, "bold"), bg="#17161D", fg="#4CAF50").pack(pady=5)
        
        btn_grid = tk.Frame(conn_frame, bg="#17161D")
        btn_grid.pack(fill=tk.X, pady=5)
        ttk.Button(btn_grid, text="START RECEIVER", width=20, command=self.start_all).grid(row=0, column=0, padx=5, pady=5)
        ttk.Button(btn_grid, text="SHOW STAGE", width=20, command=self.show_black_screen).grid(row=0, column=1, padx=5, pady=5)
        ttk.Button(btn_grid, text="EXIT APP", width=20, command=self.on_closing).grid(row=0, column=2, padx=5, pady=5)
        ttk.Button(btn_grid, text="OPEN MUSIC", width=20, command=self.open_music_folder).grid(row=1, column=0, padx=5, pady=5)
        ttk.Button(btn_grid, text="ENABLE USB", width=20, command=self.enable_usb_link).grid(row=1, column=1, padx=5, pady=5)
        ttk.Button(btn_grid, text="WIFI SCAN", width=20, command=self.scan_wifi_qr).grid(row=1, column=2, padx=5, pady=5)
        ttk.Button(btn_grid, text="RESET SYSTEM", width=20, command=self.reset_all).grid(row=2, column=0, padx=5, pady=5)

        opt_frame = tk.Frame(conn_frame, bg="#17161D")
        opt_frame.pack(fill=tk.X, pady=5)
        tk.Checkbutton(opt_frame, text="Always on Top", variable=self.always_on_top, bg="#17161D", fg="white", selectcolor="#17161D", command=self.update_stage_topmost).pack(side=tk.LEFT, padx=10)
        tk.Checkbutton(opt_frame, text="Virtual Cam Out", variable=self.use_virtual_cam, bg="#17161D", fg="white", selectcolor="#17161D").pack(side=tk.LEFT, padx=10)

        lib_frame = tk.LabelFrame(self.scrollable_frame, text=" Audio Status ", font=("Helvetica", 10, "bold"), bg="#17161D", fg="white", padx=10, pady=10)
        lib_frame.pack(fill=tk.X, pady=10)
        f_fade = tk.Frame(lib_frame, bg="#1F1E24", pady=5)
        f_fade.pack(fill=tk.X)
        tk.Label(f_fade, text="Cross-Fade (ms):", bg="#1F1E24", fg="white").pack(side=tk.LEFT, padx=10)
        tk.Scale(f_fade, from_=0, to=5000, orient=tk.HORIZONTAL, variable=self.cross_fade_ms, length=200, bg="#1F1E24", fg="#BB86FC", highlightthickness=0).pack(side=tk.LEFT)
        tk.Label(lib_frame, textvariable=self.last_audio_status, font=("Helvetica", 14, "bold"), bg="#17161D", fg="#BB86FC").pack(pady=5)
        self.progress_var = tk.DoubleVar(value=0.0)
        self.progress_bar = ttk.Scale(lib_frame, from_=0, to=100, orient=tk.HORIZONTAL, variable=self.progress_var, command=self._on_seek_scroll)
        self.progress_bar.pack(fill=tk.X, padx=10, pady=5)
        self.time_label = tk.Label(lib_frame, text="00:00 / 00:00", bg="#17161D", fg="#AAAAAA")
        self.time_label.pack()

        img_frame = tk.LabelFrame(self.scrollable_frame, text=" Image / PowerPoint Slots ", font=("Helvetica", 10, "bold"), bg="#17161D", fg="white", padx=10, pady=10)
        img_frame.pack(fill=tk.X, pady=10)
        self._build_slot_ui(img_frame, self.image_slots, "Image")
        vid_frame = tk.LabelFrame(self.scrollable_frame, text=" Video Slots ", font=("Helvetica", 10, "bold"), bg="#17161D", fg="white", padx=10, pady=10)
        vid_frame.pack(fill=tk.X, pady=10)
        self._build_slot_ui(vid_frame, self.video_slots, "Video")

        lower = tk.Frame(self.scrollable_frame, bg="#17161D")
        lower.pack(fill=tk.X, pady=10)
        self.qr_label = tk.Label(lower, bg="#17161D")
        self.qr_label.pack(side=tk.LEFT)
        tk.Label(lower, text="Double-Click Stage to exit black screen.", font=("Helvetica", 9), bg="#17161D", fg="#AAAAAA").pack(side=tk.LEFT, padx=20)

    def _build_slot_ui(self, parent, slots, tname):
        for i in range(1, 9):
            f = tk.Frame(parent, bg="#1F1E24", pady=5)
            f.pack(fill=tk.X, padx=5)
            tk.Label(f, text=f"Slot {i}:", width=8, anchor="w", bg="#1F1E24", fg="white").pack(side=tk.LEFT)
            pv = tk.StringVar(value=os.path.basename(slots.get(i, "")) or "Empty")
            tk.Label(f, textvariable=pv, bg="#2D2C34", fg="#EAEAEA", anchor="w", padx=5).pack(side=tk.LEFT, fill=tk.X, expand=True, padx=5)
            ttk.Button(f, text="BROWSE", command=lambda idx=i, v=pv, s=slots, t=tname: self._browse_file(idx, v, s, t)).pack(side=tk.RIGHT)

    def _browse_file(self, index, var, slots, tname):
        ft = [("Images/PPT", "*.jpg *.jpeg *.png *.bmp *.pdf *.ppt *.pptx *.pps *.ppsx")] if "Image" in tname else [("Videos", "*.mp4 *.avi *.mkv *.mov"), ("All", "*.*")]
        f = filedialog.askopenfilename(filetypes=ft)
        if f:
            slots[index] = f
            var.set(os.path.basename(f))
            self.save_config()

    def load_config(self):
        cp = os.path.join(get_base_dir(), "media_config.json")
        try:
            with open(cp, 'r') as f:
                d = json.load(f)
                self.image_slots.update({int(k): v for k, v in d.get("image_slots", {}).items()})
                self.video_slots.update({int(k): v for k, v in d.get("video_slots", {}).items()})
        except: pass

    def save_config(self):
        cp = os.path.join(get_base_dir(), "media_config.json")
        with open(cp, 'w') as f: json.dump({"image_slots": self.image_slots, "video_slots": self.video_slots}, f)

    def open_music_folder(self):
        md = os.path.join(get_base_dir(), "music")
        os.makedirs(md, exist_ok=True)
        os.startfile(md) if sys.platform == 'win32' else subprocess.Popen(['open' if sys.platform == 'darwin' else 'xdg-open', md])

    def enable_usb_link(self):
        cf = subprocess.CREATE_NO_WINDOW if sys.platform.startswith('win') else 0
        try:
            subprocess.run(['adb', '-d', 'reverse', '--remove', f'tcp:{PORT_TCP}'], creationflags=cf, stderr=subprocess.DEVNULL)
            subprocess.run(['adb', '-d', 'reverse', f'tcp:{PORT_TCP}', f'tcp:{PORT_TCP}'], check=True, creationflags=cf)
            messagebox.showinfo("USB", "USB Link Active!")
        except: messagebox.showwarning("USB", "ADB Link Failed.")

    def scan_wifi_qr(self):
        if not ZBAR_AVAILABLE:
            messagebox.showwarning("Error", "pyzbar missing.")
            return
        threading.Thread(target=self._qr_scanner_task, daemon=True).start()

    def _qr_scanner_task(self):
        cap = cv2.VideoCapture(0)
        if not cap.isOpened(): return
        found = False
        qr_str = ""
        while not found:
            ret, frame = cap.read()
            if not ret: break
            objs = decode(frame)
            for obj in objs:
                qr_str = obj.data.decode('utf-8')
                if qr_str.startswith('WIFI:'):
                    found = True
                    break
            cv2.imshow('Scanning WiFi', frame)
            if cv2.waitKey(1) & 0xFF == ord('q') or cv2.getWindowProperty('Scanning WiFi', cv2.WND_PROP_VISIBLE) < 1:
                break
        cap.release()
        cv2.destroyAllWindows()
        if found:
            s, p = "N/A", "N/A"
            for part in qr_str.split(';'):
                if part.startswith('S:'): s = part[2:]
                elif part.startswith('P:'): p = part[2:]
            self.root.after(0, lambda: self._show_wifi_creds(s, p))

    def _show_wifi_creds(self, s, p):
        d = tk.Toplevel(self.root)
        d.title("Wi-Fi Details")
        d.configure(bg="#17161D")
        tk.Label(d, text=f"SSID: {s}", bg="#17161D", fg="white").pack(padx=20, pady=5)
        tk.Label(d, text=f"Pass: {p}", bg="#17161D", fg="white").pack(padx=20, pady=5)
        ttk.Button(d, text="Copy Password", command=lambda: [self.root.clipboard_clear(), self.root.clipboard_append(p)]).pack(pady=10)

    def update_stage_topmost(self):
        if self.stage_window and self.stage_window.winfo_exists():
            self.stage_window.attributes("-topmost", self.always_on_top.get())

    def show_black_screen(self):
        """Ensures the black stage window is visible, borderless, and on top."""
        if not self.stage_window or not self.stage_window.winfo_exists():
            self.stage_window = tk.Toplevel(self.root)
            self.stage_window.title("Stage Output")
            self.stage_window.configure(bg="black")
            # Set attributes BEFORE deiconifying to avoid the "white box" flash
            self.stage_window.withdraw()
            self.stage_window.attributes("-fullscreen", True)
            self.stage_window.attributes("-topmost", True)
            
            self.stage_canvas = tk.Label(self.stage_window, bg="black", borderwidth=0, highlightthickness=0)
            self.stage_canvas.pack(fill=tk.BOTH, expand=True)
            
            # --- Handlers for Emergency Exit ---
            self.stage_window.bind("<Escape>", lambda e: self.withdraw_stage())
            self.stage_window.bind("<Double-Button-1>", lambda e: self.withdraw_stage())
            self.stage_canvas.bind("<Double-Button-1>", lambda e: self.withdraw_stage())
            
        if self.stage_window.state() != 'normal':
            self.stage_window.deiconify()
            self.stage_window.lift()
            self.stage_window.focus_force()

    def withdraw_stage(self):
        if self.stage_window and self.stage_window.winfo_exists():
            log_debug("[STAGE] Emergency Withdraw.")
            self.stage_window.withdraw()
            self._stop_processes_surgical()
            self.root.deiconify()
            self.root.lift()

    def _stop_processes_surgical(self, exclude_pid=None):
        """Kills tracked processes immediately."""
        log_debug("[PROCESS] Surgical stop initiated.")
        for p_attr in ['ffplay_proc', 'stream_proc', 'ppt_proc']:
            proc = getattr(self, p_attr)
            if proc:
                if exclude_pid and proc.pid == exclude_pid:
                    continue
                try:
                    if sys.platform == "win32":
                        subprocess.run(["taskkill", "/F", "/T", "/PID", str(proc.pid)], 
                                     capture_output=True, creationflags=subprocess.CREATE_NO_WINDOW)
                    else: os.kill(proc.pid, 9)
                except: pass
                setattr(self, p_attr, None)
        
        # Powerpoint specific nuclear option
        if sys.platform == "win32":
             threading.Timer(0.5, self._nuclear_kill_ppt).start()

    def _nuclear_kill_ppt(self):
        """Specifically targets PowerPoint to ensure it releases the screen."""
        if sys.platform == "win32":
            for target in ["POWERPNT.EXE", "POWERPNT"]:
                try:
                    subprocess.run(["taskkill", "/F", "/T", "/IM", target], 
                                 capture_output=True, 
                                 creationflags=subprocess.CREATE_NO_WINDOW)
                except: pass

    def clear_stage(self):
        """Prepares stage for new content."""
        log_debug("[STAGE] Clearing stage content...")
        if not self.stage_window or not self.stage_window.winfo_exists() or self.stage_window.state() == 'withdrawn':
            self.show_black_screen()
        
        self._stop_processes_surgical()
        
        if self.stage_canvas:
            self.stage_canvas.config(image='')
            self.stage_canvas.image = None

    def show_image(self, slot_id):
        p = self.image_slots.get(slot_id)
        if not p or not os.path.exists(p): return
        ext = os.path.splitext(p)[1].lower()
        if ext in ['.pdf', '.ppt', '.pptx', '.pps', '.ppsx']:
            print(f"[IMAGE] Opening presentation: {p}", flush=True)
            self.show_black_screen()
            if self.stage_window: self.stage_window.update()
            time.sleep(0.3)
            try:
                p_norm = os.path.normpath(p)
                if ext in ['.ppt', '.pptx', '.pps', '.ppsx']:
                    try:
                        import winreg
                        key = winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"SOFTWARE\Microsoft\Windows\CurrentVersion\App Paths\powerpnt.exe")
                        ppt_exe, _ = winreg.QueryValueEx(key, "")
                        winreg.CloseKey(key)
                        self.ppt_proc = subprocess.Popen([ppt_exe, "/s", p_norm])
                        threading.Thread(target=self._ppt_watchdog, daemon=True).start()
                    except: os.startfile(p_norm)
                else: os.startfile(p_norm)
                # Wait for PPT then hide curtain
                self.root.after(3500, lambda: self.stage_window.withdraw() if self.stage_window and self.ppt_proc else None)
            except Exception as e: print(f"[IMAGE] Error: {e}", flush=True)
            return
        try:
            self.clear_stage()
            self.show_black_screen()
            img = Image.open(p)
            sw, sh = self.root.winfo_screenwidth(), self.root.winfo_screenheight()
            img.thumbnail((sw, sh), Image.Resampling.LANCZOS)
            photo = ImageTk.PhotoImage(img)
            self.stage_canvas.config(image=photo)
            self.stage_canvas.image = photo
        except Exception as e: print(f"[IMAGE] Error: {e}", flush=True)

    def _ppt_watchdog(self):
        if self.ppt_proc:
            self.ppt_proc.wait()
            print("[PPT] Exited.", flush=True)
            self.root.after(0, self.show_black_screen)

    def play_video(self, slot_id):
        p = self.video_slots.get(slot_id)
        if not p or not os.path.exists(p): return
        self.clear_stage()
        self.show_black_screen()
        if self.stage_window: self.stage_window.update()
        
        p_norm = os.path.normpath(p)
        log_debug(f"[VIDEO] Playing: {p_norm}")
        try:
            ff_path = get_ffplay_path()
            log_debug(f"[VIDEO] ffplay path: {ff_path}")
            
            # Use same robust redirection as stream to ensure window visibility in EXE
            self.ffplay_proc = subprocess.Popen(
                [ff_path, "-fs", "-alwaysontop", "-autoexit", "-v", "quiet", p_norm],
                stdin=subprocess.DEVNULL,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                **ffplay_process_options()
            )
            log_debug(f"[PROCESS] Started ffplay (PID: {self.ffplay_proc.pid})")
        except Exception as e: 
            log_error(f"Video Launch Error", e)

    def start_all(self):
        self.is_listening = True
        if PYGAME_AVAILABLE and not self.mixer_initialized:
            try:
                pygame.mixer.init()
                self.mixer_initialized = True
                # Pre-cache SFX to avoid first-play delay
                threading.Thread(target=self._pre_cache_sfx, daemon=True).start()
            except: pass
        self.show_black_screen()
        ip = get_local_ip()
        self.info_var.set(f"Live! IP: {ip}")

    def _pre_cache_sfx(self):
        """Indexes files, loads SFX, and primes both Sound and Music mixers."""
        log_debug("[AUDIO] Indexing audio and priming mixers...")
        
        # 1. Active Dither Keep-Alive
        try:
            # Create a 2D array for stereo mixer (2048 samples, 2 channels)
            dither = (np.random.randint(-1, 2, (2048, 2))).astype(np.int16)
            keep_alive = pygame.sndarray.make_sound(dither)
            self.keep_alive_channel = pygame.mixer.Channel(7)
            self.keep_alive_channel.set_volume(0.01)
            self.keep_alive_channel.play(keep_alive, loops=-1)
        except Exception as e: log_debug(f"[AUDIO] Keep-alive failed: {e}")

        # 2. Index Files for O(1) lookup
        search_dirs = [os.path.join(get_base_dir(), "music"), os.path.join(get_base_dir(), "dist", "music")]
        for md in search_dirs:
            if os.path.exists(md):
                try:
                    for f in os.listdir(md):
                        if f.lower().endswith(('.wav', '.mp3', '.ogg')):
                            path = os.path.join(md, f)
                            # Index by base name (e.g. "track01")
                            label_base = os.path.splitext(f)[0].lower()
                            self.audio_index[label_base] = path
                            # Index by full name (e.g. "track01.mp3")
                            self.audio_index[f.lower()] = path
                            
                            # Pre-cache as Sound object
                            if path not in self.sfx_cache:
                                self.sfx_cache[path] = pygame.mixer.Sound(path)
                except: pass
        log_debug(f"[AUDIO] Indexed {len(self.audio_index)} labels from {len(set(self.audio_index.values()))} files.")

        # 3. Prime Music Mixer (The 'Blip' Fix)
        try:
            log_debug("[AUDIO] Priming music mixer...")
            # Create a 100ms silent WAV in memory and play it through music mixer
            import io, wave
            with io.BytesIO() as wav_io:
                with wave.open(wav_io, 'wb') as wf:
                    wf.setnchannels(2); wf.setsampwidth(2); wf.setframerate(44100)
                    wf.writeframes(np.zeros(8820, dtype=np.int16).tobytes()) # 100ms stereo
                wav_io.seek(0)
                pygame.mixer.music.load(wav_io)
                pygame.mixer.music.set_volume(0.0)
                pygame.mixer.music.play()
                time.sleep(0.2)
                pygame.mixer.music.stop()
                # Restore volume immediately
                pygame.mixer.music.set_volume(self.track_volume * self.master_volume)
                log_debug("[AUDIO] Music mixer primed and volume restored.")
        except Exception as e: log_debug(f"[AUDIO] Music priming failed: {e}")

        # 4. Prime Sound Mixer
        if self.sfx_cache:
            try:
                first_s = list(self.sfx_cache.values())[0]
                first_s.set_volume(0.0); first_s.play(); time.sleep(0.1); first_s.stop()
            except: pass

    def _run_services(self):
        ip = get_local_ip()
        self.root.after(0, self._update_qr)
        for target in [self._tcp_stream, self._tcp_cmd, self._udp_cmd, self._discovery, self._usb_link, self._status_broadcaster]:
            threading.Thread(target=target, daemon=True).start()

    def _status_broadcaster(self):
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        while self.is_listening:
            try:
                status = {"type": "STATUS"}
                if PYGAME_AVAILABLE and pygame.mixer.get_init() and pygame.mixer.music.get_busy():
                    status["audio_pos"] = self.track_start_offset + (pygame.mixer.music.get_pos() / 1000.0)
                    status["duration"] = self.current_track_duration
                    status["track"] = self.current_track_label
                    status["is_playing"] = True
                else: status["is_playing"] = False
                sock.sendto(json.dumps(status).encode('utf-8'), ('255.255.255.255', 9997))
            except: pass
            time.sleep(1.0)

    def _update_qr(self):
        qr = qrcode.QRCode(version=1, box_size=5, border=1)
        pairing = "maestrotap-stagecast://pair?" + urlencode({
            "host": get_local_ip(), "port": PORT_TCP, "token": self.stagecast_token
        })
        qr.add_data(pairing)
        qr.make(fit=True)
        img = ImageTk.PhotoImage(qr.make_image(fill_color="white", back_color="#17161D").resize((120, 120), Image.Resampling.NEAREST))
        self.qr_label.config(image=img)
        self.qr_label.image = img

    def _discovery(self):
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        while self.is_listening:
            try:
                message = stagecast_sign(self.stagecast_token, f"DISCOVER:{get_local_ip()}")
                sock.sendto(message.encode('utf-8'), ('255.255.255.255', 9998))
            except: pass
            time.sleep(2)

    def _tcp_stream(self):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            s.bind(("0.0.0.0", PORT_TCP))
            s.listen(5)
            while self.is_listening:
                c, a = s.accept()
                threading.Thread(target=self._handle_stream, args=(c,), daemon=True).start()
        except: pass

    def _handle_stream(self, conn):
        ff_path = get_ffplay_path()
        # The receiver removes the phone's frame-length headers below before
        # passing the resulting raw MJPEG stream to ffplay.
        flags = [
            "-f", "mjpeg",
            "-fflags", "nobuffer",
            "-flags", "low_delay",
            "-avioflags", "direct",
            "-analyzeduration", "0",
            "-probesize", "32",
            "-framedrop",
            "-sync", "ext",
            "-vf", "setpts=0",
        ]
        cmd_list = [ff_path] + flags + ["-fs", "-alwaysontop", "-"]
        
        log_debug(f"[STREAM] Starting ffplay stream...")
        log_debug(f"[STREAM] Command: {' '.join(cmd_list)}")

        try:
            # CREATE_NO_WINDOW only suppresses ffplay's console host. Its SDL
            # full-screen video window remains visible.
            self.stream_proc = subprocess.Popen(
                cmd_list,
                stdin=subprocess.PIPE,
                stdout=subprocess.DEVNULL,
                stderr=subprocess.DEVNULL,
                bufsize=0,
                **ffplay_process_options()
            )
            p = self.stream_proc
            log_debug(f"[STREAM] ffplay process started (PID: {p.pid})")
        except Exception as e:
            log_error("Failed to launch ffplay for stream", e)
            conn.close()
            return
        
        vcam = None
        if VIRTUALCAM_AVAILABLE and self.use_virtual_cam.get():
            try:
                vcam = pyvirtualcam.Camera(width=1280, height=720, fps=30)
                log_debug("[STREAM] Virtual Camera output active.")
            except Exception as e:
                log_error("Virtual Camera failed to initialize", e)

        frame_queue = queue.Queue(maxsize=1)
        writer_stop = threading.Event()
        writer_error = []

        def send_to_virtual_camera(jpg):
            if not vcam:
                return
            try:
                frame = cv2.imdecode(np.frombuffer(jpg, dtype=np.uint8), cv2.IMREAD_COLOR)
                if frame is not None:
                    frame = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
                    if frame.shape[1] != 1280 or frame.shape[0] != 720:
                        frame = cv2.resize(frame, (1280, 720))
                    vcam.send(frame)
                    vcam.sleep_until_next_frame()
            except Exception as ve:
                logging.debug(f"Virtual cam processing error: {ve}")

        def ffplay_writer():
            while not writer_stop.is_set():
                try:
                    jpg = frame_queue.get(timeout=0.25)
                except queue.Empty:
                    continue
                try:
                    if p.poll() is not None:
                        raise BrokenPipeError("ffplay process exited")
                    p.stdin.write(jpg)
                    send_to_virtual_camera(jpg)
                except (BrokenPipeError, OSError) as exc:
                    writer_error.append(exc)
                    writer_stop.set()
                    break

        def queue_latest_frame(jpg):
            # Never let ffplay or virtual-camera rendering create a backlog.
            # If output is busy, discard its pending stale frame and retain the
            # newest camera image instead.
            try:
                frame_queue.put_nowait(jpg)
            except queue.Full:
                try:
                    frame_queue.get_nowait()
                except queue.Empty:
                    pass
                try:
                    frame_queue.put_nowait(jpg)
                except queue.Full:
                    pass

        writer_thread = threading.Thread(target=ffplay_writer, daemon=True)
        writer_thread.start()

        try:
            conn.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            # Android DataOutputStream.writeUTF uses a two-byte big-endian byte
            # count. Stagecast envelopes contain ASCII only, so normal UTF-8 is
            # byte-compatible with Java's modified UTF encoding here.
            auth_size = struct.unpack(">H", recv_exact(conn, 2))[0]
            auth = recv_exact(conn, auth_size).decode("utf-8")
            if self._verify_stagecast(auth) != "STREAM":
                log_debug("[STREAM] Rejected unauthenticated connection.")
                return
            packet_buffer = bytearray()
            legacy_frame_buffer = bytearray()
            stream_mode = None

            while self.is_listening:
                chunk = conn.recv(16384)
                if not chunk:
                    log_debug("[STREAM] Connection closed by app.")
                    break

                try:
                    if writer_error:
                        raise writer_error[0]
                    packet_buffer.extend(chunk)

                    # Current phones prefix every JPEG with a four-byte,
                    # big-endian size. Older builds sent concatenated JPEGs
                    # directly; detect and continue to support both formats.
                    if stream_mode is None and len(packet_buffer) >= 4:
                        if packet_buffer[:2] == b'\xff\xd8':
                            stream_mode = "raw"
                            log_debug("[STREAM] Detected legacy raw MJPEG stream.")
                        else:
                            first_size = struct.unpack(">I", packet_buffer[:4])[0]
                            if 0 < first_size <= 4 * 1024 * 1024:
                                stream_mode = "framed"
                                log_debug("[STREAM] Detected length-framed MJPEG stream.")
                            else:
                                raise ValueError(f"Invalid video frame size: {first_size}")

                    if stream_mode == "raw":
                        payload = bytes(packet_buffer)
                        packet_buffer.clear()
                        legacy_frame_buffer.extend(payload)
                        while True:
                            start = legacy_frame_buffer.find(b'\xff\xd8')
                            end = legacy_frame_buffer.find(b'\xff\xd9', start + 2) if start != -1 else -1
                            if start == -1 or end == -1:
                                if start > 0:
                                    del legacy_frame_buffer[:start]
                                break
                            jpg = bytes(legacy_frame_buffer[start:end + 2])
                            del legacy_frame_buffer[:end + 2]
                            queue_latest_frame(jpg)

                    elif stream_mode == "framed":
                        while len(packet_buffer) >= 4:
                            frame_size = struct.unpack(">I", packet_buffer[:4])[0]
                            if frame_size <= 0 or frame_size > 4 * 1024 * 1024:
                                raise ValueError(f"Invalid video frame size: {frame_size}")
                            if len(packet_buffer) < 4 + frame_size:
                                break
                            jpg = bytes(packet_buffer[4:4 + frame_size])
                            del packet_buffer[:4 + frame_size]
                            queue_latest_frame(jpg)
                except (BrokenPipeError, OSError) as e:
                    # Check if we were the ones who killed it
                    if self.stream_proc is not None:
                        log_error(f"Pipe broken (ffplay crashed). Error Code: {getattr(e, 'winerror', 'N/A')}", e)
                    else:
                        log_debug("[STREAM] Pipe closed (intentionally killed).")
                    break
        except Exception as e:
            if self.is_listening:
                log_error("Stream loop exception", e)
        finally: 
            log_debug("[STREAM] Cleaning up stream processes.")
            writer_stop.set()
            try: 
                if p.poll() is None:
                    p.terminate()
                    p.wait(timeout=1.0)
            except: 
                try: p.kill()
                except: pass
            if vcam: vcam.close()
            conn.close()
            log_debug("[STREAM] Stream handler finished.")

    def _tcp_cmd(self):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        try:
            s.bind(("0.0.0.0", PORT_TCP_CMD))
            s.listen(5)
            s.settimeout(1.0)
            while self.is_listening:
                try:
                    c, a = s.accept()
                    d = c.recv(1024)
                    if d:
                        m = d.decode('utf-8').strip()
                        self.root.after(0, lambda msg=m: self._process_command(msg))
                    c.close()
                except socket.timeout: continue
        except: pass

    def _udp_cmd(self):
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(("", PORT_UDP))
        s.settimeout(1.0)
        while self.is_listening:
            try:
                d, a = s.recvfrom(1024)
                m = d.decode('utf-8').strip()
                self.root.after(0, lambda msg=m: self._process_command(msg))
            except socket.timeout: continue

    def _process_command(self, msg):
        now = time.time()
        print(f"[RAW-CMD] {msg}", flush=True)
        msg = self._verify_stagecast(msg.strip())
        if msg is None:
            log_debug("[CMD] Rejected unauthenticated command.")
            return
        parts = msg.split('::')
        cmd = parts[0].strip().upper()
        if "VOLUME" not in cmd:
            if msg in self.cmd_history and now - self.cmd_history[msg] < 0.2: return
            self.cmd_history[msg] = now
        if cmd == "PLAY_AUDIO":
            if len(parts) > 1: threading.Thread(target=self.play_network_audio, args=(parts[1], False), daemon=True).start()
        elif cmd == "PLAY_SFX":
            if len(parts) > 1: self.play_network_audio(parts[1], True) # Direct call for instant SFX
        elif cmd == "STOP_AUDIO": 
            self.stop_music()
            self.clear_stage()
        elif cmd == "STOP_SFX":
            if PYGAME_AVAILABLE and pygame.mixer.get_init():
                pygame.mixer.stop()
        elif cmd == "SET_VOLUME":
            if len(parts) > 1: self.set_music_volume(float(parts[1]))
        elif cmd == "SET_MASTER_VOLUME":
            if len(parts) > 1: self.set_master_volume_val(float(parts[1]))
        elif cmd == "FADE_OUT_AUDIO":
            fade_time = 1.0
            if len(parts) > 1:
                try: fade_time = float(parts[1])
                except: pass
            if PYGAME_AVAILABLE and pygame.mixer.get_init():
                pygame.mixer.music.fadeout(int(fade_time * 1000))
        elif cmd == "PAUSE_AUDIO":
            self.stop_music()
        elif cmd == "RESUME_AUDIO":
            self.resume_music()
        elif cmd == "TOGGLE_PAUSE":
            if PYGAME_AVAILABLE and pygame.mixer.get_init():
                if self.last_audio_status.get() == "Paused" or self.last_audio_status.get() == "Stopped":
                    self.resume_music()
                else:
                    self.stop_music()
        elif "START" in cmd:
            if "CAMERA" in cmd: self.show_black_screen()
            elif "IMAGE" in cmd:
                tid = 1
                if "_" in cmd:
                    parts_u = cmd.split("_")
                    for p in parts_u:
                        if p.isdigit(): tid = int(p); break
                elif len(parts) > 1 and parts[1].isdigit():
                    tid = int(parts[1])
                self.show_image(tid)
            elif "VIDEO" in cmd:
                tid = 1
                if "_" in cmd:
                    parts_u = cmd.split("_")
                    for p in parts_u:
                        if p.isdigit(): tid = int(p); break
                elif len(parts) > 1 and parts[1].isdigit():
                    tid = int(parts[1])
                self.play_video(tid)
        elif "STOP" in cmd:
            if "STOP_CAMERA" in cmd:
                self.clear_stage()
            else:
                self.clear_stage()

    def pause_music_with_fade(self):
        if not PYGAME_AVAILABLE or not pygame.mixer.get_init() or not pygame.mixer.music.get_busy(): return
        if self.is_fading: return
        self.is_fading = True
        fade_ms = self.cross_fade_ms.get()
        steps = 10
        orig_vol = self.track_volume * self.master_volume
        
        def _fade():
            for i in range(steps, -1, -1):
                if not self.is_listening: break
                pygame.mixer.music.set_volume(orig_vol * (i / steps))
                time.sleep(fade_ms / (steps * 1000.0))
            pygame.mixer.music.pause()
            pygame.mixer.music.set_volume(orig_vol) # Reset vol for when it resumes
            self.root.after(0, lambda: self.last_audio_status.set("Paused"))
            self.is_fading = False
        
        threading.Thread(target=_fade, daemon=True).start()

    def resume_music(self):
        if not PYGAME_AVAILABLE or not pygame.mixer.get_init(): return
        pygame.mixer.music.unpause()
        self.root.after(0, lambda: self.last_audio_status.set(f"Playing: {self.current_track_label}"))

    def play_network_audio(self, label, is_sfx=False):
        if not PYGAME_AVAILABLE or not self.mixer_initialized: return
        
        # O(1) Lookup: Skip disk searching on the UI thread
        clean_label = label.lower().strip()
        found_path = self.audio_index.get(clean_label)
        
        if not found_path:
            # Try stripping extension if it was provided in the label
            label_no_ext = os.path.splitext(clean_label)[0]
            found_path = self.audio_index.get(label_no_ext)

        if not found_path:
            # Fallback for prefix match (e.g. "Track" matches "Track01")
            for k, v in self.audio_index.items():
                if k.startswith(clean_label):
                    found_path = v; break

        if found_path:
            try:
                if is_sfx:
                    # Instant play from RAM cache
                    if found_path in self.sfx_cache:
                        snd = self.sfx_cache[found_path]
                        snd.set_volume(self.track_volume * self.master_volume)
                        snd.play()
                    else:
                        # Safety fallback
                        s = pygame.mixer.Sound(found_path)
                        s.set_volume(self.track_volume * self.master_volume)
                        s.play()
                        self.sfx_cache[found_path] = s
                else:
                    pygame.mixer.music.load(found_path)
                    pygame.mixer.music.set_volume(self.track_volume * self.master_volume)
                    pygame.mixer.music.play()
                    self.current_track_label = label
                    self.track_start_offset = 0.0
                    try:
                        self.current_track_duration = pygame.mixer.Sound(found_path).get_length()
                    except:
                        self.current_track_duration = 0.0
                self.root.after(0, lambda: self.last_audio_status.set(f"Playing: {label}"))
            except Exception as e: print(f"Audio Error: {e}", flush=True)
        else:
            print(f"[AUDIO] Track not found: {label}", flush=True)

    def stop_music(self):
        """Stops BOTH background music and all active SFX channels."""
        if PYGAME_AVAILABLE and pygame.mixer.get_init():
            # Fade out the main music
            pygame.mixer.music.fadeout(1000)
            # Immediately stop all SFX channels as well
            pygame.mixer.stop() 
            self.root.after(0, lambda: self.last_audio_status.set("Stopped"))

    def set_master_volume_val(self, vol):
        self.master_volume = max(0.0, min(1.0, vol))
        self._update_mixer_volume()

    def set_music_volume(self, vol):
        self.track_volume = max(0.0, min(1.0, vol))
        self._update_mixer_volume()
        
    def _update_mixer_volume(self):
        if PYGAME_AVAILABLE and pygame.mixer.get_init():
            nv = self.track_volume * self.master_volume
            pygame.mixer.music.set_volume(nv)
            # Update volume for any active SFX in the cache too
            for s in self.sfx_cache.values():
                try: s.set_volume(nv)
                except: pass
            print(f"[VOLUME] Adjusted to: {nv:.2f} (Track: {self.track_volume:.2f}, Master: {self.master_volume:.2f})", flush=True)

    def _verify_stagecast(self, envelope):
        try:
            version, timestamp_text, nonce, payload, supplied_mac = envelope.split('|', 4)
            timestamp = int(timestamp_text)
            now_ms = int(time.time() * 1000)
            # Show networks are often deliberately offline, so the phone and
            # laptop clocks may not be synchronized. Authenticate with the
            # pairing key and one-time nonce without rejecting clock skew.
            if version != STAGECAST_VERSION:
                return None
            body = f"{timestamp}|{nonce}|{payload}"
            expected = _b64url(hmac.new(
                _decode_token(self.stagecast_token), body.encode("utf-8"), hashlib.sha256
            ).digest())
            if not hmac.compare_digest(expected, supplied_mac):
                return None
            cutoff = now_ms - STAGECAST_MAX_CLOCK_SKEW_MS
            self.stagecast_nonces = {key: seen for key, seen in self.stagecast_nonces.items() if seen >= cutoff}
            if nonce in self.stagecast_nonces:
                return None
            self.stagecast_nonces[nonce] = now_ms
            return payload
        except (TypeError, ValueError):
            return None

    def _usb_link(self):
        try:
            subprocess.run(['adb', '-d', 'reverse', f'tcp:{PORT_TCP}', f'tcp:{PORT_TCP}'], creationflags=subprocess.CREATE_NO_WINDOW if sys.platform.startswith('win') else 0)
        except: pass

    def reset_all(self):
        self.clear_stage()
        self._nuclear_kill_ppt()
        self.info_var.set("Ready...")

if __name__ == "__main__":
    try:
        root = tk.Tk()
        app = ReceiverApp(root)
        root.mainloop()
    except Exception as fatal_e:
        import traceback
        tb_str = traceback.format_exc()
        print(f"FATAL STARTUP ERROR:\n{tb_str}", flush=True)
        try:
            logging.error(f"FATAL STARTUP ERROR: {tb_str}")
        except: pass
        try:
            r = tk.Tk()
            r.withdraw()
            messagebox.showerror("MaestroTap Receiver Fatal Error", f"Application failed to start:\n\n{fatal_e}\n\n{tb_str}")
        except: pass
        sys.exit(1)
