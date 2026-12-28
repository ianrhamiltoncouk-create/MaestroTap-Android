# -*- mode: python ; coding: utf-8 -*-
import sys
import os
import shutil

binaries = []
datas = []

if sys.platform.startswith('win'):
    import site
    sp_dirs = site.getsitepackages() if hasattr(site, 'getsitepackages') else []
    sp_dirs.append(os.path.dirname(sys.executable))
    for sp in sp_dirs:
        pyzbar_dir = os.path.join(sp, 'pyzbar')
        iconv = os.path.join(pyzbar_dir, 'libiconv.dll')
        zbar = os.path.join(pyzbar_dir, 'libzbar-64.dll')
        if os.path.exists(iconv) and os.path.exists(zbar):
            binaries.append((iconv, 'pyzbar'))
            binaries.append((zbar, 'pyzbar'))
            break
    # Bundle ffplay from either the project directory or PATH. Previously the
    # Windows build only checked the project root, producing an EXE that accepted
    # camera streams but could not display them on another computer.
    ffplay_path = os.path.abspath('ffplay.exe') if os.path.exists('ffplay.exe') else shutil.which('ffplay.exe')
    if ffplay_path:
        binaries.append((ffplay_path, '.'))

    # Bundle Tk explicitly. Some Windows Python installations can run Tk but
    # fail PyInstaller's automatic Tcl/Tk discovery, which otherwise produces
    # a receiver that exits immediately on launch.
    python_root = sys.prefix
    tcl_root = os.path.join(python_root, 'tcl')
    tkinter_pyd = os.path.join(python_root, 'DLLs', '_tkinter.pyd')
    tcl_dll = os.path.join(python_root, 'DLLs', 'tcl86t.dll')
    tk_dll = os.path.join(python_root, 'DLLs', 'tk86t.dll')
    if os.path.isdir(os.path.join(tcl_root, 'tcl8.6')) and os.path.isdir(os.path.join(tcl_root, 'tk8.6')):
        datas.extend([
            (os.path.join(tcl_root, 'tcl8.6'), '_tcl_data'),
            (os.path.join(tcl_root, 'tk8.6'), '_tk_data'),
        ])
        binaries.extend([
            (tkinter_pyd, '.'),
            (tcl_dll, '.'),
            (tk_dll, '.'),
        ])
elif sys.platform == 'darwin':
    ffplay_path = shutil.which('ffplay')
    if ffplay_path:
        datas.append((ffplay_path, '.'))
    for zbar_lib in [
        '/opt/homebrew/lib/libzbar.dylib',
        '/usr/local/lib/libzbar.dylib',
        '/opt/homebrew/opt/zbar/lib/libzbar.dylib',
        '/usr/local/opt/zbar/lib/libzbar.dylib'
    ]:
        if os.path.exists(zbar_lib):
            binaries.append((zbar_lib, '.'))
            break

a = Analysis(
    ['receiver.py'],
    pathex=[],
    binaries=binaries,
    datas=datas,
    hiddenimports=['cryptography', 'cryptography.hazmat.primitives.ciphers.aead', 'cv2', 'pyzbar', 'pyvirtualcam', 'numpy', 'pygame', 'pygame.mixer', 'qrcode', 'PIL', 'PIL.Image', 'PIL.ImageTk', 'tkinter'],
    hookspath=['pyinstaller_hooks'],
    hooksconfig={},
    runtime_hooks=[],
    excludes=[],
    noarchive=False,
    optimize=0,
)
pyz = PYZ(a.pure)

exe = EXE(
    pyz,
    a.scripts,
    a.binaries,
    a.datas,
    [],
    name='MaestroTap_Receiver',
    debug=False,
    bootloader_ignore_signals=False,
    strip=False,
    upx=True,
    upx_exclude=[],
    runtime_tmpdir=None,
    console=False,
    disable_windowed_traceback=False,
    argv_emulation=False,
    target_arch=os.environ.get('TARGET_ARCH', None),
    codesign_identity=None,
    entitlements_file=None,
)

if sys.platform == 'darwin':
    app = BUNDLE(
        exe,
        name='MaestroTap_Receiver.app',
        icon=None,
        bundle_identifier='com.maestrotap.receiver',
    )

