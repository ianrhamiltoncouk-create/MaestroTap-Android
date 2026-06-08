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
import tkinter as tk
from tkinter import ttk, messagebox, filedialog
from PIL import Image, ImageTk
import cv2
import numpy as np

try:
    import pygame
    pygame.mixer.pre_init(44100, -16, 2, 4096)
    PYGAME_AVAILABLE = True
except ImportError:
    PYGAME_AVAILABLE = False

try:
    import pyvirtualcam
    VIRTUALCAM_AVAILABLE = True
except ImportError:
    VIRTUALCAM_AVAILABLE = False

try:
    from pyzbar.pyzbar import decode
    ZBAR_AVAILABLE = True
except ImportError:
    ZBAR_AVAILABLE = False

# --- Terminal Logging ---
print(f"--- MaestroTap Receiver v3.1.7 ---", flush=True)

if sys.platform.startswith('win'):
    try:
        ctypes.windll.shcore.SetProcessDpiAwareness(1)
    except:
        try: ctypes.windll.user32.SetProcessDPIAware()
        except: pass

# --- Configuration ---
PORT_TCP = 8888
PORT_UDP = 9999
PORT_TCP_CMD = 10000

def get_base_dir():
    if getattr(sys, 'frozen', False): return os.path.dirname(sys.executable)
    return os.path.dirname(os.path.abspath(__file__))

def get_ffplay_path():
    exe = 'ffplay.exe' if sys.platform.startswith('win') else 'ffplay'
    if getattr(sys, 'frozen', False): return os.path.join(sys._MEIPASS, exe)
    return exe

def get_local_ip():
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(('10.255.255.255', 1))
        IP = s.getsockname()[0]
    except: IP = '127.0.0.1'
    finally: s.close()
    return IP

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
        self.sfx_cache = {} 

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
        tk.Label(header, text="V3.1.7 Force Sync", font=("Helvetica", 10), bg="#17161D", fg="#AAAAAA").pack()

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
        """Ensures the black stage window is visible and on top."""
        if not self.stage_window or not self.stage_window.winfo_exists():
            self.stage_window = tk.Toplevel(self.root)
            self.stage_window.title("Stage Output")
            self.stage_window.configure(bg="black")
            self.stage_canvas = tk.Label(self.stage_window, bg="black", borderwidth=0)
            self.stage_canvas.pack(fill=tk.BOTH, expand=True)
            
            # --- Handlers for Emergency Exit ---
            self.stage_window.bind("<Escape>", lambda e: self.withdraw_stage())
            self.stage_window.bind("<Double-Button-1>", lambda e: self.withdraw_stage())
            self.stage_canvas.bind("<Double-Button-1>", lambda e: self.withdraw_stage())
            
        self.stage_window.deiconify()
        self.stage_window.attributes("-fullscreen", True)
        self.stage_window.attributes("-topmost", True)
        self.stage_window.lift()
        self.stage_window.focus_force()

    def withdraw_stage(self):
        print("[STAGE] Emergency Withdraw.", flush=True)
        if self.stage_window and self.stage_window.winfo_exists():
            self.stage_window.withdraw()
            self._stop_processes_surgical()
            self.root.deiconify()
            self.root.lift()

    def _stop_processes_surgical(self):
        """Kills tracked processes immediately and also cleans up any orphaned instances."""
        print("[PROCESS] Surgical stop initiated.", flush=True)
        for p_attr in ['ffplay_proc', 'stream_proc', 'ppt_proc']:
            proc = getattr(self, p_attr)
            if proc:
                try:
                    print(f"[PROCESS] Killing {p_attr} (PID: {proc.pid})", flush=True)
                    # Try direct kill first
                    try: os.kill(proc.pid, 9)
                    except: pass
                    # Then tree kill
                    subprocess.run(["taskkill", "/F", "/T", "/PID", str(proc.pid)], capture_output=True, creationflags=subprocess.CREATE_NO_WINDOW if sys.platform.startswith('win') else 0)
                except Exception as e: print(f"[PROCESS] Kill error: {e}", flush=True)
                setattr(self, p_attr, None)
            
        # Nuclear cleanup: Kill any and all instances by name
        for target in ["ffplay.exe", "ffplay", "POWERPNT.EXE", "POWERPNT"]:
            try:
                cf = subprocess.CREATE_NO_WINDOW if sys.platform.startswith('win') else 0
                subprocess.run(["taskkill", "/F", "/T", "/IM", target], capture_output=True, creationflags=cf)
            except: pass

        # Nuclear fallback for PowerPoint (delayed)
        threading.Timer(1.0, self._nuclear_kill_ppt).start()

    def _nuclear_kill_ppt(self):
        for target in ["POWERPNT.EXE", "POWERPNT", "ffplay.exe", "ffplay"]:
            try:
                cf = subprocess.CREATE_NO_WINDOW if sys.platform.startswith('win') else 0
                subprocess.run(["taskkill", "/F", "/T", "/IM", target], capture_output=True, creationflags=cf)
            except: pass

    def clear_stage(self):
        """Prepares stage for new content by killing old ones surgically."""
        print("[STAGE] Clearing stage content...", flush=True)
        self.show_black_screen()
        if self.stage_window: self.stage_window.update()
        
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
        print(f"[VIDEO] Playing: {p}", flush=True)
        try:
            self.ffplay_proc = subprocess.Popen([get_ffplay_path(), "-fs", "-alwaysontop", "-autoexit", "-v", "quiet", p])
            print(f"[PROCESS] Started ffplay (PID: {self.ffplay_proc.pid})", flush=True)
        except Exception as e: print(f"[VIDEO] Launch Error: {e}", flush=True)

    def start_all(self):
        self.is_listening = True
        if PYGAME_AVAILABLE and not self.mixer_initialized:
            try:
                pygame.mixer.init()
                self.mixer_initialized = True
            except: pass
        self.show_black_screen()
        ip = get_local_ip()
        self.info_var.set(f"Live! IP: {ip}")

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
        qr.add_data(f"{get_local_ip()}:{PORT_TCP}")
        qr.make(fit=True)
        img = ImageTk.PhotoImage(qr.make_image(fill_color="white", back_color="#17161D").resize((120, 120), Image.Resampling.NEAREST))
        self.qr_label.config(image=img)
        self.qr_label.image = img

    def _discovery(self):
        sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_BROADCAST, 1)
        while self.is_listening:
            try:
                sock.sendto(f"STAGECAST_RECEIVER_{get_local_ip()}".encode('utf-8'), ('255.255.255.255', 9998))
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
        flags = ["-fflags", "nobuffer", "-flags", "low_delay", "-framedrop", "-probesize", "32"]
        self.stream_proc = subprocess.Popen([get_ffplay_path()] + flags + ["-fs", "-alwaysontop", "-"], stdin=subprocess.PIPE)
        p = self.stream_proc
        
        vcam = None
        if VIRTUALCAM_AVAILABLE and self.use_virtual_cam.get():
            try: vcam = pyvirtualcam.Camera(width=1280, height=720, fps=30)
            except: pass

        try:
            buffer = bytearray()
            while self.is_listening:
                chunk = conn.recv(4096)
                if not chunk: break
                p.stdin.write(chunk)
                if vcam:
                    buffer.extend(chunk)
                    start = buffer.find(b'\xff\xd8')
                    end = buffer.find(b'\xff\xd9', start)
                    if start != -1 and end != -1:
                        jpg = buffer[start:end+2]; del buffer[:end+2]
                        try:
                            f = cv2.imdecode(np.frombuffer(jpg, dtype=np.uint8), cv2.IMREAD_COLOR)
                            if f is not None:
                                f = cv2.cvtColor(f, cv2.COLOR_BGR2RGB)
                                if f.shape[1] != 1280 or f.shape[0] != 720: f = cv2.resize(f, (1280, 720))
                                vcam.send(f); vcam.sleep_until_next_frame()
                        except: pass
        except: pass
        finally: 
            try: p.terminate()
            except: pass
            if vcam: vcam.close()
            conn.close()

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
        msg = msg.strip()
        parts = msg.split('::')
        cmd = parts[0].strip().upper()
        if "VOLUME" not in cmd:
            if msg in self.cmd_history and now - self.cmd_history[msg] < 0.2: return
            self.cmd_history[msg] = now
        if cmd == "PLAY_AUDIO":
            if len(parts) > 1: threading.Thread(target=self.play_network_audio, args=(parts[1], False), daemon=True).start()
        elif cmd == "PLAY_SFX":
            if len(parts) > 1: threading.Thread(target=self.play_network_audio, args=(parts[1], True), daemon=True).start()
        elif cmd == "STOP_AUDIO": 
            self.stop_music()
            if PYGAME_AVAILABLE and pygame.mixer.get_init():
                pygame.mixer.stop()
            self.clear_stage()
        elif cmd == "STOP_SFX":
            if PYGAME_AVAILABLE and pygame.mixer.get_init():
                pygame.mixer.stop()
        elif cmd == "SET_VOLUME" or cmd == "SET_MASTER_VOLUME":
            if len(parts) > 1: self.set_music_volume(float(parts[1]))
        elif cmd == "PAUSE_AUDIO":
            if PYGAME_AVAILABLE and pygame.mixer.get_init():
                pygame.mixer.music.pause()
                self.root.after(0, lambda: self.last_audio_status.set("Paused"))
        elif cmd == "RESUME_AUDIO":
            if PYGAME_AVAILABLE and pygame.mixer.get_init():
                pygame.mixer.music.unpause()
                self.root.after(0, lambda: self.last_audio_status.set(f"Playing: {self.current_track_label}"))
        elif cmd == "TOGGLE_PAUSE":
            if PYGAME_AVAILABLE and pygame.mixer.get_init():
                if self.last_audio_status.get() == "Paused":
                    pygame.mixer.music.unpause()
                    self.root.after(0, lambda: self.last_audio_status.set(f"Playing: {self.current_track_label}"))
                else:
                    pygame.mixer.music.pause()
                    self.root.after(0, lambda: self.last_audio_status.set("Paused"))
        elif "START" in cmd:
            if "CAMERA" in cmd: self.show_black_screen()
            elif "IMAGE" in cmd:
                # Format: START_IMAGE_X or START_IMAGE::X or IMAGE_X
                tid = 1 # Default to slot 1
                if "_" in cmd:
                    parts = cmd.split("_")
                    for p in parts:
                        if p.isdigit(): tid = int(p); break
                elif len(parts) > 1 and parts[1].isdigit():
                    tid = int(parts[1])
                self.show_image(tid)
            elif "VIDEO" in cmd:
                # Format: START_VIDEO_X or START_VIDEO::X or VIDEO_X
                tid = 1 # Default to slot 1
                if "_" in cmd:
                    parts = cmd.split("_")
                    for p in parts:
                        if p.isdigit(): tid = int(p); break
                elif len(parts) > 1 and parts[1].isdigit():
                    tid = int(parts[1])
                self.play_video(tid)
        elif "STOP" in cmd:
            if "STOP_CAMERA" in cmd:
                # App sends STOP_CAMERA (id=0) when stream stops or during main stop.
                # Always kill the stream/video to be sure.
                self.clear_stage()
            else:
                # Generic STOP
                self.clear_stage()

    def play_network_audio(self, label, is_sfx=False):
        if not PYGAME_AVAILABLE or not self.mixer_initialized: return
        
        # Check both local music folder and dist/music for flexibility
        search_dirs = [
            os.path.join(get_base_dir(), "music"),
            os.path.join(get_base_dir(), "dist", "music")
        ]
        
        found_path = None
        for md in search_dirs:
            if not os.path.exists(md): continue
            try:
                files = os.listdir(md)
                for f in files:
                    if f.lower().startswith(label.lower()):
                        found_path = os.path.join(md, f)
                        break
                if found_path: break
            except Exception as e:
                print(f"[AUDIO] Error searching {md}: {e}", flush=True)

        if found_path:
            try:
                if is_sfx:
                    if found_path not in self.sfx_cache:
                        self.sfx_cache[found_path] = pygame.mixer.Sound(found_path)
                    self.sfx_cache[found_path].play()
                else:
                    pygame.mixer.music.load(found_path)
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
        if PYGAME_AVAILABLE and pygame.mixer.get_init():
            pygame.mixer.music.fadeout(1000)
            self.root.after(0, lambda: self.last_audio_status.set("Stopped"))

    def set_music_volume(self, vol):
        self.track_volume = max(0.0, min(1.0, vol))
        if PYGAME_AVAILABLE and pygame.mixer.get_init():
            nv = self.track_volume * self.master_volume
            pygame.mixer.music.set_volume(nv)
            print(f"[VOLUME] Adjusted to: {nv:.2f}", flush=True)

    def _usb_link(self):
        try:
            subprocess.run(['adb', '-d', 'reverse', f'tcp:{PORT_TCP}', f'tcp:{PORT_TCP}'], creationflags=subprocess.CREATE_NO_WINDOW if sys.platform.startswith('win') else 0)
        except: pass

    def reset_all(self):
        self.clear_stage()
        self._nuclear_kill_ppt()
        self.info_var.set("Ready...")

if __name__ == "__main__":
    root = tk.Tk()
    app = ReceiverApp(root)
    root.mainloop()
