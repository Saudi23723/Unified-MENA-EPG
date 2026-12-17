// SAUDI.TV relay: plays a channel / film for the devices the owner picked on the admin site ("via server").
// GET /s/<device code>/<target URL in base64url>/<file name> — the provider's stream passed straight through
// (redirects followed, HLS lists rewritten so every part comes through here too). Only devices the admin site
// says may use it (asked once a minute); nothing is stored.
package main

import (
	"bufio"
	"bytes"
	"encoding/base64"
	"encoding/json"
	"io"
	"log"
	"net"
	"net/http"
	"net/url"
	"os"
	"regexp"
	"strings"
	"sync"
	"sync/atomic"
	"time"
)

var (
	api      = env("RELAY_API", "https://saudi1.1saifsaudi.workers.dev/api/relay-ok?code=")
	listen   = env("RELAY_LISTEN", ":8080")
	allowMu  sync.Mutex
	allow    = map[string]allowEntry{}
	active   int64
	perCode  sync.Map // code -> *int64
	upstream = &http.Client{
		Transport: &http.Transport{
			Proxy:                 nil,
			DialContext:           (&net.Dialer{Timeout: 10 * time.Second, KeepAlive: 30 * time.Second}).DialContext,
			MaxIdleConnsPerHost:   32,
			IdleConnTimeout:       90 * time.Second,
			ResponseHeaderTimeout: 20 * time.Second,
			TLSHandshakeTimeout:   10 * time.Second,
			DisableCompression:    true,
		},
		CheckRedirect: func(r *http.Request, via []*http.Request) error {
			if len(via) > 8 {
				return http.ErrUseLastResponse
			}
			return nil
		},
	}
)

type allowEntry struct {
	ok  bool
	exp time.Time
}

func env(k, d string) string {
	if v := os.Getenv(k); v != "" {
		return v
	}
	return d
}

var codeRe = regexp.MustCompile(`^\d{8}$`)

// may this device use the relay? (the admin site's switch; kept 60 s, a "no" 20 s)
func allowed(code string) bool {
	if !codeRe.MatchString(code) {
		return false
	}
	allowMu.Lock()
	e, ok := allow[code]
	allowMu.Unlock()
	if ok && time.Now().Before(e.exp) {
		return e.ok
	}
	yes := false
	c := &http.Client{Timeout: 8 * time.Second}
	if r, err := c.Get(api + code); err == nil {
		var o struct{ Ok bool `json:"ok"` }
		_ = json.NewDecoder(r.Body).Decode(&o)
		r.Body.Close()
		yes = r.StatusCode == 200 && o.Ok
	} else if ok {
		yes = e.ok // the admin site out of reach: keep the last answer
	}
	ttl := 60 * time.Second
	if !yes {
		ttl = 20 * time.Second
	}
	allowMu.Lock()
	allow[code] = allowEntry{yes, time.Now().Add(ttl)}
	allowMu.Unlock()
	return yes
}

func enc(u string) string { return base64.RawURLEncoding.EncodeToString([]byte(u)) }

func relayURL(base, code, target string) string {
	name := "s"
	if pu, err := url.Parse(target); err == nil {
		if i := strings.LastIndex(pu.Path, "/"); i >= 0 && i+1 < len(pu.Path) {
			name = pu.Path[i+1:]
		}
	}
	return base + "/s/" + code + "/" + enc(target) + "/" + url.PathEscape(name)
}

var uriAttr = regexp.MustCompile(`URI="([^"]+)"`)

// an HLS list: every address in it made absolute and sent through here as well
func rewrite(body []byte, final *url.URL, base, code string) []byte {
	var out bytes.Buffer
	sc := bufio.NewScanner(bytes.NewReader(body))
	sc.Buffer(make([]byte, 1024*1024), 4*1024*1024)
	abs := func(s string) string {
		u, err := final.Parse(strings.TrimSpace(s))
		if err != nil {
			return s
		}
		return relayURL(base, code, u.String())
	}
	for sc.Scan() {
		l := sc.Text()
		t := strings.TrimSpace(l)
		switch {
		case t == "":
			out.WriteString(l)
		case strings.HasPrefix(t, "#"):
			out.WriteString(uriAttr.ReplaceAllStringFunc(l, func(m string) string {
				return `URI="` + abs(uriAttr.FindStringSubmatch(m)[1]) + `"`
			}))
		default:
			out.WriteString(abs(t))
		}
		out.WriteByte('\n')
	}
	return out.Bytes()
}

type flushWriter struct {
	w http.ResponseWriter
	f http.Flusher
}

func (fw flushWriter) Write(p []byte) (int, error) {
	n, err := fw.w.Write(p)
	if fw.f != nil {
		fw.f.Flush()
	}
	return n, err
}

func serve(w http.ResponseWriter, r *http.Request) {
	parts := strings.SplitN(strings.TrimPrefix(r.URL.Path, "/s/"), "/", 3)
	if len(parts) < 2 {
		http.Error(w, "bad", 400)
		return
	}
	raw, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		http.Error(w, "bad", 400)
		return
	}
	pass(w, r, parts[0], string(raw))
}

// the web player's form (iPhone / Safari, Samsung): /px?code=<code>&u=<target>
func px(w http.ResponseWriter, r *http.Request) {
	if r.Method == http.MethodOptions {
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.Header().Set("Access-Control-Allow-Headers", "Range")
		w.WriteHeader(204)
		return
	}
	pass(w, r, r.URL.Query().Get("code"), r.URL.Query().Get("u"))
}

// one line per request in the server's log: device, the provider's host and file type, what came back.
// Never the address itself (it holds the playlist's login).
func note(code, target, what string, t0 time.Time) {
	host, ext := "?", ""
	if u, err := url.Parse(target); err == nil {
		host = u.Host
		if i := strings.LastIndex(u.Path, "."); i >= 0 && len(u.Path)-i < 6 {
			ext = u.Path[i:]
		}
	}
	log.Printf("dev=%s host=%s ext=%s %s %dms", code, host, ext, what, time.Since(t0).Milliseconds())
}

func pass(w http.ResponseWriter, r *http.Request, code, target string) {
	t0 := time.Now()
	if !allowed(code) {
		note(code, target, "NOT-ALLOWED(admin switch off / expired)", t0)
		w.Header().Set("Access-Control-Allow-Origin", "*")
		http.Error(w, "not allowed", 403)
		return
	}
	if !strings.HasPrefix(target, "http://") && !strings.HasPrefix(target, "https://") {
		http.Error(w, "bad", 400)
		return
	}
	req, err := http.NewRequestWithContext(r.Context(), r.Method, target, nil)
	if err != nil {
		http.Error(w, "bad", 400)
		return
	}
	for _, h := range []string{"User-Agent", "Range", "Accept", "If-Range"} {
		if v := r.Header.Get(h); v != "" {
			req.Header.Set(h, v)
		}
	}
	n := new(int64)
	if v, ok := perCode.LoadOrStore(code, n); ok {
		n = v.(*int64)
	}
	atomic.AddInt64(n, 1)
	atomic.AddInt64(&active, 1)
	defer atomic.AddInt64(n, -1)
	defer atomic.AddInt64(&active, -1)

	resp, err := upstream.Do(req)
	if err != nil {
		note(code, target, "UPSTREAM-ERR "+err.Error(), t0)
		http.Error(w, "upstream", 502)
		return
	}
	defer resp.Body.Close()
	ct := resp.Header.Get("Content-Type")
	final := resp.Request.URL
	fh := resp.Request.URL.Host
	what := "status=" + resp.Status + " final=" + fh + " ct=" + ct
	if resp.StatusCode >= 400 {
		// what the provider says when it refuses (first 160 characters, no address)
		b, _ := io.ReadAll(io.LimitReader(resp.Body, 160))
		what += " body=" + strings.Join(strings.Fields(string(b)), " ")
		note(code, target, what, t0)
		http.Error(w, "provider refused", resp.StatusCode)
		return
	}
	note(code, target, what, t0)
	isList := strings.Contains(strings.ToLower(ct), "mpegurl") || strings.HasSuffix(strings.ToLower(final.Path), ".m3u8")
	if isList && resp.StatusCode == 200 {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 8<<20))
		scheme := "http"
		if r.TLS != nil || r.Header.Get("X-Forwarded-Proto") == "https" {
			scheme = "https"
		}
		out := rewrite(body, final, scheme+"://"+r.Host, code)
		w.Header().Set("Content-Type", "application/vnd.apple.mpegurl")
		w.Header().Set("Cache-Control", "no-cache")
		w.Header().Set("Access-Control-Allow-Origin", "*")
		w.WriteHeader(200)
		w.Write(out)
		return
	}
	for _, h := range []string{"Content-Type", "Content-Length", "Content-Range", "Accept-Ranges", "Last-Modified", "ETag"} {
		if v := resp.Header.Get(h); v != "" {
			w.Header().Set(h, v)
		}
	}
	w.Header().Set("Access-Control-Allow-Origin", "*")
	w.Header().Set("Access-Control-Expose-Headers", "Content-Length,Content-Range,Accept-Ranges")
	w.WriteHeader(resp.StatusCode)
	f, _ := w.(http.Flusher)
	buf := make([]byte, 64*1024)
	io.CopyBuffer(flushWriter{w, f}, resp.Body, buf)
}

func main() {
	mux := http.NewServeMux()
	mux.HandleFunc("/s/", serve)
	mux.HandleFunc("/px", px)
	mux.HandleFunc("/health", func(w http.ResponseWriter, r *http.Request) {
		counts := map[string]int64{}
		perCode.Range(func(k, v any) bool {
			if c := atomic.LoadInt64(v.(*int64)); c > 0 {
				counts[k.(string)] = c
			}
			return true
		})
		w.Header().Set("Content-Type", "application/json")
		json.NewEncoder(w).Encode(map[string]any{"ok": true, "streams": atomic.LoadInt64(&active), "devices": counts})
	})
	srv := &http.Server{Addr: listen, Handler: mux, ReadHeaderTimeout: 10 * time.Second, IdleTimeout: 120 * time.Second}
	log.Printf("relay on %s", listen)
	log.Fatal(srv.ListenAndServe())
}
