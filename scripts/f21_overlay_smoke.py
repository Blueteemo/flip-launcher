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
    for i in range(2):
        tap(node(home,rid="softkey_center")); wait_panel()
        assert_home_record(main)
        drawer = dump(f"02-drawer-{i}")
        grid=node(drawer,rid="apps_grid")
        focus=[row for row in grid.iter("node") if row.get("focused")=="true"]
        assert focus, "Drawer touch entry does not assign actual row focus"
        shell("input","keyevent","22");wait_panel()
        moved=dump(f"02-drawer-focus-moved-{i}")
        moved_focus=[row for row in node(moved,rid="apps_grid").iter("node") if row.get("focused")=="true"]
        assert moved_focus, "Drawer focus missing after D-pad"
        drawer=moved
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
        node(home,label="Quick")
    for i in range(2):
        tap(node(home,label="Quick"));wait_panel()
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
        node(home,label="Quick")
    # Real Android Back in the same MainActivity returns to the retained Home.
    tap(node(home,label="Quick"));wait_panel()
    assert_home_record(main)
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    node(dump("09-home-after-system-back"),label="Quick")
    # Left panel uses exactly the same retained Home window and public listener API.
    home = dump("10-home-before-notices")
    tap(node(home,label="Notices"));wait_panel()
    assert_home_record(main)
    notices = dump("11-notices-no-access")
    node(notices,rid="empty_view")
    tap(node(notices,label="Select"));wait_panel()
    assert "com.android.settings" in resumed(), resumed()
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    node(dump("11-notices-return-from-access"),rid="empty_view")
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    # Grant only on disposable emulator; never use on a physical phone.
    shell("cmd","notification","allow_listener",PKG+"/com.flipos.launcher.service.NotificationCountService")
    time.sleep(1)
    shell("cmd","notification","post","-t","SmokeNotice1","smoke1","Example_body")
    shell("cmd","notification","post","-t","SmokeNotice2","smoke2","Second_body")
    time.sleep(1)
    tap(node(dump("12-home-with-notices"),label="Notices"));wait_panel()
    assert_home_record(main)
    notices = dump("13-notices-with-rows")
    node(notices,label="SmokeNotice1")
    node(notices,label="SmokeNotice2")
    # Shell notifications have no content intent: tapping must not clear them.
    tap(node(notices,label="SmokeNotice2")); wait_panel()
    assert_home_record(main)
    node(dump("14-notice-without-intent"),label="SmokeNotice2")
    shell("input","keyevent","20"); wait_panel()
    notices=dump("15-notice-focus")
    focus = [n for n in notices.iter("node") if n.get("focused") == "true"]
    assert focus, "No focused notification row"
    tap(node(notices,label="Clear"));wait_panel()
    notices=dump("16-notice-dismiss-one")
    titles={n.get("text") for n in notices.iter("node")}
    assert len(titles.intersection({"SmokeNotice1","SmokeNotice2"}))==1, titles
    tap(node(notices,label="Clear all"));wait_panel()
    confirmed=dump("17-notice-confirm-all")
    tap(node(confirmed,rid="button1"));wait_panel()
    empty=dump("18-notices-dismissed")
    assert not any(n.get("text") in {"SmokeNotice1","SmokeNotice2"} for n in empty.iter("node"))
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    home=dump("19-home-after-notices")
    # Short no-audio A/B recording of right and left panel, same geometry.
    recorder=subprocess.Popen([ADB,"shell","screenrecord","--size","480x640","--bit-rate","3000000","--time-limit","10","/sdcard/panel-smoke.mp4"])
    time.sleep(1)
    for label in ("Notices","Quick","Notices","Quick"):
        tap(node(home,label=label));time.sleep(.65)
        shell("input","keyevent","4");time.sleep(.55)
        assert_home_record(main)
    recorder.wait(timeout=15)
    adb("pull","/sdcard/panel-smoke.mp4",str(OUT/"left-right-panels.mp4"))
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
    shell("cmd","notification","post","-t","SmokeNotice1","smoke1","Example_body")
    shell("cmd","notification","post","-t","SmokeNotice2","smoke2","Second_body")
    time.sleep(.8)
    tap(node(home,label="通知"));wait_panel()
    assert_home_record(zh_main)
    dump("32-zh-notices")
    shell("input","keyevent","4");wait_panel()
    home=dump("33-zh-home")
    tap(node(home,label="快捷"));wait_panel()
    assert_home_record(zh_main)
    dump("34-zh-control")
    shell("input","keyevent","4");wait_panel()
    assert_home_record(zh_main)
    log = shell("logcat","-d")
    if "Embedded panel failed" in log or "FATAL EXCEPTION" in log:
        raise AssertionError("Legacy fallback or runtime crash occurred")
    (OUT/"result.txt").write_text("PASS: drawer, control and notices panels opened/closed in same MainActivity record for repeated cycles; drawer options and control focus paths reachable; system Back returns Home.\n"+main+"\n")
finally:
    if isolated:
        (OUT/"logcat.txt").write_text(shell("logcat","-d"))
        (OUT/"activity.txt").write_text(shell("dumpsys","activity","activities"))
