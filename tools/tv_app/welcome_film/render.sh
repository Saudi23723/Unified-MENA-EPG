# render.sh <folder with texts.txt and masks> <crf> <out.mp4> [extra x264 options]: the film with its sound
d=$1; q=$2; o=$3; shift 3
cd /tmp/film/$d && cp ../film . && ./film 2>/dev/null | ffmpeg -y -loglevel error -f rawvideo -pix_fmt rgb24 -s 1920x1080 -r 30 -i - -c:v libx264 -pix_fmt yuv420p -crf $q -preset medium -tune film -profile:v high -level 4.1 -g 60 "$@" v_tmp.mp4 && mv v_tmp.mp4 v.mp4 && ffmpeg -y -loglevel error -i v.mp4 -i ../sound.wav -map 0:v -map 1:a -c:v copy -c:a aac -b:a 160k -ar 48000 -movflags +faststart -shortest "$o" && echo "$o $(stat -c %s "$o")"
