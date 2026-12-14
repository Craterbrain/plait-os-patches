#!/usr/bin/env python3
"""Launch real ROM apps with isolated, fictional phone data."""
import argparse
from pathlib import Path
import os
import re
import shlex
import subprocess
import time

PROFILE = "Plait Screenshot Studio"
SCENES = {
    "studio": ("android.intent.action.MAIN", "app.plait.studio", None, "android.intent.category.LAUNCHER"),
    "angel": ("android.intent.action.MAIN", "vibes.launcher.angel", None, "android.intent.category.HOME"),
    "dialer": ("android.intent.action.MAIN", "com.android.dialer", None, "android.intent.category.LAUNCHER"),
    "contacts": ("android.intent.action.MAIN", "com.android.contacts", None, "android.intent.category.LAUNCHER"),
    "settings": ("android.settings.SETTINGS", "com.android.settings", None, None),
    "traceur": ("android.intent.action.MAIN", "com.android.traceur", None, "android.intent.category.INFO"),
    "updater": ("android.settings.SYSTEM_UPDATE_SETTINGS", "app.seamlessupdate.client", None, None),
    "wallpaper": ("android.intent.action.SET_WALLPAPER", "com.android.wallpaper", None, None),
    "launcher3": ("android.intent.action.MAIN", "com.android.launcher3", None, "android.intent.category.HOME"),
    "setup": ("android.intent.action.MAIN", "app.grapheneos.setupwizard",
              "app.grapheneos.setupwizard/.view.activity.WelcomeActivity", None),
    "design": ("android.intent.action.MAIN", "app.plait.design.sample", None, "android.intent.category.LAUNCHER"),
    "avs": ("android.intent.action.MAIN", "app.avs", None, "android.intent.category.LAUNCHER"),
}
CONTACTS = (
    ("Morgan Reed", "+12025550112", 2),
    ("Avery Park", "+12025550128", 1),
    ("Casey Lane", "+12025550143", 3),
    ("Jordan Ellis", "+12025550159", 1),
)


def shell(serial, *args):
    return subprocess.check_output(
        ["adb", "-s", serial, "shell", shlex.join(map(str, args))], text=True, timeout=45
    ).strip()


def profile_ids(serial):
    rows = shell(serial, "pm", "list", "users")
    return [int(value) for value in re.findall(r"UserInfo\{(\d+):" + PROFILE + r":[0-9a-f]+}", rows)
            if int(value) > 0]


def content(serial, user, operation, uri, *args):
    cmd = ["adb", "-s", serial, "shell", shlex.join(map(str, (
        "content", operation, "--uri", uri, "--user", user, *args
    )))]
    result = subprocess.run(cmd, text=True, capture_output=True, check=True, timeout=45)
    if result.stderr or "Error" in result.stdout or "Exception" in result.stdout:
        raise RuntimeError((result.stderr or result.stdout).strip())
    return result.stdout


def seed(serial, user):
    raw = "content://com.android.contacts/raw_contacts"
    data = "content://com.android.contacts/data"
    calls = "content://call_log/calls"
    for index, (name, phone, call_type) in enumerate(CONTACTS):
        marker = f"plait-studio-{index}"
        where = f"sourceid='{marker}' AND deleted=0"
        def raw_id():
            rows = content(serial, user, "query", raw, "--projection", "_id", "--where", where)
            ids = re.findall(r"\b_id=(\d+)", rows)
            if len(ids) > 1:
                raise RuntimeError(f"Multiple screenshot contacts for {marker}")
            return ids[0] if ids else None
        ident = raw_id()
        if ident is None:
            content(serial, user, "insert", raw, "--bind", f"sourceid:s:{marker}")
            ident = raw_id()
            if ident is None:
                raise RuntimeError(f"Contact provider did not retain the fixture marker for {name}")
        for mimetype, value in (("name", name), ("phone_v2", phone)):
            mime = f"vnd.android.cursor.item/{mimetype}"
            if "Row:" not in content(serial, user, "query", data, "--projection", "_id",
                    "--where", f"raw_contact_id={ident} AND mimetype='{mime}'"):
                content(serial, user, "insert", data, "--bind", f"raw_contact_id:i:{ident}",
                        "--bind", f"mimetype:s:{mime}", "--bind", f"data1:s:{value}")
        if "Row:" not in content(serial, user, "query", calls, "--projection", "_id",
                "--where", f"number='{phone}'"):
            stamp = int(time.time() * 1000) - (index + 1) * 3_600_000
            content(serial, user, "insert", calls, "--bind", f"number:s:{phone}",
                    "--bind", f"name:s:{name}", "--bind", f"type:i:{call_type}",
                    "--bind", f"date:l:{stamp}", "--bind",
                    f"duration:l:{0 if call_type == 3 else 135}", "--bind", "new:i:0")
    print(f"Seeded {len(CONTACTS)} sample contacts and calls in screenshot user {user}.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("command", choices=("create", "seed", "open", "capture"))
    parser.add_argument("scene", nargs="?", choices=sorted(SCENES))
    parser.add_argument("output", nargs="?")
    args = parser.parse_args()
    users = profile_ids(args.serial)
    if len(users) > 1:
        parser.error("Multiple users have the screenshot profile name.")
    if args.command == "create":
        if not users:
            result = shell(args.serial, "pm", "create-user", "--user-type",
                           "android.os.usertype.full.SECONDARY", PROFILE)
            users = profile_ids(args.serial)
            if not users:
                parser.error(result)
        print(users[0])
        return
    if not users:
        parser.error("Create the dedicated screenshot user first.")
    user = users[0]
    if args.command == "seed":
        if shell(args.serial, "am", "get-current-user") != str(user):
            parser.error("Open a screenshot scene and finish that user's setup before seeding.")
        seed(args.serial, user)
        return
    if not args.scene:
        parser.error("Choose a scene to open.")
    action, package, component, category = SCENES[args.scene]
    if args.command == "capture":
        if not args.output:
            parser.error("Choose an output PNG path.")
        if shell(args.serial, "am", "get-current-user") != str(user):
            parser.error("Capture requires the dedicated screenshot user in the foreground.")
        subprocess.run([str(Path(__file__).with_name("capture-app.sh")), args.serial,
                        package, args.output], check=True, timeout=45,
                       env={**os.environ, "PLAIT_CAPTURE_USER": str(user)})
        return
    if f"package:{package}" not in shell(args.serial, "pm", "list", "packages", "--user", user).splitlines():
        shell(args.serial, "cmd", "package", "install-existing", "--user", user, package)
    if shell(args.serial, "am", "get-current-user") != str(user):
        shell(args.serial, "am", "switch-user", user)
        for _ in range(25):
            if shell(args.serial, "am", "get-current-user") == str(user):
                break
            time.sleep(1)
        else:
            parser.error(f"Android did not switch to screenshot user {user}.")
    intent = ["-a", action, "-p", package]
    if component:
        intent.extend(("-n", component))
    if category:
        intent.extend(("-c", category))
    result = shell(args.serial, "am", "start", "-W", "--user", user, *intent)
    if "Error" in result or "Exception" in result:
        parser.error(result)
    print(result)


if __name__ == "__main__":
    try:
        main()
    except (RuntimeError, subprocess.SubprocessError) as error:
        raise SystemExit(str(error)) from None
