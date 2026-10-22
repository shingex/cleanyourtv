#!/usr/bin/env python3
"""Prepare and add a 1080p60 landscape video to the CleanYourTV wallpaper playlist.

Usage:
    TV_HOST=192.168.1.34 tools/venv/bin/python -I tools/wallpaper_video.py \
      --video /path/to/download.mp4 --title "Mountains at dawn" \
      --location-zh "纪伊山地，日本" --location-en "Kii Mountains, Japan" \
      --credit "Kanenori · Pixabay" \
      --source-url https://pixabay.com/videos/example/ \
      --license-url https://pixabay.com/service/license-summary/

The source page must identify the place and provide at least 1080p video. ffprobe checks
the downloaded file before it is converted. Any source frame rate is accepted; the TV receives
H.264 video normalized to its 1080p60 limit. Each download and its bilingual location record are
added to the wallpaper playlist, while wallpaper.json records the newest source for automation.
"""

import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
from datetime import date, datetime


TOOLS_DIR = Path(__file__).resolve().parent
sys.path.insert(0, str(TOOLS_DIR))
import tv  # noqa: E402


PACKAGE = os.environ.get("TV_PACKAGE", "com.gathin.tvhome")
REMOTE_DIR = f"/sdcard/Android/data/{PACKAGE}/files"
REMOTE_WALLPAPER_DIR = f"{REMOTE_DIR}/wallpapers"
REMOTE_METADATA = f"{REMOTE_DIR}/wallpaper.json"


def probe(path):
    result = subprocess.run(
        [
            "ffprobe", "-v", "error", "-select_streams", "v:0",
            "-show_entries", "stream=codec_name,width,height,avg_frame_rate,r_frame_rate",
            "-show_entries", "format=duration",
            "-of", "json", str(path),
        ],
        check=True,
        capture_output=True,
        text=True,
    )
    data = json.loads(result.stdout)
    if not data.get("streams"):
        raise ValueError("The downloaded file has no video stream")
    stream = data["streams"][0]
    return {
        "codec": stream.get("codec_name", ""),
        "width": int(stream.get("width", 0)),
        "height": int(stream.get("height", 0)),
        "fps": parse_rate(stream.get("avg_frame_rate", "0/1")),
        "duration": float(data.get("format", {}).get("duration", 0)),
    }


def parse_rate(value):
    numerator, denominator = value.split("/", 1)
    denominator = float(denominator)
    return float(numerator) / denominator if denominator else 0.0


def assert_source_quality(info):
    if info["width"] < 1920 or info["height"] < 1080:
        raise ValueError(f"Source is {info['width']}x{info['height']}; at least 1920x1080 is required")
    if info["duration"] < 15:
        raise ValueError(f"Source is {info['duration']:.1f} seconds; at least 15 seconds is required")


def encode(source, destination, max_seconds):
    subprocess.run(
        [
            "ffmpeg", "-hide_banner", "-loglevel", "error", "-y",
            "-i", str(source), "-map", "0:v:0", "-an", "-sn", "-dn",
            "-vf", "scale=1920:1080:force_original_aspect_ratio=increase,crop=1920:1080,fps=60,setsar=1",
            "-t", str(max_seconds), "-c:v", "libx264", "-preset", "medium",
            "-crf", "20", "-maxrate", "12M", "-bufsize", "24M",
            "-profile:v", "high", "-level:v", "4.2", "-pix_fmt", "yuv420p",
            "-movflags", "+faststart", str(destination),
        ],
        check=True,
    )
    encoded = probe(destination)
    if (encoded["codec"], encoded["width"], encoded["height"]) != ("h264", 1920, 1080):
        raise ValueError(f"Unexpected prepared video format: {encoded}")
    if encoded["fps"] < 59.8:
        raise ValueError(f"Prepared video is {encoded['fps']:.3g} fps, not 60 fps")
    return encoded


def check_tv_config(device):
    model = device.shell("getprop ro.product.model").strip()
    if model != "MiTV-ASTR0":
        raise RuntimeError(f"Connected TV is {model or 'unknown'}, expected MiTV-ASTR0")
    package = device.shell(f"pm list packages {PACKAGE}").strip()
    if f"package:{PACKAGE}" not in package.splitlines():
        raise RuntimeError(f"{PACKAGE} is not installed on {model}")
    config_text = device.shell(f"cat {REMOTE_DIR}/config.json 2>/dev/null").strip()
    if config_text:
        try:
            config = json.loads(config_text)
        except json.JSONDecodeError as exc:
            raise RuntimeError("The current TV theme config.json is invalid; leaving it untouched") from exc
        if config.get("wallpaper") is False:
            raise RuntimeError("Wallpaper is disabled in the current TV theme")
    return model


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--video", required=True, type=Path, help="Downloaded landscape video")
    parser.add_argument("--title", required=True, help="Short cover headline from the source description")
    parser.add_argument("--location-zh", required=True, help="Chinese rendering of the source-identified place")
    parser.add_argument("--location-en", required=True, help="Place name in the source's language")
    parser.add_argument("--credit", required=True, help="Creator and source name")
    parser.add_argument("--source-url", required=True, help="Source video page")
    parser.add_argument("--license-url", required=True, help="The license covering this clip")
    parser.add_argument("--max-seconds", type=int, default=30, choices=range(15, 61),
                        metavar="15..60", help="Loop clip length (default: 30 seconds)")
    parser.add_argument("--dry-run", action="store_true", help="Encode and report output without sending it to the TV")
    args = parser.parse_args()

    if not args.location_zh.strip() or not args.location_en.strip():
        parser.error("--location-zh and --location-en must not be empty")

    source = args.video.expanduser().resolve()
    if not source.is_file():
        parser.error(f"video file does not exist: {source}")
    for command in ("ffmpeg", "ffprobe"):
        if shutil.which(command) is None:
            raise RuntimeError(f"{command} is required and must be on PATH")
    if not os.environ.get("TV_HOST") and not args.dry_run:
        raise RuntimeError("Set TV_HOST to the TV's wireless ADB address")

    source_info = probe(source)
    assert_source_quality(source_info)
    with tempfile.TemporaryDirectory(prefix="cleanyourtv-wallpaper-") as temporary:
        folder = Path(temporary)
        prepared = folder / "wallpaper.mp4"
        metadata_file = folder / "wallpaper.json"
        prepared_info = encode(source, prepared, args.max_seconds)
        metadata = {
            "title": args.title.strip(),
            "location": args.location_en.strip(),
            "location_zh": args.location_zh.strip(),
            "location_en": args.location_en.strip(),
            "credit": args.credit.strip(),
            "source_url": args.source_url.strip(),
            "license_url": args.license_url.strip(),
            "published_on": date.today().isoformat(),
            "video": {
                "width": prepared_info["width"],
                "height": prepared_info["height"],
                "fps": 60,
                "codec": "H.264",
            },
        }
        metadata_file.write_text(json.dumps(metadata, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        size_mb = prepared.stat().st_size / (1024 * 1024)
        print(f"Prepared {prepared_info['width']}x{prepared_info['height']} H.264 at 60 fps, {size_mb:.1f} MB")
        if args.dry_run:
            return

        device = tv.connect()
        try:
            model = check_tv_config(device)
            device.shell(f"mkdir -p {REMOTE_WALLPAPER_DIR}")
            device.shell(
                f"if [ -f {REMOTE_DIR}/wallpaper.mp4 ] && [ -f {REMOTE_METADATA} ] "
                f"&& [ ! -f {REMOTE_DIR}/wallpaper.mp4.json ]; then "
                f"cp {REMOTE_METADATA} {REMOTE_DIR}/wallpaper.mp4.json; "
                f"elif [ -f {REMOTE_DIR}/wallpaper.jpg ] && [ -f {REMOTE_METADATA} ] "
                f"&& [ ! -f {REMOTE_DIR}/wallpaper.jpg.json ]; then "
                f"cp {REMOTE_METADATA} {REMOTE_DIR}/wallpaper.jpg.json; fi"
            )
            device.shell(
                f"if [ -z \"$(ls -A {REMOTE_WALLPAPER_DIR} 2>/dev/null)\" ]; then "
                f"if [ -f {REMOTE_DIR}/wallpaper.mp4 ]; then "
                f"cp {REMOTE_DIR}/wallpaper.mp4 {REMOTE_WALLPAPER_DIR}/wallpaper-000-legacy.mp4; "
                f"if [ -f {REMOTE_DIR}/wallpaper.mp4.json ]; then "
                f"cp {REMOTE_DIR}/wallpaper.mp4.json {REMOTE_WALLPAPER_DIR}/wallpaper-000-legacy.mp4.json; "
                f"elif [ -f {REMOTE_METADATA} ]; then "
                f"cp {REMOTE_METADATA} {REMOTE_WALLPAPER_DIR}/wallpaper-000-legacy.mp4.json; fi; fi; "
                f"if [ -f {REMOTE_DIR}/wallpaper.jpg ]; then "
                f"cp {REMOTE_DIR}/wallpaper.jpg {REMOTE_WALLPAPER_DIR}/wallpaper-001-legacy.jpg; "
                f"if [ -f {REMOTE_DIR}/wallpaper.jpg.json ]; then "
                f"cp {REMOTE_DIR}/wallpaper.jpg.json {REMOTE_WALLPAPER_DIR}/wallpaper-001-legacy.jpg.json; "
                f"elif [ -f {REMOTE_METADATA} ]; then "
                f"cp {REMOTE_METADATA} {REMOTE_WALLPAPER_DIR}/wallpaper-001-legacy.jpg.json; fi; fi; fi"
            )
        finally:
            device.close()
        print(f"Publishing to {model}")
        item_name = "wallpaper-" + datetime.now().strftime("%Y%m%d-%H%M%S-%f") + ".mp4"
        remote_video = f"{REMOTE_WALLPAPER_DIR}/{item_name}"
        remote_item_metadata = remote_video + ".json"
        video_stage = remote_video + ".next"
        item_metadata_stage = remote_item_metadata + ".next"
        metadata_stage = REMOTE_METADATA + ".next"
        subprocess.run([sys.executable, "-I", str(TOOLS_DIR / "b64push.py"), str(prepared), video_stage], check=True)
        subprocess.run([sys.executable, "-I", str(TOOLS_DIR / "b64push.py"), str(metadata_file), item_metadata_stage], check=True)
        subprocess.run([sys.executable, "-I", str(TOOLS_DIR / "b64push.py"), str(metadata_file), metadata_stage], check=True)

        restart = (
            f"a=$(settings get secure enabled_accessibility_services); "
            f"am force-stop {PACKAGE} && "
            f"mv {video_stage} {remote_video} && "
            f"mv {item_metadata_stage} {remote_item_metadata} && "
            f"mv {metadata_stage} {REMOTE_METADATA} && "
            f"am start -n {PACKAGE}/com.gathin.tvhome.AppEntryActivity >/dev/null && "
            f"case \"$a\" in *{PACKAGE}*) sleep 1; settings put secure enabled_accessibility_services ''; "
            f"settings put secure enabled_accessibility_services \"$a\"; "
            f"settings put secure accessibility_enabled 1 ;; esac; "
            "echo WALLPAPER_UPDATED"
        )
        result = subprocess.run(
            [sys.executable, "-I", str(TOOLS_DIR / "tv.py"), restart],
            check=True,
            capture_output=True,
            text=True,
            timeout=180,
        )
        if "WALLPAPER_UPDATED" not in result.stdout:
            raise RuntimeError(f"TV did not confirm the wallpaper update: {result.stdout.strip()}")
        print(f"Added TV wallpaper {item_name}: {args.location_zh.strip()} / {args.location_en.strip()}")


if __name__ == "__main__":
    try:
        main()
    except (OSError, RuntimeError, ValueError, subprocess.CalledProcessError, subprocess.TimeoutExpired) as exc:
        sys.exit(str(exc))
