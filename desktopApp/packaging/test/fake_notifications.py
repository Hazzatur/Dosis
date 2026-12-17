#!/usr/bin/env python3
"""Fake org.freedesktop.Notifications for the AppImage smoke test (scripts/build-appimage.sh --smoke).

Usage: fake_notifications.py <bus address> <log file> [auto-action]
Owns the name on a PRIVATE bus (never the session bus), writes one JSON line per call to <log file>, and when
[auto-action] is given ("take" / "snooze") answers every reminder that offers it with ActionInvoked 2 s later.
"""
import json
import sys

import gi

gi.require_version("Gio", "2.0")
from gi.repository import Gio, GLib  # noqa: E402

XML = """
<node>
  <interface name="org.freedesktop.Notifications">
    <method name="Notify">
      <arg type="s" direction="in"/><arg type="u" direction="in"/><arg type="s" direction="in"/>
      <arg type="s" direction="in"/><arg type="s" direction="in"/><arg type="as" direction="in"/>
      <arg type="a{sv}" direction="in"/><arg type="i" direction="in"/><arg type="u" direction="out"/>
    </method>
    <method name="CloseNotification"><arg type="u" direction="in"/></method>
    <method name="GetCapabilities"><arg type="as" direction="out"/></method>
    <method name="GetServerInformation">
      <arg type="s" direction="out"/><arg type="s" direction="out"/><arg type="s" direction="out"/><arg type="s" direction="out"/>
    </method>
    <property name="Inhibited" type="b" access="read"/>
    <signal name="NotificationClosed"><arg type="u"/><arg type="u"/></signal>
    <signal name="ActionInvoked"><arg type="u"/><arg type="s"/></signal>
  </interface>
</node>
"""
PATH = "/org/freedesktop/Notifications"
IFACE = "org.freedesktop.Notifications"

address, log_path = sys.argv[1], sys.argv[2]
auto = sys.argv[3] if len(sys.argv) > 3 else None
conn = Gio.DBusConnection.new_for_address_sync(
    address,
    Gio.DBusConnectionFlags.AUTHENTICATION_CLIENT | Gio.DBusConnectionFlags.MESSAGE_BUS_CONNECTION,
    None, None)
state = {"next": 0}


def log(entry):
    with open(log_path, "a") as f:
        f.write(json.dumps(entry) + "\n")


def emit(name, params):
    conn.emit_signal(None, PATH, IFACE, name, params)
    log({"signal": name, "args": list(params.unpack())})
    return False


def on_call(connection, sender, path, iface, method, params, invocation):
    if method == "Notify":
        app, replaces, icon, summary, body, actions, hints, timeout = params.unpack()
        if replaces:
            nid = replaces
        else:
            state["next"] += 1
            nid = state["next"]
        log({"call": "Notify", "id": nid, "app": app, "replaces": replaces, "icon": icon, "summary": summary,
             "body": body, "actions": actions, "hints": {k: str(v) for k, v in hints.items()}, "timeout": timeout})
        invocation.return_value(GLib.Variant("(u)", (nid,)))
        if auto and auto in actions[0::2]:
            GLib.timeout_add(2000, emit, "ActionInvoked", GLib.Variant("(us)", (nid, auto)))
    elif method == "CloseNotification":
        (nid,) = params.unpack()
        log({"call": "CloseNotification", "id": nid})
        invocation.return_value(None)
        emit("NotificationClosed", GLib.Variant("(uu)", (nid, 3)))
    elif method == "GetCapabilities":
        invocation.return_value(GLib.Variant("(as)", (["actions", "body", "persistence", "sound"],)))
    elif method == "GetServerInformation":
        invocation.return_value(GLib.Variant("(ssss)", ("fake", "dosis-test", "1", "1.2")))


def on_get(connection, sender, path, iface, prop):
    return GLib.Variant("b", False)


node = Gio.DBusNodeInfo.new_for_xml(XML)
conn.register_object(PATH, node.interfaces[0], on_call, on_get, None)
conn.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "RequestName",
               GLib.Variant("(su)", (IFACE, 4)), None, Gio.DBusCallFlags.NONE, -1, None)
log({"ready": True})
GLib.MainLoop().run()
