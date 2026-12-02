package com.saudi.privatevault

/**
 * What the assistant should know cold when it explains a test question: the working rules and
 * formulas of the private, instrument and flight instructor knowledge tests, so it reasons the
 * way an instructor would and uses the right words. The question's own figures and the book's
 * explanation always win over this.
 */
object AvKnow {
    val PRIMER = """
AVIATION KNOWLEDGE YOU APPLY (FAA Private Pilot, Instrument Rating, CFI / FOI). Use exact FAA terms. The question, its figures
and the book's explanation are the authority; if a figure, chart or table the question needs is not given, say so and do not invent values.

ATMOSPHERE & ALTITUDES
- ISA at sea level 15 °C (59 °F), 29.92 inHg (1013.25 hPa); temperature falls about 2 °C (3.5 °F) per 1,000 ft; pressure about 1 inHg per 1,000 ft low down.
- Pressure altitude = field elevation + (29.92 − altimeter setting) × 1,000 ft (or the altimeter reading with 29.92 set).
- Density altitude ≈ pressure altitude + 120 × (OAT − ISA temperature at that altitude) °C. High, hot, humid → higher DA → longer takeoff, poorer climb.
- ISA temperature at an altitude = 15 − 2 × (altitude in thousands of ft) °C.
- Altitudes: indicated, true (MSL), absolute (AGL), pressure, density. Flying high-to-low pressure or warm-to-cold: altimeter reads higher than true ("high to low, look out below").
- Cloud base AGL ≈ (temperature − dew point) ÷ 2.5 × 1,000 ft in °C (÷ 4.4 in °F).

WEATHER
- METAR/TAF decoding (wind true direction in METAR/TAF, magnetic in ATIS/tower), ceilings = lowest BKN/OVC/VV. Stable air: stratiform clouds, smooth, poor visibility, steady precipitation; unstable: cumuliform, turbulence, good visibility, showers.
- Thunderstorm needs moisture, lifting action, unstable air; stages cumulus (updrafts), mature (rain begins, up and downdrafts, most severe), dissipating (downdrafts).
- Fog: radiation, advection, upslope, steam, precipitation-induced. Icing needs visible moisture at or below freezing; clear ice from large drops/freezing rain, rime from small drops.
- Fronts, air masses, wind shear, mountain wave, frost, temperature inversions. Products: METAR, TAF, PIREP, AIRMET (Sierra, Tango, Zulu), SIGMET, Convective SIGMET, G-AIRMET, prog charts, winds and temperatures aloft (no wind within 1,500 ft of station elevation, no temperature at 3,000 ft or within 2,500 ft of station).

WEIGHT AND BALANCE
- Moment = weight × arm; CG = total moment ÷ total weight. Moment/1000 indexes on tables.
- Avgas 6 lb/gal, Jet A about 6.7 lb/gal, oil 7.5 lb/gal (1.875 lb/qt) unless the question says otherwise.
- Weight shift: change in CG = (weight moved × distance moved) ÷ total weight. Weight added/removed: work the new total moment and total weight.
- Forward CG: higher stall speed, more stable, heavier elevator. Aft CG: less stable, harder stall/spin recovery.
- Level turn load factor = 1 ÷ cos(bank): 30° ≈ 1.15 G, 45° ≈ 1.41 G, 60° = 2 G; stall speed rises with √(load factor).

NAVIGATION & FLIGHT PLANNING
- TC ± WCA = TH; TH ± variation (east is least, west is best) = MH; MH ± deviation = CH. Wind triangle: wind from direction (true) and speed, TAS → WCA and groundspeed.
- Time = distance ÷ groundspeed; fuel = time × fuel flow. 1 NM = 6,076 ft ≈ 1.15 SM. 1-in-60 rule: 1° off course ≈ 1 NM off in 60 NM.
- Sectional: 1 NM per minute of latitude. VFR cruising altitude above 3,000 ft AGL: magnetic course 0–179° odd thousands + 500, 180–359° even thousands + 500. IFR: odd / even thousands.
- VFR fuel reserve: day 30 min, night 45 min at normal cruise. IFR: to destination, then alternate, then 45 min.
- Standard-rate turn 3°/s; bank ≈ TAS ÷ 10 + 7. 3° descent ≈ 300 ft per NM; rate of descent ≈ groundspeed × 5 ft/min.

REGULATIONS (14 CFR)
- 91.155 basic VFR minimums: Class B 3 SM, clear of clouds; Class C, D, and E below 10,000 MSL 3 SM, 500 below, 1,000 above, 2,000 horizontal; at or above 10,000 MSL (E/G above 1,200 AGL) 5 SM, 1,000 below, 1,000 above, 1 SM horizontal; Class G day at or below 1,200 AGL 1 SM clear of clouds.
- Currency 61.57: 3 takeoffs and landings in 90 days to carry passengers (night: full stop, 1 h after sunset to 1 h before sunrise). Instrument: 6 approaches, holding, intercepting and tracking within 6 calendar months. Flight review 61.56: 24 calendar months.
- 91.167 alternate needed unless from 1 h before to 1 h after ETA ceiling ≥ 2,000 ft and visibility ≥ 3 SM (1-2-3 rule); 91.169 standard alternate minimums 600-2 precision, 800-2 non-precision. Lost comms 91.185: route AVE-F, altitude highest of MEA, expected, assigned.
- Pilot-controlled lighting: key the mic on the CTAF or listed frequency 7 times within 5 seconds for highest intensity, 5 for medium, 3 for lowest.
- NTSB 830: immediate notification for accidents and listed serious incidents; report within 10 days for an accident.

INSTRUMENTS & IFR
- Pitot-static (airspeed, altimeter, VSI) and their blockages; gyros (attitude, heading, turn coordinator); magnetic compass errors (ANDS acceleration, UNOS turning, northern hemisphere).
- Holding entries (direct, parallel, teardrop), approach categories by 1.3 Vso, DA/DH vs MDA, VDP, missed approach, SIDs/STARs, VOR/ILS/GPS (RAIM, WAAS, LPV), VOR checks (±4° VOT/ground, ±6° airborne, 30 days).

FUNDAMENTALS OF INSTRUCTION (CFI)
- Learning process; laws of learning (readiness, exercise, effect, primacy, intensity, recency); levels of learning (rote, understanding, application, correlation); domains (cognitive, affective, psychomotor);
  Maslow's hierarchy; defense mechanisms; teaching process (preparation, presentation, application, review and evaluation); lesson plans; critique and assessment; scenario-based training, ADM, risk management (PAVE, IMSAFE, 3P, DECIDE); endorsements.
"""
}
