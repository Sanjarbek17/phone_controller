"""Read or click the shared phone's screen over Wi-Fi (start "Local Screen Share" on it first).

  python3 tools/phone_screen.py 192.168.1.42                 # list what is on screen
  python3 tools/phone_screen.py 192.168.1.42 --click Bluetooth
  python3 tools/phone_screen.py 192.168.1.42 --json          # full details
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


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("host")
    p.add_argument("--port", type=int, default=7845)
    p.add_argument("--click", metavar="LABEL")
    p.add_argument("--json", action="store_true")
    args = p.parse_args()

    command = {"action": "click", "label": args.click} if args.click else {"action": "screen"}
    with socket.create_connection((args.host, args.port), timeout=10) as sock:
        screen = ask(sock, command)
    if "error" in screen:
        raise SystemExit(screen["error"])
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
