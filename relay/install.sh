set -e
id relay >/dev/null 2>&1 || useradd -r -s /usr/sbin/nologin relay
mkdir -p /opt/relay && cd /opt/relay
curl -fsSL https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/relay/main.go -o main.go
curl -fsSL https://raw.githubusercontent.com/Saudi23723/Unified-MENA-EPG/main/relay/go.mod -o go.mod
export HOME=/root GOCACHE=/root/.cache/go-build GOPATH=/root/go
go build -o /usr/local/bin/saudi-relay .
printf '[Unit]\nDescription=SAUDI.TV relay\nAfter=network-online.target\nWants=network-online.target\n\n[Service]\nUser=relay\nExecStart=/usr/local/bin/saudi-relay\nRestart=always\nRestartSec=2\nLimitNOFILE=65535\nEnvironment=RELAY_LISTEN=:8080\n\n[Install]\nWantedBy=multi-user.target\n' > /etc/systemd/system/saudi-relay.service
systemctl daemon-reload
systemctl enable saudi-relay >/dev/null 2>&1
systemctl restart saudi-relay
sleep 2
systemctl is-active saudi-relay
curl -s http://127.0.0.1:8080/health; echo
curl -s -o /dev/null -w "not-allowed check: %{http_code}\n" http://127.0.0.1:8080/s/00000000/aHR0cHM6Ly9leGFtcGxlLmNvbQ/x
# HTTPS for the web player and the apps (free certificate for the server's own name on sslip.io)
export DEBIAN_FRONTEND=noninteractive
command -v caddy >/dev/null || apt-get -y -q install caddy >/dev/null
printf '188-245-9-179.sslip.io {\n\treverse_proxy 127.0.0.1:8080 {\n\t\tflush_interval -1\n\t}\n}\n' > /etc/caddy/Caddyfile
systemctl enable caddy >/dev/null 2>&1
systemctl restart caddy
sleep 15
curl -s https://188-245-9-179.sslip.io/health; echo
