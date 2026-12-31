#!/usr/bin/env python3
"""Verify translation parity, safe Home/settings wiring, and the built test APK."""
from pathlib import Path
import argparse
import re
import subprocess
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / "app/src/main"
ANDROID = "{http://schemas.android.com/apk/res/android}"
APP_ID = "com.flipos.launcher.zhcn.test"
NS = "com.flipos.launcher.activities."
PATTERN = re.compile(r"%(?:\d+\$)?[sd%]")
HOME = "android.intent.category.HOME"
LAUNCHER = "android.intent.category.LAUNCHER"
DEFAULT = "android.intent.category.DEFAULT"
MAIN_ACTION = "android.intent.action.MAIN"

def require(condition, why):
    if not condition:
        raise RuntimeError(why)

def strings(file):
    root = ET.parse(file).getroot()
    items = {item.attrib["name"]: item.text or "" for item in root}
    require(len(items) == len(root), f"Duplicate resource in {file}")
    return items

def check_source():
    base = strings(MAIN / "res/values/strings.xml")
    zh = strings(MAIN / "res/values-zh-rCN/strings.xml")
    require(base.keys() == zh.keys(), "Chinese resources differ from default keys")
    for key, text in base.items():
        require(sorted(PATTERN.findall(text)) == sorted(PATTERN.findall(zh[key])), f"Placeholder mismatch: {key}")
        require(bool(zh[key]), f"Empty Chinese resource: {key}")
    refs = set()
    for p in MAIN.rglob("*.kt"):
        refs |= set(re.findall(r"(?<!android\.)R\.string\.(\w+)", p.read_text()))
    for p in MAIN.rglob("*.xml"):
        refs |= set(re.findall(r"@string/(\w+)", p.read_text()))
    require(refs <= base.keys(), f"Unresolved string refs: {refs-base.keys()}")

    manifest = ET.parse(MAIN / "AndroidManifest.xml").getroot().find("application")
    activities = manifest.findall("activity") + manifest.findall("activity-alias")
    settings = [a for a in activities if a.get(ANDROID+"name") == ".activities.SettingsActivity"]
    require(len(settings) == 1 and settings[0].get(ANDROID+"exported") == "false"
            and not settings[0].findall("intent-filter"), "Settings must be internal with no intent filters")
    home = [a for a in activities if any(c.get(ANDROID+"name") == HOME for c in a.findall("intent-filter/category"))]
    launch = [a for a in activities if any(c.get(ANDROID+"name") == LAUNCHER for c in a.findall("intent-filter/category"))]
    require(len(home) == 1 and not launch, "Expected one Home and no independent LAUNCHER activities")
    require(home[0].get(ANDROID+"name") == ".activities.MainActivity" and
            home[0].get(ANDROID+"exported") == "true", "Exported Home activity changed")
    require(any(f.find("action") is not None and f.find("action").get(ANDROID+"name") == MAIN_ACTION and
                {HOME, DEFAULT} <= {c.get(ANDROID+"name") for c in f.findall("category")}
                for f in home[0].findall("intent-filter")), "Home MAIN+HOME+DEFAULT must remain together")

    src = MAIN / "java/com/flipos/launcher/activities"
    main = (src / "MainActivity.kt").read_text()
    setting = (src / "SettingsActivity.kt").read_text()
    require("setOnLongClickListener { openOptions(); true }" in main and
            "Intent(this, SettingsActivity::class.java)" in main, "Internal long-press settings route lost")
    require("actions[ID_DEFAULT_LAUNCHER] = { openHomeSettings() }" in setting and
            re.search(r"private fun openHomeSettings\(\).*?Settings.ACTION_HOME_SETTINGS.*?catch.*?Settings.ACTION_SETTINGS", setting, re.S),
            "Home chooser or general system-settings fallback lost")
    require("actions[ID_SYSTEM_SETTINGS] = { startSafely(Intent(Settings.ACTION_SETTINGS)) }" in setting,
            "Independent system settings route lost")
    require(all(token in setting for token in ["LocaleListCompat.getEmptyLocaleList()",
                    'LocaleListCompat.forLanguageTags("en")',
                    'LocaleListCompat.forLanguageTags("zh-CN")',
                    "AppCompatDelegate.setApplicationLocales(locales)"]), "Language chooser changed")
    drawer = (src / "AppDrawerActivity.kt").read_text()
    softkeys = (MAIN / "java/com/flipos/launcher/ui/SoftKeyBar.kt").read_text()
    require("softKeys.setCenterPlainLabel(if (f21) null else openLabel.uppercase()," in drawer
            and "invisibleActionLabel = if (f21) openLabel else null" in drawer
            and "softKeys.setOnCenterClick { openFocused() }" in drawer,
            "F21 blank drawer center must keep its open action; generic label must remain")
    require("if (label.isNullOrEmpty() && invisibleActionLabel != null) center.visibility = VISIBLE" in softkeys
            and "center.contentDescription = invisibleActionLabel" in softkeys,
            "Blank center must retain touch and accessibility")
    require("homeRoot.requestFocus()" in main and "currentFocus != homeRoot" in main
            and "appMenuButton.getLocationOnScreen(location)" in main,
            "Home blank-space touch must clear the menu focus without breaking hardware OK")
    control = (src / "ControlCenterActivity.kt").read_text()
    layout = ET.parse(MAIN / "res/layout/activity_app_drawer.xml").getroot()
    require(len(layout) == 2 and layout[0].get(ANDROID+"id") == "@+id/drawer_content"
            and layout[0].get(ANDROID+"layout_weight") == "1"
            and layout[1].get(ANDROID+"id") == "@+id/soft_keys",
            "Drawer content plane must exclude the fixed footer")
    motion = (MAIN / "java/com/flipos/launcher/ui/DrawerMotion.kt").read_text()
    require("DURATION_MS = 180L" in motion and "EXIT_MS = 160L" in motion
            and "DRAWER(0.96f, 0f)" in motion and "PANEL(1f, 18f)" in motion
            and "FADE(1f, 0f)" in motion and "translationY = 0f" in motion,
            "Approved scale/right-slide geometry or fade fallback changed")
    require(all("DrawerMotion.enter(motionContent)" in activity
                and "DrawerMotion.exit(motionContent" in activity
                and "motionContent.postOnAnimation" in activity
                and "overridePendingTransition(0, 0)" in activity
                and "::finishNow" in activity
                for activity in [drawer, control])
            and "root.addView(footer" in control
            and "motionContent.addView(heading" in control
            and "motionContent.addView(panel" in control
            and "overridePendingTransition(0, 0)" in main
            and "DrawerMotion.enter" not in main
            and "getString(R.string.softkey_quick_controls)" in main
            and "text(getString(R.string.control_center)" in control,
            "F21 motion must start after content preparation, reverse before finish, and leave bars fixed")
    require("EXIT_HANDOFF_MS = 80L" in motion
            and "handoff.frame(animator.currentPlayTime)" in motion
            and "handoff.complete()" in motion
            and "if (isFinishing || isDestroyed) return" in drawer
            and "if (isFinishing || isDestroyed) return" in control
            and "screen.closing) || super.dispatchTouchEvent(event)" in drawer
            and "screen.closing) || super.dispatchTouchEvent(event)" in control
            and "homeRoot.postDelayed(afterHomeFirstFrame, 100L)" in main
            and "homeRoot.removeCallbacks(afterHomeFirstFrame)" in main
            and "textIfChanged" in main,
            "Window handoff must overlap visible exit motion, be one-shot and keep Home work light")
    require("AppDrawerScreen(this, hooks" in main
            and "ControlCenterScreen(this, hooks" in main
            and "panelHost.addView(root" in main
            and "panelHost.removeView(screen.view)" in main
            and "panel?.let { return it.key(event)" in main
            and "panel?.close() ?: openAppDrawer()" in main
            and "DrawerMotion.exitOverlay(motionContent" in drawer
            and "DrawerMotion.exitOverlay(motionContent" in control
            and "withEndAction { detach() }" in motion
            and "root.addView(footer" in control
            and "animateFrost(0f, DrawerMotion.EXIT_MS)" in control
            and "WallpaperFrost.Controller(frostLayer ?: root" in control
            and "addView(layer, FrameLayout.LayoutParams(-1, -1).apply" in control
            and "bottomMargin = F21SoftKeyVisuals.heightPx(layer, true)" in control
            and "setRetainedHomeMaterial()" in control
            and "retainedFooterLabels?.forEach" in main
            and "if (kind == PANEL_CONTROL)" in main
            and "if (embedded != null) item.isFocusableInTouchMode = true" in drawer
            and "requestItemFocus(view)" in drawer
            and "AppDrawerActivity::class.java" in main
            and "ControlCenterActivity::class.java" in main,
            "Home overlay must use existing panel logic, same-window detach, fixed bars and legacy fallback")
    print(f"Source OK: {len(base)} default + {len(zh)} Simplified Chinese strings; {len(refs)} references; internal Settings and both launcher switch routes unchanged.")

def parsed_xmltree(text):
    """Parse aapt2 dump xmltree indentation; only element and attribute records are needed."""
    stack = []
    roots = []
    for line in text.splitlines():
        m = re.match(r"^(\s*)E:\s+([^\s(]+)", line)
        if m:
            indent, tag = len(m[1]), m[2]
            node = {"tag":tag,"attrs":{},"children":[]}
            while stack and stack[-1][0] >= indent:
                stack.pop()
            (stack[-1][1]["children"] if stack else roots).append(node)
            stack.append((indent,node))
            continue
        m = re.match(r"^\s*A:\s+(.+?)=(.*)$", line)
        if m and stack:
            key = m[1].split("(",1)[0].rsplit(":",1)[-1]
            value = m[2].split(" (Raw:",1)[0].strip()
            if value.startswith('"') and value.endswith('"'):
                value = value[1:-1]
            stack[-1][1]["attrs"][key] = value
    return roots

def children(node, tag):
    return [x for x in node["children"] if x["tag"] == tag]
def attr(node, name):
    return node["attrs"].get(name, "")
def is_true(value):
    return value.lower() in ("true", "0xffffffff", "0x00000001", "1")
def is_false(value):
    return value.lower() in ("false", "0x00000000", "0x0", "0")
def category(activity, category_name):
    return any(attr(c,"name")==category_name for f in children(activity,"intent-filter") for c in children(f,"category"))

def check_apk(aapt, apk):
    badging = subprocess.check_output([aapt,"dump","badging",str(apk)],text=True)
    require(f"package: name='{APP_ID}'" in badging, "Test APK could collide with upstream package")
    require("launchable-activity:" not in badging, "APK exposes an independent launcher entry")
    require("application-label:'Flip Launcher (Test)'" in badging, "English test app label missing")
    require("application-label-zh-CN:'Flip Launcher 测试版'" in badging, "Chinese test app label missing")

    xml = subprocess.check_output([aapt,"dump","xmltree",str(apk),"--file","AndroidManifest.xml"],text=True)
    roots = parsed_xmltree(xml)
    manifest = next(x for x in roots if x["tag"]=="manifest")
    require(attr(manifest,"package") == APP_ID, "Manifest package ID mismatch")
    app = children(manifest,"application")[0]
    acts = children(app,"activity") + children(app,"activity-alias")
    home = [a for a in acts if category(a,HOME)]
    launch = [a for a in acts if category(a,LAUNCHER)]
    settings = [a for a in acts if attr(a,"name") == NS+"SettingsActivity"]
    require(len(home)==1 and attr(home[0],"name")==NS+"MainActivity" and
            is_true(attr(home[0],"exported")), f"Built Home activity mismatch: {home}")
    require(any(any(attr(a,"name")==MAIN_ACTION for a in children(f,"action")) and
                {HOME,DEFAULT} <= {attr(c,"name") for c in children(f,"category")}
                for f in children(home[0],"intent-filter")), "Built Home MAIN/HOME/DEFAULT filter missing")
    require(not launch, "Built manifest exposes a standalone LAUNCHER")
    require(len(settings)==1 and is_false(attr(settings[0],"exported")) and
            not children(settings[0],"intent-filter"), "Built Settings is not internal-only")
    # Only the existing wallpaper/AndroidX plus documented control-center permissions are allowed.
    permissions = {attr(p,"name") for p in children(manifest,"uses-permission")}
    require(permissions <= {"android.permission.SET_WALLPAPER", APP_ID+".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
        "android.permission.ACCESS_WIFI_STATE", "android.permission.ACCESS_NETWORK_STATE",
        "android.permission.BLUETOOTH", "android.permission.BLUETOOTH_CONNECT", "android.permission.CAMERA",
        "android.permission.WRITE_SETTINGS", "android.permission.MODIFY_AUDIO_SETTINGS",
        "android.permission.ACCESS_NOTIFICATION_POLICY"},
            f"Unexpected runtime permissions: {permissions}")
    print(f"APK OK: {APP_ID}; identifiable Test label; exported MAIN/HOME/DEFAULT preserved; Settings internal; zero LAUNCHER activities; permissions {sorted(permissions)}")

if __name__ == "__main__":
    ap=argparse.ArgumentParser()
    ap.add_argument("--apk",type=Path)
    ap.add_argument("--aapt2")
    args=ap.parse_args()
    check_source()
    if args.apk:
        require(bool(args.aapt2), "Supply aapt2 to check compiled APK")
        check_apk(args.aapt2,args.apk)
