#!/usr/bin/env python3
"""Disposable Android 11 emulator only; no attached physical-device use."""
import os, pathlib, re, struct, subprocess, sys, time, zlib, xml.etree.ElementTree as ET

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

def footer_motion(home, tag):
    """Capture real Quick transitions as a burst of raw screenshots.
    No hardware video encoder dependency; compare every captured frame."""
    quick=node(home,label="Quick")
    x1,y1,x2,y2=map(int,re.findall(r"\d+",quick.get("bounds","")))
    width,height=480,640
    rects=[(105,y2-8,175,y2-3),(305,y2-8,375,y2-3)]
    frames=[]
    def capture(stage):
        raw=adb("exec-out","screencap")
        w,h,fmt=struct.unpack_from("<III",raw)
        offset=len(raw)-w*h*4
        assert (w,h)==(width,height) and fmt in (1,2) and offset in (12,16),(w,h,fmt,offset)
        frames.append((stage,time.monotonic(),raw[offset:]))
    def burst(stage,command):
        proc=subprocess.Popen([ADB,"shell","input",*command],stdout=subprocess.PIPE,stderr=subprocess.PIPE)
        until=time.monotonic()+.7
        first=len(frames)
        # Screencap itself can take >0.4s on shared runners. Preserve three
        # observations per transition instead of aborting on host latency.
        # These are sampled states, not a claim of continuous animation FPS.
        while time.monotonic()<until or len(frames)-first<3: capture(stage)
        output,err=proc.communicate(timeout=5)
        assert proc.returncode==0,(output,err)
    capture("baseline")
    burst("entry",["tap",str((x1+x2)//2),str((y1+y2)//2)])
    capture("open")
    burst("exit",["keyevent","4"])
    capture("home")
    def sample(raw,regions):
        return b"".join(raw[(y*width+x0)*4:(y*width+x2)*4]
          for x0,y0,x2,y3 in regions for y in range(y0,y3))
    def content(raw):
        return b"".join(raw[(y*width+100)*4:(y*width+380)*4] for y in range(105,440,8))
    def mae(a,b): return sum(abs(x-y) for x,y in zip(a,b))/len(a)
    first=frames[0][2]
    samples=[(stage,t-frames[0][1],mae(sample(first,rects),sample(raw,rects)),
              mae(content(first),content(raw))) for stage,t,raw in frames]
    def png(raw):
        def chunk(kind,data):
            return struct.pack(">I",len(data))+kind+data+struct.pack(">I",zlib.crc32(kind+data)&0xffffffff)
        data=b"".join(b"\0"+raw[y*width*4:(y+1)*width*4] for y in range(height))
        return b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",width,height,8,6,0,0,0))+chunk(b"IDAT",zlib.compress(data))+chunk(b"IEND",b"")
    for i,(stage,t,raw) in enumerate(frames):
        (OUT/(f"footer-{tag}-{i:02d}-{stage}.png")).write_bytes(png(raw))
    values=[x[2] for x in samples]
    diff=[x[3] for x in samples]
    (OUT/("footer-"+tag+".txt")).write_text(
        f"frames={len(samples)}, footer y={y1}..{y2}, max footer mean RGBA delta={max(values):.3f}, "
        f"max content mean RGBA delta={max(diff):.3f}\n"+
        "\n".join(f"{stage} {t:.3f}s: footer {a:.3f}, content {b:.3f}" for stage,t,a,b in samples)+"\n")
    assert len([x for x in samples if x[0]=="entry"])>=3 and len([x for x in samples if x[0]=="exit"])>=3,samples
    assert max(diff)>6,(tag,max(diff))
    assert diff[-1]<5,(tag,diff[-1])
    assert max(values)<2.0,(tag,max(values))
    final=dump("footer-"+tag+"-home")
    node(final,label="Quick")
    return final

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
    subprocess.run([ADB,"install","-r",os.environ["FIXTURE"]],check=True)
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
    # Cold cache fallback also has a stable retained footer.
    home=footer_motion(home,"cold")
    assert_home_record(main)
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
    home=footer_motion(home,"cached")
    assert_home_record(main)
    # Open the real control Settings tile and return; Home labels must
    # remain hidden until the actual Control Center is dismissed.
    tap(node(home,label="Quick"));wait_panel()
    control=dump("footer-external-start")
    # Resolve the clickable system Settings tile, not the unrelated
    # "Settings" status text inside the Mobile data tile.
    tap(node(control,label="Settings, Open"));wait_panel()
    # Cold Android Settings startup can outlast the usual window transition
    # on a busy CI runner. Check the same single tap, not an alternate path.
    for _ in range(12):
        if "com.android.settings" in resumed(): break
        time.sleep(.4)
    assert "com.android.settings" in resumed(), resumed()
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    control=dump("footer-external-return")
    node(control,label="Back")
    assert not any(n.get("text")=="Quick" for n in control.iter("node"))
    shell("input","keyevent","4");wait_panel()
    home=dump("footer-external-home")
    node(home,label="Quick")
    # Exercise disabled animations through the normal preference UI.
    def toggle_animations(home):
        center=node(home,rid="softkey_center")
        a,b,c,d=map(int,re.findall(r"\d+",center.get("bounds","")))
        x,y=(a+c)//2,(b+d)//2
        shell("input","swipe",str(x),str(y),str(x),str(y),"800");wait_panel()
        tap(node(dump("footer-anim-settings"),label="Appearance"));wait_panel()
        for i in range(5):
            page=dump("footer-anim-appearance-"+str(i))
            target=next((n for n in page.iter("node") if n.get("text")=="Animations"),None)
            if target is not None: break
            shell("input","swipe","240","470","240","130","250");wait_panel()
        assert target is not None
        tap(target);wait_panel()
        shell("input","keyevent","4");wait_panel()
        shell("input","keyevent","4");wait_panel()
        return dump("footer-animation-home")
    home=toggle_animations(home)
    home=footer_motion(home,"no-animation")
    home=toggle_animations(home)
    main=resumed()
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
            # C-style tiles: test the same Wi-Fi card through two real states.
            # No card-filling blue (including on focus); only glyph and status
            # text change. The isolated emulator, never a physical device, is
            # allowed to switch the public Wi-Fi setting for this assertion.
            def wifi_frame(on):
                shell("svc", "wifi", "enable" if on else "disable")
                time.sleep(3)
                for attempt in range(4):
                    page = dump(f"06-wifi-{'on' if on else 'off'}-{attempt}")
                    tile = next((n for n in page.iter("node") if
                        n.get("content-desc", "").startswith("Wi-Fi, ")), None)
                    if tile is not None:
                        status = tile.get("content-desc")
                        if (on and status in ("Wi-Fi, On", "Wi-Fi, Connected")) or (not on and status == "Wi-Fi, Off"):
                            raw = adb("exec-out", "screencap")
                            w,h,fmt = struct.unpack_from("<III",raw)
                            offset=len(raw)-w*h*4
                            assert (w,h)==(480,640) and fmt in (1,2) and offset in (12,16)
                            bounds=tuple(map(int,re.findall(r"\d+",tile.get("bounds",""))))
                            return raw[offset:], bounds
                    time.sleep(.6)
                raise AssertionError("Wi-Fi state not settled: "+str(on))
            original_wifi = shell("settings","get","global","wifi_on").strip()
            try:
                enabled, bounds = wifi_frame(True)
                disabled, bounds_off = wifi_frame(False)
                assert bounds == bounds_off
                l,t,r,b = bounds
                # Side interior gutter: no icon, text, or focus stroke.
                gutter = [(x,y) for x in range(l+12,l+18) for y in range(t+28,b-28)]
                assert gutter
                def rgb(data,x,y): return data[(y*480+x)*4:(y*480+x)*4+3]
                delta=sum(sum(abs(a-b) for a,b in zip(rgb(enabled,x,y),rgb(disabled,x,y)))
                          for x,y in gutter)/(len(gutter)*3)
                assert delta < 2, ("Wi-Fi background changed", delta)
                center_x=(l+r)//2
                # The center glyph should acquire cyan pixels only when on.
                def cyan(data):
                    return sum(1 for x in range(center_x-24,center_x+25)
                               for y in range(t+9,min(t+65,b))
                               if (lambda p:p[2]-p[0]>65 and p[1]-p[0]>40 and p[2]>150)(rgb(data,x,y)))
                assert cyan(enabled) > cyan(disabled)+50, (cyan(enabled), cyan(disabled))
                (OUT/"quick-c-visual.txt").write_text(f"Wi-Fi card neutral delta={delta:.3f}; active cyan pixels={cyan(enabled)}, inactive={cyan(disabled)}\n")
            finally:
                shell("svc","wifi","disable" if original_wifi=="0" else "enable")
                time.sleep(2)
            shell("input","keyevent","20")
            shell("input","keyevent","20")
            dump("07-control-brightness-focus")
            # Explicitly grant write-system-settings only on the disposable
            # emulator. Exercise the ordinary public slider entry, no
            # privileged production API, and verify both original modes.
            shell("appops","set",PKG,"WRITE_SETTINGS","allow")
            observations=[]
            old_mode=shell("settings","get","system","screen_brightness_mode").strip()
            old_value=shell("settings","get","system","screen_brightness").strip()
            for mode in ("0","1"):
                shell("settings","put","system","screen_brightness_mode",mode)
                shell("settings","put","system","screen_brightness","45")
                time.sleep(1.6)
                before=shell("settings","get","system","screen_brightness").strip()
                ui=dump("07-brightness-mode-"+mode)
                node(ui,label="Screen brightness")
                seek=next(n for n in ui.iter("node") if
                    n.get("class")=="android.widget.SeekBar" and
                    n.get("content-desc")=="Screen brightness")
                x1,y1,x2,y2=map(int,re.findall(r"\d+",seek.get("bounds","")))
                shell("input","tap",str(x1+(x2-x1)*3//4),str((y1+y2)//2))
                wait_panel()
                actual_mode=shell("settings","get","system","screen_brightness_mode").strip()
                actual_value=shell("settings","get","system","screen_brightness").strip()
                assert actual_mode==mode, (mode,actual_mode)
                assert int(actual_value)>100 and actual_value!=before, (mode,before,actual_value)
                observations.append(f"mode {mode}: brightness {before} -> {actual_value}, mode retained")
                after=dump("07-brightness-adjusted-"+mode)
                node(after,label="Screen brightness")
                # Adjacent short touch steps must distinguish fine raw levels:
                # 4 physical px on this 480-wide track is only about 3 levels.
                mid=(x1+x2)//2
                yy=(y1+y2)//2
                shell("input","swipe",str(mid-70),str(yy),str(mid),str(yy),"350")
                time.sleep(.25)
                first=int(shell("settings","get","system","screen_brightness").strip())
                shell("input","swipe",str(mid-70),str(yy),str(mid+4),str(yy),"350")
                time.sleep(.25)
                second=int(shell("settings","get","system","screen_brightness").strip())
                assert 1 <= second-first <= 5, (mode,first,second)
                shell("input","swipe",str(mid+4),str(yy),str(x2-1),str(yy),"350")
                high=int(shell("settings","get","system","screen_brightness").strip())
                assert high >= 250, high
                shell("input","swipe",str(x2-1),str(yy),str(x1+1),str(yy),"350")
                low=int(shell("settings","get","system","screen_brightness").strip())
                assert 1 <= low <= 5, low
                assert shell("settings","get","system","screen_brightness_mode").strip()==mode
                observations.append(f"mode {mode}: adjacent raw levels {first}->{second}, drag endpoints {low}..{high}")
                # D-pad coarse control remains ~5% from the lower endpoint.
                shell("input","keyevent","22")
                adj=int(shell("settings","get","system","screen_brightness").strip())
                assert 12 <= adj-low <= 14, (low,adj)
                observations.append(f"mode {mode}: D-pad raw step {adj-low}")
            # Read the emulator's real public media-volume range rather than assuming 15.
            def media_volume():
                raw=shell("dumpsys","audio")
                block=re.search(r"(?ms)^\s*- STREAM_MUSIC:\s*\n(.*?)(?=^\s*- STREAM_|\Z)",raw)
                assert block, raw[:4000]
                lines=block.group(1)
                lo=re.search(r"Min:\s*(\d+)",lines)
                hi=re.search(r"Max:\s*(\d+)",lines)
                devices=re.search(r"Devices:\s*([^\n]+)",lines)
                assert lo and hi and devices, lines
                # Disposable virtual device has speaker route; use its actual
                # current index (not another cached headset/default index).
                assert "speaker" in devices.group(1).lower(), lines
                val=re.search(r"streamVolume:\s*(\d+)",lines,re.I) or re.search(r"speaker\)?\s*:\s*(\d+)",lines,re.I)
                assert val, lines
                return int(val.group(1)),int(lo.group(1)),int(hi.group(1))
            old_vol,vmin,vmax=media_volume()
            try:
                ui=dump("07-media-range")
                seek=next(n for n in ui.iter("node") if n.get("class")=="android.widget.SeekBar" and n.get("content-desc")=="Media volume")
                vx1,vy1,vx2,vy2=map(int,re.findall(r"\d+",seek.get("bounds","")))
                yy=(vy1+vy2)//2
                shell("input","swipe",str((vx1+vx2)//2),str(yy),str(vx1+1),str(yy),"300")
                v0,_,_=media_volume()
                assert v0==vmin,(v0,vmin)
                shell("input","keyevent","22")
                v1,_,_=media_volume()
                assert v1==vmin+1,(v0,v1)
                shell("input","swipe",str(vx1+1),str(yy),str(vx2-1),str(yy),"350")
                vhigh,_,_=media_volume()
                assert vhigh==vmax,(vhigh,vmax)
                observations.append(f"media stream native range {vmin}..{vmax}: touch {v0}..{vhigh}; D-pad {v0}->{v1}")
            finally:
                current,_,_=media_volume()
                for _ in range(abs(current-old_vol)):
                    shell("input","keyevent","21" if current>old_vol else "22")
                assert media_volume()[0]==old_vol, media_volume()
            (OUT/"brightness-mode-results.txt").write_text("\n".join(observations)+"\n")
            shell("settings","put","system","screen_brightness_mode",old_mode)
            shell("settings","put","system","screen_brightness",old_value)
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
    tap(node(notices,label="Enable"));wait_panel()
    assert "com.android.settings" in resumed(), resumed()
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    node(dump("11-notices-return-from-access"),rid="empty_view")
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    # Grant only on disposable emulator; never use on a physical phone.
    shell("cmd","notification","allow_listener",PKG+"/com.flipos.launcher.service.NotificationCountService")
    time.sleep(1)
    fixture = "com.flipos.launcher.smoke.fixture/.FixtureReceiver"
    def post_fixture(title, body, ongoing=True, id=1):
        shell("am","broadcast","-n",fixture,"--ei","id",str(id),"--es","title",title,
              "--es","body",body,"--ez","ongoing",str(ongoing).lower())
        time.sleep(.7)
    def system_has_fixture(id):
        data=shell("dumpsys","notification","--noredact")
        # Notification List contains the active records, before the archive.
        begin=data.find("Notification List:")
        end=data.find("Enqueued Notification List:",begin)
        if end<0: end=data.find("Ranking Config:",begin)
        active=data[begin:end if end>=0 else None] if begin>=0 else data
        return any("pkg=com.flipos.launcher.smoke.fixture" in line and re.search(r"\bid="+str(id)+r"\b",line)
                   for line in active.splitlines() if "NotificationRecord" in line)
    def titles(root):
        return {n.get("text") for n in root.iter("node")}
    def equal_menu_rows(page, first, second, expected_height):
        a=tuple(map(int,re.findall(r"\d+",node(page,rid=first).get("bounds",""))))
        b=tuple(map(int,re.findall(r"\d+",node(page,rid=second).get("bounds",""))))
        assert a[3]-a[1]==b[3]-b[1]==expected_height and a[3]==b[1], (a,b)
    def clear_menu(label):
        page=dump("current-notices")
        node(page,label="Clear")
        if label=="Current notice":
            # Inject Android SOFT_LEFT to exercise the F21 screen's mapped
            # clear-menu path. Physical scanCode routing has pure unit tests.
            shell("input","keyevent","1")
        else:
            tap(node(page,label="Clear"))
        wait_panel()
        menu=dump("current-clear-menu")
        node(menu,label=label)
        assert node(menu,rid="notices_menu_current").get("focused")=="true"
        equal_menu_rows(menu,"notices_menu_current","notices_menu_all",50)
        assert_home_record(main)
        if label=="Current notice":
            # Real dialog DPAD-center behavior, not an injected physical F21 scan code.
            shell("input","keyevent","23")
        else:
            tap(node(menu,label=label))
        wait_panel()
    # Ordinary shell notices still test the no-PendingIntent path; an
    # isolated fixture creates a real ongoing Android notification.
    shell("cmd","notification","post","-t","SmokeNotice1","smoke1","Example_body")
    shell("cmd","notification","post","-t","SmokeNotice2","smoke2","Second_body")
    post_fixture("Ongoing_fixture","Original_body",True,1)
    assert system_has_fixture(1), "Ongoing fixture not present in Android active list"
    tap(node(dump("12-home-with-notices"),label="Notices"));wait_panel()
    assert_home_record(main)
    notices=dump("13-notices-with-ongoing")
    node(notices,label="Ongoing_fixture")
    node(notices,label="SmokeNotice1")
    node(notices,label="SmokeNotice2")
    # Opening a no-intent ordinary notice must not incorrectly remove it.
    tap(node(notices,label="SmokeNotice2"));wait_panel()
    assert_home_record(main)
    node(dump("14-notice-without-intent"),label="SmokeNotice2")
    shell("input","keyevent","19");wait_panel()
    notices=dump("15-notice-focus")
    focus=[n for n in notices.iter("node") if n.get("focused")=="true"]
    # Focus could have moved through a different row after touch. Walk to
    # top until the latest fixture is focused, without clicking it.
    for k in range(6):
        if any("Ongoing_fixture" in n.get("content-desc","") for n in focus): break
        shell("input","keyevent","19");wait_panel()
        notices=dump("15-notice-focus-retry")
        focus=[n for n in notices.iter("node") if n.get("focused")=="true"]
    assert any("Ongoing_fixture" in n.get("content-desc","") for n in focus), focus
    # A held/repeated opening key must not execute the focused notification.
    shell("input","keyevent","--longpress","1");wait_panel()
    held=dump("15-notice-longpress-menu")
    node(held,rid="notices_menu_current")
    assert node(held,rid="notices_menu_current").get("focused")=="true"
    assert system_has_fixture(1)
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    assert "Ongoing_fixture" in titles(dump("15-notice-after-longpress-cancel"))
    clear_menu("Current notice")
    hidden=dump("16-ongoing-hidden-locally")
    assert "Ongoing_fixture" not in titles(hidden), titles(hidden)
    assert system_has_fixture(1), "Launcher incorrectly canceled ongoing Android notification"
    # Identical repost is not a material change, while actual changed content
    # should become visible again without a restart.
    post_fixture("Ongoing_fixture","Original_body",True,1)
    assert "Ongoing_fixture" not in titles(dump("17-ongoing-identical-stays-hidden"))
    post_fixture("Ongoing_fixture","Updated_body",True,1)
    # The RecyclerView deliberately preserves its scroll anchor on inserts.
    # Return to the top before looking for a newly inserted earlier row.
    shell("input","keyevent","19");wait_panel()
    updated=dump("18-ongoing-update-reappears")
    if "Updated_body" not in titles(updated):
        shell("input","swipe","240","135","240","454","350");wait_panel()
        updated=dump("18-ongoing-update-reappears-top")
    node(updated,label="Updated_body")
    assert system_has_fixture(1)
    post_fixture("Ordinary_fixture","Ordinary_body",False,2)
    assert system_has_fixture(2)
    page=dump("19-menu-before-cancel")
    tap(node(page,label="Clear"));wait_panel()
    menu=dump("19-clear-menu")
    node(menu,label="Current notice")
    row=node(menu,rid="notices_menu_all")
    # Move out of a row before releasing. Neither it nor the underlying
    # list may be activated, even though the row received focus on down.
    x1,y1,x2,y2=map(int,re.findall(r"\d+",row.get("bounds","")))
    shell("input","swipe",str((x1+x2)//2),str((y1+y2)//2),"440",str((y1+y2)//2),"400")
    wait_panel()
    slid=dump("19-touch-slip-cancel")
    node(slid,rid="notices_menu_current")
    node(slid,rid="notices_menu_all")
    assert system_has_fixture(1) and system_has_fixture(2)
    shell("input","keyevent","4");wait_panel()
    assert_home_record(main)
    assert system_has_fixture(1) and system_has_fixture(2)
    clear_menu("All notices")
    confirmed=dump("19-notice-confirm-all")
    assert node(confirmed,rid="notices_menu_cancel").get("focused")=="true"
    equal_menu_rows(confirmed,"notices_menu_cancel","notices_menu_confirm",44)
    node(confirmed,label="Clear all?")
    assert_home_record(main)
    shell("input","keyevent","4");wait_panel()
    parent_menu=dump("19-confirm-back-scope")
    assert node(parent_menu,rid="notices_menu_all").get("focused")=="true"
    assert system_has_fixture(1) and system_has_fixture(2)
    shell("input","keyevent","23");wait_panel()
    confirmed=dump("19-confirm-again")
    assert node(confirmed,rid="notices_menu_cancel").get("focused")=="true"
    shell("input","keyevent","20");wait_panel()
    confirmed=dump("19-confirm-focused")
    assert node(confirmed,rid="notices_menu_confirm").get("focused")=="true"
    shell("input","keyevent","23");wait_panel()
    empty=dump("20-notices-cleared")
    assert not any(n.get("text") in {"SmokeNotice1","SmokeNotice2","Ongoing_fixture","Ordinary_fixture"} for n in empty.iter("node"))
    assert system_has_fixture(1), "Ongoing fixture was canceled by clear-all"
    assert not system_has_fixture(2), "Clearable fixture remained in system"
    assert node(empty,label="Clear").get("enabled")=="false", "Empty Clear should be disabled"
    # Actual removal then re-post with same identity clears stale suppression.
    shell("am","broadcast","-n",fixture,"--ei","id","1","--ez","remove","true");time.sleep(.7)
    assert not system_has_fixture(1)
    post_fixture("Ongoing_fixture","Updated_body",True,1)
    node(dump("21-removed-and-reposted-visible"),label="Ongoing_fixture")
    page=dump("22-notice-back")
    tap(node(page,label="Back"));wait_panel()
    assert_home_record(main)
    home=dump("23-home-after-notices")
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
    en_keys = dump("26-en-home-keys")
    assert node(en_keys, rid="title").get("text") == "Home Screen & Keys"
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
    center=node(zh_settings,rid="softkey_center")
    assert center.get("content-desc")=="打开" and center.get("clickable")=="true", center.attrib
    # Locale recreation is expected; switch only in disposable emulator.
    shell("input","keyevent","4");wait_panel()
    home=dump("31-zh-home")
    node(home,label="快捷")
    # Locale changes recreate Home while the shortcut list loads asynchronously.
    # The XML default is a tightly packed 54dp row; five measured slots must
    # still span the full rail height after recreation.
    rail = node(home, rid="shortcuts_rail")
    def height(n):
        _, y1, _, y2 = map(int, re.findall(r"\d+", n.get("bounds", "")))
        return y2 - y1
    slot = (height(rail) - 2 * round(12 * 208 / 160)) // 5
    rail_rows = [n for n in rail if any(x.get("resource-id", "").endswith("/circle") for x in n.iter("node"))]
    assert rail_rows, "No home shortcut rows found after locale switch"
    assert abs(height(rail_rows[0])-slot)<=2, (height(rail_rows[0]), slot, rail_rows[0].attrib)
    # F21 rail focus uses a short underline, not a full-row tint.
    # Move focus with the physical-key event path and compare actual pixels.
    def rgba_frame():
        raw=adb("exec-out","screencap")
        w,h,fmt=struct.unpack_from("<III",raw)
        offset=len(raw)-w*h*4
        assert (w,h)==(480,640) and fmt in (1,2) and offset in (12,16)
        return raw[offset:]
    rail_row=rail_rows[0]
    disc=node(rail_row,rid="circle")
    l,t,r,b=map(int,re.findall(r"\d+",rail_row.get("bounds","")))
    dl,dt,dr,db=map(int,re.findall(r"\d+",disc.get("bounds","")))
    unselected=rgba_frame()
    shell("input","keyevent","21");wait_panel()
    focused=dump("31-zh-home-rail-focus")
    row=next(n for n in node(focused,rid="shortcuts_rail").iter("node")
        if n.get("focused")=="true")
    assert row.get("content-desc"), row.attrib
    selected=rgba_frame()
    cx=(dl+dr)//2
    points=[(x,y) for x in range(cx-20,cx+21) for y in range(db+2,min(db+12,b))]
    def cyan(raw,x,y):
        rr,gg,bb=raw[(y*480+x)*4:(y*480+x)*4+3]
        return bb-rr>65 and gg-rr>40 and bb>130
    added=sum(cyan(selected,x,y) and not cyan(unselected,x,y) for x,y in points)
    assert added>=18, ("missing shortcut focus underline",added)
    # Wallpaper at the outer row sides should stay the same.
    sides=[(x,y) for x in (l+3,r-4) for y in range(t+6,b-6)]
    delta=sum(sum(abs(a-b) for a,b in zip(selected[(y*480+x)*4:(y*480+x)*4+3],
        unselected[(y*480+x)*4:(y*480+x)*4+3])) for x,y in sides)/(len(sides)*3)
    assert delta<3, ("full rail tile tint",delta)
    shell("input","keyevent","22");wait_panel()
    released=rgba_frame()
    residual=sum(cyan(released,x,y) and not cyan(unselected,x,y) for x,y in points)
    assert residual<5, ("rail focus underline retained after moving away",residual)
    (OUT/"rail-underline.txt").write_text(f"focus cyan delta pixels={added}; outer row RGB delta={delta:.3f}; unfocused residual={residual}\n")
    home=dump("31-zh-home-rail-released")
    zh_main=resumed()
    assert PKG in zh_main and "MainActivity" in zh_main
    shell("cmd","notification","post","-t","SmokeNotice1","smoke1","Example_body")
    shell("cmd","notification","post","-t","SmokeNotice2","smoke2","Second_body")
    time.sleep(.8)
    tap(node(home,label="通知"));wait_panel()
    assert_home_record(zh_main)
    zh_notice=dump("32-zh-notices")
    node(zh_notice,label="清除")
    node(zh_notice,label="返回")
    center=node(zh_notice,rid="softkey_center")
    assert center.get("content-desc")=="打开" and center.get("clickable")=="true", center.attrib
    tap(node(zh_notice,label="清除"));wait_panel()
    clear=dump("32-zh-clear-menu")
    node(clear,label="当前通知")
    node(clear,label="全部通知")
    assert node(clear,rid="notices_menu_current").get("focused")=="true"
    equal_menu_rows(clear,"notices_menu_current","notices_menu_all",50)
    shell("input","keyevent","20");wait_panel()
    second=dump("32-zh-clear-second-focus")
    assert node(second,rid="notices_menu_all").get("focused")=="true"
    equal_menu_rows(second,"notices_menu_current","notices_menu_all",50)
    tap(node(second,rid="notices_menu_all"));wait_panel()
    zh_confirm=dump("32-zh-clear-confirm")
    node(zh_confirm,label="全部清除？")
    assert node(zh_confirm,rid="notices_menu_cancel").get("focused")=="true"
    shell("input","keyevent","4");wait_panel()
    zh_parent=dump("32-zh-clear-parent")
    node(zh_parent,label="全部通知")
    shell("input","keyevent","4");wait_panel()
    assert_home_record(zh_main)
    shell("input","keyevent","4");wait_panel()
    home=dump("33-zh-home")
    tap(node(home,label="快捷"));wait_panel()
    assert_home_record(zh_main)
    dump("34-zh-control")
    shell("input","keyevent","4");wait_panel()
    assert_home_record(zh_main)
    # Validate the approved settings appearance and keyboard focus, then
    # explicitly switch the disposable emulator to the generic profile to
    # demonstrate the generic touchscreen still exposes meaningful controls.
    home=dump("35-zh-home")
    center=node(home,rid="softkey_center")
    a,b,c,d=map(int,re.findall(r"\d+",center.get("bounds","")))
    x,y=(a+c)//2,(b+d)//2
    shell("input","swipe",str(x),str(y),str(x),str(y),"800");wait_panel()
    zh_settings=dump("36-zh-settings-readable")
    assert node(zh_settings, rid="title").get("text") == "设置"
    back_button = node(zh_settings, rid="softkey_right")
    assert back_button.get("text")=="返回" and back_button.get("clickable")=="true"
    # The left half is not assigned a new setting action or fake feature.
    assert not any(n.get("resource-id","").endswith("/softkey_left") and n.get("text")
                   for n in zh_settings.iter("node"))
    shell("input","keyevent","20");wait_panel()
    focused=dump("37-zh-settings-focus")
    assert any(n.get("focused")=="true" for n in focused.iter("node"))
    shell("input","keyevent","23");wait_panel()
    assert "AppearanceSettingsActivity" in resumed(), resumed()
    zh_appearance = dump("38-zh-appearance-readable")
    assert node(zh_appearance, rid="title").get("text") == "外观"
    shell("input","swipe","240","448","240","124","450");wait_panel()
    dump("38-zh-appearance-scroll")
    shell("input","keyevent","4");wait_panel()
    tap(node(dump("39-zh-settings"),label="主屏幕与按键"));wait_panel()
    tap(node(dump("40-zh-home-keys"),label="按键适配"));wait_panel()
    tap(node(dump("41-zh-key-profile"),label="通用（原版）"));wait_panel()
    shell("input","keyevent","4");wait_panel()
    shell("input","keyevent","4");wait_panel()
    generic=dump("42-generic-home")
    tap(node(generic,label="通知"));wait_panel()
    assert "NoticesActivity" in resumed(), resumed()
    legacy=dump("43-generic-notices")
    node(legacy,label="清除")
    node(legacy,label="打开")
    node(legacy,label="全部清除")
    shell("input","keyevent","4");wait_panel()
    assert "MainActivity" in resumed(), resumed()
    log = shell("logcat","-d")
    app_crashes=re.findall(r"FATAL EXCEPTION[^\n]*\n[^\n]*Process: ([^,\n]+)",log)
    if "Embedded panel failed" in log or any(p==PKG or p.startswith(PKG+":") or p.startswith("com.flipos.launcher.smoke.fixture") for p in app_crashes):
        raise AssertionError("Legacy fallback or runtime crash occurred")
    (OUT/"result.txt").write_text("PASS: drawer, control and notices panels opened/closed in same MainActivity record for repeated cycles; drawer options and control focus paths reachable; system Back returns Home.\n"+main+"\n")
finally:
    if isolated:
        (OUT/"logcat.txt").write_text(shell("logcat","-d"))
        (OUT/"activity.txt").write_text(shell("dumpsys","activity","activities"))
