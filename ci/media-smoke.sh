#!/usr/bin/env bash
set -euo pipefail

# Host-side codec/FFmpeg smoke checks. These validate filter syntax and compatible
# output with runner FFmpeg, NOT the Android-bundled FFmpegKit build or CapCut.
command -v ffmpeg >/dev/null
command -v ffprobe >/dev/null
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
ffmpeg -hide_banner -loglevel error -y \
  -f lavfi -i 'testsrc2=size=320x240:rate=24:duration=2' \
  -f lavfi -i 'sine=frequency=440:sample_rate=48000:duration=2' \
  -shortest -c:v libx264 -preset ultrafast -pix_fmt yuv420p \
  -c:a aac "$tmp/input.mp4"
printf 'StreamNest test text, 2026\n' > "$tmp/title.txt"
ffmpeg -hide_banner -loglevel error -y -i "$tmp/input.mp4" \
  -vf "deshake=rx=16:ry=16:edge=mirror,minterpolate=fps=60:mi_mode=mci,delogo=x=10:y=10:w=32:h=32,drawtext=textfile='$tmp/title.txt':expansion=none:fontcolor=white:fontsize=20:x=10:y=h-text_h-10,fade=t=in:st=0:d=0.2,format=yuv420p" \
  -c:v libx264 -preset ultrafast -c:a aac \
  -movflags +faststart "$tmp/output.mp4"
video_codec="$(ffprobe -v error -select_streams v:0 -show_entries stream=codec_name -of csv=p=0 "$tmp/output.mp4")"
audio_codec="$(ffprobe -v error -select_streams a:0 -show_entries stream=codec_name -of csv=p=0 "$tmp/output.mp4")"
fps="$(ffprobe -v error -select_streams v:0 -show_entries stream=r_frame_rate -of csv=p=0 "$tmp/output.mp4")"
test "$video_codec" = "h264"
test "$audio_codec" = "aac"
test "$fps" = "60/1"
ffmpeg -hide_banner -loglevel error -i "$tmp/output.mp4" -f null -
ffmpeg -hide_banner -loglevel error -y -i "$tmp/output.mp4" -vn -c:a libmp3lame "$tmp/audio.mp3"
ffmpeg -hide_banner -loglevel error -y -i "$tmp/output.mp4" -vn -c:a pcm_s16le "$tmp/audio.wav"
test -s "$tmp/audio.mp3"
test -s "$tmp/audio.wav"
echo "PASS: FFmpeg filter chain, H.264 + AAC output, 60 FPS and MP3/WAV extraction"

# Verify the same two-point brightness expression used by the Android editor.
ffmpeg -hide_banner -loglevel error -y -i "$tmp/input.mp4" \
  -vf "eq=brightness='0.0+0.15*min(t\\,2.000000)/2.000000':contrast=1:saturation=1:eval=frame,format=yuv420p" \
  -c:v libx264 -preset ultrafast -c:a aac -movflags +faststart "$tmp/keyframed.mp4"
test -s "$tmp/keyframed.mp4"
ffmpeg -hide_banner -loglevel error -i "$tmp/keyframed.mp4" -f null -
video_codec="$(ffprobe -v error -select_streams v:0 -show_entries stream=codec_name -of csv=p=0 "$tmp/keyframed.mp4")"
test "$video_codec" = "h264"

# Speed and trim smoke check: 1 second of original content at 2x speed.
ffmpeg -hide_banner -loglevel error -y -i "$tmp/input.mp4" -t 1 \
  -vf "setpts=PTS/2,format=yuv420p" -af "atempo=2.0" \
  -c:v libx264 -preset ultrafast -c:a aac -movflags +faststart "$tmp/speed.mp4"
test -s "$tmp/speed.mp4"
ffmpeg -hide_banner -loglevel error -i "$tmp/speed.mp4" -f null -
echo "PASS: brightness keyframe filter and speed-adjusted MP4 decode"
