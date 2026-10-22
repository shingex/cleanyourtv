#!/usr/bin/env python3
"""Reuse Stretchly's local Unsplash key without embedding it in source or the APK."""
import argparse
import json
import os
from pathlib import Path
import subprocess


def load_key():
    config = Path.home() / 'Library/Application Support/Stretchly/config.json'
    settings = json.loads(config.read_text()) if config.is_file() else {}
    key = (settings.get('wallpaperUnsplashAccessKey')
           or os.environ.get('STRETCHLY_UNSPLASH_ACCESS_KEY')
           or os.environ.get('UNSPLASH_ACCESS_KEY') or '').strip()
    if not key:
        raise SystemExit('No Unsplash access key configured in Stretchly or the environment.')
    return key


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    target = parser.add_mutually_exclusive_group(required=True)
    target.add_argument('--serial', help='Verified TV ADB serial (adb devices -l)')
    target.add_argument('--output', type=Path, help='Save a private local key file for later deployment')
    args = parser.parse_args()
    key = load_key()
    if args.output:
        # Create with owner-only permissions before writing any secret.
        descriptor = os.open(args.output, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        os.fchmod(descriptor, 0o600)
        with os.fdopen(descriptor, 'w') as stream:
            stream.write(key + '\n')
        print('Saved local Unsplash key; contents are hidden.')
        return
    adb = ['adb', '-s', args.serial]
    package_name = os.environ.get('TV_PACKAGE', 'com.gathin.tvhome')
    package = subprocess.run(adb + ['shell', 'pm', 'path', package_name], check=True, capture_output=True, text=True)
    if not package.stdout.startswith('package:'):
        raise SystemExit('Install and launch CleanYourTV on this device first.')
    destination = f'/sdcard/Android/data/{package_name}/files'
    subprocess.run(adb + ['shell', 'mkdir', '-p', destination], check=True)
    # MIUI's emulated storage rejects adb push's ownership update. Stream the
    # bytes through shell instead; the key never appears in command arguments.
    subprocess.run(adb + ['shell', 'cat > ' + destination + '/unsplash.key'],
                   input=(key + '\n').encode(), check=True, capture_output=True)
    print('Configured Unsplash. Choose Unsplash landscapes in launcher settings.')


if __name__ == '__main__':
    main()
