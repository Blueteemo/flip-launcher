#!/usr/bin/env python3
"""Isolated emulator playback-card test, using only the disposable synthetic session."""
import os, pathlib, re, struct, subprocess, sys, time, xml.etree.ElementTree as ET
ADB=os.environ.get("ADB","adb")
PKG="com.flipos.launcher.zhcn.test"
MAIN=PKG+"/com.flipos.launcher.activities.MainActivity"
LISTENER=PKG+"/com.flipos.launcher.service.NotificationCountService"
FIXTURE_PKG="com.flipos.launcher.smoke.fixture"
FIXTURE=FIXTURE_PKG+"/.MediaFixtureService"
OUT=pathlib.Path(sys.argv[1]); OUT.mkdir(parents=True,exist_ok=True)

def adb(*a,**kw): return subprocess.check_output([ADB,*a],**kw)
def shell(*a): return adb("shell",*a).decode(errors="replace")
def wait(s=1): time.sleep(s)
def dump(name):
    # uiautomator requires a genuinely idle window. Do not accept a stale XML
    # from the previous screen on a transient "could not get idle state".
    for _ in range(3):
        shell("rm","-f","/sdcard/media-smoke.xml")
        reply=shell("uiautomator","dump","/sdcard/media-smoke.xml")
        if "dumped to:" in reply:
            xml=adb("exec-out","cat","/sdcard/media-smoke.xml")
            (OUT/(name+".xml")).write_bytes(xml)
            (OUT/(name+".png")).write_bytes(adb("exec-out","screencap","-p"))
            return ET.fromstring(xml)
        wait(.6)
    (OUT/(name+".png")).write_bytes(adb("exec-out","screencap","-p"))
    raise AssertionError(f"Idle XML dump unavailable: {name}")
def live_progress_pixels(name, progress_bounds):
    # Use precise raw screenshot pixels for the moving progress line; polling
    # uiautomator while the elapsed text ticks once per second is not valid.
    raw=adb("exec-out","screencap")
    width,height,fmt=struct.unpack_from("<III",raw)
    assert fmt in (1,2), (width,height,fmt)
    offset=len(raw)-width*height*4
    assert offset in (12,16), (width,height,offset)
    x1,y1,x2,y2=progress_bounds
    y=(y1+y2)//2
    pixels=raw[offset+(y*width+x1)*4:offset+(y*width+x2)*4]
    (OUT/(name+".png")).write_bytes(adb("exec-out","screencap","-p"))
    return pixels
def region_pixels(rect):
    raw=adb("exec-out","screencap")
    width,height,fmt=struct.unpack_from("<III",raw)
    offset=len(raw)-width*height*4
    assert fmt in (1,2) and offset in (12,16),(width,height,fmt,offset)
    x1,y1,x2,y2=rect
    return b"".join(raw[offset+(y*width+x1)*4:offset+(y*width+x2)*4] for y in range(y1,y2))
def mean_delta(a,b):
    return sum(abs(x-y) for x,y in zip(a,b))/len(a)
def find(root,rid=None,labels=()):
    for n in root.iter("node"):
        if rid and n.get("resource-id","").endswith("/"+rid): return n
        if labels and (n.get("text") in labels or n.get("content-desc") in labels): return n
    return None
def node(root,rid=None,labels=()):
    n=find(root,rid,labels)
    assert n is not None, f"Missing {rid or labels}"
    return n
def bounds(n): return tuple(map(int,re.findall(r"\d+",n.get("bounds",""))))
def tap(n):
    a,b,c,d=bounds(n); shell("input","tap",str((a+c)//2),str((b+d)//2));wait()
def key(code): shell("input","keyevent",str(code));wait(.5)
def mode(which):
    home=dump("choose-"+which+"-home")
    a,b,c,d=bounds(node(home,"softkey_center"))
    x,y=(a+c)//2,(b+d)//2
    shell("input","swipe",str(x),str(y),str(x),str(y),"800");wait()
    tap(node(dump("choose-"+which+"-settings"),labels=("外观","Appearance")))
    appearance=dump("choose-"+which+"-appearance")
    row=find(appearance,labels=("播放卡片","Music card"))
    for i in range(4):
        if row is not None: break
        shell("input","swipe","230","510","230","160","450");wait()
        appearance=dump(f"choose-{which}-scroll-{i}")
        row=find(appearance,labels=("播放卡片","Music card"))
    assert row is not None,"Playback card row unavailable"
    tap(row)
    option=dump("choose-"+which+"-dialog")
    tap(node(option,labels={"off":("关闭","Off"),"compact":("简约","Compact"),"full":("完整","Full"),"standard":("标准","Standard")}[which]))
    key(4);key(4);wait()
    assert "MainActivity" in shell("dumpsys","activity","activities")
    return dump("mode-"+which)

serials=[l.split()[0] for l in adb("devices").decode().splitlines()[1:] if "\tdevice" in l]
assert len(serials)==1 and serials[0].startswith("emulator-"),f"Refusing physical device: {serials}"
shell("wm","size","480x640")
shell("wm","density","208")
shell("settings","put","secure","immersive_mode_confirmations","confirmed")
shell("settings","put","global","policy_control","immersive.navigation=*")
shell("input","keyevent","82")
subprocess.run([ADB,"install","-r",sys.argv[2]],check=True)
subprocess.run([ADB,"install","-r",os.environ["FIXTURE"]],check=True)
shell("am","force-stop",PKG)
shell("run-as",PKG,"mkdir","-p","shared_prefs")
xml=b'<?xml version="1.0" encoding="utf-8"?><map><string name="hardware_key_profile">f21_pro</string></map>'
adb("shell",f"run-as {PKG} sh -c 'cat > shared_prefs/flip_launcher_prefs.xml'",input=xml)
shell("cmd","notification","allow_listener",LISTENER)
shell("am","start","-n",MAIN);wait(2)
initial=dump("01-no-session")
assert find(initial,"home_media_title") is None
# Use an existing bundled wallpaper through the ordinary UI to exercise the same cached frost.
a,b,c,d=bounds(node(initial,"softkey_center"))
x,y=(a+c)//2,(b+d)//2
shell("input","swipe",str(x),str(y),str(x),str(y),"800");wait()
tap(node(dump("wallpaper-settings"),labels=("外观","Appearance")))
tap(node(dump("wallpaper-appearance"),labels=("设置壁纸","Set Wallpaper")))
tap(node(dump("wallpaper-picker"),"thumb"));wait(2)
assert "selected-wallpaper-frost.bin" in shell("run-as",PKG,"ls","cache")
key(4);key(4);wait()
shell("am","start-foreground-service","-n",FIXTURE);wait(2)
default=dump("02-default-compact")
assert node(default,"home_media_title").get("text")=="Smoke Track 1"
assert find(default,"home_media_progress") is None
assert node(default,"home_media_toggle").get("content-desc") in ("Pause","暂停")
tap(node(default,"home_media_toggle"))
assert node(dump("02-default-compact-paused"),"home_media_toggle").get("content-desc") in ("Play","播放")
standard=mode("standard")
assert node(standard,"home_media_progress") is not None
tap(node(standard,"home_media_toggle"))
standard=dump("02-standard-playing")
assert node(standard,"home_media_title").get("text")=="Smoke Track 1"
short_region=bounds(node(standard,"home_media_title"))
short_before=region_pixels(short_region)
(OUT/"short-title-before.png").write_bytes(adb("exec-out","screencap","-p"))
wait(2.0)
short_after=region_pixels(short_region)
(OUT/"short-title-after.png").write_bytes(adb("exec-out","screencap","-p"))
# The frosted background can change a few RGB values as the first cached
# material settles. Compare only the high-luminance glyph pixels rather
# than claiming the entire translucent rectangle must be byte identical.
def title_mask(pixels):
    return {i//4 for i in range(0,len(pixels),4) if min(pixels[i:i+3])>=200}
a,b=title_mask(short_before),title_mask(short_after)
assert a and b
overlap=len(a&b)/len(a|b)
w=short_region[2]-short_region[0]
centroid=lambda mask:sum(i%w for i in mask)/len(mask)
shift=abs(centroid(a)-centroid(b))
(OUT/"short-title-still.txt").write_text(
    f"glyph overlap={overlap:.4f}; centroid shift={shift:.3f}px; rect mean RGB(A) delta={mean_delta(short_before,short_after):.3f}\n")
assert overlap>=.95 and shift<.5,("Short title should remain completely still",overlap,shift)
assert node(standard,"home_media_artist").get("text")=="Fixture Artist"
assert find(standard,"home_media_previous") is None
assert node(standard,"home_media_toggle").get("content-desc") in ("Pause","暂停")
tap(node(standard,"home_media_toggle"))
paused=dump("03-standard-paused")
assert node(paused,"home_media_toggle").get("content-desc") in ("Play","播放")
# Existing focus parking: blank touch then Down returns to menu; Up opens the media target.
_, _, _, card_bottom = bounds(node(paused,"home_media_card"))
_, footer_top, _, _ = bounds(node(paused,"softkey_right"))
assert footer_top-card_bottom>=8, (card_bottom,footer_top)
shell("input","tap","300",str((card_bottom+footer_top)//2));wait(.3);key(20)
x1,y1,x2,y2=bounds(node(paused,"home_media_toggle"))
w,h=x2-x1,y2-y1
# Sample a corner inside the view bounds but outside the rounded focus
# silhouette, plus the top-middle edge inside the painted focus.
corner=(x1+2,y1+2,x1+4,y1+4)
middle=(x1+w//2-2,y1+4,x1+w//2+2,y1+6)
corner_before=region_pixels(corner)
middle_before=region_pixels(middle)
key(19)
focused=dump("04-focused-toggle")
assert node(focused,"home_media_toggle").get("focused")=="true"
corner_delta=mean_delta(corner_before,region_pixels(corner))
middle_delta=mean_delta(middle_before,region_pixels(middle))
(OUT/"rounded-focus.txt").write_text(f"corner delta={corner_delta:.3f}; middle delta={middle_delta:.3f}\n")
assert corner_delta<1 and middle_delta>5,(corner_delta,middle_delta)
key(23)
assert node(dump("05-resumed-via-ok"),"home_media_toggle").get("content-desc") in ("Pause","暂停")
key(20)
home=dump("06-menu-focus")
assert node(home,"softkey_center").get("focused")=="true"
# Full mode's real elapsed timer updates while playing, so enter it paused
# and use raw live pixels (not idle accessibility dumps) while it advances.
tap(node(home,"home_media_toggle"))
assert node(dump("06-paused-for-modes"),"home_media_toggle").get("content-desc") in ("Play","播放")
full=mode("full")
node(full,"home_media_previous"); node(full,"home_media_next")
toggle=node(full,"home_media_toggle")
assert toggle.get("content-desc") in ("Play","播放")
before=node(full,"home_media_elapsed").get("text")
track_bounds=bounds(node(full,"home_media_progress"))
tap(toggle)
first_pixels=live_progress_pixels("07-full-progress-playing-early",track_bounds)
wait(3)
second_pixels=live_progress_pixels("07-full-progress-playing-later",track_bounds)
assert first_pixels != second_pixels, "Live progress pixels did not advance"
tap(toggle)
after=dump("07-full-progress-paused")
assert node(after,"home_media_toggle").get("content-desc") in ("Play","播放")
assert node(after,"home_media_elapsed").get("text")!=before
tap(node(after,"home_media_next"))
assert node(dump("08-next"),"home_media_title").get("text")=="Smoke Track 2"
tap(node(dump("08-next-current"),"home_media_previous"))
assert node(dump("09-prev"),"home_media_title").get("text")=="Smoke Track 1"
compact=mode("compact")
assert node(compact,"home_media_title").get("text")=="Smoke Track 1"
assert find(compact,"home_media_previous") is None
assert find(compact,"home_media_duration") is None
# Only the small decorative meter is sampled; the elapsed-label progress
# logic remains unchanged and no external audio is needed.
x1,y1,x2,y2=bounds(node(compact,"home_media_card"))
scale=(x2-x1)/280
rect=(x1+round(10*scale), y1+round(15*scale),
      x1+round(34*scale), y1+round(45*scale))
rest=region_pixels(rect)
tap(node(compact,"home_media_toggle"))
compact_playing=dump("mode-compact-playing")
assert node(compact_playing,"home_media_toggle").get("content-desc") in ("Pause","暂停")
samples=[]
for i in range(16):
    samples.append(region_pixels(rect))
    wait(.031+(i%7)*.007)
(OUT/"compact-meter-playing.png").write_bytes(adb("exec-out","screencap","-p"))
# Six discrete keyframes alone can never yield seven distinct exact
# still images. More than six confirms the interpolated drawing states.
assert len(set(samples))>6, "Compact meter did not show interpolated frames"
tap(node(compact_playing,"home_media_toggle"))
paused_again=region_pixels(rect)
wait(.5)
paused_later=region_pixels(rect)
(OUT/"compact-meter-paused.png").write_bytes(adb("exec-out","screencap","-p"))
(OUT/"compact-meter.txt").write_text(f"{len(set(samples))} distinct frames; paused/rest delta={mean_delta(rest,paused_again):.3f}; paused/later delta={mean_delta(paused_again,paused_later):.3f}\n")
assert rest==paused_again==paused_later, "Paused meter did not restore the original still glyph"
off=mode("off")
assert find(off,"home_media_title") is None
assert "F21 smoke audio session" in shell("dumpsys","media_session")
standard=mode("standard")
assert node(standard,"home_media_title").get("text")=="Smoke Track 1"
# Reproduce the frequent post-media-touch path: park focus on wallpaper,
# then a *single* touch on the menu must really open it, not only focus it.
center=node(standard,"softkey_center")
_, _, _, card_bottom=bounds(node(standard,"home_media_card"))
_, footer_top, _, _=bounds(center)
assert footer_top-card_bottom>=8
shell("input","tap","300",str((card_bottom+footer_top)//2));wait(.3)
parked=dump("09-menu-unfocused")
assert node(parked,"home_root").get("focused")=="true"
assert node(parked,"softkey_center").get("focused")=="false"
tap(node(parked,"softkey_center"))
drawer=dump("10-drawer-hides-media")
node(drawer,"apps_grid")
assert find(drawer,"home_media_title") is None
key(4)
assert node(dump("11-return-home"),"home_media_title").get("text")=="Smoke Track 1"
# Android 11 am stop-service can report "Service stopped" with exit 255.
# Ending the isolated fixture process is a deterministic equivalent session loss.
shell("am","force-stop",FIXTURE_PKG);wait(2)
assert find(dump("12-session-ended"),"home_media_title") is None
shell("am","start-foreground-service","-n",FIXTURE);wait(2)
restarted=dump("13-restarted")
title_area=bounds(node(restarted,"home_media_title"))
baseline=title_mask(region_pixels(title_area))
assert baseline
# Brief metadata gap: sample the same glyph area while the session remains active.
shell("am","start-foreground-service","-n",FIXTURE,"--ei","metadata_gap_ms","350")
short_gap_frames=[title_mask(region_pixels(title_area)) for _ in range(4)]
assert all(len(baseline & frame) / len(baseline | frame) >= .90
           for frame in short_gap_frames), "Title disappeared during a short metadata gap"
wait(.7)
node(dump("13a-restored-after-gap"),"home_media_title")
# A sustained gap must still clear the card; a new valid snapshot restores it.
shell("am","start-foreground-service","-n",FIXTURE,"--ei","metadata_gap_ms","10000")
wait(1.0)
assert find(dump("13b-sustained-gap"),"home_media_title") is None
wait(10)
node(dump("13c-restored-after-sustained-gap"),"home_media_title")
# A normal fixture accepted every preceding explicit transport action;
# none should have been automatically retried through a media key.
ordinary=shell("logcat","-d","-s","FlipMediaFixture:I")
assert "mediaKey=" not in ordinary, ordinary
# Compatibility fixture advertises both actions but intentionally ignores
# transport callbacks. The per-session explicit media key must work once.
shell("am","start-foreground-service","-n",FIXTURE,"--ez","media_keys_only","true","--ez","long_title","true");wait(2)
long_page=dump("15-long-playing")
title_region=bounds(node(long_page,"home_media_title"))
title_frames=[region_pixels(title_region)]
# New beginning hold is 1.8 seconds; sample beyond that period without
# relying on exact uiautomator settling time.
for delay in (.45, .7, 1.0, .5):
    wait(delay)
    title_frames.append(region_pixels(title_region))
(OUT/"long-title-scroll.png").write_bytes(adb("exec-out","screencap","-p"))
(OUT/"long-title-scroll.txt").write_text(f"{len(set(title_frames))} distinct title frames (long, 1.8 s initial hold)\n")
assert len(set(title_frames))>=2,"Overflowing title did not move"
assert node(long_page,"home_media_title").get("focusable")=="false"
tap(node(long_page,"home_media_toggle"))
pause_key_only=dump("16-media-key-pause")
assert node(pause_key_only,"home_media_toggle").get("content-desc") in ("Play","播放")
tap(node(pause_key_only,"home_media_toggle"))
play_key_only=dump("17-media-key-play")
assert node(play_key_only,"home_media_toggle").get("content-desc") in ("Pause","暂停")
compat=shell("logcat","-d","-s","FlipMediaFixture:I")
(OUT/"media-key-fallback.txt").write_text(compat)
assert compat.count("mediaKey=127 onlyKeys=true")==1 and compat.count("mediaKey=126 onlyKeys=true")==1,compat
assert "transport.pause onlyKeys=true" in compat and "transport.play onlyKeys=true" in compat,compat
shell("cmd","notification","disallow_listener",LISTENER)
shell("am","force-stop",PKG);shell("am","start","-n",MAIN);wait(2)
assert find(dump("14-no-notification-access"),"home_media_title") is None
shell("am","force-stop",FIXTURE_PKG)
(OUT/"logcat.txt").write_text(shell("logcat","-d"))
# A stock Nexus launcher startup crash when wm size changes is unrelated.
crashes=re.findall(r"FATAL EXCEPTION[^\n]*\n[^\n]*Process: ([^,\n]+)",(OUT/"logcat.txt").read_text())
assert not any(p==PKG or p.startswith(PKG+":") or p==FIXTURE_PKG or p.startswith(FIXTURE_PKG+":") for p in crashes),crashes
(OUT/"result.txt").write_text("PASS: no session and no notification access hide the card; Compact by default, pause holds metadata; Home D-pad/up/OK/down, media previous/next, progress, settings four modes, drawer hide and return, ended session, rounded focus corner, compact animated/still meter, long title, short/sustained metadata gaps, and guarded explicit media-key fallback. Synthetic session only; no audio played.\n")
