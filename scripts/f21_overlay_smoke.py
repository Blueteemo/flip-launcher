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
    shell("wm","density","208")
    shell("settings","put","secure","immersive_mode_confirmations","confirmed")
    shell("settings","put","global","policy_control","immersive.navigation=*")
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
    node(home,label="Quick")
    # Choose a bundled wallpaper through the same visible launcher settings
    # flow. This creates a real matching frost cache; no test-only production
    # entry point or fabricated cache file is used.
    center=node(home,rid="softkey_center")
    a,b,c,d=map(int,re.findall(r"\d+",center.get("bounds","")))
    x,y=(a+c)//2,(b+d)//2
    shell("input","swipe",str(x),str(y),str(x),str(y),"800");wait_panel()
    tap(node(dump("00-settings"),label="Appearance"));wait_panel()
    tap(node(dump("00-appearance"),label="Set Wallpaper"));wait_panel()
    tap(node(dump("00-wallpapers"),rid="thumb"));time.sleep(2)
    cache=shell("run-as",PKG,"ls","-l","cache/selected-wallpaper-frost.bin")
    assert "selected-wallpaper-frost.bin" in cache, cache
    shell("input","keyevent","4");wait_panel()
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    home=dump("01-home-wallpaper")
    # Inspect the English settings and other subpages at the same resolution.
    home=dump("20-en-home")
    center=node(home,rid="softkey_center")
    a,b,c,d=map(int,re.findall(r"\d+",center.get("bounds","")))
    x,y=(a+c)//2,(b+d)//2
    shell("input","swipe",str(x),str(y),str(x),str(y),"800");wait_panel()
    en_settings=dump("21-en-settings")
    tap(node(en_settings,label="Appearance"));wait_panel()
    dump("22-en-appearance")
    shell("input","keyevent","4");wait_panel()
    tap(node(dump("23-en-settings"),label="Notifications"));wait_panel()
    dump("24-en-notification-settings")
    shell("input","keyevent","4");wait_panel()
    tap(node(dump("25-en-settings"),label="Home Screen & Keys"));wait_panel()
    dump("26-en-home-keys")
    shell("input","keyevent","4");wait_panel()
    settings=dump("27-en-settings")
    try:
        language=node(settings,label="Language")
    except AssertionError:
        shell("input","swipe","240","448","240","124","450");wait_panel()
        language=node(dump("28-en-settings-scroll"),label="Language")
    tap(language);wait_panel()
    dialog=dump("29-language-picker")
    tap(node(dialog,label="简体中文"));time.sleep(1.5)
    zh_settings=dump("30-zh-settings")
    # Locale recreation is expected; switch only in disposable emulator.
    shell("input","keyevent","4");wait_panel()
    home=dump("31-zh-home")
    node(home,label="快捷")
    zh_main=resumed()
    assert PKG in zh_main and "MainActivity" in zh_main
    center=node(home,rid="softkey_center")
    a,b,c,d=map(int,re.findall(r"\d+",center.get("bounds","")))
    x,y=(a+c)//2,(b+d)//2
    shell("input","swipe",str(x),str(y),str(x),str(y),"800");wait_panel()
    zh=dump("32-zh-settings-full")
    shell("input","keyevent","20");wait_panel()
    dump("32-zh-settings-focus")
    tap(node(zh,label="外观"));wait_panel()
    dump("33-zh-appearance")
    shell("input","keyevent","20");wait_panel()
    dump("33-zh-appearance-focus")
    shell("input","keyevent","4");wait_panel()
    zh=dump("34-zh-settings-return")
    # Other subpages validated in English; these screenshots focus the exact
    # language and geometry the owner asked to inspect.
    shell("input","keyevent","4");wait_panel()
    assert_home_record(zh_main)
    log = shell("logcat","-d")
    if "Embedded panel failed" in log or "FATAL EXCEPTION" in log:
        raise AssertionError("Legacy fallback or runtime crash occurred")
    (OUT/"result.txt").write_text("PASS: actual Settings root/subpages navigated in English and Chinese with static wallpaper cache, Home restored.\n"+main+"\n")
finally:
    if isolated:
        (OUT/"logcat.txt").write_text(shell("logcat","-d"))
        (OUT/"activity.txt").write_text(shell("dumpsys","activity","activities"))
