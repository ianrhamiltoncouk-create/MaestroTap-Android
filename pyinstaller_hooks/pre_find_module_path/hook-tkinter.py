def pre_find_module_path(hook_api):
    # The receiver build supplies Tcl/Tk explicitly in its spec. Keep tkinter
    # discoverable even if PyInstaller's local Tcl runtime probe fails.
    pass
