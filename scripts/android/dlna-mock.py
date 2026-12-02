#!/usr/bin/env python3
"""最小的 DLNA MediaRenderer，用来验证手机端的投屏（SSDP 发现 + AVTransport）。

电视只有一台，但投屏这条链路要在没有真电视的机器上也能验，所以这里模拟一台：

- UDP 1900 回复 M-SEARCH（MediaRenderer 与 ssdp:all 都回）
- HTTP 提供 device.xml / AVTransport SCPD / SOAP 控制
- 收到 SetAVTransportURI 后按 Range 拉一次媒体，打印 `[media]` 日志，
  用来确认手机上的局域网桥确实把流送到了「电视」

用法：

    python3 scripts/android/dlna-mock.py                 # 自动选局域网 IPv4
    python3 scripts/android/dlna-mock.py --ip 192.168.0.15 --port 8098
    python3 scripts/android/dlna-mock.py --name "Mac 模拟电视"
    python3 scripts/android/dlna-mock.py --soap-delay 2   # 慢盒子：每条 SOAP 慢 2 秒
    python3 scripts/android/dlna-mock.py --start-delay 10 # 起播缓冲：先报 STOPPED 10 秒

手机与这台机器必须在同一个 Wi-Fi / 网段。停止用 Ctrl-C。
"""
from __future__ import annotations

import argparse
import http.server
import socket
import socketserver
import threading
import time
import urllib.request
import xml.etree.ElementTree as ET

STATE = {
    "uri": "",
    "state": "STOPPED",
    "started": 0.0,
    "offset": 0.0,
    "duration": 300,
}
# 验「慢电视」用的可调项，由命令行设置。
OPTIONS = {
    # 每条 SOAP 先等这么久再回，模拟反应慢的盒子。
    "soap_delay": 0.0,
    # Play 之后先报 STOPPED，过这么久才开始播（模拟起播缓冲）。
    "start_delay": 0.0,
}
LOCK = threading.Lock()


def lan_ip() -> str:
    """挑一个出口 IPv4：连一下公网地址拿本地端，不发包。"""
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        sock.connect(("8.8.8.8", 80))
        return sock.getsockname()[0]
    except OSError:
        return "127.0.0.1"
    finally:
        sock.close()


def now_rel() -> float:
    """相对播放位置；不能在持 LOCK 时调用。"""
    with LOCK:
        if STATE["state"] == "PLAYING":
            return STATE["offset"] + (time.time() - STATE["started"])
        return STATE["offset"]


def hms(sec: float) -> str:
    total = max(0, int(sec))
    return f"{total // 3600:02d}:{(total % 3600) // 60:02d}:{total % 60:02d}"


def soap_result(action: str, namespace: str) -> str:
    if action == "GetTransportInfo":
        with LOCK:
            state = STATE["state"]
        payload = (
            f"<CurrentTransportState>{state}</CurrentTransportState>"
            "<CurrentTransportStatus>OK</CurrentTransportStatus>"
            "<CurrentSpeed>1</CurrentSpeed>"
        )
    elif action == "GetPositionInfo":
        rel = now_rel()
        with LOCK:
            uri = STATE["uri"]
            duration = STATE["duration"]
        payload = (
            f"<Track>1</Track><TrackDuration>{hms(duration)}</TrackDuration>"
            "<TrackMetaData></TrackMetaData>"
            f"<TrackURI>{uri.replace('&', '&amp;')}</TrackURI>"
            f"<RelTime>{hms(rel)}</RelTime><AbsTime>{hms(rel)}</AbsTime>"
            "<RelCount>2147483647</RelCount><AbsCount>2147483647</AbsCount>"
        )
    else:
        payload = ""
    return (
        '<?xml version="1.0"?>'
        '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
        's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">'
        f'<s:Body><u:{action}Response xmlns:u="{namespace}">{payload}'
        f"</u:{action}Response></s:Body></s:Envelope>"
    )


def fetch_media(url: str) -> None:
    """学电视拉一次流（只要 2KB），证明手机上的桥可达。"""

    def run() -> None:
        try:
            req = urllib.request.Request(
                url,
                headers={"Range": "bytes=0-2047", "User-Agent": "MockTV/1.0"},
            )
            with urllib.request.urlopen(req, timeout=8) as resp:
                data = resp.read(2048)
                status = resp.status
            print(f"[media] {url} -> HTTP {status} len={len(data)} first={data[:8].hex()}", flush=True)
        except Exception as err:  # noqa: BLE001
            print(f"[media] {url} -> FAILED {err}", flush=True)

    threading.Thread(target=run, daemon=True).start()


def build_device_xml(base: str, udn: str, name: str) -> str:
    return f"""<?xml version="1.0"?>
<root xmlns="urn:schemas-upnp-org:device-1-0">
  <specVersion><major>1</major><minor>0</minor></specVersion>
  <device>
    <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
    <friendlyName>{name}</friendlyName>
    <manufacturer>DVPlayer Test</manufacturer>
    <modelName>Mock Renderer</modelName>
    <modelNumber>1</modelNumber>
    <UDN>{udn}</UDN>
    <serviceList>
      <service>
        <serviceType>urn:schemas-upnp-org:service:AVTransport:1</serviceType>
        <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
        <SCPDURL>/avt/scpd.xml</SCPDURL>
        <controlURL>/avt/control</controlURL>
        <eventSubURL>/avt/event</eventSubURL>
      </service>
    </serviceList>
  </device>
</root>
"""


SCPD = """<?xml version="1.0"?><scpd xmlns="urn:schemas-upnp-org:service-1-0">
<actionList>
 <action><name>SetAVTransportURI</name></action>
 <action><name>Play</name></action>
 <action><name>Pause</name></action>
 <action><name>Stop</name></action>
 <action><name>Seek</name></action>
 <action><name>GetTransportInfo</name></action>
 <action><name>GetPositionInfo</name></action>
</actionList>
</scpd>"""

NAMESPACE = "urn:schemas-upnp-org:service:AVTransport:1"


def make_handler(device_xml: str):
    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, fmt, *args):
            print("[http] " + fmt % args, flush=True)

        def do_GET(self):
            if self.path == "/device.xml":
                self._send_xml(device_xml)
            elif self.path == "/avt/scpd.xml":
                self._send_xml(SCPD)
            else:
                self.send_error(404)

        def _send_xml(self, text: str):
            body = text.encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/xml; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_POST(self):
            if OPTIONS["soap_delay"] > 0:
                time.sleep(OPTIONS["soap_delay"])
            length = int(self.headers.get("Content-Length", 0))
            body = self.rfile.read(length).decode("utf-8", "replace")
            action = (self.headers.get("SOAPACTION") or "").strip('"').split("#")[-1]
            print(f"[soap] {action} {body[:400]}", flush=True)
            if action == "SetAVTransportURI":
                try:
                    root = ET.fromstring(body)
                    uri = ""
                    for el in root.iter():
                        if el.tag.endswith("CurrentURI"):
                            uri = el.text or ""
                    with LOCK:
                        STATE["uri"] = uri
                        STATE["state"] = "STOPPED"
                        STATE["offset"] = 0.0
                    if uri:
                        fetch_media(uri)
                except Exception as err:  # noqa: BLE001
                    print("[soap] parse failed", err, flush=True)
            elif action == "Play":
                start_delay = OPTIONS["start_delay"]
                with LOCK:
                    if STATE["state"] != "PLAYING":
                        if start_delay > 0:
                            # 起播缓冲：先报 STOPPED，过一会儿才真的播。
                            STATE["state"] = "STOPPED"
                        else:
                            STATE["started"] = time.time()
                            STATE["state"] = "PLAYING"
                if start_delay > 0:
                    def start_later() -> None:
                        time.sleep(start_delay)
                        with LOCK:
                            if STATE["state"] in ("STOPPED", "PAUSED_PLAYBACK"):
                                STATE["started"] = time.time()
                                STATE["state"] = "PLAYING"

                    threading.Thread(target=start_later, daemon=True).start()
            elif action == "Pause":
                # 不能在持 LOCK 时算 now_rel()：它也要 LOCK，会死锁。
                with LOCK:
                    playing = STATE["state"] == "PLAYING"
                    offset = STATE["offset"]
                    started = STATE["started"]
                with LOCK:
                    if playing:
                        STATE["offset"] = offset + (time.time() - started)
                    STATE["state"] = "PAUSED_PLAYBACK"
            elif action == "Stop":
                with LOCK:
                    STATE["state"] = "STOPPED"
                    STATE["offset"] = 0.0
            elif action == "Seek":
                try:
                    root = ET.fromstring(body)
                    target = ""
                    for el in root.iter():
                        if el.tag.endswith("Target"):
                            target = el.text or ""
                    hours, minutes, seconds = (int(x) for x in target.split(":"))
                    with LOCK:
                        STATE["offset"] = hours * 3600 + minutes * 60 + seconds
                        STATE["started"] = time.time()
                except Exception as err:  # noqa: BLE001
                    print("[soap] seek parse failed", err, flush=True)
            out = soap_result(action, NAMESPACE).encode()
            self.send_response(200)
            self.send_header("Content-Type", 'text/xml; charset="utf-8"')
            self.send_header("Content-Length", str(len(out)))
            self.end_headers()
            self.wfile.write(out)

    return Handler


def ssdp_loop(base: str, udn: str, ip: str) -> None:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    sock.bind(("0.0.0.0", 1900))
    # macOS 必须显式加入组播组，否则收不到 239.255.255.250 的 M-SEARCH。
    membership = socket.inet_aton("239.255.255.250") + socket.inet_aton(ip)
    sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, membership)
    print("[ssdp] listening on 1900", flush=True)
    while True:
        data, addr = sock.recvfrom(4096)
        search_target = ""
        for line in data.decode("utf-8", "replace").splitlines():
            if line.upper().startswith("ST:"):
                search_target = line.split(":", 1)[1].strip()
        if "MediaRenderer" not in search_target and "ssdp:all" not in search_target:
            continue
        reply = (
            "HTTP/1.1 200 OK\r\n"
            "CACHE-CONTROL: max-age=1800\r\n"
            "EXT:\r\n"
            f"LOCATION: {base}/device.xml\r\n"
            "SERVER: Darwin/1.0 UPnP/1.1 MockRenderer/1.0\r\n"
            "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n"
            f"USN: {udn}::urn:schemas-upnp-org:device:MediaRenderer:1\r\n"
            "\r\n"
        ).encode()
        sock.sendto(reply, addr)
        print(f"[ssdp] reply -> {addr} st={search_target}", flush=True)


def main() -> None:
    parser = argparse.ArgumentParser(description="DLNA MediaRenderer 模拟器（投屏验证用）")
    parser.add_argument("--ip", default="", help="对外公布的局域网 IPv4，默认自动选")
    parser.add_argument("--port", type=int, default=8098, help="HTTP 端口，默认 8098")
    parser.add_argument("--name", default="Mac 模拟电视", help="电视在设备列表里的名字")
    parser.add_argument("--soap-delay", type=float, default=0, help="每条 SOAP 先等这么多秒（模拟慢盒子）")
    parser.add_argument("--start-delay", type=float, default=0, help="Play 后先报 STOPPED，过这么久才开播（模拟缓冲）")
    args = parser.parse_args()

    OPTIONS["soap_delay"] = args.soap_delay
    OPTIONS["start_delay"] = args.start_delay

    ip = args.ip or lan_ip()
    base = f"http://{ip}:{args.port}"
    udn = "uuid:6f2a6f4e-1111-2222-3333-444455556666"
    device_xml = build_device_xml(base, udn, args.name)

    threading.Thread(target=ssdp_loop, args=(base, udn, ip), daemon=True).start()
    socketserver.ThreadingTCPServer.allow_reuse_address = True
    with socketserver.ThreadingTCPServer(("0.0.0.0", args.port), make_handler(device_xml)) as httpd:
        print(f"[http] {base}（{args.name}）", flush=True)
        try:
            httpd.serve_forever()
        except KeyboardInterrupt:
            print("\n[stop] bye", flush=True)


if __name__ == "__main__":
    main()
