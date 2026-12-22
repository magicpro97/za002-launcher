"""Collect six stationary VF3 rear calibration samples over DiagnosticSsh."""
import re
import subprocess
import sys
import time
from pathlib import Path


def ssh(command):
    return subprocess.check_output(
        ["ssh", "-p", "8022", "hermes@" + sys.argv[1], command], timeout=30
    )


def pictures():
    return set(ssh("ls pictures").decode().splitlines())


def collect(mark):
    while True:
        input(f"{mark} m - Giữ vật giữa ảnh, nhấn Enter khi thấy khung nhận diện ")
        state = ssh("state").decode()
        stamp = re.search(r"rearRangeMs=(\d+)", state)
        now = re.search(r"elapsedMs=(\d+)", state)
        if not (stamp and now and abs(int(now[1]) - int(stamp[1])) < 2000 and "rear[0]" in state):
            print("Chưa có box REAR mới, kiểm tra ADAS và vật mẫu.")
            continue
        try:
            before = pictures()
        except subprocess.CalledProcessError:
            # Android creates the screenshot directory on the first save.
            before = set()
        ssh("screenshot")
        print("Cho phép chụp trên xe, giữ nguyên vật.")
        for _ in range(20):
            time.sleep(1)
            new = [n for n in pictures() - before if n.lower().endswith(".png")]
            if len(new) == 1:
                data = ssh("cat pictures/" + new[0])
                if data.startswith(b"\x89PNG\r\n\x1a\n") and data.endswith(b"IEND\xaeB`\x82"):
                    Path(mark + "m.png").write_bytes(data)
                    Path(mark + "m.txt").write_text(state, encoding="utf8")
                    return
        print("Không lấy được một ảnh PNG hoàn chỉnh, thử lại.")


if __name__ == "__main__":
    for distance in ("0.5", "1", "1.5", "2", "3", "5"):
        if not Path(distance + "m.txt").exists():
            collect(distance)
