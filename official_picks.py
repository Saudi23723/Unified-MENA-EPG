#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""The official logo of every channel of Dream4K and Family4K (owner, 27 Dec 2026: "check all the channels' logos,
put the official and correct ones").

What was wrong there, read off the two lists: the provider's own pictures are shared out carelessly (one picture for
BBC Four, BBC Alba and BBC News; one for Sky Nature, Sky Documentaries and Sky Witness; one placeholder for 91 local
stations), every OSN channel without a logo of its own wore the logo of the channel "OSN one", and a brand's mark on
several of its channels was taken by the apps for a stand-in and replaced by a name tile (Roya, NBC, OSN).

So, for these playlists, after channel_logos.py has done its work:
  1. a rule below, for the names that need a hand (typing mistakes, local stations, families of channels)
  2. the tv-logos collection when it has this very channel, same country first
  3. what was found before
  4. a mark after "#" on every picture several channels rightly share, so the apps keep it: the channel's name, or
     "#brand" when it is on dozens of channels (NBC's stations): the TV then loads that picture once, not 250 times
Nothing is downloaded here, and a channel the owner chose a logo for (channel_logos.FIRST) is never touched.
"""
from __future__ import annotations

import collections
import html
import re

import channel_logos as L

PLAYLISTS = {"dream4k", "family4k"}
_SC = str.maketrans("ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡʏᴢѕ", "ABCDEFGHIJKLMNOPQRSTUVWYZS")
BRAND, MANY = "#brand", 45
STAND_IN = re.compile(r"/logos/gen/|/logos/(shoofmax|quran|azkar|sunnah|aflam|maraya|solo_sports)\.png")
LOOPS = re.compile(r"SHOOF|NOOR\s*PLAY|SOLO\s*SPORT|ON\s*DEMAND|MOZAIK")
# the provider's pictures that stand for nothing: one placeholder on 90 stations of every network, and pictures handed
# to channels that have nothing to do with each other
NOT_A_LOGO = re.compile(r"photo-tmdb\.com/\S*/(14619\.PNG|13790\.png|14442\.png|13797\.png|3134\.jpg|4003\.jpg|13022\.jpg|13966\.png)", re.I)

# files of the encyclopaedia that were put on another channel (the rest are the channel's own newest mark and stay)
WRONG_WIKI = re.compile(r"5Action|PBS_logo|ABC_Entertains|S_Sport_logo|ABC_News_Live.*#|TCM_2021")

# (region or None, group or None, name, picture). A picture is a file of the collection by its name, "repo:<file>" of
# this repository's logos/, or a link. The first rule that fits wins; "" = no picture (the apps draw the name).
RULES = [(r, g and re.compile(g), re.compile(n), p) for r, g, n, p in [
    # ---- OSN: the channels it carries under their own marks
    (None, None, r"ORBIT\s*FAN|OSN.*ALFA\s*(AL\s*)?FAN", "alfa-fann-ae"),
    (None, None, r"OSN\s*(ALFA\s*)?(AL\s*)?Y(OU|AW)M", "alfa-al-yawm-ae"),
    (None, None, r"OSN\s*ALFA\s*CINEMA\s*1", "alfa-cinema-1-ae"), (None, None, r"OSN\s*ALFA\s*CINEMA\s*2", "alfa-cinema-2-ae"),
    (None, None, r"OSN\s*ALFA\s*MUSALSALAT\s*\+?\s*2", "alfa-series-channel-2-ae"), (None, None, r"OSN\s*ALFA\s*MUSALSALAT", "alfa-series-channel-ae"),
    (None, None, r"OSN\s*AL\s*SAFWA", "alfa-safwa-ae"), (None, None, r"OSN\s*MUSIC\s*NOW", "alfa-music-now-ae"),
    (None, None, r"OSN\s*NAT\s*GEO", "repo:uae/natgeo_ad.png"), (None, None, r"OSN\s*(MOONBUG|MUNNBEBG)", "moonbug-ae"),
    (None, None, r"OSN\s*NICKELODEON", "nickelodeon-us"), (None, None, r"OSN\s*NICK\s*TOONS", "nick-toons-us"),
    (None, None, r"OSN\s*BOOMERANG", "boomerang-us"), (None, None, r"OSN\s*CARTOON\s*NETWORK", "cartoon-network-int"),
    (None, None, r"OSN\s*CRIME\s*(&|AND)?\s*INVESTIGATION", "crime-and-investigation-uk"),
    (None, None, r"OSN\s*(H\s*2|HISTORY\s*2)\b", "history-channel-2-ca"), (None, None, r"OSN\s*HISTORY", "history-channel-us"),
    (None, None, r"OSN\s*DOCU\s*BOX", "docubox-int"), (None, None, r"OSN\s*FIGHT\s*BOX", "fightbox-int"),
    (None, None, r"OSN\s*GAME\s*TOON", "game-toon-int"), (None, None, r"OSN\s*MOTOR\s*VISION", "motorvision-tv-fr"),
    (None, None, r"OSN\s*MCM\s*TOP", "mcm-top-fr"), (None, None, r"OSN\s*RFM", "rfm-tv-fr"), (None, None, r"OSN\s*KIDS?\s*ZONE", "osn-tv-kid-zone-ae"),
    (None, None, r"OSN\s*NAHAR\s*DRAMA", "https://i.imgur.com/ieckdoE.png"),
    # ---- beIN, STC, Shahid, tabii, MBC, Rotana
    (None, None, r"BEIN\s*FATAFEAT", "repo:fatafeat_v5.png"), (None, None, r"BEIN\s*TRAVEL", "travel-channel-int"),
    (None, None, r"BEIN.*CONNECT", "repo:bein_brand.png"), ("TR", None, r"BE[IL]N\s*SPORTS?\s*HABER", "repo:bein_haber.png"),
    ("TR", None, r"BE[IL]N\s*SPORTS?\s*MAX\s*([12])\b", "repo:bein_trmax%s.png"), ("TR", None, r"BE[IL]N\s*SPORTS?\s*([1-5])\b", "repo:bein_tr%s.png"),
    ("FR", None, r"BE[IL]N\s*SPORTS?\s*([1-9])\b", "repo:bein_%s.png"), ("AU", None, r"BEIN\s*SPORTS?\s*([1-9])\b", "repo:bein_%s.png"),
    ("CA", None, r"BEIN\s*SPORTS?\s*([1-9])\b", "repo:bein_%s.png"),
    (None, None, r"\bSTC\b", "repo:stc_tv.png"), (None, None, r"\bSHA(H|I|HE)+D\b", "repo:shahid.png"),
    (None, None, r"TABII\s*SPORT?S?\s*(10|[1-9])\b", "repo:tabii%s.png"),
    (None, None, r"MBC\s*\+?\s*PERSIAN?", "mbc-persia-ae"), (None, None, r"MBC\s*\+?\s*(E\s*&|ELIFE)", "repo:arabic/mbc_plus_elife.png"),
    (None, None, r"MBC\s*\+?\s*POWER", "mbc-plus-power-ae"), (None, None, r"MBC\s*T(OW|WO)\b", "repo:mbc2_v2.png"), (None, None, r"MBC\s*ONE\b", "repo:mbc1_v2.png"),
    (None, None, r"PANORAMA\s*FM|MBC\s*PANORAMA", "https://i.imgur.com/JkDD3bK.png"),
    (None, r"MBC", r"^MBC\s*(ANIME|EIGHT|SEVEN|NINE|TEN|GEO|MARIC|MOVIES|PLUS\s*(4K|Q?HD|UHD)?$|PREMIUM|TOONS|ZOOM)", "repo:mbc1_v2.png"),
    (None, None, r"ROTANA\s*KHAL", "repo:arabic/rotana_khaleejiah.png"), (None, None, r"ROTANA\s*CINEMA\s*EG", "repo:arabic/rotana_cinema_egypt.png"),
    (None, None, r"ROTANA\s*LBC", "repo:arabic/lbc_sat.png"), (None, None, r"ROTANA\s*M\b", ""),
    # ---- Arabic news and the Arab countries
    (None, None, r"ARABIYA\s*(AL\s*)?HADATH", "repo:arabic/al_hadath.png"), (None, None, r"^AL\s*ARABIA\b", "al-arabiya-ae"),
    (None, None, r"^AL\s*ARAB(Y|IYA)\s*BUSINESS", "repo:arabic/al_arabiya_business.png"),
    (None, None, r"^DW\b.*ARAB|^AR-DOC\s*DW", "dw-int"), (None, None, r"FRANCE\s*24.*\bAR(ABIC)?\b", "france-24-int"),
    (None, None, r"^BBC.*\bARABIC", "bbc-news-arabic-int"), (None, None, r"^SKY\s*(NEWS\s*)?ARAB", "sky-news-arabia-mea"),
    (None, None, r"^TRT\s*(NEWS\s*)?ARAB", "trt-arabi-tr"), (None, None, r"^RT\s*ARAB|RUSSIA\s*TODAY\s*ARAB", "https://i.imgur.com/G8vGrn1.png"),
    (None, None, r"^(?!.*(SYRIA|MAJD)).*\bAL\s*EKHBARI", "https://i.imgur.com/WcRlHQm.png"), (None, None, r"\bMEHW[AE]R\b", "https://i.imgur.com/dCAHZfG.png"),
    (None, None, r"JAZEERA\s*MUBASH[EI]R", "https://i.imgur.com/DfJI4t5.png"), (None, None, r"JAZEERA\s*ENGLISH", "aljazeera-uk"),
    (None, None, r"ALJAZEERA\s*AMR?E?RICA|AL\s*JAZEERA\s*HD\+", "repo:aljazeera_round_v2.png"),
    (None, r"LEBANON|لبنان", r"^LB\s*2\b", "lb2-international-lb"), (None, None, r"TELE\s*(LEBANON|LIBAN)|LEBANON\s*TV", "tele-liban-lb"),
    (None, None, r"MTV\s*LEBANON", "mtv-lebanon-lb"), (None, None, r"^NBN\b", "nbn-lb"), (None, None, r"^OTV\b", "otv-lb"),
    (None, None, r"^COMEDY\s*TV\s*LOL", ""), (None, None, r"JORDEN\s*FA\b", "repo:jordan_sport.png"), (None, None, r"KARAMEE?SH", "https://i.imgur.com/Pld33CZ.png"),
    (None, None, r"AL\s*DH?AFRA", "al-dafrah-tv-ae"), (None, None, r"\bAD\s*(SPORTS?|PREMIER)\b", "abu-dhabi-sports-tv-ae"),
    (None, None, r"DUBAI\s*RACIN", "dubai-racing-tv-ae"), (None, None, r"^SUHAIL", ""), (None, r"EGYPT|مصر", r"^ON\s*E\b", ""),
    (None, None, r"SADA\s*EL\s*BALAD\s*\+?\s*2", "https://i.imgur.com/vOKvPeK.png"), (None, None, r"AL\s*H+AYAT\b(?!.*(CINEMA|SERIES))", "https://i.imgur.com/JugiLHM.png"),
    # ---- the documentary group
    (None, None, r"AR-DOC\s*CRIME", "crime-and-investigation-uk"), (None, None, r"AR-DOC\s*DISCOVERY\s*SCIENCE", "discovery-science-uk"), (None, None, r"AR-DOC\s*DMAX", "dmax-uk"),
    (None, None, r"AR-DOC\s*H\s*2", "history-channel-2-ca"), (None, None, r"AR-DOC\s*NAT\s*GEO\s*WILD", "national-geographic-wild-uk"), (None, None, r"AR-DOC\s*NAT\s*GEO\s*ABU", "repo:uae/natgeo_ad.png"), (None, None, r"AR-DOC\s*NAT\s*GEO", "national-geographic-uk"), (None, None, r"AR-DOC\s*NHK", "nhk-world-hd-int"),
    (None, None, r"AR-DOC\s*TRAVEL", "travel-channel-int"), (None, None, r"AR-DOC\s*ASHARQ", "https://i.imgur.com/v6VsFEt.png"),
    # ---- United States: a local station carries its network's mark
    ("US", None, r"SPECTRUM\s*(BAY|NEWS\s*BAY)", "spectrum-bay-news-9-us"), ("US", None, r"SPECTRUM\s*NEWS\s*13", "spectrum-news-13-us"), ("US", None, r"SPECTRUM\s*NEWS\s*NY\s*1", "spectrum-news-ny1-us"),
    ("US", None, r"SPECTRUM\s*NEWS", "spectrum-news-1-us"), ("US", None, r"BLOO[MB]+ERG", "bloomberg-television-us"), ("US", None, r"FREE\s*(ROM|FORM)", "freeform-us"),
    ("US", None, r"NEWS\s*NATION", "news-nation-us"), ("US", None, r"\bWGN\b", "wgn-9-chicago-us"), ("US", None, r"^MY\s*\d+\b|MY\s*NETWORK", "my-network-tv-us"),
    ("US", None, r"^FS\s*1\b", "fox-sports-1-us"), ("US", None, r"^FS\s*2\b", "fox-sports-2-us"), ("US", None, r"FOX\s*DEPORTES", "fox-sports-deportes-us"), ("US", None, r"^FOX\s*NEWS", "fox-news-us"),
    ("US", None, r"ONE\s*AMERICA\s*NEWS", "one-america-news-network-us"), ("US", None, r"^CNBC\s*TV\s*18|^NEWS\s*18", ""), ("US", None, r"^CNBC\b(?!.*WORLD)", "cnbc-us"),
    ("US", None, r"AL\s*JAZEERA", "aljazeera-uk"), ("US", None, r"SKY\s*NEWS", "sky-news-uk"), ("US", None, r"^RT\b", "russia-today-int"), ("US", None, r"PBS\s*AMERICA", "pbs-america-uk"),
    ("US", None, r"^SPIKE\b", "paramount-network-us"), ("US", None, r"^GSN\b|GAME\s*SHOW\s*NET", "game-show-network-us"), ("US", None, r"^LMN\b", "lifetime-movies-us"), ("US", None, r"^WEATHER\s*NATION", "weathernation-us"),
    ("US", None, r"HBO\s*(2\s*)?COMEDY", "hbo-comedy-us"), ("US", None, r"HBO\s*2\b", "hbo-2-hd-us"), ("US", None, r"^HBO\s*(EAST|WEST|PACIFIC|HD|$)", "hbo-us"), ("US", None, r"CINEMAX\s*ACTION\s*2|CINEMAX\s*ACTION\s*MAX", "cinemax-action-us"),
    ("US", None, r"^CINEMAX\b(?!.*(ACTION|CLASSIC|HITS|THRILLER|MOVIE\s*MAX|OUTER))", "cinemax-us"), ("US", None, r"PARAMOUNT\s*\+?\s*WITH\s*SHOWTIME", "paramount-plus-with-showtime-us"), ("US", None, r"^SHOWTIME\s*(EAST|WEST|PACIFIC)", "showtime-us"), ("US", None, r"^STARZ\s*(EAST|WEST)", "starz-us"),
    ("US", None, r"STARZ\s*CINEMA\s*EAST", "starz-cinema-us"), ("US", None, r"^H\s*2\b", "history-channel-2-ca"), ("US", None, r"MAV\s*TV", "mav-tv-ca"), ("US", None, r"^BTN\b", "btn-us"),
    ("US", None, r"\bTELEMUNDO\b(?!.*DEPORTES)", "telemundo-us"), ("US", None, r"\bUNIVISION\b", "univision-us"), ("US", None, r"\bUNIMAS\b", "unimas-us"),
    ("US", None, r"\bNBC\b(?!\s*(NEWS|SPORTS|UNIVERSO|GOLD))", "nbc-us"), ("US", None, r"\bCBSN\b|\bCBS\s*NEWS\b(?!\s*BOSTON)", "cbs-news-us"), ("US", None, r"\bCBS\b(?!\s*(NEWS|SPORTS|ACTION|REALITY|DRAMA|JUSTICE))", "cbs-logo-white-us"),
    ("US", None, r"\bABC\s*NEWS\b", "abc-news-us"), ("US", None, r"\bABC\b", "abc-us"), ("US", None, r"^FOX\b(?!.*\b(NEWS|SPORTS?|BUSINESS|SOCCER|WEATHER|DEPORTES|LIFE|CRIME|MOVIES|COMEDY|ONE|TRAVEL|NATION|SOUL|REALITY|RACING)\b)", "fox-us"),
    ("US", None, r"\bCW\b", "cw-us"), ("US", None, r"^PBS\b(?!\s*KIDS)", "pbs-us"),
    # ---- United Kingdom and Ireland
    ("UK", None, r"BBC\s*(ONE|1)\b.*SCOT", "bbc-one-scotland-uk"), ("UK", None, r"BBC\s*(ONE|1)\b.*\bWAL", "bbc-one-wales-uk"), ("UK", None, r"BBC\s*(ONE|1)\b.*NORTHE", "bbc-one-northern-ireland-uk"), ("UK", None, r"BBC\s*(ONE|1)\b", "bbc-one-uk"),
    ("UK", None, r"BBC\s*(TWO|2)\b.*NORTHE", "bbc-two-northern-ireland-uk"), ("UK", None, r"BBC\s*(TWO|2)\b.*\bWAL", "bbc-two-wales-uk"), ("UK", None, r"BBC\s*(TWO|2)\b", "bbc-two-uk"), ("UK", None, r"BBC\s*(THREE|3)\b", "bbc-three-uk"),
    ("UK", None, r"BBC\s*(FOUR|4)\b", "bbc-four-uk"), ("UK", None, r"CBBC", "bbc-cbbc-uk"), ("UK", None, r"CBEEBIES", "bbc-cbeebies-uk"),
    ("UK", None, r"CHANNEL\s*4\b", "all-4-uk"), ("UK", None, r"^E\s*4\b(?!\s*EXTRA)", "e-4-uk"), ("UK", None, r"^EDEN\b", "eden-uk"), ("UK", None, r"^ITV\s*([234])\b", "itv-%s-uk"), ("UK", None, r"^ITV\s*\+", "itv-uk"),
    ("UK", None, r"VIRGIN\s*(MEDIA\s*)?1\b", "virgin-media-one-ie"), ("UK", None, r"VIRGIN\s*(MEDIA\s*)?2\b", "virgin-media-two-ie"), ("UK", None, r"VIRGIN\s*(MEDIA\s*)?3\b", "virgin-media-three-ie"),
    ("UK", None, r"RTE\s*(TWO|2)\b", "rte-2-ie"), ("UK", None, r"5\s*ACTION", "5-action-uk"), ("UK", None, r"^SKY\s*1\b", "sky-one-uk"), ("UK", None, r"^SKY\s*SYFY", "syfy-uk"), ("UK", None, r"^TCM\b", "tcm-movies-uk"),
    ("UK", None, r"^CNN\b", "cnn-international-int"), ("UK", None, r"^CNBC\b", "cnbc-us"), ("UK", None, r"BLOOMBERG", "bloomberg-television-us"), ("UK", None, r"^FOX\s*NEWS", "fox-news-us"), ("UK", None, r"^TRT\s*WORLD", "trt-world-tr"),
    ("UK", None, r"SKY\s*SPORTS?\s*(MAIN\s*EVENT|TENNIS|GOLF|CRICKET|FOOTBALL|ARENA|ACTION|RACING|NEWS|DARTS|MIX|F1|NFL)\b", "sky-sports-%s-uk"), ("UK", None, r"SKY\s*SPORTS?\s*PREMIER\s*L", "sky-sports-premier-league-uk"),
    ("UK", None, r"SKY\s*SPORTS?\s*(\+|PLUS)", "sky-sports-plus-icon-uk"), ("UK", None, r"SKY\s*SPORTS?\s*BOX\s*OFFICE", "sky-sports-box-office-uk"),
    ("UK", None, r"TNT\s*SPORTS?\s*BOX\s*OFFICE\s*2", "tnt-sports-box-office-2-uk"), ("UK", None, r"TNT\s*SPORTS?\s*BOX\s*OFFICE", "tnt-sports-box-office-uk"), ("UK", None, r"TNT\s*SPORTS?\s*ULTIMATE", "tnt-sports-ultimate-uk"),
    ("UK", None, r"TNT\s*SPORTS?\s*(EXTRA\s*)?(10|[1-9])\b", "tnt-sports-%s-uk"), ("UK", None, r"TNT\s*SPORTS?\b", "tnt-sports-ultimate-uk"),
    ("UK", None, r"LA\s*LIGA\s*TV", "laliga-tv-uk"), ("UK", None, r"^LIVERPOOL\s*(FC\s*)?TV|^LFC\s*TV", "lfctv-uk"), (None, None, r"^PREMIER\s*SPORTS?\s*([12])\b", "premier-sports-%s-uk"), (None, None, r"^PREMIER\s*SPORTS?\b", "premier-sports-uk"),
    ("UK", None, r"SKY\s*DISNEY|SKY\s*CINEMA\s*DISNEY", "sky-cinema-disney-uk"), ("UK", None, r"SKY\s*(CINEMA|MOVIES)\s*PREMIERE", "sky-cinema-premiere-uk"),
    ("UK", None, r"SKY\s*(?:CINEMA|MOVIES)\s*(ACTION|ANIMATION|COMEDY|DRAMA|FAMILY|GREATS|HITS|SELECT|THRILLER|MUSICALS|ADVENTURE|CHRISTMAS)\b", "sky-cinema-%s-uk"), ("UK", None, r"SKY\s*(CINEMA|MOVIES)\s*SCI", "sky-cinema-sci-fi-and-horror-uk"),
    ("UK", None, r"ANIMAL\s*PLANT", "animal-planet-uk"), ("UK", None, r"^H\s*&\s*C\b", "horse-and-country-uk"), ("UK", None, r"^ID\b", "investigation-discovery-uk"), ("UK", None, r"^DISCO?VER?Y\s*(HD|UHD|FHD|SD)?$", "discovery-channel-uk"),
    (None, r"HUB\s*SPORTS|OPTUS|AUSTRALIA", r"OPTUS\s*(SPORT\s*)?([1-7])\b", "optus-sport-%s-au"), (None, None, r"\bOPTUS\b", "optus-sport-au"),
    # ---- Canada and Australia
    ("CA", None, r"SPORTSNET\s*ONE", "sportsnet-one-ca"), ("CA", None, r"SPORTSNET\s*WORLD", "sportsnet-world-ca"), ("CA", None, r"ONE\s*SOCCER", "one-soccer-ca"),
    ("AU", None, r"CHANNEL\s*9|^NINE\b", "nine-au"), ("AU", None, r"SBS\s*FOOD", "sbs-food-au"),
    # ---- Turkey
    ("TR", None, r"^S[\s-]*SPORTS?\s*(PLUS|\+)", "s-sport-plus-tr"), ("TR", None, r"^S[\s-]*SPORTS?\s*[12]?\s*(HD|FHD|UHD|4K|SD|HEVC|RAW)?$", "https://i.imgur.com/2jIItAy.png"),
    ("TR", None, r"^TRT\s*SPORT?\s*2\b", "trt-spor-2-tr"), ("TR", None, r"^TRT\s*SPORT?\b(?!.*YILDIZ)", "trt-spor-tr"), ("TR", None, r"^SPORT?\s*SMART", "spor-smart-hd-tr"), ("TR", None, r"^S\s*PLUS\s*\+?\s*LIVE", "s-sport-plus-tr"),
    ("TR", None, r"^A\s*SPOR\b", "a-spor-tr"), ("TR", None, r"^TV\s*8[.,]\s*5|^TV\s*8\s*BU", "tv85-tr"), ("TR", None, r"^TV\s*8\b(?!.*INT)", "tv8-tr"), ("TR", None, r"^24\s*(HABER|TV)", "24-tr"), ("TR", None, r"^TV\s*NET", "tvnet-tr"),
    ("TR", None, r"BEIN\s*MOVIES\s*ACTION\s*1", "bein-movies-action-hd-tr"), ("TR", None, r"BEIN\s*MOVIES\s*PREMIERE\s*1", "bein-movies-premiere-hd-tr"),
    ("TR", None, r"SINEMA\s*TV\s*A[İI]LE\s*2", "sinema-aile2-tr"), ("TR", None, r"SINEMA\s*TV\s*A[İI]LE", "sinema-aile-tr"), ("TR", None, r"SINEMA\s*TV\s*KOMED[İI]\s*2", "sinema-komedi2-tr"), ("TR", None, r"SINEMA\s*TV\s*KOMED", "sinema-komedi-tr"),
    ("TR", None, r"SINEMA\s*TV\s*YERL[İI]\s*1?$", "sinema-yerli-tr"),
    # ---- France and Portugal
    ("FR", None, r"^(C|CANAL)\s*8\b", "c8-fr"), ("FR", None, r"TOUTE\s*L", "toute-lhistoire-fr"), ("FR", None, r"^CANAL\s*NEWS", "c-news-fr"), ("FR", None, r"CINE\s*\+?\s*EMOTION", "cine-plus-emotion-fr"), ("FR", None, r"CIN[EÉ]\s*\+\s*ESTIVAL", "cine-plus-festival-fr"),
    ("FR", None, r"EQUIPE", "lequipe-fr"), ("FR", None, r"NICKELODEON\s*(4\s*)?TEEN", "nickelodeon-teen-fr"), ("FR", None, r"^CANAL\s*PLAY", "canal-plus-fr"),
    ("PT", None, r"CA[CÇ]A\s*&\s*PESCA", "caca-e-pesca-pt"), ("PT", None, r"^CM\s*TV", "cmtv-pt"), ("PT", None, r"TV\s*CINE\s*(ACTION|EDITION|EMOTION|TOP)", "tvcine-%s-pt"), ("PT", None, r"^CMUSIC", "stingray-cmusic-ca"),
    # ---- the sports of other countries, the 4K shelf, the event groups
    (None, None, r"SKY\s*SPORT\s*BUNDESLIGA\s*(10|[1-9])\b", "sky-sport-bundesliga-%s-de"), (None, None, r"SKY\s*SPORT\s*(CALCIO|UNO|ARENA|MAX)\b", "sky-sport-%s-it"), (None, None, r"MOVISTAR\s*F\s*1", "dazn-f1-es"),
    (None, None, r"^TVE\s*LA\s*1|^LA\s*1\s*(UHD|4K)", "tve-1-es"), (None, None, r"CANAL\+\s*REAL", "canal-plus-fr"), (None, None, r"^ELEVEN\s*SPORTS", "eleven-sports-int"), (None, None, r"FASHION\s*TV", "fashion-tv-int"),
    (None, None, r"^SPORT\s*TV\s*([1-6])\b", "sport-tv-%s-pt"), (None, None, r"^SPORT\s*TV\s*(\+|MAIS)", "sport-tv-mais-pt"),
    (None, None, r"^BEIN\s*SPORTS?\s*XTRA\s*(HD|FHD|UHD|4K)?$", "bein-sports-xtra-us"), (None, None, r"^BEIN\s*SPORTS?\s*(HD|FHD|UHD|4K)?$", "repo:bein_brand.png"),
    (None, None, r"^FESTIVAL\b", "stingray-festival-4k-es"), (None, None, r"^TRT\s*(REAL\s*)?4K", "trt-4k-tr"), (None, None, r"LOV[EA]\s*NATURE", "love-nature-uk"),
    (None, r"NBA\s*PASS", r".", "nba-league-pass-us"), (None, r"\bWNBA\b", r"^W?NBA\b", "wnba-league-pass-us"), (None, r"HBO\s*MAX", r".", "hbo-max-us"), (None, r"LA\s*LIGA", r"LA\s*LIGA", "laliga-tv-uk"),
    (None, r"\bMLB\b", r"^MLB\b", "mlb-network-us"), (None, r"ARABIC", r"^LA\s*LIGA\b", "laliga-tv-uk"), (None, None, r"^BLOOMBERG\s*(TV|HD|FHD|UHD|4K)?$", "bloomberg-television-us"),
    (None, None, r"^(KSA|SAUDIA?)\s*SPORTS?\s*\+?\s*1\b", "https://i.imgur.com/ONKNOAp.png"), (None, None, r"^(KSA|SAUDIA?)\s*SPORTS?\s*\+?\s*2\b", "https://i.imgur.com/v8ULLqg.png"),
    (None, None, r"MOVISTAR\s*VAMOS", "vamos-por-movistar-plus-es"), (None, None, r"^RTL\s*(UHD|4K)", "rtl-de"), (None, None, r"^TSN\s*4K", "tsn-ca"), ("FR", None, r"PLANETE\s*A\s*&\s*E", "planete-plus-crime-fr"),
]]


# names that are one brand in every country: with no picture of its own there, the brand's from another country's shelf
WORLD = re.compile(r"^(CNN|CNBC|BLOOMBERG|MCM|TRACE|SKY\s*NEWS|MTV|VH1|DISCOVERY|NAT(IONAL)?\s*GEO|HISTORY|CARTOON|NICK|DISNEY|EUROSPORT|FRANCE\s*24|DW\b|ARTE|"
                   r"MEZZO|FASHION|TRAVEL|HGTV|FOOD\s*NET|TLC|INVESTIGATION|ANIMAL\s*PLANET|BABY\s*TV|BOOMERANG|CARTOONITO|RED\s*BULL|DAZN|ESPN|FOX\s*NEWS|AL\s*JAZEERA|BBC|"
                   r"EURO\s*NEWS|CGTN|NHK|TV\s*5|STINGRAY|MOTORVISION|DOCUBOX|FIGHTBOX|FASHIONBOX|GINX|LOVE\s*NATURE|WION|I\s*24|CRIME|SYFY|STAR\s*LIFE|TCM|EXTREME\s*SPORT|NAUTICAL|OUTDOOR|HORSE)")


class Official:
    def __init__(self, logos: "L.Logos"):
        self.logos = logos
        self.file = {}
        for shelf in logos.tv.values():
            for path in shelf.values():
                self.file.setdefault(path.split("/")[-1][:-4], path)

    @staticmethod
    def plain(text: str) -> str:
        text = html.unescape(str(text)).translate(_SC).upper()
        text = re.sub(r"[ʰ-˿ᴬ-ᶿ⁰-₟²³¹ⱽꟸ´`]+", " ", text)
        text = re.sub(r"^\s*(UK\.VIP|UK|USA?|AU|CA|TR|FR|PT|NOW|D\+)\s*[-:|.]?\s+(?=[A-Z0-9])", "", text) if re.match(
            r"^\s*(UK\.VIP|UK|AU|CA\s*-|NOW\s*TNT|D\+\s*TNT|USA?\s*SPECTRUM)", text) else text
        return re.sub(r"\s{2,}", " ", text).strip()

    def link(self, pick: str) -> str | None:
        if not pick or pick.startswith("http"):
            return pick
        if pick.startswith("repo:"):
            return L.REPO + pick[5:]
        path = self.file.get(pick)
        return L.TVLOGOS + path if path else None

    def exact(self, name: str, region: str | None) -> str:
        keys = self.logos.keys(name)[:1] + self.logos.keys(self.plain(name))[:1]
        for shelf in ([region] if region else []) + ["INT"]:
            for key in keys:
                path = self.logos.tv.get(shelf, {}).get(key)
                if path:
                    return L.TVLOGOS + path
        return ""

    def pick(self, name: str, group: str, playlist: str, have: str) -> str:
        """The picture this channel should have; what it has when nothing better is known."""
        up, g, region = self.plain(name), self.plain(group), L.region(group, playlist)
        full, big = html.unescape(str(name)).upper(), str(group).upper()
        for grx, nrx, url in L.FIRST:                       # the owner's own choices; "" there = none of the usual ones
            if (not grx or re.search(grx, big, re.I)) and re.search(nrx, full):
                if url:
                    return have
                break
        if LOOPS.search(g) or "TOD" in g.split():
            return have
        clean = have.split("#")[0]
        own_mark = "upload.wikimedia.org" in clean and not WRONG_WIKI.search(clean)
        for r, grx, nrx, choice in RULES:
            if r and r != region or grx and not grx.search(g):
                continue
            m = nrx.search(up)
            if not m:
                continue
            if "%s" in choice:
                word = next(x for x in reversed(m.groups()) if x)
                choice = choice % re.sub(r"\s+", "-", word.lower())
            url = self.link(choice)
            if url is not None:
                if own_mark and not re.search(r"scotland|wales|northern|action-us|with-showtime|hbo-comedy", url):
                    return clean
                return url
        found = self.exact(name, region)
        if found:
            if own_mark:
                return clean
            if "/Unified-MENA-EPG/" in clean and not STAND_IN.search(clean) and not have.endswith(L.WEAK):
                return have
            return found
        if not clean or NOT_A_LOGO.search(clean):
            if WORLD.search(up):
                for shelf in ("INT", "UK", "US", "FR", "IT", "ES", "DE", "CA"):
                    if self.exact(name, shelf):
                        return self.exact(name, shelf)
            return ""
        if clean.endswith("/osn_one_v5.png") and not re.search(r"\bOSN\s*(TV\s*)?ONE\b", up):
            return L.REPO + "osn_tv.png" if up.startswith("OSN") else ""
        return have

    @staticmethod
    def one_brand(names: list[str]) -> bool:
        seen = collections.Counter(w for n in names for w in set(re.findall(r"[A-Z0-9&+؀-ۿ]{2,}", n)))
        for w in ("THE", "AL", "TV", "NEWS", "LIVE", "SPORT", "SPORTS", "CHANNEL", "EVENT", "HD", "UHD", "FHD", "SD", "4K", "MOVIES", "CINEMA", "PLUS"):
            seen.pop(w, None)
        return bool(seen) and seen.most_common(1)[0][1] >= len(names) * .7

    def run(self, streams: list, group_of: dict, playlist: str) -> dict:
        """Every channel of one list; says what it did."""
        if playlist not in PLAYLISTS:
            return {}
        did = collections.Counter()
        for s in streams:
            have = s.get("stream_icon") or ""
            new = self.pick(s["name"], group_of.get(s["category_id"], ""), playlist, have)
            if new.split("#")[0] != have.split("#")[0]:
                did["changed" if have and new else "found" if new else "taken off"] += 1
                s["stream_icon"] = new
            elif have.endswith(L.WEAK) and new and not new.endswith(L.WEAK):
                did["made sure"] += 1
                s["stream_icon"] = new
        shared = collections.defaultdict(list)
        for s in streams:
            u = s.get("stream_icon") or ""
            if u:
                shared[u.split("#")[0]].append(s)
        for url, them in shared.items():
            names = sorted({re.sub(r"\d+|\b(HD|FHD|UHD|SD|4K|8K|RAW|HEVC)\b", "", self.plain(s["name"])).strip() for s in them})
            if len(names) < 3 or STAND_IN.search(url):
                continue
            known = "/tv-logo/tv-logos/" in url or "/Unified-MENA-EPG/" in url or "img.roya.tv" in url
            if not known and not self.one_brand(names):
                did["left as a stand-in"] += len(them)
                continue
            for s in them:
                if LOOPS.search(self.plain(group_of.get(s["category_id"], ""))):
                    continue
                if len(them) > MANY:
                    s["stream_icon"] = url + BRAND
                    did["brand kept"] += 1
                    continue
                s["stream_icon"] = url + "#" + (re.sub(r"[^a-z0-9]+", "-", self.plain(s["name"]).lower()).strip("-")[:40] or str(s.get("stream_id")))
                did["brand kept"] += 1
        did["without"] = sum(1 for s in streams if not s.get("stream_icon"))
        return dict(did)
