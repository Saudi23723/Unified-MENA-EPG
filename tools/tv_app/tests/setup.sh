#!/bin/bash
# the test bench as it was on 28 December 2026: /tmp/msx, with the repository at /tmp/m2
set -e; H=$(cd "$(dirname "$0")" && pwd); M=/tmp/msx; mkdir -p $M/shots $M/t $M/img /tmp/s7/lp/dream4k/vod /tmp/s7/lp/dream4k/series
[ -e /tmp/m2 ] || ln -s "$(cd "$H/../../.." && pwd)" /tmp/m2
cp "$H"/*.py "$H"/*.js "$H"/*.json "$H"/push.sh $M/; cd $M
npm i --silent acorn hls.js; [ -d emo/package/dist/svg ] || { mkdir -p emo && (cd emo && npm pack --silent @discordapp/twemoji@17.0.3 >/dev/null && tar xzf *.tgz && rm -f *.tgz); }
[ -s t/film.mp4 ] || ffmpeg -v error -y -f lavfi -i testsrc2=size=1280x720:rate=25 -f lavfi -i sine=frequency=440 -t 400 -c:v libx264 -preset veryfast -pix_fmt yuv420p -c:a aac -movflags +faststart t/film.mp4
[ -s t/live.m3u8 ] || ffmpeg -v error -y -i t/film.mp4 -t 60 -c copy -f hls -hls_time 4 -hls_list_size 0 -hls_segment_filename t/live%d.ts t/live.m3u8
[ -s img/base.png ] || ffmpeg -v error -y -ss 7 -i /tmp/m2/ios/welcome2.mp4 -frames:v 1 img/base.png
for z in 600x900:w600_and_h900_bestv2 220x330:w220_and_h330_face 154x231:w154 185x278:w185 1280x720:w1280 3840x2160:original 500x281:w500; do w=${z%%x*}; r=${z#*x}; h=${r%%:*}; n=${z#*:}; [ -s img/$n.jpg ] || ffmpeg -v error -y -i img/base.png -vf "scale=$w:$h:force_original_aspect_ratio=increase,crop=$w:$h,noise=alls=6:allf=t" -q:v 6 img/$n.jpg; done
[ -s img/k.pem ] || openssl req -x509 -newkey rsa:2048 -nodes -keyout img/k.pem -out img/c.pem -days 365 -subj "/CN=image.tmdb.org" 2>/dev/null
U=https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/live-patch/dream4k; L=/tmp/s7/lp/dream4k
for k in vod series; do curl -s "$U/${k}_categories.json" -o $L/${k}_categories.json; for c in $(python3 -c "import json;print(' '.join(str(x['category_id']) for x in json.load(open('$L/${k}_categories.json'))))"); do [ -s $L/$k/$c.json ] || curl -s --compressed "$U/$k/$c.json" -o $L/$k/$c.json; done; done
for s in server prov tmdb; do pkill -f "node $s.js" || true; nohup node $s.js > $s.log 2>&1 & done; sleep 1; echo "ready: cd $M && python3 player.py"
