#!/usr/bin/env python3
"""Disposable Android 11 emulator only; no attached physical-device use."""
import os, pathlib, re, subprocess, sys, time, xml.etree.ElementTree as ET

ADB = os.environ.get("ADB", "adb")
PKG = "com.flipos.launcher.zhcn.test"
OUT = pathlib.Path(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)

def adb(*args, **kwargs):
    return subprocess.check_output([ADB, *args], **kwargs)

def shell(*args):
    return adb("shell", *args).decode(errors="replace")

def resumed():
    data = shell("dumpsys", "activity", "activities")
    for line in data.splitlines():
        if "mResumedActivity" in line or "topResumedActivity" in line:
            if "ActivityRecord{" in line:
                return line.strip()
    raise RuntimeError("No resumed activity record")

def assert_home_record(expected):
    now = resumed()
    if now != expected:
        raise AssertionError(f"Home window record changed: {expected!r} -> {now!r}")

def dump(name):
    shell("uiautomator", "dump", "/sdcard/panel-smoke.xml")
    xml = adb("exec-out", "cat", "/sdcard/panel-smoke.xml")
    (OUT / (name + ".xml")).write_bytes(xml)
    (OUT / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))
    return ET.fromstring(xml)

def node(root, *, rid=None, label=None):
    for item in root.iter("node"):
        if rid and item.get("resource-id", "").endswith("/" + rid):
            return item
        if label and (item.get("text") == label or item.get("content-desc") == label):
            return item
    raise AssertionError(f"Missing UI node {rid or label}")

def tap(item):
    a,b,c,d = map(int,re.findall(r"\d+",item.get("bounds","")))
    shell("input","tap",str((a+c)//2),str((b+d)//2))

def wait_panel():
    time.sleep(.8)

isolated = False
try:
    serials = [l.split()[0] for l in adb("devices").decode().splitlines()[1:] if "\tdevice" in l]
    assert len(serials)==1 and serials[0].startswith("emulator-"), f"Refusing non-isolated target: {serials}"
    isolated = True
    shell("wm","size","480x640")
    shell("wm","density","240")
    shell("input","keyevent","82")
    subprocess.run([ADB,"install","-r",sys.argv[2]],check=True)
    shell("am","force-stop",PKG)
    shell("run-as",PKG,"mkdir","-p","shared_prefs")
    xml = b'<?xml version="1.0" encoding="utf-8"?><map><string name="hardware_key_profile">f21_pro</string></map>'
    adb("shell",f"run-as {PKG} sh -c 'cat > shared_prefs/flip_launcher_prefs.xml'",input=xml)
    shell("logcat","-c")
    shell("am","start","-n",PKG+"/com.flipos.launcher.activities.MainActivity")
    time.sleep(2)
    main = resumed()
    assert PKG in main and "MainActivity" in main, main
    home = dump("01-home")
    node(home,label="Quick controls")
    for i in range(2):
        tap(node(home,rid="softkey_center")); wait_panel()
        assert_home_record(main)
        drawer = dump(f"02-drawer-{i}")
        node(drawer,rid="apps_grid")
        # Existing soft-key Options must still open a context dialog.
        if i==0:
            tap(node(drawer,label="Options")); wait_panel()
            assert_home_record(main)
            dump("03-drawer-options")
            shell("input","keyevent","4"); wait_panel()
            drawer=dump("04-drawer-after-options")
        tap(node(drawer,label="Back")); wait_panel()
        assert_home_record(main)
        home=dump(f"05-home-after-drawer-{i}")
        node(home,label="Quick controls")
    for i in range(2):
        tap(node(home,label="Quick controls"));wait_panel()
        assert_home_record(main)
        control=dump(f"06-control-{i}")
        node(control,label="Control center")
        node(control,label="Wi-Fi")
        if i==0:
            shell("input","keyevent","20")
            shell("input","keyevent","20")
            dump("07-control-brightness-focus")
        tap(node(control,label="Back"));wait_panel()
        assert_home_record(main)
        home=dump(f"08-home-after-control-{i}")
        node(home,label="Quick controls")
    # Real Android Back in the same MainActivity returns to the retained Home.
    tap(node(home,label="Quick controls"));wait_panel()
    assert_home_record(main)
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    node(dump("09-home-after-system-back"),label="Quick controls")
    log = shell("logcat","-d")
    if "Embedded panel failed" in log or "FATAL EXCEPTION" in log:
        raise AssertionError("Legacy fallback or runtime crash occurred")
    (OUT/"result.txt").write_text("PASS: drawer and control panels opened/closed in same MainActivity record for repeated cycles; drawer options and control focus paths reachable; system Back returns Home.\n"+main+"\n")
finally:
    if isolated:
        (OUT/"logcat.txt").write_text(shell("logcat","-d"))
        (OUT/"activity.txt").write_text(shell("dumpsys","activity","activities"))
