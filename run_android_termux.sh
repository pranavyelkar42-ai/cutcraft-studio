#!/data/data/com.termux/files/usr/bin/bash
set -e

echo "=== CutCraft Studio — Android Termux Setup ($0) ==="
pkg update -y
pkg install -y python ffmpeg libjpeg-turbo libpng clang make git

pip install --upgrade pip
pip install flask flask-cors edge-tts requests pillow

echo ""
echo "Starting CutCraft Studio..."
echo "Open Chrome on your phone and go to:  http://127.0.0.1:5055"
echo ""
python3 server.py
