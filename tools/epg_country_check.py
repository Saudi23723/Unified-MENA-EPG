#!/usr/bin/env python3
"""Every guide must be the one of the channel's own country (owner, 11 Nov 2026: "make sure no channel takes its
guide from another country"). A channel in a group with a country (its flag, or "TR |") whose guide id is of
another country gets its own country's guide when that is known (REPLACE), and otherwise loses the guide: no
guide is better than another country's programmes (Italy's Sky Sport F1 is not the UK's, the US beIN Sports is
not Qatar's). Channels that really are one channel for several countries (Al Jazeera, CNN International, Swiss
RSI / TVM3 in the Italian / French groups...) are kept (SAME, KEEP).

The rule was never asked of two kinds of ids until 25 December 2026: the provider's own ("Playlist.CH1ABCNewsch",
the country in front and no dot before it at the end) and the bare ids of this repository's merged guide
("beINDisney.qa"). A US "ABC NEWS" stood on Albania's ABC News, "MTV" on France's, "AMC" on Portugal's, and
Canada's Disney, HGTV and National Geographic on beIN's in Arabic.
Run: python tools/epg_country_check.py [--write]
"""
import collections, glob, json, os, re, sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from fill_epg_from_att import flag

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ARAB = {"ae", "sa", "eg", "qa", "kw", "lb", "jo", "ps", "iq", "ma", "dz", "tn", "ly", "sy", "om", "bh", "ye", "sd"}
LINK = {"italy": "it", "swiss": "ch", "germany": "de", "portugal": "pt", "turkey": "tr", "romania": "ro", "slovenia": "si"}
# one channel for many countries, or a neighbour's channel in that language's group
SAME = re.compile(r"JAZEERA|\bCNN\b|\bRSI\b|\bTVM\s*3\b|FIGHT\s*BOX|BOX\s*OFFICE|\bTRT\b|EURONEWS|FRANCE\s*24|\bDW\b|BLOOMBERG|SKY\s*NEWS"
                  r"|\bRT\b|\bCGTN\b|\bNHK\b|\bBBC (?:NEWS|WORLD)|\bGINX\b|\bRACING\b|\bEQUID|\bTRACE\b|\bDOG\s*TV\b|HUB\s*PREMIER|\bMEO\b", re.I)
FRIENDS = [{"uk", "gb", "ie"}, ARAB, {"it", "ch"}, {"fr", "ch"}, {"de", "ch"}, {"de", "at"}, {"us"}]
PROVIDER = re.compile(r"^Playlist\.(?:([A-Z]{2})\d|(?:iptvepg|ferteque)\S*?(uk|us|fr|de|it|es|pt|tr|au|ca|nl|pl|ro|bg)$)")

# The channel's own country's guide, each read on 25 December 2026 for what it carries.
REPLACE = {
    ("us", "a:Playlist.CH1ABCNewsch"): "a:abcnewslive.us",
    ("us", "u:OSNDiscoveryID.osn"): "a:investigationdiscovery.us",
    ("us", "a:Playlist.iptvepgDiscoverySciencefr"): "a:sciencechannel.us",
    ("us", "a:Playlist.FR1MTVfr"): "a:mtv.us",
    ("us", "a:Playlist.PT1AMCHDpt"): "a:amc.us",
    ("us", "a:Playlist.UK1DiscoveryHDuk"): "a:discoverychannel.us",
    ("us", "a:Playlist.TR3LOVENATUREtr"): "a:Playlist.fertequeLoveNatureus",
    ("us", "a:Playlist.AU1ESPN2au"): "a:espn2.us",
    ("us", "a:Playlist.AU1MSNOWau"): "a:msnow.us",
    ("us", "a:Playlist.FR1EEntertainmentfr"): "a:eentertainment.us",
    ("us", "a:Playlist.PT1TravelChannelHDpt"): "a:thetravelchannel.us",
    ("us", "a:Playlist.UK1CNBCHDuk"): "a:cnbc.us",
    ("us", "a:Playlist.ZA1TBNza"): "a:TBN.us",
    ("us", "a:Playlist.ZA1TENNISza"): "a:tennischannel.us",
    ("ca", "a:Playlist.TR3LOVENATUREtr"): "a:Playlist.CA2LoveNatureca2",
    ("ca", "l:iptvx/city-tv-bg"): "a:Playlist.CA2CityTvca2",
    ("ca", "a:Playlist.AU1Showcaseau"): "a:Playlist.CA2ShowcaseCanadaHDca2",
    ("ca", "a:Playlist.US2LifetimeHDus2"): "a:Playlist.CA2LifetimeHDCanadaca2",
    ("ca", "a:Playlist.fertequeadultswimus"): "a:Playlist.CA2AdultSwimca2",
    ("ca", "a:Playlist.US2NBATVHDus2"): "a:Playlist.CA2NBATVCanadaHDca2",
    ("ca", "beINDiscovery.qa"): "a:Playlist.CA2DiscoveryChannelca2",
    ("ca", "beINFoodNetwork.qa"): "a:Playlist.CA2FoodNetworkca2",
    ("ca", "beINNatGeo.qa"): "a:Playlist.CA2NationalGeographicCanadaHDca2",
    ("ca", "beINNatGeoWild.qa"): "a:Playlist.CA2NationalGeographicWildCanadaHDca2",
    ("ca", "beINDisney.qa"): "a:Playlist.CA2DisneyChannelCanadaHDca2",
    ("ca", "beINHGTV.qa"): "a:Playlist.CA2HomeandGardenTelevisionca2",
    ("ch", "beINSportsVIP3.bein.tr"): "a:Playlist.CH13ch",        # Switzerland's 3+, 4+ and 5+
    ("ch", "beINSportsVIP4.bein.tr"): "a:Playlist.CH14ch",
    ("ch", "beINSportsVIP5.bein.tr"): "a:Playlist.CH15ch",
    ("pt", "a:Playlist.CA2HistoriaHDca2"): "a:Playlist.PT1CanalHistriaHDpt",
    ("pt", "a:Playlist.PL1FOXComedyHDpl"): "a:Playlist.PT1StarComedyHDpt",
    ("pt", "a:Playlist.TR1FOXLIFEHDtr"): "a:Playlist.PT1StarLifeHDpt",
    ("pt", "a:Playlist.ZA1NatGeoWildza"): "a:Playlist.PT1NationalGeographicWILDHDpt",
    ("pt", "a:Playlist.ES1Hollywoodes"): "a:Playlist.PT1CanalHollywoodHDpt",
    ("fr", "a:Playlist.UK1Euronewsuk"): "a:Playlist.FR1Euronewsfr",
    ("it", "a:Playlist.US2MOTORTRENDHDus2"): "a:Playlist.IT1MotorTrendit",
    ("bg", "a:Playlist.PT124KitchenHDpt"): "a:Playlist.BG124kitchenbg",
    ("bg", "l:iptvx/nickelodeon-ru"): "a:Playlist.BG1Nickelodeonbg",
    ("bg", "l:iptvx/viasat-nature"): "a:Playlist.BG1ViasatNaturebg",
    ("sa", "a:Playlist.IN1MBCin"): "o:Shahid387238.mbc",
    **{("tr", f"u:beINSports{n}.qa"): f"r:bein_sports_turkey_epg/beINSPORTS{n}.tr" for n in range(1, 6)},
    **{("tr", f"u:beINSportsMax{n}.qa"): f"r:bein_sports_turkey_epg/beINSPORTSMAX{n}.tr" for n in (1, 2)},
}
# The country fits and the rows are another channel's all the same.
WRONG = {
    "a:nickelodeon.fr": "a:Playlist.FR1Nickelodeonfr",            # Portugal's, in Portuguese
    "a:cartoonnetwork.fr": "a:Playlist.FR1CartoonNetworkfr",
    "a:syfy.fr": "a:Playlist.FR1Syfyfr",
    "a:bloomberght.tr": "a:Playlist.TR1BLOOMBERGHTHDtr",          # Bloomberg's own, in English
    "a:retro.us": "a:RetroTV.us",                                 # RetroPlex's films
    "l:italy/DMAX(DMAXD).it": "a:Playlist.IT1DMAXit",             # DMAX and QVC of Germany, in the Italian link
    "l:italy/QVC(QVCDEUT).it": "",
    "l:germany/Boomerang(BOOMITA).de": "",                        # Boomerang of Italy, in the German link
    "a:Playlist.fertequeufcus": "",                               # a Russian fight channel's
    "a:Playlist.UK1AyozatTVuk": "", "a:ayozattv.uk": "", "a:AyozatTV.uk": "",      # Sky Sports Tennis's
    "a:Playlist.US2TheWordNetworkus2": "",                        # given to two ESPN+ slots by number
}
# The same day in Arabic. The provider's Arab source gives these channels' programmes in a translator's English ("Dad
# And Mum Gang"); elcinema's page of the same channel, read by arab_tv_epg.py, begins them at the same minutes.
IN_ARABIC = {
    "a:Playlist.AE1CBCae": "u:CBC.eg", "a:CBC.eg": "u:CBC.eg", "a:Playlist.AE1CBCDramaae": "u:CBCDrama.eg",
    "a:Playlist.AE1DMCDramaae": "u:DMCDrama.eg", "a:Playlist.AE1AlNaharDramaae": "u:AlNaharDrama.eg",
    "a:Playlist.AE1OnDramaae": "u:ONDrama.eg", "a:Playlist.AE1Tenae": "u:TeN.eg",
    "a:Playlist.AE1AlKaheraWalNasae": "u:AlKaheraWalNas.eg", "a:Playlist.AE1AlKaheraWalNas2ae": "u:AlKaheraWalNas2.eg",
    "a:Playlist.AE1NileDramaae": "u:NileDrama.eg", "a:Playlist.AE1MasperoZamanae": "u:MasperoZaman.eg",
    "a:Playlist.CH1AlMasriyach": "u:AlMasriya.eg", "a:Playlist.AE1OmanTVHDae": "u:OmanTV.om",
    "a:Playlist.FR1Alaraby2fr": "u:AlAraby2.qa",
    # these three do not begin together: elcinema agrees to the minute with the seventeen Arab channels whose guide is
    # their broadcaster's own, and the English file had another channel's day under ten names
    "a:Playlist.AE1SBCHDae": "u:SBC.sa", "a:Playlist.AE1Cimaae": "u:Cima.eg", "a:Playlist.AE1MixOneae": "u:MixOne.eg",
}
# One channel under two flags, looked at one by one.
KEEP = {
    ("us", "a:Playlist.UK1More4HDuk"), ("us", "a:Playlist.UK1SkyArtsHDuk"), ("us", "a:Playlist.UK1PBSAmericauk"),
    ("us", "a:Playlist.UK1PremierSports2HDuk"), ("us", "a:Playlist.CA2KTLADTca2"), ("us", "a:Playlist.RS1PremierLeagueTVrs"),
    ("uk", "a:Playlist.FR1CANALSPORTfr"), ("uk", "a:Playlist.FR1CANALUHDHDRfr"), ("uk", "a:Playlist.US2FoxNewsChannelHDus2"),
    ("uk", "a:Playlist.US2BBCAmericaHDus2"), ("uk", "a:Playlist.DE1Eurosport1de"), ("uk", "a:Playlist.DE1Eurosport2de"),
    ("ca", "a:Playlist.US2GolfChannelHDus2"), ("ca", "a:Playlist.US2NFLNetworkHDus2"), ("ca", "a:Playlist.US2NFLRedZoneHDus2"),
    ("ca", "a:Playlist.US2FoxNewsChannelHDus2"), ("ca", "a:Playlist.fertequelifetimemovienetworkus"),
    ("pt", "a:Playlist.FR1BenficaTVfr"), ("pt", "a:Playlist.CH1RTP3ch"), ("pt", "a:Playlist.US2FS2FoxSports2HDus2"),
    ("fr", "a:Playlist.PT1MCMPoppt"), ("sa", "a:Playlist.FR1RotanaMfr"), ("sa", "a:Playlist.CH1AlMasriyach"),
    ("sa", "a:Playlist.PT1TravelChannelHDpt"), ("kw", "a:Playlist.PT1TravelChannelHDpt"),
    ("ae", "a:Playlist.FR16terfr"), ("ae", "a:Playlist.FR1Gullifr"), ("ma", "a:Playlist.FR1AlMaghribiafr"),
    ("ma", "a:Playlist.FR1Assadissafr"), ("ma", "a:Playlist.FR1CHADATVfr"), ("tr", "a:Playlist.AL1HaberTurkal"),
    ("tr", "a:Playlist.AL1HalkTVal"), ("tr", "a:Playlist.AL1TGRTBelgeselal"), ("tr", "a:Playlist.FR1KANAL7AVRUPAfr"),
    ("tr", "a:Playlist.FR1Animauxfr"), ("tr", "a:Playlist.US2NBATVHDus2"), ("au", "a:Playlist.US2OutdoorChannelHDus2"),
    ("jo", "a:Playlist.fertequeRedbullTVus"), ("pt", "a:Playlist.US2ESPNHDus2"), ("pt", "a:Playlist.UK1TVCNewsuk"),
    ("eu", "a:Playlist.DE1Eurosport1de"), ("eu", "a:Playlist.DE1Eurosport2de"), ("bg", "l:iptvx/balkanika"),
    ("uk", "a:Playlist.FR1CanalFootfr"), ("uk", "a:Playlist.FR1Infosportfr"), ("ae", "a:Playlist.FR1M6Musicfr"),
    ("ca", "a:Playlist.US2ESPNHDus2"), ("ca", "a:Playlist.US2ESPN2HDus2"),
    ("uk", "u:beINSportsEn1.qa"), ("uk", "u:beINSportsEn2.qa"),
}


def country_of(epg: str):
    k, sep, i = epg.partition(":")
    if not sep:
        k, i = "u", epg
    if k == "l":
        link, _, name = i.partition("/")
        if link == "iptvx":
            return "bg" if name.endswith("-bg") else "ru"
        return LINK.get(link)
    if k not in ("a", "r", "o", "u"):
        return None
    m = PROVIDER.match(i)
    if m:
        return {"gb": "uk"}.get((m.group(1) or m.group(2)).lower(), (m.group(1) or m.group(2)).lower())
    m = re.search(r"\.([a-z]{2})(?:@.*)?$", i)
    if not m and re.search(r"\.(osn|mbc)(?:@.*)?$", i):          # this repository's ids for OSN and MBC
        return "ae"
    return m.group(1) if m else None


def fits(g: str, e: str) -> bool:
    return g == e or any(g in s and e in s for s in FRIENDS)


def right(name: str, group: str, epg: str) -> str:
    """the guide a channel should have: the same one, its own country's, or none"""
    if epg in WRONG:
        return WRONG[epg]
    if epg in IN_ARABIC:
        return IN_ARABIC[epg]
    g, e = flag(group), country_of(epg)
    if not g or not e or fits(g, e):
        return epg
    if (g, epg) in REPLACE:
        return REPLACE[(g, epg)]
    return epg if (g, epg) in KEEP or SAME.search(name) else ""


def main():
    write = "--write" in sys.argv
    total = 0
    # the maps, and the export the hidden groups take their guides from (xtream_epg.py)
    files = [f for name in ("channel_map.json", "channels.json") for f in glob.glob(os.path.join(ROOT, "xtream", "*", name))]
    for f in sorted(files):
        text = open(f, encoding="utf-8").read()
        m = json.loads(text); n = 0
        for c in m:
            old = c.get("epg") or ""
            new = right(c["name"], c.get("group", ""), old) if old else old
            if new == old:
                continue
            n += 1; c["epg"] = new
            print(f"  {c['name'][:38]} | {c.get('group', '')[:22]} | {old} -> {new or 'none'}")
        total += n
        print("/".join(f.split(os.sep)[-2:]), n)
        if write and n:
            style = {"indent": 1} if text.startswith("[\n") else {"separators": (",", ":")}
            open(f, "w", encoding="utf-8").write(json.dumps(m, ensure_ascii=False, **style))
    # the hidden groups' other list: stream id -> guide, with no name or group to go by
    for f in sorted(glob.glob(os.path.join(ROOT, "xtream", "*", "extra_epg.json"))):
        text = open(f, encoding="utf-8").read()
        extra = json.loads(text)
        n = sum(1 for epg in extra.values() if epg in WRONG)
        total += n
        print("/".join(f.split(os.sep)[-2:]), n)
        if write and n:
            fixed = {k: WRONG.get(v, v) for k, v in extra.items()}
            style = {"indent": 0} if text.startswith("{\n\"") else {"separators": (",", ":")}
            open(f, "w", encoding="utf-8").write(json.dumps({k: v for k, v in fixed.items() if v}, ensure_ascii=False, **style))
    print("guides of another country or channel put right:", total, "(written)" if write else "(dry run)")
    return total


if __name__ == "__main__":
    main()
