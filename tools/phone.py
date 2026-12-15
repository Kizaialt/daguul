"""Scripts in and out of the phone, from this PC. The phone must show the PC screen of the Дагуул app, or have
"Stay connected while the app is open" turned on there.

phone.py pair PIN [--address 192.168.1.23]   once: the PIN is in the app under PC; afterwards it is not needed
phone.py list
phone.py get TITLE_OR_ID [FILE]               prints the script, or writes it to FILE
phone.py send FILE [--title T] [--new] [--overwrite]
                                              updates the script with that title, or creates it
phone.py backup FILE

Uses the USB cable when the phone is plugged in, else Wi-Fi. A script changed on the phone since this PC last saw it is
not overwritten without --overwrite.
"""
import argparse
import json
import os
import shutil
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
STATE = os.path.join(ROOT, "cache", "phone.json")       # git-ignored: address, key, last seen versions


def find_adb():
    """adb from the PATH, ANDROID_HOME, or the SDK that Android Studio set up for this project. Only needed for USB."""
    sdks = [os.environ.get("ANDROID_HOME", "")]
    try:
        for line in open(os.path.join(ROOT, "android", "local.properties"), encoding="utf-8"):
            if line.startswith("sdk.dir="):
                sdks.append(line[8:].strip().replace("\\\\", "\\").replace("\\:", ":"))
    except OSError:
        pass
    found = [shutil.which("adb", path=os.path.join(s, "platform-tools")) for s in sdks if s]
    return shutil.which("adb") or next((f for f in found if f), "adb")


ADB = find_adb()
sys.stdout.reconfigure(encoding="utf-8")
sys.stderr.reconfigure(encoding="utf-8")


class Refused(Exception):
    def __init__(self, status, error):
        super().__init__(error)
        self.status, self.error = status, error


def load():
    try:
        return json.load(open(STATE, encoding="utf-8"))
    except (OSError, ValueError):
        return {}


def save(s):
    os.makedirs(os.path.dirname(STATE), exist_ok=True)
    with open(STATE, "w", encoding="utf-8") as f:
        json.dump(s, f, ensure_ascii=False, indent=1)


def hello(base):
    try:
        with urllib.request.urlopen(base + "/api/hello", timeout=2) as r:
            return json.load(r).get("app") == "prompter"
    except (OSError, ValueError):
        return False


def find(state, address=None):
    if address:
        hosts = [address if ":" in address else f"{address}:{p}" for p in range(8080, 8083)]
    else:
        hosts = []
        try:                                    # over the USB cable: no Wi-Fi needed
            on = subprocess.run([ADB, "devices"], capture_output=True, text=True, timeout=10).stdout
            if "\tdevice" in on:
                for local, port in ((18080, 8080), (18081, 8081)):
                    subprocess.run([ADB, "forward", f"tcp:{local}", f"tcp:{port}"], capture_output=True, timeout=10)
                    hosts.append(f"127.0.0.1:{local}")
        except (OSError, subprocess.SubprocessError):
            pass
        if state.get("address"):
            hosts.append(state["address"])
    for h in hosts:
        if hello("http://" + h):
            return h
    sys.exit("Can't reach the phone. Open the PC screen in the Дагуул app (plugged in by USB, or on the same Wi-Fi). "
             "If its address changed: phone.py pair PIN --address <the address under PC>")


def call(host, state, method, path, data=None, pin=None):
    headers = {"X-Pin": pin} if pin else {"X-Key": state.get("key", "")}
    body = json.dumps(data, ensure_ascii=False).encode() if data is not None else None
    req = urllib.request.Request(f"http://{host}/api{path}", method=method, headers=headers, data=body)
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            return json.load(r)
    except urllib.error.HTTPError as e:
        error = json.load(e).get("error", "")
        if e.code == 401:
            sys.exit("The PIN is wrong." if pin else "This PC isn't remembered by the phone yet: phone.py pair PIN (the PIN is in the app, under PC)")
        if e.code == 403:
            sys.exit("Too many wrong PINs. Wait a minute.")
        raise Refused(e.code, error)


def pick(scripts, what):
    hit = [s for s in scripts if s["id"] == what] or [s for s in scripts if s["title"] == what] \
        or [s for s in scripts if what.lower() in s["title"].lower()]
    if len(hit) != 1:
        sys.exit(f"{'No' if not hit else 'More than one'} script matches “{what}”. On the phone: " + "; ".join(s["title"] for s in scripts))
    return hit[0]


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = p.add_subparsers(dest="cmd", required=True)
    a = sub.add_parser("pair"); a.add_argument("pin"); a.add_argument("--address")
    sub.add_parser("list")
    a = sub.add_parser("get"); a.add_argument("what"); a.add_argument("file", nargs="?")
    a = sub.add_parser("send"); a.add_argument("file"); a.add_argument("--title")
    a.add_argument("--new", action="store_true"); a.add_argument("--overwrite", action="store_true")
    a = sub.add_parser("backup"); a.add_argument("file")
    a = p.parse_args()
    state = load()
    host = find(state, getattr(a, "address", None))
    seen = state.setdefault("seen", {})

    if a.cmd == "pair":
        state["key"] = call(host, state, "POST", "/pair", {"name": "phone.py"}, pin=a.pin)["key"]
        if not host.startswith("127."):
            state["address"] = host
        save(state)
        print(f"Paired ({'USB' if host.startswith('127.') else host}).")
        return
    if a.cmd == "backup":
        b = call(host, state, "GET", "/backup")
        with open(a.file, "w", encoding="utf-8") as f:
            json.dump(b, f, ensure_ascii=False, indent=1)
        print(f"{len(b['scripts'])} scripts saved to {a.file}")
        return

    scripts = call(host, state, "GET", "/scripts")
    if a.cmd == "list":
        for s in scripts:
            changed = "" if seen.get(s["id"]) == s["updatedAt"] else "  (new or changed on the phone)"
            print(f"{s['id']}  {s['words']:5} words  {s['title']}{changed}")
    elif a.cmd == "get":
        s = call(host, state, "GET", "/scripts/" + pick(scripts, a.what)["id"])
        seen[s["id"]] = s["updatedAt"]
        save(state)
        if a.file:
            with open(a.file, "w", encoding="utf-8", newline="\n") as f:
                f.write(s["body"] + "\n")
            print(f"“{s['title']}” saved to {a.file}")
        else:
            print(s["body"])
    elif a.cmd == "send":
        body = open(a.file, encoding="utf-8-sig").read().strip()
        if not body:
            sys.exit("The file is empty.")
        title = a.title or os.path.splitext(os.path.basename(a.file))[0]
        old = None if a.new else next((s for s in scripts if s["title"] == title), None)
        if old is None:
            s = call(host, state, "POST", "/scripts", {"title": title, "body": body})
        else:
            if not a.overwrite and seen.get(old["id"]) != old["updatedAt"]:
                sys.exit(f"“{title}” was changed on the phone since this PC last saw it. Read it first (phone.py get), "
                         "then send again, or use --overwrite or --new.")
            s = call(host, state, "PUT", "/scripts/" + old["id"], {"title": title, "body": body, "baseUpdatedAt": old["updatedAt"]})
        seen[s["id"]] = s["updatedAt"]
        save(state)
        print(f"{'Updated' if old else 'Sent'} “{s['title']}” on the phone.")


if __name__ == "__main__":
    try:
        main()
    except Refused as e:
        sys.exit(f"The phone refused: {e.error} ({e.status})")
