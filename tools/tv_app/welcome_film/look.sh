# look.sh <list of seconds>: one sheet of frames
i=0; rm -f fr_*.jpg; for s in "$@"; do f=$(python3 -c "print(int(round($s*30)))"); ./film $f $((f+1)) 2>/dev/null | ffmpeg -y -loglevel error -f rawvideo -pix_fmt rgb24 -s 1920x1080 -i - -frames:v 1 -q:v 2 fr_$(printf %02d $i).jpg; i=$((i+1)); done
