"""Reads the Lotus application from the AT-SPI bus as a screen reader does, and acts on it.

Prints one line per accessible, "depth|role|name|text", then does the asked actions and prints "done".
Arguments: the button to press and the window's title. The first text field gets its first five characters
selected.
"""
import sys
import time

import pyatspi
from gi.repository import Gio, GLib


def enable():
    """Says on the session bus that assistive technology is on, as a desktop does when a screen reader starts."""
    bus = Gio.bus_get_sync(Gio.BusType.SESSION, None)
    bus.call_sync("org.a11y.Bus", "/org/a11y/bus", "org.freedesktop.DBus.Properties", "Set",
                  GLib.Variant("(ssv)", ("org.a11y.Status", "IsEnabled", GLib.Variant("b", True))),
                  None, Gio.DBusCallFlags.NONE, -1, None)


def find_app(title, deadline):
    seen = set()
    while time.time() < deadline:
        for app in pyatspi.Registry.getDesktop(0):
            try:
                if app is None:
                    continue
                key = (app.name, app.get_toolkit_name(), app.childCount)
                if key not in seen:
                    seen.add(key)
                    print(f"app|{key}", flush=True)
                for i in range(app.childCount):
                    window = app.getChildAtIndex(i)
                    if window is not None and window.name == title:
                        return app
            except Exception as e:
                print(f"app error {e!r}", flush=True)
        time.sleep(0.1)
    return None


def text_of(acc):
    try:
        t = acc.queryText()
        return t.getText(0, -1).replace("\n", "\\n")
    except NotImplementedError:
        return ""


def walk(acc, depth, out):
    out.append((depth, acc))
    for i in range(acc.childCount):
        child = acc.getChildAtIndex(i)
        if child is not None:
            walk(child, depth + 1, out)


def main():
    press, title = sys.argv[1], sys.argv[2]
    enable()
    app = find_app(title, time.time() + 20)
    if app is None:
        print("no app")
        return 1
    nodes = []
    walk(app, 0, nodes)
    for depth, acc in nodes:
        print(f"{depth}|{acc.getRoleName()}|{acc.name}|{text_of(acc)}", flush=True)
    for _, acc in nodes:
        if acc.getRoleName() == "push button" and acc.name == press:
            action = acc.queryAction()
            names = [action.getName(i) for i in range(action.nActions)]
            action.doAction(names.index("click") if "click" in names else 0)
            break
    for _, acc in nodes:
        if acc.getRoleName() in ("text", "entry"):
            try:
                acc.queryText().setSelection(0, 0, 5)
                print("selected", flush=True)
            except Exception as e:
                print(f"select failed {e!r}", flush=True)
            break
    print("done", flush=True)
    return 0


sys.exit(main())
