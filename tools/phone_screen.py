"""Read or click the phone's screen.

Over the cable, with no screen sharing (Handsfree accessibility must be on):
  adb forward tcp:7846 tcp:7846
  python3 tools/phone_screen.py usb --maps

Over Wi-Fi, after pressing Start Sharing in Handsfree:

  python3 tools/phone_screen.py 192.168.1.42                 # list what is on screen
  python3 tools/phone_screen.py 192.168.1.42 --click Bluetooth
  python3 tools/phone_screen.py 192.168.1.42 --json          # full details
  python3 tools/phone_screen.py 192.168.1.42 --record on     # learn maps while you use the phone
  python3 tools/phone_screen.py 192.168.1.42 --record off
  python3 tools/phone_screen.py 192.168.1.42 --maps
  python3 tools/phone_screen.py 192.168.1.42 --goto com.android.settings "Display"
"""
import argparse
import json
import socket
import struct

CH_INPUT, CH_REPLY = 3, 4


def read_exact(sock, size):
    data = b""
    while len(data) < size:
        chunk = sock.recv(size - len(data))
        if not chunk:
            raise SystemExit("The phone closed the connection.")
        data += chunk
    return data


def ask(sock, command):
    payload = json.dumps(command).encode()
    sock.sendall(struct.pack(">BI", CH_INPUT, len(payload)) + payload)
    while True:  # video frames arrive on the same socket; skip them
        channel, size = struct.unpack(">BI", read_exact(sock, 5))
        body = read_exact(sock, size)
        if channel == CH_REPLY:
            return json.loads(body)


def ask_usb(port, command):
    with socket.create_connection(("127.0.0.1", port), timeout=60) as sock:
        sock.sendall(json.dumps(command).encode() + b"\n")
        line = sock.makefile().readline()
    if not line:
        raise SystemExit("Handsfree did not answer. Is its accessibility on?")
    return json.loads(line)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("host", help='the phone\'s address, or "usb"')
    p.add_argument("--port", type=int)
    p.add_argument("--click", metavar="LABEL")
    p.add_argument("--json", action="store_true")
    p.add_argument("--record", choices=["on", "off"])
    p.add_argument("--maps", action="store_true")
    p.add_argument("--goto", nargs=2, metavar=("APP", "SCREEN"))
    args = p.parse_args()

    if args.click:
        command = {"action": "click", "label": args.click}
    elif args.record:
        command = {"action": "record", "on": args.record == "on"}
    elif args.maps:
        command = {"action": "maps"}
    elif args.goto:
        command = {"action": "goto", "app": args.goto[0], "screen": args.goto[1]}
    else:
        command = {"action": "screen"}
    if args.host == "usb":
        screen = ask_usb(args.port or 7846, command)
    else:
        with socket.create_connection((args.host, args.port or 7845), timeout=10) as sock:
            screen = ask(sock, command)
    if screen.get("error"):
        raise SystemExit(screen["error"])
    if args.goto:
        print("arrived")
        return
    if args.record or args.maps:
        print("recording" if screen["recording"] else "not recording")
        for m in screen["maps"]:
            print(f"{m['name']} ({m['app']}): {len(m['screens'])} screens")
            for s in m["steps"]:
                print(f"  {s['from']} --[{s['label'] or s['id']}]--> {s['to']}")
        return
    if args.click:
        print("clicked" if screen["clicked"] else "nothing to click with that label")
        return
    if args.json:
        print(json.dumps(screen, indent=2, ensure_ascii=False))
        return
    print(f"{screen['package']}  {screen['title']}")
    for e in screen["elements"]:
        state = "" if e["checked"] is None else (" [on]" if e["checked"] else " [off]")
        detail = f" ({e['detail']})" if e["detail"] else ""
        print(f"  {e['type']:<7}{e['label']}{detail}{state}  {e['id'] or ''}")


if __name__ == "__main__":
    main()
