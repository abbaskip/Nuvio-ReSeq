"""Collect the same 24 remote actions from an already provisioned, signed TV app."""
import argparse
import csv
import io
import math
from signed_rollback import seed_settings, BASE, DATA
import json
from pathlib import Path
import re
from statistics import median
import subprocess
import time
from xml.etree import ElementTree

RESEQ = "io.github.abbaskip.nuvioreseq"
UPSTREAM = "com.nuvio.livetv"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--adb", default="adb")
    parser.add_argument("--serial", required=True)
    parser.add_argument("--user", type=int, required=True)
    parser.add_argument("--package", required=True, choices=[RESEQ, UPSTREAM])
    parser.add_argument("--output", required=True, type=Path)
    args = parser.parse_args()
    package = args.package
    app = package + "/com.nuvio.tv.launcher.AppIconDefault"

    def adb(*cmd):
        return subprocess.check_output([args.adb,"-s",args.serial,*map(str,cmd)], text=True,
                                       encoding="utf-8",errors="replace",timeout=75).strip()

    assert args.serial == "emulator-5554" and adb("shell","getprop","ro.kernel.qemu") == "1"
    assert args.user == 0 and adb("shell","id","-u") == "0"
    assert adb("shell","settings","get","global","airplane_mode_on") == "1"
    assert not args.output.exists()
    uid = adb("shell","stat","-c","%u",DATA)
    source = dict(id="navigation",name="Fixture channels",url="",xtreamServer=BASE,
                  xtreamUsername="fixture",xtreamPassword="fixture",importLive=True,importVod=False,
                  useEmbeddedEpg=True)
    seed_settings(uid, {"playlists":json.dumps([source]), "sports_mine":json.dumps({
        "setUp":True, "leagues":["basketball/nba","cricket/19430"]})},
        {"calendar_display":{"view":"DAY","filter":"SPORTS","all_sports":True},
         "addon_preferences":{"installed_addon_urls_ordered":json.dumps([BASE+"/addon"])}})
    cache = DATA+"/cache/sports"
    adb("shell","mkdir","-p",cache)
    adb("push","build/perf-comparison/feed.json",cache+"/base-feed.json")
    adb("shell","chown","-R",uid+":"+uid,cache)
    adb("shell","restorecon","-R",cache)
    result = {"package":package,"model":adb("shell","getprop","ro.product.model"),"traces":{}}
    def record():
        args.output.parent.mkdir(parents=True,exist_ok=True)
        args.output.write_text(json.dumps(result,indent=2))

    def ui():
        doc = "/data/local/tmp/reseq-perf-navigation.xml"
        adb("shell","uiautomator","dump",doc)
        xml = adb("exec-out","cat",doc)
        args.output.with_name("last-screen.xml").write_text(xml)
        return list(ElementTree.fromstring(xml).iter("node"))

    def xy(node):
        x,y,r,b = map(int,re.findall(r"-?\d+",node.get("bounds")))
        return (x+r)//2,(y+b)//2

    def label(node):
        return node.get("text") or node.get("content-desc") or ""

    def remote(key):
        adb("shell","input","keyevent","KEYCODE_"+key)

    def cold():
        return adb("shell","am","start","--user",args.user,"-S","-W","-n",app)

    def rail(names, activate=True):
        for _ in range(24):
            nodes = ui()
            focused = next((n for n in nodes if n.get("focused") == "true"),None)
            targets = [n for n in nodes if label(n) in names and xy(n)[0] < 300]
            if focused is not None and xy(focused)[0] < 210 and any(label(n) in names for n in focused.iter()):
                if activate:
                    remote("DPAD_CENTER")
                return
            if focused is None or xy(focused)[0] > 210:
                direction = "LEFT"
            elif not targets:
                direction = "UP" if "Home" in names else "DOWN"
            else:
                direction = "DOWN" if xy(focused)[1] < xy(targets[-1])[1] else "UP"
            remote("DPAD_"+direction)
            time.sleep(.15)
        raise RuntimeError("Unreachable navigation item "+"/".join(names))

    def trace(name, directions):
        adb("shell","dumpsys","gfxinfo",package,"reset")
        rows = {}
        start = time.monotonic()
        focus_before = [label(n) for n in ui() if n.get("focused")=="true"]
        for i, direction in enumerate(directions):
            remote("DPAD_"+direction)
            time.sleep(.20)
            if i % 6 == 5 or i == len(directions)-1:
                gfx = adb("shell","dumpsys","gfxinfo",package,"framestats")
                for block in gfx.split("---PROFILEDATA---")[1::2]:
                    for row in csv.DictReader(io.StringIO(block.strip())):
                        if row.get("Flags") != "0": continue
                        vsync, end, deadline = map(int,(row["IntendedVsync"],row["FrameCompleted"],row["FrameDeadline"]))
                        if vsync < end < vsync + 60_000_000_000:
                            rows[vsync] = [vsync,end,deadline]
        if not rows: raise AssertionError("No rendered frames for "+name)
        times = sorted((v[1]-v[0])/1e6 for v in rows.values())
        result["traces"][name] = {"frames":len(rows),"worstMs":max(times),
            "p95Ms":times[math.ceil(len(times)*.95)-1],
            "missedPct":100*sum(v[1]>v[2] for v in rows.values())/len(rows),
            "elapsed":time.monotonic()-start,"focusBefore":focus_before,
            "focusAfter":[label(n) for n in ui() if n.get("focused")=="true"]}
        args.output.with_name(name+"-frames.json").write_text(json.dumps(list(rows.values())))
        record()

    def ready(names):
        until = time.monotonic()+75
        while time.monotonic() < until:
            labels = [label(n) for n in ui()]
            if any(name.casefold() in text.casefold() for text in labels for name in names): return
        raise AssertionError("Screen has no "+str(names)+": "+str(labels)[:800])

    def enter(route, labels):
        rail((route,),activate=False)
        start=time.monotonic()
        remote("DPAD_CENTER")
        ready(labels)
        result.setdefault("entryUpperBoundsMs",{})[route]=round((time.monotonic()-start)*1000)
        record()

    cold()
    ready(["Fixture row","Fixture series","Fixture tt"])
    trace("home-cards",["RIGHT"]*8+["LEFT"]*8)
    trace("home-rows",["DOWN"]*5+["UP"]*5)
    enter("Sports Hub",["All Events","My Sports","TV Now"])
    # Record the raw matching intervals alongside input. A quiet sample is never evidence for active matching.
    remote("DPAD_DOWN")
    trace("sports-listings",["DOWN","RIGHT","LEFT","UP"]*12)
    entries = [n for n in ui() if "tv now" in label(n).casefold()]
    if entries:
        adb("shell","input","tap",*xy(entries[0]))
        trace("sports-guide",["DOWN","RIGHT","LEFT","UP"]*6)
    else: raise AssertionError("Sports guide entry unavailable")
    args.output.with_name("matching.log").write_text(adb("logcat","-d","-v","monotonic","-s","Sports:D"))
    enter("Calendar",["Today","Day","Week","Month"])
    nodes = ui()
    day_pill = next((n for n in nodes if re.fullmatch(r"Today \d+",label(n),re.I)),None)
    if day_pill is None: raise AssertionError("Calendar day selector unavailable")
    adb("shell","input","tap",*xy(day_pill))
    trace("calendar-days",["RIGHT","CENTER","LEFT","CENTER"]*4)
    trace("calendar-entries",["DOWN"]*5+["UP"]*5)
    enter("Home",["Fixture row","Fixture series","Fixture tt"])
    trace("home-return",["DOWN","RIGHT","LEFT","UP"]*4)

if __name__=="__main__":
    main()
