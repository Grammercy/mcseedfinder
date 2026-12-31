#!/usr/bin/env bash
# Encode the checked, north-up map walls. Optional source video adds a thin outline.
set -euo pipefail
if (( $# < 2 || $# > 3 )); then
  printf '%s\n' 'Usage: verify/film-video.sh TIMELINE_DIR OUTPUT.mp4 [OUTLINE_SOURCE]' >&2
  exit 2
fi
dir=$(realpath -- "$1")
output=$(realpath -m -- "$2")
fps=$(jq -er '.fps | select(. >= 1 and . <= 60)' "$dir/timeline.json")
count=$(jq -er '.frames | length | select(. > 0)' "$dir/timeline.json")
source_args=()
if (( $# == 3 )); then
  source_args=(-threads 2 -i "$(realpath -- "$3")")
  filter="[1:v]setpts=PTS-STARTPTS,fps=$fps,scale=512:384:flags=area,format=gray,lut=y='if(gte(val,128),255,0)',split[a][b];"
  filter+="[a]erosion[lo];[b]dilation[hi];[lo][hi]blend=all_mode=difference,format=gray[edge];"
  filter+="[0:v]format=gbrp[wall];color=c=0xffc675:s=512x384:r=$fps,format=gbrp[gold];"
  filter+="[wall][gold][edge]maskedmerge[frame];[frame]"
else
  filter="[0:v]"
fi
filter+="scale=1024:768:flags=neighbor,setsar=1,ass=labels.ass,format=yuv420p[video]"
"${EARTHFINDER:-build/earthfinder}" film-play "$dir" | (
  cd "$dir"
  ffmpeg -hide_banner -nostdin -v error -n -f rawvideo -pix_fmt rgb24 -video_size 512x384 \
    -framerate "$fps" -i pipe:0 "${source_args[@]}" -filter_complex_threads 1 \
    -filter_complex "$filter" -map '[video]' -frames:v "$count" -an -map_metadata -1 -threads:v 2 -g "$((fps * 2))" \
    -c:v libx264 -crf 15 -preset veryfast -movflags +faststart "$output"
)
frames=$(ffprobe -v error -select_streams v:0 -show_entries stream=nb_frames -of csv=p=0 "$output")
if [[ $frames != "$count" ]]; then
  echo "Expected $count frames, encoded $frames. Check the length of the outline source." >&2
  exit 1
fi
printf '%s frames at %s fps  %s\n' "$frames" "$fps" "$output"
