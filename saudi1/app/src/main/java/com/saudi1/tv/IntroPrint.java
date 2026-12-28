package com.saudi1.tv;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Skip intro by sound (owner, 3 Dec 2026: "a professional way" that works for every series by itself).
 *
 * While an episode of a series plays, the sound of its first 10 minutes is turned into a small fingerprint
 * (32 bits, 16 times a second; nothing is recorded, the sound itself is never kept). Two episodes of the same season
 * are compared: the long stretch of sound that is the same in both (15 s - 5 min) is the intro, and it is kept as the
 * season's reference. From the third episode on, the reference is recognised while the intro plays and the player
 * shows "Skip intro" to its end, wherever the intro sits in that episode.
 *
 * Plain Java with no Android in it, so the whole thing can be run and checked off the TV. Everything here is a
 * listener only: it never touches the sound that is played, and any failure just means no button.
 */
public final class IntroPrint {
    static final int N = 9600;            // frames kept per episode: 10 minutes
    static final int WIN = 2048;          // sound looked at per frame (about a third of a second)
    static final int BANDS = 33;          // 300 - 2000 Hz in 33 steps = 32 bits
    static final int LAG = 4;             // a frame is compared with the one a quarter of a second before
    static final int PROBE = 24;          // 1.5 s of sound recognise the reference (owner, 4 Dec 2026: the button 2 s into the intro, not 7)
    static final int BLOCK = 16;          // comparing two episodes: 1 s at a time
    static final float SAME_BLOCK = 0.30f;   // share of differing bits under which 1 s counts as the same sound
    static final float SAME_PROBE = 0.22f;   // ... and the stricter one for recognising the reference (2 s: stricter still)
    static final int MIN_RUN = 15, MAX_RUN = 300;   // an intro: 15 s - 5 min

    /** one episode's fingerprint */
    static final class Ep {
        final int[] bits = new int[N]; final boolean[] ok = new boolean[N];
        String key = ""; int rate; double hopMs;
        volatile int lastG = -1; int checkedG = -1;
        volatile long start = -1, end = -1;
        int saved = -1; boolean missed;
        int count() { int c = 0; for (boolean b : ok) if (b) c++; return c; }
    }

    private static final ExecutorService work = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "intro-print"); t.setPriority(Thread.MIN_PRIORITY); t.setDaemon(true); return t; });

    private File dir; private int sid, season;
    private volatile Ep ep;
    private volatile int[] ref; private volatile boolean[] refOk; private volatile int refRate;

    // ---- the sound thread's own state ----
    private volatile int seg; private volatile long base = -1; private volatile boolean hold = true;
    private boolean pcm, past; private int ch = 2, dec = 8, hop = 375, rate;
    private long acc; private int accN; private long seen;
    private final float[] ring = new float[WIN]; private int rp;
    private final float[] re = new float[WIN], im = new float[WIN], hann = new float[WIN], cs = new float[WIN / 2], sn = new float[WIN / 2];
    private final float[][] hist = new float[LAG][BANDS]; private final boolean[] histOk = new boolean[LAG]; private int hp, histN;
    private final int[] edge = new int[BANDS + 1];
    private final long[] pendS = new long[48]; private final int[] pendB = new int[48]; private int pendN;

    public IntroPrint() {
        for (int i = 0; i < WIN; i++) hann[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (WIN - 1)));
        for (int i = 0; i < WIN / 2; i++) { cs[i] = (float) Math.cos(2 * Math.PI * i / WIN); sn[i] = (float) -Math.sin(2 * Math.PI * i / WIN); }
    }

    // ================= the player's side (main thread) =================

    /** a new episode starts: the one before is put away first */
    public void begin(File dir, int sid, int season, String key) {
        checkpoint(true);
        hold = true; seg++; base = -1;
        this.dir = dir; this.sid = sid; this.season = season;
        ref = null; refOk = null;
        if (dir == null || sid == 0) { ep = null; return; }
        Ep e = new Ep(); e.key = key == null ? "" : key; ep = e;
        final File f = file("ref");
        work.execute(() -> { try { loadRef(f); } catch (Throwable ignored) { } });
    }

    /** the intro of the episode playing now, in ms; -1 while it is not known */
    public long start() { Ep e = ep; return e == null ? -1 : e.start; }
    public long end() { Ep e = ep; return e == null ? -1 : e.end; }

    /** called twice a second by the player: is the season's reference playing right now? */
    public void detect() {
        try {
            Ep e = ep; int[] r = ref; boolean[] ro = refOk;
            if (e == null || r == null || ro == null || e.start >= 0 || e.rate != refRate || r.length < PROBE) return;
            int g = e.lastG;
            if (g < PROBE - 1 || g >= N || Math.abs(g - e.checkedG) < 4) return;
            e.checkedG = g;
            int from = g - PROBE + 1, have = 0;
            for (int i = from; i <= g; i++) if (e.ok[i]) have++;
            if (have < PROBE * 9 / 10) return;
            float best = 1f; int bestJ = -1;
            for (int j = 0; j + PROBE <= r.length; j++) {
                int errs = 0, cnt = 0;
                for (int k = 0; k < PROBE; k++) if (e.ok[from + k] && ro[j + k]) { errs += Integer.bitCount(e.bits[from + k] ^ r[j + k]); cnt++; }
                if (cnt < PROBE * 8 / 10) continue;
                float ber = errs / (32f * cnt);
                if (ber < best) { best = ber; bestJ = j; }
            }
            if (bestJ >= 0 && best < SAME_PROBE) {
                long s = Math.round((from - bestJ) * e.hopMs);
                e.end = Math.round((from - bestJ + r.length) * e.hopMs);
                e.start = Math.max(0, s);
            }
        } catch (Throwable ignored) { }
    }

    /** put what was heard so far away (leaving the player, pausing, the next episode): learning happens here, off the
     *  main thread */
    public void checkpoint(boolean last) {
        try {
            final Ep e = ep; final File d = dir;
            if (e == null || d == null || sid == 0 || e.rate == 0) return;
            final int c = e.count();
            final boolean found = e.start >= 0;
            if (!last && c - e.saved < 160) return;
            if (c == e.saved) return;
            e.saved = c;
            final Ep snap = new Ep();
            System.arraycopy(e.bits, 0, snap.bits, 0, N); System.arraycopy(e.ok, 0, snap.ok, 0, N);
            snap.key = e.key; snap.rate = e.rate; snap.hopMs = e.hopMs;
            final File fr = file("ref"), fl = file("last"), fp = file("prev");
            final boolean hadRef = ref != null;
            work.execute(() -> { try { learn(d, e, snap, found, hadRef, fr, fl, fp); } catch (Throwable ignored) { } });
        } catch (Throwable ignored) { }
    }

    private File file(String kind) { return new File(dir, sid + "_" + season + "." + kind); }

    // ================= learning (the worker thread) =================

    private void learn(File d, Ep live, Ep s, boolean found, boolean hadRef, File fr, File fl, File fp) throws Exception {
        d.mkdirs();
        if (hadRef || fr.exists()) {
            // a reference that is not heard in 3 episodes heard well (6 of their first 10 minutes) is dropped, and
            // the season is learnt again
            int[] head = readRefHead(fr);
            if (head == null) { fr.delete(); return; }
            if (found) { if (head[2] != 0) writeRefMiss(fr, 0); }
            else if (!live.missed && s.count() >= N * 6 / 10) {
                live.missed = true;
                if (head[2] + 1 >= 3) fr.delete(); else writeRefMiss(fr, head[2] + 1);
            }
            return;
        }
        if (s.count() < 480) return;                       // under 30 s heard: nothing to keep
        Ep last = readEp(fl), other;
        Ep mine = s;
        if (last != null && last.rate != s.rate) { fl.delete(); fp.delete(); last = null; }
        if (last != null && last.key.equals(s.key)) {
            // the same episode again (it was left and carried on): what was heard before is added
            for (int i = 0; i < N; i++) if (!s.ok[i] && last.ok[i]) { s.ok[i] = true; s.bits[i] = last.bits[i]; }
            other = readEp(fp);
            if (other != null && other.rate != s.rate) { fp.delete(); other = null; }
        } else {
            other = last;
            if (last != null) { fp.delete(); fl.renameTo(fp); }
        }
        writeEp(fl, mine);
        if (other == null) { tidy(d); return; }
        int[] run = common(mine, other);
        if (run == null) return;
        int len = run[1] - run[0];
        File tmp = new File(fr.getPath() + ".tmp");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
            o.writeInt(0x53544931); o.writeInt(mine.rate); o.writeInt(0); o.writeInt(len);
            for (int i = run[0]; i < run[1]; i++) o.writeInt(mine.bits[i]);
            for (int i = run[0]; i < run[1]; i++) o.writeBoolean(mine.ok[i]);
        }
        fr.delete(); tmp.renameTo(fr);
        fl.delete(); fp.delete();
    }

    /** the longest stretch of sound that two episodes share: {from, to} in a's frames, or null */
    static int[] common(Ep a, Ep b) {
        int aMin = N, aMax = -1, bMin = N, bMax = -1;
        for (int i = 0; i < N; i++) { if (a.ok[i]) { if (i < aMin) aMin = i; aMax = i; } if (b.ok[i]) { if (i < bMin) bMin = i; bMax = i; } }
        if (aMax < 0 || bMax < 0) return null;
        int bestLen = 0, bestFrom = 0, bestTo = 0;
        final int[] ab = a.bits, bb = b.bits; final boolean[] ao = a.ok, bo = b.ok;
        for (int d = aMin - bMax; d <= aMax - bMin; d++) {        // a's frame i goes with b's frame i - d
            int lo = Math.max(aMin, bMin + d), hi = Math.min(aMax, bMax + d);
            if (hi - lo + 1 < MIN_RUN * BLOCK) continue;
            int runFrom = -1, runTo = -1, good = 0, gap = 0;
            for (int i = lo; i + BLOCK <= hi + 1; i += BLOCK) {
                int errs = 0, cnt = 0;
                for (int k = i; k < i + BLOCK; k++) if (ao[k] && bo[k - d]) { errs += Integer.bitCount(ab[k] ^ bb[k - d]); cnt++; }
                boolean same = cnt >= BLOCK * 3 / 4 && errs < SAME_BLOCK * 32 * cnt;
                if (same) { if (runFrom < 0) { runFrom = i; good = 0; } runTo = i + BLOCK; good++; gap = 0; }
                else if (runFrom >= 0 && ++gap > 2) {
                    int len = (runTo - runFrom) / BLOCK;
                    if (len >= MIN_RUN && len <= MAX_RUN && good * 10 >= len * 8 && len > bestLen) { bestLen = len; bestFrom = runFrom; bestTo = runTo; }
                    runFrom = -1;
                }
            }
            if (runFrom >= 0) {
                int len = (runTo - runFrom) / BLOCK;
                if (len >= MIN_RUN && len <= MAX_RUN && good * 10 >= len * 8 && len > bestLen) { bestLen = len; bestFrom = runFrom; bestTo = runTo; }
            }
        }
        return bestLen == 0 ? null : new int[]{bestFrom, bestTo};
    }

    private void loadRef(File f) throws Exception {
        if (!f.exists()) return;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            if (in.readInt() != 0x53544931) return;
            int rate = in.readInt(); in.readInt(); int len = in.readInt();
            if (len < PROBE || len > N) return;
            int[] r = new int[len]; boolean[] o = new boolean[len];
            for (int i = 0; i < len; i++) r[i] = in.readInt();
            for (int i = 0; i < len; i++) o[i] = in.readBoolean();
            refRate = rate; refOk = o; ref = r;
        }
    }

    private static int[] readRefHead(File f) {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            if (in.readInt() != 0x53544931) return null;
            return new int[]{in.readInt(), 0, in.readInt()};
        } catch (Exception e) { return null; }
    }

    private static void writeRefMiss(File f, int miss) throws Exception {
        try (java.io.RandomAccessFile r = new java.io.RandomAccessFile(f, "rw")) { r.seek(8); r.writeInt(miss); }
    }

    private static Ep readEp(File f) {
        if (!f.exists()) return null;
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
            if (in.readInt() != 0x53544532) return null;
            Ep e = new Ep(); e.rate = in.readInt(); e.hopMs = in.readDouble(); e.key = in.readUTF();
            for (int i = 0; i < N; i++) e.bits[i] = in.readInt();
            for (int i = 0; i < N; i++) e.ok[i] = in.readBoolean();
            return e;
        } catch (Exception x) { return null; }
    }

    private static void writeEp(File f, Ep e) throws Exception {
        File tmp = new File(f.getPath() + ".tmp");
        try (DataOutputStream o = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(tmp)))) {
            o.writeInt(0x53544532); o.writeInt(e.rate); o.writeDouble(e.hopMs); o.writeUTF(e.key);
            for (int i = 0; i < N; i++) o.writeInt(e.bits[i]);
            for (int i = 0; i < N; i++) o.writeBoolean(e.ok[i]);
        }
        f.delete(); tmp.renameTo(f);
    }

    /** never more than 60 files (about 3 MB): the oldest go */
    private static void tidy(File d) {
        File[] all = d.listFiles();
        if (all == null || all.length <= 60) return;
        java.util.Arrays.sort(all, (x, y) -> Long.compare(x.lastModified(), y.lastModified()));
        for (int i = 0; i < all.length - 60; i++) all[i].delete();
    }

    // ================= the sound's side (the player's playback thread) =================

    /** the sound starts again from another place (start, seek): returns a number to give back with the place */
    public int flush(int sampleRate, int channels, boolean pcm16) {
        pcm = pcm16 && sampleRate >= 8000 && channels >= 1 && channels <= 8;
        rate = sampleRate; ch = Math.max(1, channels);
        dec = Math.max(1, Math.round(sampleRate / 5800f));
        hop = Math.max(1, (int) Math.round(sampleRate / (double) dec / 16.0));
        acc = 0; accN = 0; seen = 0; rp = 0; histN = 0; hp = 0; pendN = 0; past = false;
        double decRate = sampleRate / (double) dec;
        for (int m = 0; m <= BANDS; m++) edge[m] = (int) Math.round(300.0 * Math.pow(2000.0 / 300.0, m / (double) BANDS) * WIN / decRate);
        if (edge[BANDS] >= WIN / 2) pcm = false;
        base = -1; hold = false;
        Ep e = ep;
        if (e != null && pcm) {
            double h = hop * dec * 1000.0 / sampleRate;
            if (e.rate == 0) { e.rate = sampleRate; e.hopMs = h; } else if (e.rate != sampleRate) pcm = false;
        }
        return ++seg;
    }

    /** where the player is (asked on the main thread right after flush) */
    public void setBase(int s, long posMs) { if (s == seg && !hold) base = Math.max(0, posMs); }

    /** 16-bit sound as it goes to the speakers; only read, never changed */
    public void feed(ByteBuffer b) {
        if (!pcm || hold || past || ep == null) return;
        ByteBuffer v = b.duplicate().order(ByteOrder.LITTLE_ENDIAN);
        int p = v.position(), n = v.remaining() / (2 * ch);
        final float norm = 1f / (dec * ch * 32768f);
        for (int i = 0; i < n; i++) {
            for (int c = 0; c < ch; c++) { acc += v.getShort(p); p += 2; }
            if (++accN == dec) {
                ring[rp] = acc * norm; rp = (rp + 1) & (WIN - 1); acc = 0; accN = 0; seen++;
                if (seen >= WIN && (seen - WIN) % hop == 0) frame();
            }
        }
    }

    private void frame() {
        double sq = 0;
        for (int i = 0; i < WIN; i++) { float x = ring[(rp + i) & (WIN - 1)]; sq += x * x; re[i] = x * hann[i]; im[i] = 0f; }
        boolean loud = sq / WIN > 1e-8;                     // not silence (under -80 dB tells nothing)
        fft();
        float[] e = hist[hp];                                // the oldest: LAG frames ago
        boolean hadOld = histN >= LAG && histOk[hp];
        int bits = 0;
        float prev = 0f, prevOld = 0f;
        for (int m = 0; m < BANDS; m++) {
            float s = 0f;
            for (int k = edge[m]; k < Math.max(edge[m] + 1, edge[m + 1]); k++) s += re[k] * re[k] + im[k] * im[k];
            float old = e[m]; e[m] = s;
            if (m > 0 && (prev - s) - (prevOld - old) > 0f) bits |= 1 << (m - 1);
            prev = s; prevOld = old;
        }
        histOk[hp] = loud; hp = (hp + 1) % LAG; if (histN < LAG) histN++;
        if (!hadOld || !loud) return;
        long at = seen - WIN / 2;                            // the middle of what was looked at, in reduced samples
        long b = base;
        if (b < 0) { if (pendN < pendS.length) { pendS[pendN] = at; pendB[pendN++] = bits; } return; }
        for (int i = 0; i < pendN; i++) put(b, pendS[i], pendB[i]);
        pendN = 0;
        put(b, at, bits);
    }

    private void put(long b, long at, int bits) {
        Ep e = ep;
        if (e == null || e.hopMs <= 0) return;
        double t = b + at * dec * 1000.0 / rate;
        int g = (int) Math.round(t / e.hopMs);
        if (g < 0) return;
        if (g >= N) { if (g > N + 80) past = true; return; }
        e.bits[g] = bits; e.ok[g] = true; e.lastG = g;
    }

    private void fft() {
        final int n = WIN;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { float t = re[i]; re[i] = re[j]; re[j] = t; }
        }
        for (int len = 2; len <= n; len <<= 1) {
            int half = len >> 1, step = n / len;
            for (int i = 0; i < n; i += len) {
                for (int k = 0, w = 0; k < half; k++, w += step) {
                    float wr = cs[w], wi = sn[w];
                    float xr = re[i + k + half] * wr - im[i + k + half] * wi, xi = re[i + k + half] * wi + im[i + k + half] * wr;
                    re[i + k + half] = re[i + k] - xr; im[i + k + half] = im[i + k] - xi;
                    re[i + k] += xr; im[i + k] += xi;
                }
            }
        }
    }
}
